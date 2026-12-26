package cc.tomko.outify.ui.screens

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cc.tomko.outify.R
import cc.tomko.outify.data.database.history.PlayCount
import cc.tomko.outify.data.repository.Daypart
import cc.tomko.outify.data.repository.ListeningHabits
import cc.tomko.outify.ui.components.SettingsScaffold
import cc.tomko.outify.ui.components.SmartImage
import cc.tomko.outify.ui.viewmodel.RecapPeriod
import cc.tomko.outify.ui.viewmodel.RecapViewModel
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun RecapScreen(
    viewModel: RecapViewModel,
    onNavigateBack: () -> Unit,
    onOpenArtist: (String) -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val wrapped by viewModel.wrapped.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    SettingsScaffold(title = stringResource(R.string.recap_title), onNavigateBack = onNavigateBack) {
        wrapped?.let { w ->
            item(key = "wrapped") {
                Card(Modifier.padding(16.dp).fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.wrapped_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.wrapped_minutes_genre, w.minutes, w.genre))
                        Text(stringResource(R.string.recap_top_artists), fontWeight = FontWeight.Bold)
                        w.artists.forEachIndexed { i, a -> Text("${i + 1}. $a") }
                        Text(stringResource(R.string.recap_top_tracks), fontWeight = FontWeight.Bold)
                        w.songs.forEachIndexed { i, s -> Text("${i + 1}. $s") }
                        androidx.compose.material3.TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                                .setType("text/plain")
                                .putExtra(android.content.Intent.EXTRA_TEXT, w.shareText)
                            context.startActivity(android.content.Intent.createChooser(send, null))
                        }) { Text(stringResource(R.string.wrapped_share)) }
                    }
                }
            }
        }
        item {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.period == RecapPeriod.YEAR,
                    onClick = { viewModel.select(RecapPeriod.YEAR) },
                    label = { Text(stringResource(R.string.recap_this_year)) })
                FilterChip(
                    selected = state.period == RecapPeriod.MONTH,
                    onClick = { viewModel.select(RecapPeriod.MONTH) },
                    label = { Text(stringResource(R.string.recap_last_30_days)) })
                FilterChip(
                    selected = state.period == RecapPeriod.ALL,
                    onClick = { viewModel.select(RecapPeriod.ALL) },
                    label = { Text(stringResource(R.string.recap_all_time)) })
            }
        }
        if (state.loading) {
            item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
            return@SettingsScaffold
        }
        if (state.plays == 0) {
            item {
                Text(
                    stringResource(R.string.recap_empty),
                    Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyLarge
                )
            }
            return@SettingsScaffold
        }
        item {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Stat(stringResource(R.string.recap_minutes), state.minutes.toString(), Modifier.weight(1f))
                Stat(stringResource(R.string.recap_plays), state.plays.toString(), Modifier.weight(1f))
            }
        }
        if (state.topArtists.isNotEmpty()) {
            item { Heading(stringResource(R.string.recap_top_artists)) }
            state.topArtists.forEachIndexed { i, a ->
                item(key = "artist-${a.key}") {
                    Entry(i, a, CircleShape) { onOpenArtist("spotify:artist:${a.key}") }
                }
            }
        }
        if (state.topTracks.isNotEmpty()) {
            item { Heading(stringResource(R.string.recap_top_tracks)) }
            state.topTracks.forEachIndexed { i, t ->
                item(key = "track-${t.key}") { Entry(i, t, MaterialTheme.shapes.small) { viewModel.play(t.key) } }
            }
        }
        if (state.topShows.isNotEmpty()) {
            item { Heading(stringResource(R.string.recap_top_episodes)) }
            state.topShows.forEachIndexed { i, s ->
                item(key = "show-${s.key}") { Entry(i, s, MaterialTheme.shapes.small) { viewModel.play(s.key) } }
            }
        }
        state.habits?.let { habits ->
            item { Heading(stringResource(R.string.recap_habits)) }
            item { Habits(habits) }
        }
        item { Heading(stringResource(R.string.recap_latest)) }
        state.latest.forEach { play ->
            item(key = "latest-${play.id}") {
                ListItem(
                    headlineContent = { Text(play.name) },
                    supportingContent = {
                        val time = DateUtils.formatDateTime(
                            context, play.playedAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL
                        )
                        Text(listOf(play.artistName, time).filter { it.isNotBlank() }.joinToString(" · "))
                    },
                    leadingContent = { SmartImage(url = play.imageUrl, imageSize = 48.dp, shape = MaterialTheme.shapes.small) },
                    modifier = Modifier.clickable { viewModel.play(play.uri) }
                )
            }
        }
        item {
            Text(
                stringResource(R.string.recap_source),
                Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun Habits(habits: ListeningHabits) {
    val daypart = when (habits.daypart) {
        Daypart.NIGHT -> R.string.recap_night
        Daypart.MORNING -> R.string.recap_morning
        Daypart.AFTERNOON -> R.string.recap_afternoon
        Daypart.EVENING -> R.string.recap_evening
    }
    Column {
        listOf(
            R.string.recap_different_songs to habits.songs.toString(),
            R.string.recap_different_artists to habits.artists.toString(),
            R.string.recap_active_days to habits.activeDays.toString(),
            R.string.recap_longest_streak to habits.longestStreak.toString(),
            R.string.recap_favorite_time to stringResource(daypart),
            R.string.recap_favorite_day to habits.weekday.getDisplayName(TextStyle.FULL, Locale.ENGLISH),
        ).forEach { (label, value) ->
            ListItem(
                headlineContent = { Text(stringResource(label)) },
                trailingContent = { Text(value, style = MaterialTheme.typography.titleMedium) })
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Card(modifier) {
        Column(Modifier.padding(16.dp)) {
            Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

@Composable
private fun Entry(index: Int, item: PlayCount, shape: androidx.compose.ui.graphics.Shape, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text("${index + 1}. ${item.name}") },
        supportingContent = { Text(stringResource(R.string.recap_play_count, item.plays, item.totalMs / 60_000)) },
        leadingContent = { SmartImage(url = item.imageUrl, imageSize = 48.dp, shape = shape) },
        modifier = Modifier.clickable(onClick = onClick)
    )
}
