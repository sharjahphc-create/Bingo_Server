package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.DashboardCustomize
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.TvDisplayMode
import com.example.domain.model.TvDisplaySettings
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvDisplaySettingsCard(
    tvSettings: TvDisplaySettings,
    onUpdateSettings: ((TvDisplaySettings) -> TvDisplaySettings) -> Unit,
    onTestAnimation: () -> Unit,
    onTestAnnouncement: () -> Unit,
    onOpenDisplayManager: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Tv,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = stringResource(R.string.settings_section_tv_display),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Text(
                text = stringResource(R.string.settings_tv_display_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Entertainment Mode selector
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.settings_tv_mode),
                    style = MaterialTheme.typography.labelLarge
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TvDisplayMode.entries.forEach { mode ->
                        val label = when (mode) {
                            TvDisplayMode.CLASSIC -> stringResource(R.string.tv_mode_classic)
                            TvDisplayMode.ROULETTE -> stringResource(R.string.tv_mode_roulette)
                            TvDisplayMode.SHOWTIME -> stringResource(R.string.tv_mode_showtime)
                        }
                        FilterChip(
                            selected = tvSettings.mode == mode,
                            onClick = { onUpdateSettings { it.copy(mode = mode) } },
                            label = { Text(label) },
                            modifier = Modifier.testTag("tv_mode_chip_${mode.name.lowercase()}")
                        )
                    }
                }
            }

            // Animation Duration slider (1.5s – 8.0s)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(
                        R.string.settings_tv_anim_duration,
                        tvSettings.animationDurationMs / 1000f
                    ),
                    style = MaterialTheme.typography.labelLarge
                )
                Slider(
                    value = tvSettings.animationDurationMs.toFloat(),
                    onValueChange = { raw ->
                        val snapped = ((raw / 500f).roundToInt() * 500).coerceIn(1500, 8000)
                        onUpdateSettings { it.copy(animationDurationMs = snapped) }
                    },
                    valueRange = 1500f..8000f,
                    steps = 12,
                    modifier = Modifier.testTag("tv_anim_duration_slider")
                )
            }

            TvToggleRow(
                title = stringResource(R.string.settings_tv_globe_anim),
                subtitle = stringResource(R.string.settings_tv_globe_anim_desc),
                checked = tvSettings.globeAnimationEnabled,
                onCheckedChange = { enabled -> onUpdateSettings { it.copy(globeAnimationEnabled = enabled) } },
                testTag = "tv_globe_anim_switch"
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Audio & Voice Controls
            TvToggleRow(
                title = stringResource(R.string.settings_tv_sfx),
                subtitle = stringResource(R.string.settings_tv_sfx_desc),
                checked = tvSettings.soundEffectsEnabled,
                onCheckedChange = { enabled -> onUpdateSettings { it.copy(soundEffectsEnabled = enabled) } },
                testTag = "tv_sfx_switch"
            )

            TvToggleRow(
                title = stringResource(R.string.settings_tv_voice),
                subtitle = stringResource(R.string.settings_tv_voice_desc),
                checked = tvSettings.voiceAnnouncementsEnabled,
                onCheckedChange = { enabled -> onUpdateSettings { it.copy(voiceAnnouncementsEnabled = enabled) } },
                testTag = "tv_voice_switch"
            )

            TvToggleRow(
                title = stringResource(R.string.settings_tv_bgm),
                subtitle = stringResource(R.string.settings_tv_bgm_desc),
                checked = tvSettings.backgroundMusicEnabled,
                onCheckedChange = { enabled -> onUpdateSettings { it.copy(backgroundMusicEnabled = enabled) } },
                testTag = "tv_bgm_switch"
            )

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(
                        R.string.settings_tv_volume,
                        (tvSettings.volumeLevel * 100f).roundToInt()
                    ),
                    style = MaterialTheme.typography.labelLarge
                )
                Slider(
                    value = tvSettings.volumeLevel,
                    onValueChange = { vol ->
                        val clamped = ((vol * 20f).roundToInt() / 20f).coerceIn(0f, 1f)
                        onUpdateSettings { it.copy(volumeLevel = clamped) }
                    },
                    valueRange = 0f..1f,
                    modifier = Modifier.testTag("tv_volume_slider")
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Excitement & Celebration Controls
            TvToggleRow(
                title = stringResource(R.string.settings_tv_near_win_anim),
                subtitle = stringResource(R.string.settings_tv_near_win_anim_desc),
                checked = tvSettings.nearWinAnimationsEnabled,
                onCheckedChange = { enabled -> onUpdateSettings { it.copy(nearWinAnimationsEnabled = enabled) } },
                testTag = "tv_near_win_switch"
            )

            TvToggleRow(
                title = stringResource(R.string.settings_tv_confetti),
                subtitle = stringResource(R.string.settings_tv_confetti_desc),
                checked = tvSettings.winnerConfettiEnabled,
                onCheckedChange = { enabled -> onUpdateSettings { it.copy(winnerConfettiEnabled = enabled) } },
                testTag = "tv_confetti_switch"
            )

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(
                        R.string.settings_tv_celebration_duration,
                        tvSettings.winnerCelebrationDurationMs / 1000
                    ),
                    style = MaterialTheme.typography.labelLarge
                )
                Slider(
                    value = tvSettings.winnerCelebrationDurationMs.toFloat(),
                    onValueChange = { raw ->
                        val snapped = ((raw / 1000f).roundToInt() * 1000).coerceIn(3000, 20000)
                        onUpdateSettings { it.copy(winnerCelebrationDurationMs = snapped) }
                    },
                    valueRange = 3000f..20000f,
                    steps = 16,
                    modifier = Modifier.testTag("tv_celebration_duration_slider")
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Board & Numbers Needed to Win Tracker Controls
            TvToggleRow(
                title = stringResource(R.string.settings_tv_recent_numbers),
                subtitle = null,
                checked = tvSettings.showRecentNumbers,
                onCheckedChange = { enabled -> onUpdateSettings { it.copy(showRecentNumbers = enabled) } },
                testTag = "tv_recent_numbers_switch"
            )

            TvToggleRow(
                title = stringResource(R.string.settings_tv_needed_tracker),
                subtitle = stringResource(R.string.settings_tv_needed_tracker_desc),
                checked = tvSettings.showNumbersNeededToWin,
                onCheckedChange = { enabled -> onUpdateSettings { it.copy(showNumbersNeededToWin = enabled) } },
                testTag = "tv_tracker_switch"
            )

            TvStepperRow(
                label = stringResource(R.string.settings_tv_max_remaining),
                value = tvSettings.maxRemainingThreshold,
                min = 1,
                max = 5,
                onChange = { next -> onUpdateSettings { it.copy(maxRemainingThreshold = next) } },
                testTagPrefix = "tv_max_remaining"
            )

            TvStepperRow(
                label = stringResource(R.string.settings_tv_max_entries),
                value = tvSettings.maxNearWinEntriesShown,
                min = 1,
                max = 20,
                onChange = { next -> onUpdateSettings { it.copy(maxNearWinEntriesShown = next) } },
                testTagPrefix = "tv_max_entries"
            )

            TvToggleRow(
                title = stringResource(R.string.settings_tv_low_perf),
                subtitle = stringResource(R.string.settings_tv_low_perf_desc),
                checked = tvSettings.lowPerformanceMode,
                onCheckedChange = { enabled -> onUpdateSettings { it.copy(lowPerformanceMode = enabled) } },
                testTag = "tv_low_perf_switch"
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Test Animation & Test Announcement Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onTestAnimation,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("tv_test_animation_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PlayCircle,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.action_test_tv_animation))
                }

                OutlinedButton(
                    onClick = onTestAnnouncement,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("tv_test_announcement_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Campaign,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.action_test_tv_announcement))
                }
            }

            FilledTonalButton(
                onClick = onOpenDisplayManager,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("settings_manage_displays_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.DashboardCustomize,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.action_manage_displays))
            }
        }
    }
}

@Composable
private fun TvToggleRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun TvStepperRow(
    label: String,
    value: Int,
    min: Int,
    max: Int,
    onChange: (Int) -> Unit,
    testTagPrefix: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.weight(1f)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { if (value > min) onChange(value - 1) },
                enabled = value > min,
                modifier = Modifier.testTag("${testTagPrefix}_decrease")
            ) {
                Icon(Icons.Outlined.Remove, contentDescription = "Decrease $label")
            }
            Text(
                text = value.toString(),
                style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                modifier = Modifier.padding(horizontal = 8.dp)
            )
            IconButton(
                onClick = { if (value < max) onChange(value + 1) },
                enabled = value < max,
                modifier = Modifier.testTag("${testTagPrefix}_increase")
            ) {
                Icon(Icons.Outlined.Add, contentDescription = "Increase $label")
            }
        }
    }
}
