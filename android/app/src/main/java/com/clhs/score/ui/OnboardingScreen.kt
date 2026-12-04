package com.clhs.score.ui

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.clhs.score.R
import com.clhs.score.data.AppSettings
import com.clhs.score.data.ThemeMode
import com.clhs.score.notifications.areNotificationsEnabled
import com.clhs.score.notifications.canPostNotifications
import com.clhs.score.notifications.hasPostNotificationsPermission
import com.clhs.score.notifications.openAppNotificationSettings
import com.clhs.score.notifications.shouldShowPostNotificationsRationale
import com.clhs.score.ui.theme.OutfitFontFamily
import com.clhs.score.ui.theme.PocketMotion

private const val ONBOARDING_STEP_COUNT = 4

@Composable
fun OnboardingWelcomeScreen(onContinue: () -> Unit) {
    OnboardingScreen(step = 0, onContinue = onContinue)
}

@Composable
fun OnboardingAccountScreen(onBack: () -> Unit, onLogin: () -> Unit, onSkip: () -> Unit) {
    OnboardingScreen(step = 3, onBack = onBack, onLogin = onLogin, onSkip = onSkip)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun OnboardingScreen(
    step: Int,
    settings: AppSettings = AppSettings(),
    onSetThemeMode: (ThemeMode) -> Unit = {},
    onSetDynamicColor: (Boolean) -> Unit = {},
    onSetAmoledBlack: (Boolean) -> Unit = {},
    onSetNotificationsEnabled: (Boolean) -> Unit = {},
    onBack: () -> Unit = {},
    onContinue: () -> Unit = {},
    onLogin: () -> Unit = {},
    onSkip: () -> Unit = {},
    initialNotificationsAllowed: Boolean? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isPreview = LocalInspectionMode.current
    var notificationPermissionDenied by rememberSaveable { mutableStateOf(false) }
    var notificationsAllowed by remember {
        mutableStateOf(
            initialNotificationsAllowed ?: if (isPreview) false else context.canPostNotifications(),
        )
    }
    val currentOnSetNotificationsEnabled by rememberUpdatedState(onSetNotificationsEnabled)

    fun refreshNotificationState() {
        val enabled = initialNotificationsAllowed ?: if (isPreview) false else context.canPostNotifications()
        notificationsAllowed = enabled
        if (enabled) currentOnSetNotificationsEnabled(true)
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationPermissionDenied = !granted
        refreshNotificationState()
    }

    DisposableEffect(lifecycleOwner, step, isPreview) {
        if (step == 2 && initialNotificationsAllowed == null && !isPreview) refreshNotificationState()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && step == 2 && initialNotificationsAllowed == null && !isPreview) {
                refreshNotificationState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun requestNotifications() {
        if (isPreview) return
        if (context.canPostNotifications()) {
            refreshNotificationState()
        } else if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !context.hasPostNotificationsPermission() &&
            (!notificationPermissionDenied || context.shouldShowPostNotificationsRationale())
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            if (!context.openAppNotificationSettings()) {
                Toast.makeText(
                    context,
                    "無法開啟通知設定，請手動到系統設定開啟",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    val needsNotificationSettings = !notificationsAllowed && !isPreview && if (
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !context.hasPostNotificationsPermission()
    ) {
        notificationPermissionDenied && !context.shouldShowPostNotificationsRationale()
    } else {
        !context.areNotificationsEnabled()
    }

    val pageState = rememberSaveableStateHolder()
    val motion = PocketMotion.navigation()
    val displacement = with(LocalDensity.current) { 32.dp.roundToPx() }
    OnboardingScaffold(
        step = step,
        onBack = onBack.takeIf { step > 0 },
        actions = {
            val primaryLabel = when (step) {
                0 -> "開始設定"
                2 -> when {
                    notificationsAllowed -> "繼續"
                    needsNotificationSettings -> "前往系統設定"
                    else -> "開啟通知"
                }
                3 -> "登入校務帳號"
                else -> "繼續"
            }
            val primaryAction = when (step) {
                2 -> if (notificationsAllowed) onContinue else ::requestNotifications
                3 -> onLogin
                else -> onContinue
            }
            PrimaryOnboardingButton(text = primaryLabel, onClick = primaryAction)
            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                when {
                    step == 2 && !notificationsAllowed -> {
                        TextButton(
                            onClick = hapticClick(onContinue),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text("暫時不要", style = MaterialTheme.typography.titleSmall)
                        }
                    }
                    step == 3 -> {
                        TextButton(
                            onClick = hapticClick(onSkip),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text("先逛逛", style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
            }
        },
    ) {
        AnimatedContent(
            targetState = step,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                val direction = if (targetState > initialState) 1 else -1
                (slideInHorizontally(motion.position) { direction * displacement } +
                    fadeIn(motion.enterEffects)).togetherWith(
                    slideOutHorizontally(motion.position) { -direction * displacement } +
                        fadeOut(motion.exitEffects),
                ).using(null)
            },
            label = "Onboarding step",
        ) { visibleStep ->
            pageState.SaveableStateProvider(visibleStep) {
                when (visibleStep) {
                    0 -> WelcomeStepContent()
                    1 -> AppearanceStepContent(
                        settings = settings,
                        onSetThemeMode = onSetThemeMode,
                        onSetDynamicColor = onSetDynamicColor,
                        onSetAmoledBlack = onSetAmoledBlack,
                    )
                    2 -> NotificationsStepContent(notificationsAllowed = notificationsAllowed)
                    3 -> AccountStepContent()
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WelcomeStepContent() {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val minHeight = maxHeight
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .heightIn(min = minHeight)
                .padding(vertical = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                modifier = Modifier.size(88.dp),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(R.drawable.clhs_pocket_logo),
                        contentDescription = "壢中 Pocket 圖示",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(52.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.height(28.dp))
            Text(
                text = buildAnnotatedString {
                    append("壢中 ")
                    withStyle(
                        SpanStyle(
                            fontFamily = OutfitFontFamily,
                            fontWeight = FontWeight.Bold,
                        ),
                    ) {
                        append("Pocket")
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "校園生活需要的資訊，都在這裡。",
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(28.dp))
            val highlights = listOf(
                "calendar_view_week" to "課表",
                "bar_chart" to "成績",
                "campaign" to "公告",
                "event" to "行事曆",
                "partly_cloudy_day" to "天氣",
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                highlights.forEach { (icon, label) ->
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedRoundedSymbol(
                                icon = icon,
                                size = 16.dp,
                                tint = MaterialTheme.colorScheme.primary,
                                contentDescription = null,
                            )
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppearanceStepContent(
    settings: AppSettings,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetDynamicColor: (Boolean) -> Unit,
    onSetAmoledBlack: (Boolean) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = 20.dp, bottom = 16.dp),
    ) {
        OnboardingStepHeader(
            icon = "brightness_medium",
            title = "選擇外觀",
            subtitle = "可在日後隨時調整。",
        )
        Spacer(modifier = Modifier.height(24.dp))
        Column(
            modifier = Modifier.selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ThemeOptionCard(
                icon = "brightness_medium",
                title = "跟隨系統",
                subtitle = "依照裝置的淺色或深色設定",
                selected = settings.themeMode == ThemeMode.SYSTEM,
                onClick = { onSetThemeMode(ThemeMode.SYSTEM) },
            )
            ThemeOptionCard(
                icon = "light_mode",
                title = "淺色",
                subtitle = "明亮的淺藍灰背景",
                selected = settings.themeMode == ThemeMode.LIGHT,
                onClick = { onSetThemeMode(ThemeMode.LIGHT) },
            )
            ThemeOptionCard(
                icon = "dark_mode",
                title = "深色",
                subtitle = "夜間使用更舒適",
                selected = settings.themeMode == ThemeMode.DARK,
                onClick = { onSetThemeMode(ThemeMode.DARK) },
            )
        }
        val isDarkActive = settings.themeMode == ThemeMode.DARK ||
            (settings.themeMode == ThemeMode.SYSTEM && isSystemInDarkTheme())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Spacer(modifier = Modifier.height(12.dp))
            OnboardingSwitchCard(
                icon = "palette",
                title = "動態色彩",
                subtitle = "使用系統桌布的配色",
                checked = settings.dynamicColor,
                onCheckedChange = onSetDynamicColor,
            )
        }
        AnimatedVisibility(
            visible = isDarkActive,
            enter = expandVertically(animationSpec = PocketMotion.contentReflow()) +
                fadeIn(animationSpec = PocketMotion.stateChange()),
            exit = shrinkVertically(animationSpec = PocketMotion.contentReflow()) +
                fadeOut(animationSpec = PocketMotion.microVisualState()),
        ) {
            Column {
                Spacer(modifier = Modifier.height(12.dp))
                OnboardingSwitchCard(
                    icon = "dark_mode",
                    title = "AMOLED 純黑",
                    subtitle = "深色模式使用純黑背景",
                    checked = settings.amoledBlack,
                    onCheckedChange = onSetAmoledBlack,
                )
            }
        }
    }
}

@Composable
private fun NotificationsStepContent(notificationsAllowed: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = 20.dp, bottom = 16.dp),
    ) {
        OnboardingStepHeader(
            icon = "notifications_active",
            title = "需要時提醒你",
            subtitle = "接收新版本更新通知，以下功能皆需於進入 App 後自行啟用。",
        )
        Spacer(modifier = Modifier.height(24.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OnboardingInfoCard(
                icon = "schedule",
                title = "上課提醒",
                subtitle = "下一堂課開始前提醒教室與科目。",
            )
            OnboardingInfoCard(
                icon = "bar_chart",
                title = "成績更新",
                subtitle = "當有新成績公布時通知你。",
            )
            OnboardingInfoCard(
                icon = "campaign",
                title = "重要公告",
                subtitle = "當學校有新公告時通知你。",
            )
        }
        if (notificationsAllowed) {
            Spacer(modifier = Modifier.height(16.dp))
            Surface(
                modifier = Modifier.semantics { stateDescription = "已開啟" },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledRoundedSymbol(
                        icon = "check_circle",
                        size = 18.dp,
                        tint = MaterialTheme.colorScheme.primary,
                        contentDescription = null,
                    )
                    Text(
                        text = "已開啟通知",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun AccountStepContent() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = 20.dp, bottom = 16.dp),
    ) {
        OnboardingStepHeader(
            icon = "account_circle",
            title = "連結校務帳號",
            subtitle = "登入後可查看課表、成績與出缺勤。",
        )
        Spacer(modifier = Modifier.height(24.dp))
        OnboardingInfoCard(
            icon = "lock",
            title = "帳號只留在裝置",
            subtitle = "登入資訊直接提交至學校校務系統，不會上傳到任何第三方伺服器。",
        )
    }
}

@Composable
private fun OnboardingStepHeader(
    icon: String,
    title: String,
    subtitle: String,
) {
    Column {
        Surface(
            modifier = Modifier.size(64.dp),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                FilledRoundedSymbol(
                    icon = icon,
                    size = 30.dp,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    contentDescription = null,
                )
            }
        }
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ThemeOptionCard(
    icon: String,
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val containerColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        animationSpec = PocketMotion.stateChange(),
        label = "Theme option container",
    )
    val iconBadgeColor by animateColorAsState(
        targetValue = if (selected) {
            Color.Transparent
        } else {
            MaterialTheme.colorScheme.primaryContainer
        },
        animationSpec = PocketMotion.stateChange(),
        label = "Theme option icon badge",
    )
    val titleColor = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val subtitleColor = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = hapticClick(onClick),
            ),
        shape = MaterialTheme.shapes.large,
        color = containerColor,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OnboardingCardIconBadge(
                icon = icon,
                containerColor = iconBadgeColor,
                iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = titleColor,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = subtitleColor,
                )
            }
            Box(
                modifier = Modifier.size(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    FilledRoundedSymbol(
                        icon = "check_circle",
                        size = 24.dp,
                        tint = MaterialTheme.colorScheme.primary,
                        contentDescription = null,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .border(
                                width = 1.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant,
                                shape = CircleShape,
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun OnboardingSwitchCard(
    icon: String,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    val toggle = hapticToggle(onCheckedChange)
    val contentAlpha = if (enabled) 1f else 0.38f

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = toggle,
            ),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OnboardingCardIconBadge(
                icon = icon,
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = contentAlpha),
                iconTint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = contentAlpha),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
            )
        }
    }
}

@Composable
private fun OnboardingInfoCard(
    icon: String,
    title: String,
    subtitle: String,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OnboardingCardIconBadge(
                icon = icon,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun OnboardingCardIconBadge(
    icon: String,
    containerColor: Color,
    iconTint: Color,
) {
    Surface(
        modifier = Modifier.size(44.dp),
        shape = MaterialTheme.shapes.medium,
        color = containerColor,
    ) {
        Box(contentAlignment = Alignment.Center) {
            FilledRoundedSymbol(
                icon = icon,
                size = 22.dp,
                tint = iconTint,
                contentDescription = null,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OnboardingScaffold(
    step: Int,
    onBack: (() -> Unit)? = null,
    actions: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
        color = MaterialTheme.colorScheme.background,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxSize()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onBack != null) {
                        PocketBackButton(onBack)
                    } else {
                        Spacer(modifier = Modifier.size(48.dp))
                    }
                    OnboardingProgress(
                        step = step,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp),
                    )
                    Spacer(modifier = Modifier.size(48.dp))
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    content = content,
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    actions()
                }
            }
        }
    }
}

@Composable
private fun OnboardingProgress(
    step: Int,
    modifier: Modifier = Modifier,
) {
    val labels = listOf("歡迎", "外觀", "通知", "帳號")
    Row(
        modifier = modifier.semantics {
            contentDescription = "首次設定進度"
            stateDescription = "第 ${step + 1} 步，共 $ONBOARDING_STEP_COUNT 步：${labels[step]}"
        },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(ONBOARDING_STEP_COUNT) { index ->
            val color by animateColorAsState(
                targetValue = if (index <= step) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
                animationSpec = PocketMotion.stateChange(),
                label = "Onboarding progress color",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(4.dp)
                    .background(color, CircleShape),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PrimaryOnboardingButton(text: String, onClick: () -> Unit) {
    Button(
        onClick = hapticClick(onClick),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        shapes = ButtonDefaults.shapesFor(56.dp),
        contentPadding = ButtonDefaults.contentPaddingFor(56.dp),
    ) {
        Text(
            text = text,
            style = ButtonDefaults.textStyleFor(56.dp),
            fontWeight = FontWeight.SemiBold,
        )
    }
}
