package cc.tomko.outify.ui.screens.settings

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import cc.tomko.outify.R
import cc.tomko.outify.data.repository.EqualizerSettings
import cc.tomko.outify.playback.EqPoint
import cc.tomko.outify.playback.EqualizerPreset
import cc.tomko.outify.playback.MusicAudioSession
import cc.tomko.outify.playback.MusicEqualizer
import cc.tomko.outify.playback.bandLevel
import cc.tomko.outify.ui.components.DropdownOption
import cc.tomko.outify.ui.components.DropdownPreferenceEntry
import cc.tomko.outify.ui.components.PreferenceEntry
import cc.tomko.outify.ui.components.SettingsSection
import cc.tomko.outify.ui.components.SwitchPreferenceEntry

/** Outify's equalizer: switch, presets and one slider per band of this phone. */
@Composable
fun EqualizerSettingsSection(
    settings: EqualizerSettings,
    device: MusicEqualizer.State,
    onEnabledChange: (Boolean) -> Unit,
    onPresetChange: (EqualizerPreset) -> Unit,
    onCustomChange: (List<EqPoint>) -> Unit,
) {
    val context = LocalContext.current
    // Started for a result: the panel needs to know which app asks. The result itself is unused.
    val panel = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    val presets = EqualizerPreset.entries.map { DropdownOption(it, stringResource(it.label)) }
    // What the sliders show, in millibels, one per band.
    val levels = device.bands.map { settings.curve.bandLevel(it, device.minLevel, device.maxLevel) }

    SettingsSection(
        title = stringResource(R.string.settings_equalizer),
        icon = Icons.Default.Equalizer
    ) {
        entry {
            SwitchPreferenceEntry(
                title = { Text(stringResource(R.string.settings_equalizer)) },
                description = stringResource(
                    if (settings.enabled && device.unsupported) R.string.settings_equalizer_unsupported
                    else R.string.settings_equalizer_desc
                ),
                icon = { Icon(Icons.Default.Equalizer, contentDescription = null) },
                onCheckedChange = onEnabledChange,
                isChecked = settings.enabled
            )
        }
        if (settings.enabled && device.bands.isNotEmpty()) {
            entry {
                DropdownPreferenceEntry(
                    title = { Text(stringResource(R.string.settings_equalizer_preset)) },
                    icon = { Icon(Icons.Default.Tune, contentDescription = null) },
                    options = presets,
                    selectedValue = settings.preset,
                    onValueChange = onPresetChange
                )
            }
            device.bands.forEachIndexed { band, center ->
                entry {
                    var level by remember(levels[band]) { mutableFloatStateOf(levels[band].toFloat()) }
                    val frequency = if (center < 1_000_000) {
                        stringResource(R.string.equalizer_hz, center / 1_000)
                    } else {
                        stringResource(R.string.equalizer_khz, center / 1_000_000f)
                    }
                    PreferenceEntry(
                        title = { Text(frequency) },
                        description = stringResource(R.string.equalizer_db, level / 100f),
                        content = {
                            Slider(
                                value = level,
                                onValueChange = { level = it },
                                onValueChangeFinished = {
                                    onCustomChange(device.bands.mapIndexed { index, hz ->
                                        val value = if (index == band) level else levels[index].toFloat()
                                        EqPoint(hz / 1_000, value / 100f)
                                    })
                                },
                                valueRange = device.minLevel.toFloat()..device.maxLevel.toFloat(),
                                modifier = Modifier.semantics { contentDescription = frequency }
                            )
                        }
                    )
                }
            }
        }
        // Two equalizers on one session would fight, so the phone's panel is only offered while ours is off.
        if (!settings.enabled) {
            entry {
                PreferenceEntry(
                    title = { Text(stringResource(R.string.settings_equalizer_phone)) },
                    description = stringResource(R.string.settings_equalizer_phone_desc),
                    icon = { Icon(Icons.Default.GraphicEq, contentDescription = null) },
                    onClick = {
                        try {
                            panel.launch(MusicAudioSession.panel(context))
                        } catch (e: ActivityNotFoundException) {
                            Toast.makeText(context, R.string.settings_equalizer_missing, Toast.LENGTH_LONG).show()
                        }
                    },
                )
            }
        }
    }
}
