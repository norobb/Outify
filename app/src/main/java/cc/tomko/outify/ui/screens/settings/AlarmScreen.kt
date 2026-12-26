package cc.tomko.outify.ui.screens.settings

import android.content.Intent
import android.provider.Settings
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.tomko.outify.R
import cc.tomko.outify.alarm.AlarmScheduler
import cc.tomko.outify.ui.components.DropdownOption
import cc.tomko.outify.ui.components.DropdownPreferenceEntry
import cc.tomko.outify.ui.components.PreferenceEntry
import cc.tomko.outify.ui.components.SettingsScaffold
import cc.tomko.outify.ui.components.SettingsSection
import cc.tomko.outify.ui.components.SwitchPreferenceEntry
import cc.tomko.outify.ui.viewmodel.settings.AlarmViewModel
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlarmScreen(
    viewModel: AlarmViewModel,
    onNavigateBack: () -> Unit,
) {
    val context = LocalContext.current
    val alarm by viewModel.alarm.collectAsStateWithLifecycle()
    val playlists by viewModel.choices.collectAsStateWithLifecycle()
    var allowed by remember { mutableStateOf(AlarmScheduler.canSchedule(context)) }
    var pickTime by remember { mutableStateOf(false) }

    LifecycleResumeEffect(Unit) {
        allowed = AlarmScheduler.canSchedule(context)
        viewModel.refresh()
        onPauseOrDispose { }
    }

    val timeFormat = DateFormat.getTimeFormat(context)
    val time = remember(alarm.hour, alarm.minute) {
        val calendar = java.util.Calendar.getInstance()
        calendar.set(java.util.Calendar.HOUR_OF_DAY, alarm.hour)
        calendar.set(java.util.Calendar.MINUTE, alarm.minute)
        timeFormat.format(calendar.time)
    }

    if (pickTime) {
        val picker = rememberTimePickerState(alarm.hour, alarm.minute, DateFormat.is24HourFormat(context))
        AlertDialog(
            onDismissRequest = { pickTime = false },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.update { it.copy(hour = picker.hour, minute = picker.minute) }
                    pickTime = false
                }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { pickTime = false }) { Text(stringResource(R.string.common_cancel)) }
            },
            text = { TimePicker(picker) },
        )
    }

    SettingsScaffold(
        title = stringResource(R.string.alarm_title),
        onNavigateBack = onNavigateBack,
    ) {
        item {
            SettingsSection {
                if (!allowed) entry {
                    PreferenceEntry(
                        title = { Text(stringResource(R.string.alarm_permission)) },
                        description = stringResource(R.string.alarm_permission_desc),
                        icon = { Icon(Icons.Default.Warning, contentDescription = null) },
                        onClick = {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                    "package:${context.packageName}".toUri()
                                )
                            )
                        },
                    )
                }
                entry {
                    SwitchPreferenceEntry(
                        title = { Text(stringResource(R.string.alarm_enabled)) },
                        description = if (alarm.enabled && allowed) stringResource(
                            R.string.alarm_next,
                            DateFormat.getMediumDateFormat(context).format(Date(alarm.triggerAt)) + " " + time
                        ) else null,
                        icon = { Icon(Icons.Default.Alarm, contentDescription = null) },
                        isChecked = alarm.enabled,
                        // Switching off stays possible without the permission.
                        isEnabled = allowed || alarm.enabled,
                        onCheckedChange = { on -> viewModel.update { it.copy(enabled = on) } },
                    )
                }
                entry {
                    PreferenceEntry(
                        title = { Text(stringResource(R.string.alarm_time)) },
                        description = time,
                        icon = { Icon(Icons.Default.Schedule, contentDescription = null) },
                        onClick = { pickTime = true },
                    )
                }
                entry {
                    Column {
                        PreferenceEntry(
                            title = { Text(stringResource(R.string.alarm_repeat)) },
                            description = when (alarm.days.size) {
                                0 -> stringResource(R.string.alarm_once)
                                7 -> stringResource(R.string.alarm_every_day)
                                else -> alarm.days.sorted().joinToString { it.getDisplayName(TextStyle.SHORT, Locale.ENGLISH) }
                            },
                            icon = { Icon(Icons.Default.Repeat, contentDescription = null) },
                        )
                        Row(
                            Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            DayOfWeek.entries.forEach { day ->
                                val name = day.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
                                FilledTonalIconToggleButton(
                                    checked = day in alarm.days,
                                    onCheckedChange = { on ->
                                        viewModel.update { it.copy(days = if (on) it.days + day else it.days - day) }
                                    },
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Text(name.take(1), Modifier.clearAndSetSemantics { contentDescription = name })
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            val liked = "outify:liked" to stringResource(R.string.common_liked_songs)
            // The stored playlist stays listed while the library loads or is unreachable.
            val stored = if (alarm.uri != liked.first && playlists.none { it.first == alarm.uri }) {
                listOf(alarm.uri to alarm.name)
            } else emptyList()
            val options = (listOf(liked) + stored + playlists).map { DropdownOption(it.first, it.second) }
            SettingsSection {
                entry {
                    DropdownPreferenceEntry(
                        title = { Text(stringResource(R.string.alarm_playlist)) },
                        icon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null) },
                        options = options,
                        selectedValue = alarm.uri,
                        onValueChange = { uri ->
                            val name = options.first { it.value == uri }.label
                            viewModel.update { it.copy(uri = uri, name = name) }
                        },
                    )
                }
                entry {
                    SwitchPreferenceEntry(
                        title = { Text(stringResource(R.string.alarm_shuffle)) },
                        icon = { Icon(Icons.Default.Shuffle, contentDescription = null) },
                        isChecked = alarm.shuffle,
                        onCheckedChange = { on -> viewModel.update { it.copy(shuffle = on) } },
                    )
                }
                entry {
                    DropdownPreferenceEntry(
                        title = { Text(stringResource(R.string.alarm_volume)) },
                        icon = { Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null) },
                        options = (20..100 step 10).map {
                            DropdownOption(it, stringResource(R.string.alarm_volume_value, it))
                        },
                        selectedValue = alarm.volumePercent,
                        onValueChange = { percent -> viewModel.update { it.copy(volumePercent = percent) } },
                    )
                }
                entry {
                    DropdownPreferenceEntry(
                        title = { Text(stringResource(R.string.alarm_ramp)) },
                        icon = { Icon(Icons.Default.Timer, contentDescription = null) },
                        options = listOf(1, 5, 10, 15).map {
                            DropdownOption(it, stringResource(R.string.alarm_ramp_value, it))
                        },
                        selectedValue = alarm.rampMinutes,
                        onValueChange = { minutes -> viewModel.update { it.copy(rampMinutes = minutes) } },
                    )
                }
            }
        }
    }
}
