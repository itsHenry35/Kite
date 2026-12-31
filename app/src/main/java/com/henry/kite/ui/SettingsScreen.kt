package com.henry.kite.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.henry.kite.R
import com.henry.kite.settings.FrameRate
import com.henry.kite.settings.MirrorSettings
import com.henry.kite.settings.Quality
import com.henry.kite.ui.components.ChoiceOption
import com.henry.kite.ui.components.KiteDialog
import com.henry.kite.ui.components.KiteIconButton
import com.henry.kite.ui.components.KiteSlider
import com.henry.kite.ui.components.KiteTextButton
import com.henry.kite.ui.components.SettingsRow
import com.henry.kite.ui.components.SettingsSection
import com.henry.kite.ui.components.SettingsSwitchRow
import com.henry.kite.ui.components.SingleChoiceDialog
import com.henry.kite.ui.components.UpdateSettings
import kotlin.math.roundToInt

/** Settings, as its own screen. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsScreen(
    settings: MirrorSettings,
    isBatteryExempt: Boolean,
    hasMediaAccess: Boolean,
    onSelectQuality: (Quality) -> Unit,
    onSelectFrameRate: (FrameRate) -> Unit,
    onSelectBitRate: (Int) -> Unit,
    onIgnoreReceiverResolutionLimitChange: (Boolean) -> Unit,
    onMutePhoneAudioChange: (Boolean) -> Unit,
    onShareCastArtworkChange: (Boolean) -> Unit,
    onOpenCastMediaAccess: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onShareLogs: () -> Unit,
    onOpenSavedReceivers: () -> Unit,
    onOpenGitHub: () -> Unit,
    versionLabel: String,
    onBack: () -> Unit,
) {
    val appBarScroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    var showQualityPicker by remember { mutableStateOf(false) }
    var showFrameRatePicker by remember { mutableStateOf(false) }
    var showBitRatePicker by remember { mutableStateOf(false) }
    var showLicenses by remember { mutableStateOf(false) }

    Scaffold(
        modifier = Modifier.nestedScroll(appBarScroll.nestedScrollConnection),
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            LargeTopAppBar(
                title = {
                    Text(
                        stringResource(R.string.settings_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    KiteIconButton(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back), onBack)
                },
                scrollBehavior = appBarScroll,
            )
        },
    ) { padding ->
        val direction = LocalLayoutDirection.current
        Box(
            Modifier.fillMaxSize()
                .padding(start = padding.calculateStartPadding(direction), end = padding.calculateEndPadding(direction))
                .consumeWindowInsets(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(20.dp),
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = padding.calculateTopPadding() + 8.dp,
                            bottom = padding.calculateBottomPadding() + 32.dp,
                        ),
                    ),
            ) {
                SettingsSection(title = stringResource(R.string.settings_section_video)) {
                    SettingsRow(
                        title = stringResource(R.string.quality_title),
                        summary = settings.quality.label(),
                        onClick = { showQualityPicker = true },
                        shapes = ListItemDefaults.segmentedShapes(0, 4),
                    )
                    SettingsRow(
                        title = stringResource(R.string.settings_frame_rate),
                        summary = "${settings.frameRate.fps} fps",
                        onClick = { showFrameRatePicker = true },
                        shapes = ListItemDefaults.segmentedShapes(1, 4),
                    )
                    SettingsRow(
                        title = stringResource(R.string.settings_bit_rate),
                        summary = bitRateLabel(settings.bitRateMbps),
                        onClick = { showBitRatePicker = true },
                        shapes = ListItemDefaults.segmentedShapes(2, 4),
                    )
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_ignore_receiver_resolution_limit),
                        supporting = stringResource(R.string.settings_ignore_receiver_resolution_limit_summary),
                        checked = settings.ignoreReceiverResolutionLimit,
                        onCheckedChange = onIgnoreReceiverResolutionLimitChange,
                        shapes = ListItemDefaults.segmentedShapes(3, 4),
                    )
                }

                SettingsSection(title = stringResource(R.string.settings_section_audio)) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_mute_phone_audio),
                        supporting = stringResource(R.string.settings_mute_phone_audio_summary),
                        checked = settings.mutePhoneAudio,
                        onCheckedChange = onMutePhoneAudioChange,
                        shapes = ListItemDefaults.segmentedShapes(0, 3),
                    )
                    SettingsRow(
                        title = stringResource(R.string.settings_now_playing_access),
                        summary = stringResource(
                            if (hasMediaAccess) R.string.settings_access_granted else R.string.settings_access_denied,
                        ),
                        supporting = stringResource(R.string.settings_now_playing_access_summary),
                        onClick = onOpenCastMediaAccess,
                        shapes = ListItemDefaults.segmentedShapes(1, 3),
                    )
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_cast_artwork),
                        supporting = stringResource(R.string.settings_cast_artwork_summary),
                        checked = settings.shareCastArtwork,
                        onCheckedChange = onShareCastArtworkChange,
                        shapes = ListItemDefaults.segmentedShapes(2, 3),
                    )
                }

                SettingsSection(title = stringResource(R.string.settings_section_system)) {
                    // Tapping an already-exempt app would send the user to a dialog
                    // with nothing to do, so the row goes inert once granted.
                    SettingsRow(
                        title = stringResource(R.string.settings_battery),
                        summary = stringResource(
                            if (isBatteryExempt) {
                                R.string.settings_battery_exempt
                            } else {
                                R.string.settings_battery_restricted
                            },
                        ),
                        supporting = stringResource(R.string.settings_battery_summary),
                        onClick = if (isBatteryExempt) null else onRequestBatteryExemption,
                        shapes = ListItemDefaults.segmentedShapes(0, 3),
                    )
                    SettingsRow(
                        title = stringResource(R.string.settings_logs),
                        supporting = stringResource(R.string.settings_logs_summary),
                        onClick = onShareLogs,
                        shapes = ListItemDefaults.segmentedShapes(1, 3),
                    )
                    SettingsRow(
                        title = stringResource(R.string.settings_saved_receivers),
                        onClick = onOpenSavedReceivers,
                        shapes = ListItemDefaults.segmentedShapes(2, 3),
                    )
                }

                SettingsSection(title = stringResource(R.string.settings_section_about)) {
                    SettingsRow(
                        title = stringResource(R.string.settings_about_version),
                        summary = versionLabel,
                        shapes = ListItemDefaults.segmentedShapes(0, 4),
                    )
                    UpdateSettings(shapes = ListItemDefaults.segmentedShapes(1, 4))
                    SettingsRow(
                        title = stringResource(R.string.settings_about_github),
                        onClick = onOpenGitHub,
                        shapes = ListItemDefaults.segmentedShapes(2, 4),
                    )
                    SettingsRow(
                        title = stringResource(R.string.settings_licenses),
                        onClick = { showLicenses = true },
                        shapes = ListItemDefaults.segmentedShapes(3, 4),
                    )
                }
            }
        }
    }

    if (showQualityPicker) {
        val options = Quality.entries.map { ChoiceOption(it, it.label()) }
        SingleChoiceDialog(
            title = stringResource(R.string.quality_title),
            options = options,
            selected = settings.quality,
            onSelect = onSelectQuality,
            onDismiss = { showQualityPicker = false },
        )
    }

    if (showFrameRatePicker) {
        val options = FrameRate.entries.map { ChoiceOption(it, "${it.fps} fps") }
        SingleChoiceDialog(
            title = stringResource(R.string.settings_frame_rate),
            options = options,
            selected = settings.frameRate,
            onSelect = onSelectFrameRate,
            onDismiss = { showFrameRatePicker = false },
        )
    }

    if (showBitRatePicker) {
        BitRateDialog(
            selectedMbps = settings.bitRateMbps,
            onSelect = onSelectBitRate,
            onDismiss = { showBitRatePicker = false },
        )
    }

    if (showLicenses) {
        LicensesDialog(onDismiss = { showLicenses = false })
    }
}

@Composable
private fun BitRateDialog(selectedMbps: Int, onSelect: (Int) -> Unit, onDismiss: () -> Unit) {
    val min = MirrorSettings.BIT_RATE_MIN_MBPS
    val max = MirrorSettings.BIT_RATE_MAX_MBPS
    var isAuto by remember(selectedMbps) { mutableStateOf(selectedMbps == MirrorSettings.BIT_RATE_AUTO) }
    var manualMbps by remember(selectedMbps) {
        val initial = if (isAuto) MirrorSettings.BIT_RATE_MANUAL_DEFAULT_MBPS else selectedMbps
        mutableFloatStateOf(initial.coerceIn(min, max).toFloat())
    }
    val selected = if (isAuto) MirrorSettings.BIT_RATE_AUTO else manualMbps.roundToInt()

    KiteDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_bit_rate)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    modifier = Modifier.selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
                ) {
                    SegmentedListItem(
                        selected = isAuto,
                        onClick = { isAuto = true },
                        shapes = ListItemDefaults.segmentedShapes(0, 2),
                        trailingContent = { RadioButton(isAuto, onClick = null) },
                    ) { Text(stringResource(R.string.settings_bit_rate_auto)) }
                    SegmentedListItem(
                        selected = !isAuto,
                        onClick = { isAuto = false },
                        shapes = ListItemDefaults.segmentedShapes(1, 2),
                        trailingContent = { RadioButton(!isAuto, onClick = null) },
                    ) { Text(stringResource(R.string.settings_bit_rate_manual)) }
                }
                if (!isAuto) {
                    Text(bitRateLabel(selected), style = MaterialTheme.typography.bodyMedium)
                    KiteSlider(
                        label = stringResource(R.string.settings_bit_rate),
                        value = manualMbps,
                        onValueChange = { manualMbps = it },
                        valueRange = min.toFloat()..max.toFloat(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            KiteTextButton(onClick = {
                onSelect(selected)
                onDismiss()
            }) { Text(stringResource(R.string.action_ok)) }
        },
        dismissButton = {
            KiteTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun bitRateLabel(mbps: Int): String = if (mbps == MirrorSettings.BIT_RATE_AUTO) {
    stringResource(R.string.settings_bit_rate_auto)
} else {
    stringResource(R.string.settings_bit_rate_value, mbps)
}

@Composable
private fun Quality.label(): String = stringResource(
    when (this) {
        Quality.NATIVE -> R.string.quality_native
        Quality.P1080 -> R.string.quality_1080p
        Quality.P720 -> R.string.quality_720p
        Quality.P540 -> R.string.quality_540p
    },
)

/** The project repository, opened from the settings About section. */
const val GITHUB_URL = "https://github.com/itsHenry35/Kite"
