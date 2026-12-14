package cc.tomko.outify.ui.viewmodel.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.tomko.outify.core.spirc.SpircWrapper
import cc.tomko.outify.offline.OfflineCollectionProgress
import cc.tomko.outify.offline.OfflineDownloadService
import cc.tomko.outify.offline.OfflineManager
import cc.tomko.outify.offline.SoloistTrackDownloader
import android.app.Application
import android.content.Intent
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val app: Application,
    private val offline: OfflineManager,
    private val spirc: SpircWrapper,
) : ViewModel() {
    val status: StateFlow<OfflineManager.Status> = offline.status
    val settings: StateFlow<OfflineManager.Settings> = offline.settings
    val network: StateFlow<OfflineManager.NetworkState> = offline.network

    val collections: StateFlow<List<OfflineCollectionProgress>> = offline.collections
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Soloist is set up, so downloads can run. */
    val viaSoloist: Boolean get() = SoloistTrackDownloader.available(app)

    fun updateSettings(transform: (OfflineManager.Settings) -> OfflineManager.Settings) =
        offline.updateSettings(transform)

    fun play(uri: String, shuffle: Boolean) = spirc.playDownloaded(uri, shuffle)

    fun remove(uri: String) {
        viewModelScope.launch { offline.removeCollection(uri) }
    }

    fun removeAll() {
        app.startService(Intent(app, OfflineDownloadService::class.java).setAction(OfflineDownloadService.ACTION_STOP))
        viewModelScope.launch { offline.removeAll() }
    }

    fun retryFailed() {
        viewModelScope.launch { offline.retryFailed() }
    }

    fun resume() = offline.kick(byUser = true)

    fun stop() {
        app.startService(Intent(app, OfflineDownloadService::class.java).setAction(OfflineDownloadService.ACTION_STOP))
    }
}
