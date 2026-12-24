package cc.tomko.outify.ui.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cc.tomko.outify.R
import cc.tomko.outify.offline.OfflineManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.launch

@EntryPoint
@InstallIn(SingletonComponent::class)
interface OfflineEntryPoint {
    fun offlineManager(): OfflineManager
}

@Composable
fun rememberOfflineManager(): OfflineManager {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        EntryPointAccessors.fromApplication(context, OfflineEntryPoint::class.java).offlineManager()
    }
}

/** What track rows need to know about downloads, provided once at the top. */
data class OfflineUiState(
    val downloaded: Set<String> = emptySet(),
    /** No connection: tracks that are not downloaded cannot play. */
    val offline: Boolean = false,
)

val LocalOfflineState = staticCompositionLocalOf { OfflineUiState() }

@Composable
fun ProvideOfflineState(content: @Composable () -> Unit) {
    val manager = rememberOfflineManager()
    val downloaded by manager.downloadedUris.collectAsState()
    val network by manager.network.collectAsState()
    val state = remember(downloaded, network.online) { OfflineUiState(downloaded, !network.online) }
    CompositionLocalProvider(LocalOfflineState provides state, content = content)
}

/**
 * Header button that keeps a playlist, album or the liked songs offline:
 * download, progress while it runs, done (tap to remove).
 */
@Composable
fun DownloadCollectionButton(
    uri: String,
    name: String,
    coverUrl: String?,
    modifier: Modifier = Modifier,
) {
    val manager = rememberOfflineManager()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val progress by remember(uri) { manager.collectionProgress(uri) }.collectAsState(initial = null)
    var confirmRemove by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }

    val current = progress
    val complete = current != null && current.total > 0 && current.done + current.failed >= current.total

    FilledIconButton(
        modifier = modifier,
        enabled = !adding,
        onClick = {
            if (current != null) {
                confirmRemove = true
                return@FilledIconButton
            }
            adding = true
            scope.launch {
                try {
                    manager.addCollection(uri, name, coverUrl)
                    Toast.makeText(context, context.getString(R.string.offline_added, name), Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(
                        context,
                        context.getString(R.string.offline_add_failed, e.message ?: e.toString()),
                        Toast.LENGTH_LONG
                    ).show()
                } finally {
                    adding = false
                }
            }
        },
    ) {
        when {
            adding -> CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            current == null -> Icon(
                Icons.Rounded.Download,
                contentDescription = stringResource(R.string.offline_download)
            )
            complete -> Icon(
                Icons.Rounded.DownloadDone,
                contentDescription = stringResource(R.string.offline_downloaded)
            )
            else -> Box(contentAlignment = Alignment.Center) {
                val fraction = if (current.total > 0) current.done.toFloat() / current.total else 0f
                CircularProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.5.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                    trackColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.3f),
                )
                Icon(
                    Icons.Rounded.DownloadForOffline,
                    contentDescription = stringResource(
                        R.string.offline_downloading_count, current.done, current.total
                    ),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(stringResource(R.string.offline_remove_title)) },
            text = { Text(stringResource(R.string.offline_remove_text, name)) },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                    confirmRemove = false
                    scope.launch { manager.removeCollection(uri) }
                }) { Text(stringResource(R.string.offline_remove)) }
            },
            dismissButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = { confirmRemove = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
}

/** Small mark on a track row for a downloaded track. */
@Composable
fun DownloadedMark(modifier: Modifier = Modifier) {
    Icon(
        Icons.Rounded.DownloadForOffline,
        contentDescription = stringResource(R.string.offline_downloaded),
        tint = MaterialTheme.colorScheme.primary,
        modifier = modifier.size(18.dp),
    )
}

/**
 * The downloaded playlists, albums and liked songs, for the library while the
 * phone is offline (the rest of the library cannot play then).
 */
@Composable
fun DownloadedCollectionsSection(
    onOpen: (uri: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val manager = rememberOfflineManager()
    val collections by manager.collections.collectAsState(initial = emptyList())
    androidx.compose.foundation.layout.Column(modifier = modifier) {
        Text(
            stringResource(R.string.offline_library_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        if (collections.isEmpty()) {
            Text(
                stringResource(R.string.offline_library_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
        }
        collections.forEach { collection ->
            androidx.compose.foundation.layout.Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpen(collection.uri) }
                    .padding(horizontal = 28.dp, vertical = 8.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                ) {
                    if (collection.coverUrl != null) {
                        SmartImage(collection.coverUrl, Modifier.size(56.dp))
                    } else {
                        Icon(
                            if (collection.kind == OfflineManager.KIND_LIKED) Icons.Rounded.Favorite
                            else Icons.Rounded.DownloadDone,
                            contentDescription = null,
                        )
                    }
                }
                androidx.compose.foundation.layout.Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp)
                ) {
                    Text(
                        collection.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.offline_library_count, collection.done, collection.total),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DownloadedMark()
            }
        }
    }
}
