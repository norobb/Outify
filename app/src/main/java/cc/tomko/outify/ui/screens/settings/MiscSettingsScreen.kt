package cc.tomko.outify.ui.screens.settings

import android.content.Intent
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Screenshot
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.tomko.outify.R
import cc.tomko.outify.data.repository.OutifyBackup
import cc.tomko.outify.data.setting.LocalUiSettings
import cc.tomko.outify.scrobbling.ConnectResult
import cc.tomko.outify.ui.components.NavigationPreferenceEntry
import cc.tomko.outify.ui.components.PreferenceEntry
import cc.tomko.outify.ui.components.SettingsScaffold
import cc.tomko.outify.ui.components.SettingsSection
import cc.tomko.outify.ui.components.SwitchPreferenceEntry
import cc.tomko.outify.ui.viewmodel.settings.BackupStatus
import cc.tomko.outify.ui.viewmodel.settings.MiscSettingsViewModel
import cc.tomko.outify.ui.viewmodel.settings.SyncStatus

@Composable
fun MiscSettingsScreen(
    viewModel: MiscSettingsViewModel,
    onNavigateBack: () -> Unit,
    openDebugScreen: () -> Unit,
    modifier: Modifier = Modifier
) {
    val syncStatus by viewModel.syncStatus.collectAsStateWithLifecycle()
    val likedCount by viewModel.likedCount.collectAsStateWithLifecycle()
    val isAuthenticated by viewModel.isAuthenticated.collectAsStateWithLifecycle()
    val backupStatus by viewModel.backupStatus.collectAsStateWithLifecycle()
    val screenshotMode = LocalUiSettings.current.screenshotMode

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-outify-backup")
    ) { uri: Uri? ->
        uri?.let { viewModel.exportBackup(it) }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { viewModel.importBackup(it) }
    }

    SettingsScaffold(
        title = stringResource(R.string.common_misc),
        onNavigateBack = onNavigateBack,
        modifier = modifier
    ) {
        item {
            SettingsSection {
                entry {
                    SwitchPreferenceEntry(
                        title = { Text(stringResource(R.string.settings_screenshot_mode)) },
                        description = stringResource(R.string.settings_screenshot_mode_desc),
                        isChecked = screenshotMode,
                        onCheckedChange = viewModel::setScreenshotMode,
                        icon = { Icon(Icons.Default.Screenshot, contentDescription = null) }
                    )
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) entry { OpenLinksEntry() }
            }
        }

        item {
            SettingsSection(
                title = stringResource(R.string.section_sync),
                icon = Icons.Default.Sync
            ) {
                entry {
                    PreferenceEntry(
                        title = { Text(stringResource(R.string.settings_liked_tracks)) },
                        description = stringResource(R.string.sync_stored_count, likedCount),
                        icon = { Icon(Icons.Default.Storage, contentDescription = null) },
                        content = {
                            if (!isAuthenticated) {
                                Text(
                                    text = stringResource(R.string.tile_no_creds),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    )
                }
                entry {
                    SyncAction(
                        status = syncStatus,
                        isAuthenticated = isAuthenticated,
                        onSync = viewModel::syncLikedTracks
                    )
                }
                entry {
                    Text(
                        text = stringResource(R.string.sync_fetches_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp)
                    )
                }
            }
        }

        item {
            SettingsSection(
                title = stringResource(R.string.section_backup_restore),
                icon = Icons.Default.Backup
            ) {
                entry {
                    PreferenceEntry(
                        title = { Text(stringResource(R.string.settings_app_settings)) },
                        description = stringResource(
                            R.string.settings_backup_desc,
                            OutifyBackup.FILE_EXTENSION
                        ),
                        icon = { Icon(Icons.Default.Save, contentDescription = null) }
                    )
                }
                entry {
                    BackupAction(
                        status = backupStatus,
                        onExport = { exportLauncher.launch("outify-backup.${OutifyBackup.FILE_EXTENSION}") },
                        onImport = { importLauncher.launch(arrayOf("*/*")) }
                    )
                }
            }
        }

        item {
            SettingsSection(
                title = stringResource(R.string.section_scrobbling),
                icon = Icons.Default.GraphicEq
            ) {
                entry { ScrobblingEntry(viewModel) }
            }
        }

        item {
            SettingsSection {
                entry {
                    var confirmReset by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
                    PreferenceEntry(
                        title = { Text(stringResource(R.string.common_reset_to_defaults)) },
                        description = stringResource(R.string.settings_reset_prefs_desc),
                        icon = { Icon(Icons.Default.RestartAlt, contentDescription = null) },
                        onClick = { confirmReset = true }
                    )
                    if (confirmReset) cc.tomko.outify.ui.components.ConfirmDialog(
                        title = stringResource(R.string.reset_settings_title),
                        text = stringResource(R.string.reset_settings_text),
                        confirm = stringResource(R.string.common_reset_to_defaults),
                        onConfirm = { viewModel.resetPreferences() },
                        onDismiss = { confirmReset = false },
                    )
                }
                entry {
                    NavigationPreferenceEntry(
                        title = { Text(stringResource(R.string.common_debug)) },
                        description = stringResource(R.string.settings_show_debug_desc),
                        icon = { Icon(Icons.Default.BugReport, contentDescription = null) },
                        onClick = openDebugScreen
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SyncAction(
    status: SyncStatus,
    isAuthenticated: Boolean,
    onSync: () -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 14.dp)
    ) {
        when (status) {
            is SyncStatus.Idle -> {
                Button(
                    onClick = onSync,
                    enabled = isAuthenticated,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.sync_liked_tracks))
                }
            }

            is SyncStatus.Syncing -> {
                Text(
                    text = stringResource(R.string.sync_in_progress),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            is SyncStatus.Progress -> {
                Text(
                    text = stringResource(
                        R.string.notif_sync_progress_short,
                        status.current,
                        status.total
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                LinearWavyProgressIndicator(
                    progress = {
                        (status.current.toFloat() / status.total.coerceAtLeast(1)).coerceIn(0f, 1f)
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            is SyncStatus.Success -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.notif_complete_excl),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            is SyncStatus.Error -> {
                Text(
                    text = stringResource(R.string.error_format, status.message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
                Button(
                    onClick = onSync,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.common_retry))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BackupAction(
    status: BackupStatus,
    onExport: () -> Unit,
    onImport: () -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 14.dp)
    ) {
        when (status) {
            is BackupStatus.Idle -> {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Button(
                        onClick = onExport,
                        shapes = ButtonDefaults.shapes(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null)
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text(stringResource(R.string.settings_export))
                    }
                    FilledTonalButton(
                        onClick = onImport,
                        shapes = ButtonDefaults.shapes(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Restore, contentDescription = null)
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text(stringResource(R.string.settings_import))
                    }
                }
            }

            is BackupStatus.Exporting -> BusyRow(stringResource(R.string.settings_exporting))
            is BackupStatus.Importing -> BusyRow(stringResource(R.string.settings_importing))

            is BackupStatus.Success -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = status.message,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            is BackupStatus.Error -> {
                Text(
                    text = status.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BusyRow(text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        LoadingIndicator(Modifier.size(32.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun ScrobblingEntry(viewModel: MiscSettingsViewModel) {
    val status by viewModel.scrobbling.collectAsStateWithLifecycle()
    var showDialog by remember { mutableStateOf(false) }
    val userName = status.userName

    PreferenceEntry(
        title = { Text(stringResource(R.string.settings_listenbrainz)) },
        description = when {
            userName == null -> stringResource(R.string.settings_listenbrainz_off)
            status.tokenRejected -> stringResource(R.string.settings_listenbrainz_rejected)
            status.pending > 0 -> pluralStringResource(
                R.plurals.settings_listenbrainz_pending, status.pending, userName, status.pending
            )
            else -> stringResource(R.string.settings_listenbrainz_connected, userName)
        },
        icon = { Icon(Icons.Default.GraphicEq, contentDescription = null) },
        onClick = {
            viewModel.clearConnectResult()
            showDialog = true
        },
    )
    if (showDialog) ListenBrainzDialog(viewModel, connected = userName != null) { showDialog = false }
}

@Composable
private fun ListenBrainzDialog(
    viewModel: MiscSettingsViewModel,
    connected: Boolean,
    onDismiss: () -> Unit,
) {
    // Not saveable: the token is a secret and stays out of the saved instance state.
    var token by remember { mutableStateOf("") }
    val connecting by viewModel.connecting.collectAsStateWithLifecycle()
    val result by viewModel.connectResult.collectAsStateWithLifecycle()
    val error = when (result) {
        ConnectResult.INVALID_TOKEN -> R.string.listenbrainz_invalid_token
        ConnectResult.UNREACHABLE -> R.string.listenbrainz_unreachable
        ConnectResult.STORAGE_FAILED -> R.string.listenbrainz_storage_failed
        else -> null
    }
    LaunchedEffect(result) { if (result == ConnectResult.CONNECTED) onDismiss() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_listenbrainz)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.listenbrainz_dialog_text))
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text(stringResource(R.string.listenbrainz_token)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    isError = error != null,
                    supportingText = error?.let { { Text(stringResource(it)) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (connected) TextButton(
                    onClick = {
                        viewModel.disconnectScrobbling()
                        onDismiss()
                    }
                ) { Text(stringResource(R.string.listenbrainz_disconnect)) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { viewModel.connectScrobbling(token) },
                enabled = token.isNotBlank() && !connecting,
            ) { Text(stringResource(R.string.listenbrainz_connect)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

/** Android leaves links of a site the app does not own switched off; only the user can allow them. */
@RequiresApi(Build.VERSION_CODES.S)
@Composable
private fun OpenLinksEntry() {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        val state = context.getSystemService(DomainVerificationManager::class.java)
            .getDomainVerificationUserState(context.packageName)
        allowed = state != null && state.isLinkHandlingAllowed &&
            state.hostToStateMap["open.spotify.com"] != DomainVerificationUserState.DOMAIN_STATE_NONE
        onPauseOrDispose { }
    }
    PreferenceEntry(
        title = { Text(stringResource(R.string.settings_open_links)) },
        description = stringResource(if (allowed) R.string.settings_open_links_on else R.string.settings_open_links_off),
        icon = { Icon(Icons.Default.Link, contentDescription = null) },
        onClick = {
            context.startActivity(
                Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, "package:${context.packageName}".toUri())
            )
        },
    )
}
