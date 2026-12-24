package cc.tomko.outify.ui.viewmodel.bottomsheet

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.tomko.outify.R
import cc.tomko.outify.core.SpClient
import cc.tomko.outify.core.model.Playlist
import cc.tomko.outify.data.metadata.Metadata
import cc.tomko.outify.data.repository.CollectionSessionState
import cc.tomko.outify.data.repository.StaleCollectionSessionException
import cc.tomko.outify.ui.notifications.InAppNotificationController
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject

@Serializable
data class CleanUpScan(
    val revision: String,
    val items: List<CleanUpItem>,
)

@Serializable
data class CleanUpItem(
    val index: Int,
    val uri: String,
    val name: String,
    val artist: String,
    val reason: String,
)

sealed interface CleanUpState {
    data object Scanning : CleanUpState
    data class Found(val scan: CleanUpScan, val selected: Set<Int>) : CleanUpState
    data object Removing : CleanUpState
    data object Removed : CleanUpState
    data object Failed : CleanUpState
}

@HiltViewModel
class CleanUpPlaylistViewModel @Inject constructor(
    private val spClient: SpClient,
    private val metadata: Metadata,
    private val collectionSessions: CollectionSessionState,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {
    private val _state = MutableStateFlow<CleanUpState?>(null)
    val state = _state.asStateFlow()

    fun start(playlist: Playlist) {
        if (_state.value == null) scan(playlist)
    }

    fun scan(playlist: Playlist) {
        _state.value = CleanUpState.Scanning
        viewModelScope.launch {
            _state.value = try {
                val lease = collectionSessions.requireCurrent()
                val json = withContext(Dispatchers.IO) { spClient.scanPlaylist(playlist.id) }
                collectionSessions.ensureCurrent(lease)
                val scan = Json.decodeFromString<CleanUpScan>(checkNotNull(json))
                CleanUpState.Found(scan, scan.items.map { it.index }.toSet())
            } catch (e: StaleCollectionSessionException) {
                CleanUpState.Failed // a CancellationException, but the sheet is still open
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("CleanUpPlaylist", "scan failed", e)
                CleanUpState.Failed
            }
        }
    }

    fun toggle(index: Int) {
        val found = _state.value as? CleanUpState.Found ?: return
        val selected = found.selected
        _state.value = found.copy(
            selected = if (index in selected) selected - index else selected + index
        )
    }

    fun remove(playlist: Playlist) {
        val found = _state.value as? CleanUpState.Found ?: return
        if (found.selected.isEmpty()) return
        _state.value = CleanUpState.Removing
        viewModelScope.launch {
            val removed = try {
                val lease = collectionSessions.requireCurrent()
                val success = withContext(Dispatchers.IO) {
                    spClient.removePlaylistPositions(
                        playlist.id,
                        found.scan.revision,
                        found.selected.toIntArray(),
                    )
                }
                collectionSessions.ensureCurrent(lease)
                success
            } catch (e: StaleCollectionSessionException) {
                false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("CleanUpPlaylist", "removal failed", e)
                false
            }
            if (!removed) {
                _state.value = CleanUpState.Failed
                InAppNotificationController.show(
                    context.getString(R.string.toast_playlist_failed, playlist.attributes.name),
                    durationMillis = 2000L,
                )
                return@launch
            }
            // The open playlist page observes the database.
            metadata.getPlaylistMetadata(playlist.uri, allowCached = false)
            val count = found.selected.size
            InAppNotificationController.show(
                context.resources.getQuantityString(R.plurals.cleanup_removed, count, count),
                durationMillis = 2000L,
            )
            _state.value = CleanUpState.Removed
        }
    }
}
