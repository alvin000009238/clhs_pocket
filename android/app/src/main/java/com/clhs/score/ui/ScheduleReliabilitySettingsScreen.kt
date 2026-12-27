@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.clhs.score.ui

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.lerp
import com.clhs.score.ui.theme.ScoreTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.clhs.score.data.AppSettings
import com.clhs.score.reminders.BatteryOptimizationHelper
import com.clhs.score.reminders.exactAlarmAccessAvailable

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun ScheduleReliabilitySettingsScreen(
    settings: AppSettings,
    onBack: () -> Unit,
    onSetPreferExactAlarms: (Boolean) -> Unit,
    onRefreshSystemState: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var exactAccess by remember(context) { mutableStateOf(exactAlarmAccessAvailable(context)) }
    var batteryExempt by remember(context) {
        mutableStateOf(runCatching { BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context) }.getOrDefault(false))
    }
    var exactSettingsUnavailable by rememberSaveable { mutableStateOf(false) }
    var batterySettingsUnavailable by rememberSaveable { mutableStateOf(false) }
    var showFurtherInfo by rememberSaveable { mutableStateOf(false) }
    val needsExactSpecialAccess = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val currentOnRefreshSystemState by rememberUpdatedState(onRefreshSystemState)

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val resumedExact = exactAlarmAccessAvailable(context)
                val resumedBattery = runCatching {
                    BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
                }.getOrDefault(false)
                val changed = exactAccess != resumedExact || batteryExempt != resumedBattery
                exactAccess = resumedExact
                batteryExempt = resumedBattery
                if (resumedExact) exactSettingsUnavailable = false
                if (resumedBattery) batterySettingsUnavailable = false
                if (changed) currentOnRefreshSystemState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun openExactAlarmSettings() {
        if (!needsExactSpecialAccess) return
        exactSettingsUnavailable = false
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                    .setData("package:${context.packageName}".toUri()),
            )
        }.onFailure {
            exactSettingsUnavailable = true
        }
    }

    ScheduleReliabilitySettingsContent(
        exactOptIn = settings.preferExactCourseAlarms,
        exactAccess = exactAccess,
        needsExactSpecialAccess = needsExactSpecialAccess,
        batteryExempt = batteryExempt,
        onBack = onBack,
        onToggleExact = onSetPreferExactAlarms,
        onManageExact = ::openExactAlarmSettings,
        onManageBattery = {
            batterySettingsUnavailable = false
            if (batteryExempt) {
                runCatching {
                    context.startActivity(BatteryOptimizationHelper.ignoreBatteryOptimizationSettingsIntent())
                }.onFailure {
                    batterySettingsUnavailable = true
                }
            } else if (!BatteryOptimizationHelper.openBatteryOptimizationRequest(context)) {
                batterySettingsUnavailable = true
            }
        },
        exactSettingsUnavailable = exactSettingsUnavailable,
        batterySettingsUnavailable = batterySettingsUnavailable,
        onOpenFurtherInfo = { showFurtherInfo = true },
    )

    if (showFurtherInfo) {
        ModalBottomSheet(
            onDismissRequest = { showFurtherInfo = false },
            sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden),
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .align(Alignment.CenterHorizontally)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Text("了解更多", style = MaterialTheme.typography.headlineSmall)
                InfoSection(
                    title = "為什麼通知可能延遲？",
                    body = "省電模式與手機廠商的限制可能延後通知和小工具更新。",
                )
                InfoSection(
                    title = "精確鬧鐘",
                    body = "讓課程通知更接近預定時間。",
                )
                InfoSection(
                    title = "電池最佳化",
                    body = "一般不必調整。通知持續延遲時再考慮排除，可能增加耗電。",
                )
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
internal fun ScheduleReliabilitySettingsContent(
    exactOptIn: Boolean,
    exactAccess: Boolean,
    needsExactSpecialAccess: Boolean,
    batteryExempt: Boolean,
    onBack: () -> Unit,
    onToggleExact: (Boolean) -> Unit,
    onManageBattery: () -> Unit,
    onManageExact: () -> Unit = {},
    onOpenFurtherInfo: () -> Unit = {},
    exactSettingsUnavailable: Boolean = false,
    batterySettingsUnavailable: Boolean = false,
) {
    val needsPermission = exactOptIn && needsExactSpecialAccess && !exactAccess
    var showAdvanced by rememberSaveable { mutableStateOf(false) }

    FloatingSubpageLayout(
        onBack = onBack,
        actions = { PocketCircleIconButton("info", "了解更多", onOpenFurtherInfo) },
    ) { pagePadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp),
            contentPadding = pocketPagePadding(pagePadding),
            verticalArrangement = Arrangement.spacedBy(PocketSpacing.section),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("精確鬧鐘", modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
                    Text(
                        if (exactOptIn) "讓課程通知與小工具按時更新。" else "課程通知與小工具更新可能延遲。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .toggleable(value = exactOptIn, role = Role.Switch, onValueChange = onToggleExact)
                            .heightIn(min = 80.dp)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PocketOptionIcon("alarm")
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("使用精確鬧鐘", style = MaterialTheme.typography.titleMediumEmphasized)
                            if (!needsPermission) {
                                Text(if (exactOptIn) "設定就緒" else "使用一般排程",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Switch(checked = exactOptIn, onCheckedChange = null)
                    }
                }
            }
            if (exactOptIn && needsExactSpecialAccess) {
                item {
                    val attention = needsPermission || exactSettingsUnavailable
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = if (attention) {
                            lerp(MaterialTheme.colorScheme.surface, ScoreTheme.semanticColors.warning, 0.12f)
                        } else MaterialTheme.colorScheme.surfaceContainerLow,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ) {
                        if (attention) {
                            Column(
                                Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onManageExact).padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(if (exactSettingsUnavailable) "無法開啟" else "還差一步",
                                    style = MaterialTheme.typography.titleMediumEmphasized)
                                Text(
                                    if (exactSettingsUnavailable) "請至 Android 設定搜尋「鬧鐘與提醒」。"
                                    else "請在系統設定中授權，讓提醒準時送達。",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Row(Modifier.align(Alignment.End).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("允許鬧鐘與提醒", style = MaterialTheme.typography.labelLarge)
                                    OutlinedRoundedSymbol("keyboard_arrow_right", contentDescription = null)
                                }
                            }
                        } else {
                            ReliabilitySettingsRow(icon = "info", title = "系統授權", status = "已允許", onClick = onManageExact)
                        }
                    }
                }
            }
            item {
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column {
                ReliabilitySettingsRow(
                    icon = "settings",
                    title = "進階選項",
                    status = "選用",
                    onClick = { showAdvanced = !showAdvanced },
                    expanded = showAdvanced,
                )
                if (showAdvanced) {
                    ReliabilitySettingsRow(
                        icon = "battery_saver",
                        title = "電池最佳化",
                        status = when {
                            batterySettingsUnavailable -> "無法開啟"
                            batteryExempt -> "已排除"
                            else -> "系統預設"
                        },
                        onClick = onManageBattery,
                        supportingText = if (batterySettingsUnavailable) "請至 Android 設定搜尋「電池最佳化」。" else null,
                    )
                }
                }
                }
            }
        }
    }
}

