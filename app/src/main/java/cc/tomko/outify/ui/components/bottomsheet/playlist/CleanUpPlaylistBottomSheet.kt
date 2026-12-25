package cc.tomko.outify.ui.components.bottomsheet.playlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cc.tomko.outify.R
import cc.tomko.outify.core.model.Playlist
import cc.tomko.outify.ui.viewmodel.bottomsheet.CleanUpItem
import cc.tomko.outify.ui.viewmodel.bottomsheet.CleanUpPlaylistViewModel
import cc.tomko.outify.ui.viewmodel.bottomsheet.CleanUpState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CleanUpPlaylistBottomSheet(
    viewModel: CleanUpPlaylistViewModel,
    playlist: Playlist,
    onDismiss: () -> Unit,
) {
    val state by viewModel.state.collectAsState()

    val canUndo by viewModel.canUndo.collectAsState()

    LaunchedEffect(playlist.id) { viewModel.start(playlist) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.cleanup_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            when (val current = state) {
                null, CleanUpState.Scanning -> Progress(stringResource(R.string.cleanup_scanning))
                CleanUpState.Removing -> Progress(stringResource(R.string.cleanup_removing))

                is CleanUpState.Removed -> Text(
                    pluralStringResource(R.plurals.cleanup_removed, current.count, current.count)
                )

                CleanUpState.Restoring -> Progress(stringResource(R.string.cleanup_restoring))

                CleanUpState.Restored -> {
                    Text(stringResource(R.string.cleanup_restored))
                    Button(onClick = { viewModel.scan(playlist) }) {
                        Text(stringResource(R.string.cleanup_check_again))
                    }
                }

                CleanUpState.RestoreFailed -> Text(stringResource(R.string.cleanup_undo_failed))

                CleanUpState.Failed -> {
                    Text(stringResource(R.string.cleanup_failed))
                    Button(onClick = { viewModel.scan(playlist) }) {
                        Text(stringResource(R.string.common_retry))
                    }
                }

                is CleanUpState.Found -> if (current.scan.items.isEmpty()) {
                    Text(stringResource(R.string.cleanup_nothing))
                } else {
                    LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                        items(current.scan.items, key = { it.index }) { item ->
                            FindingRow(
                                item = item,
                                checked = item.index in current.selected,
                                onToggle = { viewModel.toggle(item.index) }
                            )
                        }
                    }
                    Text(
                        text = stringResource(R.string.cleanup_backup_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = { viewModel.remove(playlist) },
                        enabled = current.selected.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.cleanup_remove, current.selected.size))
                    }
                }
            }

            val busy = state == null || state == CleanUpState.Scanning ||
                state == CleanUpState.Removing || state == CleanUpState.Restoring
            if (canUndo && !busy) {
                OutlinedButton(
                    onClick = { viewModel.undo(playlist) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.cleanup_undo))
                }
            }
        }
    }
}

@Composable
private fun Progress(label: String) {
    CircularProgressIndicator()
    Text(label)
}

@Composable
private fun FindingRow(item: CleanUpItem, checked: Boolean, onToggle: () -> Unit) {
    val reason = stringResource(
        if (item.reason == "duplicate") R.string.cleanup_duplicate else R.string.cleanup_unavailable
    )
    val name = item.name.ifEmpty { stringResource(R.string.player_unknown_track) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(vertical = 8.dp)
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "${item.index + 1}. $name",
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = listOf(item.artist, reason).filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
