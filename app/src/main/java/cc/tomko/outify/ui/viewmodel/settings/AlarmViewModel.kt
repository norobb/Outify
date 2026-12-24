package cc.tomko.outify.ui.viewmodel.settings

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.tomko.outify.alarm.Alarm
import cc.tomko.outify.alarm.AlarmScheduler
import cc.tomko.outify.alarm.AlarmStore
import cc.tomko.outify.alarm.rescheduled
import cc.tomko.outify.core.SpClient
import cc.tomko.outify.data.metadata.PlaylistMetadataHelper
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class AlarmViewModel @Inject constructor(
    private val app: Application,
    private val spClient: SpClient,
    private val playlists: PlaylistMetadataHelper,
) : ViewModel() {
    private val _alarm = MutableStateFlow(AlarmStore(app).load())
    val alarm: StateFlow<Alarm> = _alarm.asStateFlow()

    /** URI to name, in library order. Empty while loading or without a login. */
    private val _choices = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val choices: StateFlow<List<Pair<String, String>>> = _choices.asStateFlow()

    init {
        viewModelScope.launch {
            _choices.value = runCatching {
                withContext(Dispatchers.IO) {
                    coroutineScope {
                        val limit = Semaphore(8)
                        spClient.getRootlist().filter { it.contains(":playlist:") }.map { uri ->
                            async {
                                val name = limit.withPermit {
                                    runCatching { playlists.getPlaylistMetadata(uri)?.attributes?.name }.getOrNull()
                                }
                                uri to (name?.takeIf { it.isNotBlank() } ?: uri.substringAfterLast(':'))
                            }
                        }.awaitAll()
                    }
                }
            }.getOrDefault(emptyList())
        }
    }

    /** Re-reads the alarm: it may have rung, or the permission was just granted. */
    fun refresh() {
        AlarmScheduler.restore(app)
        _alarm.value = AlarmStore(app).load()
    }

    /** A changed alarm counts from now, so a new time never reads as missed. */
    fun update(transform: (Alarm) -> Alarm) {
        val next = transform(AlarmStore(app).load()).copy(triggerAt = 0)
        _alarm.value = AlarmScheduler.apply(app, next.rescheduled(System.currentTimeMillis()))
    }
}