@Composable
private fun ReliabilitySettingsRow(
    icon: String,
    title: String,
    status: String,
    onClick: () -> Unit,
    supportingText: String? = null,
    expanded: Boolean? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { if (expanded != null) stateDescription = if (expanded) "已展開" else "已收合" }
            .heightIn(min = 80.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PocketOptionIcon(icon)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMediumEmphasized,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (supportingText != null) {
                Text(supportingText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(status, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedRoundedSymbol(
            if (expanded == true) "keyboard_arrow_up" else if (expanded == false) "keyboard_arrow_down" else "keyboard_arrow_right",
            contentDescription = null,
        )
    }
}

@Composable
private fun InfoSection(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@androidx.compose.ui.tooling.preview.Preview(name = "排程設定選項", widthDp = 390, heightDp = 720)
@androidx.compose.ui.tooling.preview.Preview(name = "排程設定選項 · 1.5x", widthDp = 390, heightDp = 900, fontScale = 1.5f)
@Composable
private fun ReliabilityOptionsPreview() {
    com.clhs.score.ui.theme.ScoreTheme {
        ScheduleReliabilitySettingsContent(
            exactOptIn = true, exactAccess = false, needsExactSpecialAccess = true,
            batteryExempt = false, onBack = {}, onToggleExact = {}, onManageBattery = {},
        )
    }
}

@androidx.compose.ui.tooling.preview.Preview(widthDp = 360, heightDp = 720)
@Composable
private fun ReliabilityReadyPreview() {
    com.clhs.score.ui.theme.ScoreTheme {
        ScheduleReliabilitySettingsContent(
            exactOptIn = true, exactAccess = true, needsExactSpecialAccess = true,
            batteryExempt = false, onBack = {}, onToggleExact = {}, onManageBattery = {},
            exactSettingsUnavailable = false,
        )
    }
}

@androidx.compose.ui.tooling.preview.Preview(widthDp = 360, heightDp = 720)
@Composable
private fun ReliabilityOffPreview() {
    com.clhs.score.ui.theme.ScoreTheme {
        ScheduleReliabilitySettingsContent(
            exactOptIn = false, exactAccess = false, needsExactSpecialAccess = true,
            batteryExempt = false, onBack = {}, onToggleExact = {}, onManageBattery = {},
            exactSettingsUnavailable = false,
        )
    }
}

@androidx.compose.ui.tooling.preview.Preview(widthDp = 360, heightDp = 720)
@Composable
private fun ReliabilityUnavailablePreview() {
    com.clhs.score.ui.theme.ScoreTheme {
        ScheduleReliabilitySettingsContent(
            exactOptIn = true, exactAccess = false, needsExactSpecialAccess = true,
            batteryExempt = false, onBack = {}, onToggleExact = {}, onManageBattery = {},
            exactSettingsUnavailable = true,
        )
    }
}
