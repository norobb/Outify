package cc.tomko.outify.ui.screens.settings

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CallSplit
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.tomko.outify.R
import cc.tomko.outify.offline.DownloadQuality
import cc.tomko.outify.offline.OfflineCollectionProgress
import cc.tomko.outify.offline.OfflineManager
import cc.tomko.outify.ui.components.PreferenceEntry
import cc.tomko.outify.ui.components.SettingsScaffold
import cc.tomko.outify.ui.components.SettingsSection
import cc.tomko.outify.ui.components.SwitchPreferenceEntry
import cc.tomko.outify.ui.viewmodel.settings.DownloadsViewModel

/** Everything kept for offline listening: progress, what is downloaded, and how. */
@Composable
fun DownloadsScreen(
    viewModel: DownloadsViewModel,
    onNavigateBack: () -> Unit,
    openCollection: (uri: String) -> Unit,
) {
    val context = LocalContext.current
    val status by viewModel.status.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val network by viewModel.network.collectAsStateWithLifecycle()
    val collections by viewModel.collections.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<OfflineCollectionProgress?>(null) }

    SettingsScaffold(
        title = stringResource(R.string.offline_title),
        onNavigateBack = onNavigateBack,
    ) {
        item {
            SettingsSection {
                entry {
                    PreferenceEntry(
                        title = { Text(stringResource(R.string.offline_alpha_title)) },
                        description = stringResource(R.string.offline_alpha_desc),
                        icon = { Icon(Icons.Default.Info, contentDescription = null) },
                    )
                }
            }
        }

        item {
            SettingsSection(
                title = stringResource(R.string.offline_section_status),
                icon = Icons.Default.Download,
            ) {
                entry {
                    val text = when {
                        status.blocked == OfflineManager.REASON_OFFLINE -> stringResource(R.string.offline_status_no_network)
                        status.blocked == OfflineManager.REASON_WIFI -> stringResource(R.string.offline_status_wifi)
                        status.blocked == OfflineManager.REASON_CHARGING -> stringResource(R.string.offline_status_charging)
                        status.blocked == OfflineManager.REASON_NO_SOLOIST -> stringResource(R.string.offline_status_no_soloist)
                        status.blocked != null -> stringResource(R.string.offline_status_blocked, status.blocked!!)
                        status.running && status.active.isNotEmpty() ->
                            pluralStringResource(R.plurals.offline_status_running, status.pending, status.pending)
                        status.running -> stringResource(R.string.offline_status_preparing)
                        status.pending > 0 -> pluralStringResource(R.plurals.offline_status_waiting, status.pending, status.pending)
                        collections.isEmpty() -> stringResource(R.string.offline_status_empty)
                        status.failed > 0 -> stringResource(R.string.offline_failed_count, status.failed)
                        else -> stringResource(R.string.offline_status_done)
                    }
                    PreferenceEntry(
                        title = {
                            Text(
                                if (network.online) stringResource(R.string.offline_queue)
                                else stringResource(R.string.offline_you_are_offline)
                            )
                        },
                        description = text,
                        icon = {
                            Icon(
                                if (network.online) Icons.Default.Download else Icons.Default.CloudOff,
                                contentDescription = null
                            )
                        },
                        trailingContent = {
                            when {
                                status.running -> IconButton(onClick = viewModel::stop) {
                                    Icon(Icons.Default.Pause, stringResource(R.string.offline_notification_stop))
                                }
                                status.pending > 0 -> IconButton(onClick = viewModel::resume) {
                                    Icon(Icons.Default.PlayArrow, stringResource(R.string.offline_resume))
                                }
                            }
                        },
                        content = if (status.active.isEmpty()) null else {
                            {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(top = 8.dp)
                                ) {
                                    status.active.forEach { active ->
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(
                                                active.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            LinearProgressIndicator(
                                                progress = { active.progress },
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                    }
                                }
                            }
                        },
                    )
                }
                entry {
                    PreferenceEntry(
                        title = { Text(stringResource(R.string.offline_storage)) },
                        description = stringResource(
                            R.string.offline_storage_desc,
                            Formatter.formatShortFileSize(context, status.bytes)
                        ),
                        icon = { Icon(Icons.Default.Storage, contentDescription = null) },
                    )
                }
                if (status.failed > 0) {
                    entry {
                        PreferenceEntry(
                            title = { Text(stringResource(R.string.offline_retry_failed)) },
                            description = stringResource(R.string.offline_failed_count, status.failed),
                            icon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                            onClick = viewModel::retryFailed,
                        )
                    }
                }
            }
        }

        item {
            SettingsSection(
                title = stringResource(R.string.offline_section_downloaded),
                icon = Icons.AutoMirrored.Filled.QueueMusic,
            ) {
                if (collections.isEmpty()) {
                    entry {
                        Text(
                            stringResource(R.string.offline_empty_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 16.dp)
                        )
                    }
                }
                collections.forEach { collection ->
                    entry {
                        val size = Formatter.formatShortFileSize(context, collection.bytes)
                        PreferenceEntry(
                            title = { Text(collection.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            description = stringResource(
                                R.string.offline_collection_desc, collection.done, collection.total, size
                            ) + if (collection.failed > 0) " · " + stringResource(
                                R.string.offline_failed_count, collection.failed
                            ) else "",
                            icon = {
                                Icon(
                                    when (collection.kind) {
                                        OfflineManager.KIND_LIKED -> Icons.Default.Favorite
                                        OfflineManager.KIND_ALBUM -> Icons.Default.Album
                                        else -> Icons.AutoMirrored.Filled.QueueMusic
                                    },
                                    contentDescription = null
                                )
                            },
                            onClick = { openCollection(collection.uri) },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { viewModel.play(collection.uri, shuffle = false) },
                                        enabled = collection.done > 0,
                                    ) {
                                        Icon(Icons.Default.PlayArrow, stringResource(R.string.offline_play))
                                    }
                                    IconButton(onClick = { removing = collection }) {
                                        Icon(Icons.Outlined.Delete, stringResource(R.string.offline_remove))
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }

        item {
            SettingsSection(
                title = stringResource(R.string.offline_section_settings),
                icon = Icons.Default.HighQuality,
            ) {
                entry {
                    SwitchPreferenceEntry(
                        title = { Text(stringResource(R.string.offline_wifi_only)) },
                        description = stringResource(R.string.offline_wifi_only_desc),
                        icon = { Icon(Icons.Default.Wifi, contentDescription = null) },
                        isChecked = settings.wifiOnly,
                        onCheckedChange = { on -> viewModel.updateSettings { it.copy(wifiOnly = on) } },
                    )
                }
                entry {
                    SwitchPreferenceEntry(
                        title = { Text(stringResource(R.string.offline_charging_only)) },
                        description = stringResource(R.string.offline_charging_only_desc),
                        icon = { Icon(Icons.Default.BatteryChargingFull, contentDescription = null) },
                        isChecked = settings.chargingOnly,
                        onCheckedChange = { on -> viewModel.updateSettings { it.copy(chargingOnly = on) } },
                    )
                }
                entry {
                    SwitchPreferenceEntry(
                        title = { Text(stringResource(R.string.offline_auto_dramas)) },
                        description = stringResource(R.string.offline_auto_dramas_desc),
                        icon = { Icon(Icons.Default.Headphones, contentDescription = null) },
                        isChecked = settings.autoDownloadDramas,
                        onCheckedChange = { on -> viewModel.updateSettings { it.copy(autoDownloadDramas = on) } },
                    )
                }
                entry {
                    val qualities = DownloadQuality.entries
                    PreferenceEntry(
                        title = { Text(stringResource(R.string.offline_quality)) },
                        description = stringResource(
                            when (settings.quality) {
                                DownloadQuality.NORMAL -> R.string.offline_quality_normal_desc
                                DownloadQuality.HIGH -> R.string.offline_quality_high_desc
                                DownloadQuality.LOSSLESS -> R.string.offline_quality_lossless_desc
                            }
                        ),
                        icon = { Icon(Icons.Default.HighQuality, contentDescription = null) },
                        content = {
                            SingleChoiceSegmentedButtonRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp)
                            ) {
                                qualities.forEachIndexed { index, quality ->
                                    SegmentedButton(
                                        selected = settings.quality == quality,
                                        onClick = { viewModel.updateSettings { it.copy(quality = quality) } },
                                        shape = SegmentedButtonDefaults.itemShape(index, qualities.size),
                                    ) {
                                        Text(
                                            stringResource(
                                                when (quality) {
                                                    DownloadQuality.NORMAL -> R.string.offline_quality_normal
                                                    DownloadQuality.HIGH -> R.string.offline_quality_high
                                                    DownloadQuality.LOSSLESS -> R.string.offline_quality_lossless
                                                }
                                            )
                                        )
                                    }
                                }
                            }
                        },
                    )
                }
                entry {
                    SwitchPreferenceEntry(
                        title = { Text(stringResource(R.string.offline_prefer)) },
                        description = stringResource(R.string.offline_prefer_desc),
                        icon = { Icon(Icons.Default.CloudOff, contentDescription = null) },
                        isChecked = settings.preferOffline,
                        onCheckedChange = { on -> viewModel.updateSettings { it.copy(preferOffline = on) } },
                    )
                }
                entry {
                    PreferenceEntry(
                        title = { Text(stringResource(R.string.offline_parallel)) },
                        description = stringResource(R.string.offline_parallel_desc),
                        icon = { Icon(Icons.Default.CallSplit, contentDescription = null) },
                        content = {
                            SingleChoiceSegmentedButtonRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp)
                            ) {
                                OfflineManager.PARALLEL_CHOICES.forEachIndexed { index, n ->
                                    SegmentedButton(
                                        selected = settings.parallel == n,
                                        onClick = { viewModel.updateSettings { it.copy(parallel = n) } },
                                        shape = SegmentedButtonDefaults.itemShape(index, OfflineManager.PARALLEL_CHOICES.size),
                                        icon = {}, // no room for the check mark with six choices
                                    ) { Text(n.toString()) }
                                }
                            }
                        },
                    )
                }
                entry {
                    Text(
                        stringResource(R.string.offline_how_soloist),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp)
                    )
                }
            }
        }

        if (collections.isNotEmpty()) {
            item {
                SettingsSection {
                    entry {
                        PreferenceEntry(
                            title = {
                                Text(
                                    stringResource(R.string.offline_remove_all),
                                    color = MaterialTheme.colorScheme.error
                                )
                            },
                            icon = {
                                Icon(
                                    Icons.Default.DeleteSweep,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(24.dp)
                                )
                            },
                            onClick = { confirmClear = true },
                        )
                    }
                }
            }
        }
    }

    removing?.let { collection ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.offline_remove_title)) },
            text = { Text(stringResource(R.string.offline_remove_text, collection.name)) },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                    viewModel.remove(collection.uri)
                    removing = null
                }) { Text(stringResource(R.string.offline_remove)) }
            },
            dismissButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = { removing = null }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.offline_remove_all)) },
            text = { Text(stringResource(R.string.offline_remove_all_text)) },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                    viewModel.removeAll()
                    confirmClear = false
                }) { Text(stringResource(R.string.offline_remove)) }
            },
            dismissButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = { confirmClear = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
}
