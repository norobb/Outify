package cc.tomko.outify.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cc.tomko.outify.R
import cc.tomko.outify.data.repository.AudioDramaProgress

/**
 * Podcast-style "continue" row for an audio drama: cover, chapter, time left, overall progress.
 * [showAlbum] puts the album name first (home); on the album screen the chapter is the headline.
 */
@Composable
fun AudioDramaResumeCard(
    progress: AudioDramaProgress,
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
    showAlbum: Boolean = true,
    onOpen: (() -> Unit)? = null,
) {
    val resume = stringResource(R.string.audio_drama_resume)
    Surface(
        onClick = onOpen ?: onResume,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (showAlbum) SmartImage(
                progress.coverUrl,
                Modifier.size(60.dp),
                contentDescription = progress.albumName,
                shape = RoundedCornerShape(12.dp),
            )
            Column(
                Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp)
            ) {
                if (showAlbum) Text(
                    progress.albumName,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall,
                ) else Text(
                    resume,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.tertiary,
                )
                Text(
                    progress.trackName,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = if (showAlbum) MaterialTheme.typography.bodySmall else MaterialTheme.typography.titleSmall,
                    color = if (showAlbum) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    audioDramaMeta(progress),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
                if (progress.trackCount > 0) LinearProgressIndicator(
                    progress = { progress.overallProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                )
            }
            FilledIconButton(onClick = onResume, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = "$resume: ${progress.albumName}")
            }
        }
    }
}

@Composable
private fun audioDramaMeta(progress: AudioDramaProgress): String {
    val minutesLeft = ((progress.durationMs - progress.positionMs).coerceAtLeast(0) + 59_999) / 60_000
    val left = stringResource(R.string.audio_drama_min_left, minutesLeft.toInt())
    return if (progress.trackIndex >= 0 && progress.trackCount > 0)
        stringResource(R.string.audio_drama_chapter_of, progress.trackIndex + 1, progress.trackCount) + " · " + left
    else left
}
