package cc.tomko.outify.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.tomko.outify.core.model.OutifyUri
import cc.tomko.outify.core.spirc.SpircWrapper
import cc.tomko.outify.data.database.history.PlayCount
import cc.tomko.outify.data.database.history.PlayHistoryEntity
import cc.tomko.outify.data.repository.ListeningHabits
import cc.tomko.outify.data.repository.listeningHabits
import cc.tomko.outify.data.repository.TasteProfile
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import javax.inject.Inject

enum class RecapPeriod { YEAR, MONTH, ALL }

data class RecapState(
    val period: RecapPeriod = RecapPeriod.YEAR,
    val loading: Boolean = true,
    val minutes: Long = 0,
    val plays: Int = 0,
    val topArtists: List<PlayCount> = emptyList(),
    val topTracks: List<PlayCount> = emptyList(),
    val topShows: List<PlayCount> = emptyList(),
    val habits: ListeningHabits? = null,
    /** Newest first, whatever the period. */
    val latest: List<PlayHistoryEntity> = emptyList(),
)

/** Outify's own "Wrapped": built from the local play history, nothing leaves the device. */
@HiltViewModel
class RecapViewModel @Inject constructor(
    private val taste: TasteProfile,
    private val spirc: SpircWrapper,
    private val spClient: cc.tomko.outify.core.SpClient,
) : ViewModel() {
    private val _state = MutableStateFlow(RecapState())
    val state = _state.asStateFlow()

    /** Spotify's own Wrapped summary; stays null when unavailable (offline, no Wrapped yet). */
    private val _wrapped = MutableStateFlow<cc.tomko.outify.data.repository.WrappedSummary?>(null)
    val wrapped = _wrapped.asStateFlow()

    init {
        select(RecapPeriod.YEAR)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { spClient.getWrappedSummary() }.getOrNull()
                ?.let { _wrapped.value = cc.tomko.outify.data.repository.WrappedSummary.parse(it) }
        }
    }

    fun select(period: RecapPeriod) = viewModelScope.launch {
        _state.value = _state.value.copy(period = period, loading = true)
        val since = when (period) {
            RecapPeriod.YEAR -> LocalDate.now().withDayOfYear(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            RecapPeriod.MONTH -> System.currentTimeMillis() - TimeUnit.DAYS.toMillis(30)
            RecapPeriod.ALL -> 0L
        }
        _state.value = withContext(Dispatchers.IO) {
            RecapState(
                period = period,
                loading = false,
                minutes = taste.totalMs(since) / 60_000,
                plays = taste.playCount(since),
                topArtists = taste.topArtists(since, 5),
                topTracks = taste.topTracks(since, 5),
                topShows = taste.topShows(since, 3),
                habits = listeningHabits(taste.trackRows(since), ZoneId.systemDefault()),
                latest = taste.latestPlays(20),
            )
        }
    }

    fun play(uri: String) {
        viewModelScope.launch(Dispatchers.IO) { spirc.load(OutifyUri.fromUriString(uri), null) }
    }
}
