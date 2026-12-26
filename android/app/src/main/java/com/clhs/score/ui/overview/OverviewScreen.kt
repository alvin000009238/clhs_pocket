package com.clhs.score.ui.overview

import com.clhs.score.ui.navigation.navigationContentPadding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import com.clhs.score.ui.navigation.PocketScaffold as Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import com.clhs.score.data.OverviewPreferences
import com.clhs.score.data.SchoolCalendarEvent
import com.clhs.score.data.WeatherSource
import java.time.ZoneId
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.clhs.score.domain.overview.OverviewContext
import com.clhs.score.domain.overview.OverviewDestination
import com.clhs.score.domain.overview.OverviewHero
import com.clhs.score.domain.overview.OverviewItem
import com.clhs.score.domain.overview.OverviewItemKind
import com.clhs.score.domain.overview.OverviewState
import com.clhs.score.domain.overview.OverviewWeatherState
import com.clhs.score.domain.overview.SCHOOL_ZONE
import com.clhs.score.domain.overview.isPrivate
import com.clhs.score.ui.OutlinedRoundedSymbol
import com.clhs.score.ui.hapticClick
import com.clhs.score.ui.theme.PocketVisual
import com.clhs.score.viewmodel.AuthState
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val OverviewTimeFormat = DateTimeFormatter.ofPattern("HH:mm")
private val OverviewMonthDaySlashFormat = DateTimeFormatter.ofPattern("MM/dd")
private val OverviewYearMonthDaySlashFormat = DateTimeFormatter.ofPattern("yyyy/MM/dd")
private val OverviewMonthDayZhFormat = DateTimeFormatter.ofPattern("M 月 d 日")
private val OverviewAnnouncementDatePrefix = Regex("^\\d{4}[-/]\\d{1,2}[-/]\\d{1,2}.*")
private val OverviewImmediateCountdownLabels = setOf("今天", "已結束", "已到期", "進行中")

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun OverviewLoginPrompt(authState: AuthState, onRequestLogin: () -> Unit) {
    Surface(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow) {
        com.clhs.score.ui.GuestLoginContent(authState, "\u4eca\u65e5\u8ab2\u8868",
            "\u767b\u5165\u5f8c\u67e5\u770b\u73fe\u5728\u8207\u4e0b\u4e00\u7bc0\u8ab2\uff0c\u638c\u63e1\u4eca\u5929\u7684\u8ab2\u7a0b\u3002", "calendar_view_week", onRequestLogin)
    }
}
@Composable
internal fun OverviewSection(
    title: String,
    modifier: Modifier = Modifier,
    onViewAll: (() -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(OverviewSpacing.headerGap)) {
        SectionHeader(title, onViewAll, action)
        content()
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun WeatherStrip(state: OverviewWeatherState, now: LocalDateTime, modifier: Modifier = Modifier,
    compact: Boolean = false, expanded: Boolean = false, editing: Boolean = false,
    refreshing: Boolean = false, wide: Boolean = true, fillHeight: Boolean = true) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(
        if (expanded) 8.dp else 4.dp,
        alignment = if (compact) Alignment.CenterVertically else Alignment.Top,
    )) {
        when (state) {
            OverviewWeatherState.Loading -> WeatherLoadingSkeleton(compact, expanded)
            is OverviewWeatherState.Unavailable -> Text(
                if (state.needsCwaApiKey) "點擊設定 CWA 授權碼" else "天氣暫時無法取得",
                style = MaterialTheme.typography.bodyMedium)
            is OverviewWeatherState.Available -> {
                val weather = state.snapshot
                val showRange = weather.source == WeatherSource.CWA ||
                    weather.fetchedAt.atZone(ZoneId.of(weather.timezoneId)).toLocalDate() ==
                    now.atZone(SCHOOL_ZONE).withZoneSameInstant(ZoneId.of(weather.timezoneId)).toLocalDate()
                Row(Modifier.fillMaxWidth().padding(end = if (editing) 40.dp else if (refreshing) 28.dp else 0.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(weather.locationLabel, Modifier.weight(1f),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (state.failed && !expanded) Text("更新失敗", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error, maxLines = 1)
                }
                if (compact) {
                    WeatherCurrent(weather, compact = true)
                    WeatherRain(weather)
                } else if (wide) {
                    Row(if (expanded && fillHeight) Modifier.weight(1f).fillMaxWidth() else Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(Modifier.weight(1f)) { WeatherCurrent(weather, compact = false) }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (showRange) WeatherRange(weather)
                            WeatherRain(weather)
                            weather.apparentTemperatureCelsius?.let { Text("體感 $it°", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (LocalDensity.current.fontScale < 1.5f) OutlinedRoundedSymbol(weatherSymbol(weather.condition), contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary, size = 28.dp)
                            Text("${weather.temperatureCelsius}°", style = MaterialTheme.typography.displaySmallEmphasized,
                                modifier = Modifier.weight(1f).clearAndSetSemantics { contentDescription = "攝氏 ${weather.temperatureCelsius} 度" },
                                maxLines = 1, softWrap = false)
                        }
                        Text(weather.condition, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.weight(1f))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (showRange) WeatherRange(weather)
                        WeatherRain(weather)
                        weather.apparentTemperatureCelsius?.let { Text("體感 $it°", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                val updateLabel = if (!state.failed && !state.isRefreshing &&
                    Duration.between(weather.fetchedAt, now.atZone(SCHOOL_ZONE).toInstant()).toMinutes() > 30
                ) "上次更新 ${weather.fetchedAt.atZone(SCHOOL_ZONE).format(OverviewTimeFormat)}" else null
                updateLabel?.takeIf { !compact }?.let { Text(it, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (state.failed && expanded) Text("更新失敗，顯示上次資料", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun WeatherCurrent(weather: com.clhs.score.domain.overview.WeatherSnapshot, compact: Boolean) {
    val largeText = LocalDensity.current.fontScale >= 1.5f
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp)) {
            if (!compact || !largeText) OutlinedRoundedSymbol(weatherSymbol(weather.condition), contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary, size = if (compact) 20.dp else 32.dp)
            Text("${weather.temperatureCelsius}°", style = if (compact && largeText) MaterialTheme.typography.headlineSmallEmphasized
                else if (compact) MaterialTheme.typography.headlineMediumEmphasized
                else MaterialTheme.typography.displaySmallEmphasized, softWrap = false,
                modifier = Modifier.clearAndSetSemantics { contentDescription = "攝氏 ${weather.temperatureCelsius} 度" })
            if (compact) Text(weather.condition, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (!compact) Text(weather.condition, style = MaterialTheme.typography.bodyMedium,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun WeatherRain(weather: com.clhs.score.domain.overview.WeatherSnapshot) {
    weather.precipitationProbability?.let {
        Row(Modifier.clearAndSetSemantics { contentDescription = "降雨機率 $it%" },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            OutlinedRoundedSymbol("water_drop", size = 16.dp, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("$it%",
                style = MaterialTheme.typography.labelMedium, softWrap = false,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun WeatherRange(weather: com.clhs.score.domain.overview.WeatherSnapshot) {
    if (weather.maximumTemperatureCelsius == null && weather.minimumTemperatureCelsius == null) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        weather.maximumTemperatureCelsius?.let { WeatherRangeValue("keyboard_arrow_up", "最高溫", it) }
        weather.minimumTemperatureCelsius?.let { WeatherRangeValue("keyboard_arrow_down", "最低溫", it) }
    }
}

@Composable
private fun WeatherRangeValue(symbol: String, label: String, temperature: Int) {
    Row(Modifier.clearAndSetSemantics { contentDescription = "$label，攝氏 $temperature 度" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        OutlinedRoundedSymbol(symbol, size = 16.dp, contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("$temperature°", style = MaterialTheme.typography.labelMedium, softWrap = false,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SectionHeader(title: String, onViewAll: (() -> Unit)? = null, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleLargeEmphasized)
        action?.invoke()
        onViewAll?.let {
            TextButton(onClick = it, modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("全部")
                Spacer(Modifier.width(4.dp))
                OutlinedRoundedSymbol("keyboard_arrow_right", size = 18.dp, contentDescription = null)
            }
        }
    }
}

@Composable
internal fun EventGroup(
    items: List<OverviewItem>, state: OverviewState,
    onOpenDestination: (OverviewDestination) -> Unit,
    skeletonRows: Int = 3,
) {
    val today = state.now.toLocalDate()
    val loading = state.calendarLoading
    val failed = state.calendarFailed
    if (items.isEmpty()) {
        if (loading && !failed && !state.personalCalendarFailed) {
            OverviewListSkeleton(skeletonRows, "近期行程載入中")
            return
        }
        SectionMessage(when {
            state.personalCalendarFailed -> "暫時無法讀取個人行程"
            loading -> "行程載入中…"
            failed -> "行程暫時無法取得，請稍後重試"
            else -> "目前沒有可顯示的近期行程"
        })
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEachIndexed { index, item ->
            val event = when (val destination = item.destination) {
                is OverviewDestination.CalendarEvent -> state.calendarEvents.firstOrNull { it.id == destination.id }
                is OverviewDestination.PersonalCalendarEvent -> state.personalCalendarEvents.firstOrNull { it.id == destination.id }
                else -> null
            }
            OverviewListRow(item, today, item.eventSupportingText(), false,
                dateLabel = event?.overviewDateRange(today), index = index, count = items.size) { onOpenDestination(item.destination) }
        }
        if (failed) SectionMessage("學校行程更新失敗")
        if (state.personalCalendarFailed) SectionMessage("暫時無法讀取個人行程")
    }
}

@Composable
internal fun AnnouncementGroup(
    items: List<OverviewItem>, today: LocalDate, onOpenDestination: (OverviewDestination) -> Unit,
    unreadIds: Set<String>, loading: Boolean, failed: Boolean,
    skeletonRows: Int = 2,
) {
    if (items.isEmpty()) {
        if (loading && !failed) {
            OverviewListSkeleton(skeletonRows, "重要公告載入中")
            return
        }
        SectionMessage(when {
            loading -> "公告載入中…"
            failed -> "公告暫時無法取得，請稍後重試"
            else -> "目前沒有可顯示的重要公告"
        })
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEachIndexed { index, item ->
            OverviewListRow(item, today, announcementSupportingText(item.supportingText),
                (item.destination as? OverviewDestination.Announcement)?.id in unreadIds, index = index, count = items.size) {
                onOpenDestination(item.destination)
            }
        }
        if (failed) SectionMessage("公告更新失敗，顯示上次資料")
    }
}

@Composable
private fun SectionMessage(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(vertical = 12.dp),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OverviewListRow(item: OverviewItem, today: LocalDate, supporting: String, unread: Boolean,
    dateLabel: String? = null, index: Int, count: Int, onClick: () -> Unit) {
    val date = item.displayDate ?: if (item.kind == OverviewItemKind.Announcement) {
        runCatching { LocalDate.parse(item.supportingText.substringAfterLast(" · ").take(10).replace('/', '-')) }.getOrNull()
    } else null
    val dateText = dateLabel ?: date?.format(if (date.year == today.year) OverviewMonthDaySlashFormat else OverviewYearMonthDaySlashFormat)
    SegmentedListItem(
        onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 88.dp),
        verticalAlignment = Alignment.CenterVertically,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        leadingContent = if (dateText != null) { {
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                Box(Modifier.widthIn(min = 52.dp).width(IntrinsicSize.Max).heightIn(min = 48.dp).padding(horizontal = 6.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
                    Text(dateText, style = MaterialTheme.typography.labelMedium,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        } } else null,
        supportingContent = if (supporting.isNotBlank() || unread) { {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (supporting.isNotBlank()) Text(supporting, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (unread) com.clhs.score.ui.announcements.AnnouncementBadge("未讀", unread = true)
            }
        } } else null,
        trailingContent = { OutlinedRoundedSymbol("keyboard_arrow_right", size = 20.dp, contentDescription = null) },
    ) { Text(item.title, style = MaterialTheme.typography.titleMediumEmphasized) }
}
internal fun OverviewItemKind.isOverviewAlert(): Boolean =
    this == OverviewItemKind.ScheduleChange || this == OverviewItemKind.GradeUpdate

@Composable
internal fun OverviewAlertCard(
    item: OverviewItem,
    destinationArrowAlpha: () -> Float = { 1f },
    enabled: Boolean = true,
    containerAlpha: () -> Float = { 0.9f },
    onClick: () -> Unit,
) {
    val containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val cardShape = MaterialTheme.shapes.large
    Surface(
        onClick = hapticClick(onClick),
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(cardShape)
            .drawBehind {
                drawRect(containerColor.copy(alpha = containerAlpha()))
            },
        shape = cardShape,
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                    OutlinedRoundedSymbol(item.icon, tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        contentDescription = null, size = 20.dp)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                if (item.supportingText.isNotBlank()) {
                    Text(item.supportingText, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                }
            }
            OutlinedRoundedSymbol(
                "keyboard_arrow_right",
                modifier = Modifier.graphicsLayer { alpha = destinationArrowAlpha() },
                size = 18.dp,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

internal fun OverviewHero.statusText(now: LocalDateTime): String {
    val start = startsAt ?: return when (headline) {
        "正在上課" -> "上課中"
        "接下來" -> "下一節課"
        else -> "下一節課 · $headline"
    }
    val end = endsAt
    if (end != null && !now.isBefore(start) && now.isBefore(end)) {
        val minutes = ((Duration.between(now, end).seconds + 59) / 60).coerceAtLeast(1L)
        return "上課中 · 還有 $minutes 分鐘"
    }
    val days = java.time.temporal.ChronoUnit.DAYS.between(now.toLocalDate(), start.toLocalDate())
    return "下一節課 · " + when {
        days > 1 -> "$days 天後"
        days == 1L -> "明天"
        now.isBefore(start) -> "${((Duration.between(now, start).seconds + 59) / 60).coerceAtLeast(1)} 分鐘後"
        else -> "即將開始"
    }
}

internal fun OverviewItem.eventSupportingText(): String = when (label) {
    "進行中" -> supportingText.replace("進行中 · 至 ", "至 ")
    else -> supportingText.removePrefix("全天 · 開始 · ").removePrefix("全天 · 開始")
}
private fun weatherSymbol(condition: String): String = when {
    "雷" in condition -> "thunderstorm"
    "雨" in condition -> "rainy"
    "雪" in condition -> "cloudy_snowing"
    "霧" in condition -> "foggy"
    "晴" in condition && "雲" in condition -> "partly_cloudy_day"
    "晴" in condition -> "sunny"
    else -> "cloud"
}

internal fun OverviewItem.isVisibleForAuth(authState: AuthState): Boolean =
    authState is AuthState.Authenticated || !kind.isPrivate()

internal fun announcementSupportingText(text: String): String {
    val rawDate = text.substringAfterLast(" · ")
    if (!OverviewAnnouncementDatePrefix.matches(rawDate)) return text
    return text.removeSuffix(rawDate).removeSuffix(" · ")
}

internal fun OverviewItem.countdownText(): String =
    if (label in OverviewImmediateCountdownLabels) label else "${label}後"

private fun SchoolCalendarEvent.overviewDateRange(today: LocalDate): String {
    val startDate = start.toLocalDate()
    // All-day DTEND is exclusive; timed events retain their actual end date.
    val endDate = (if (isAllDay) endExclusive.minusNanos(1) else endExclusive).toLocalDate()
    val formatter = if (startDate.year == today.year && endDate.year == today.year) {
        OverviewMonthDaySlashFormat
    } else {
        OverviewYearMonthDaySlashFormat
    }
    return if (endDate.isAfter(startDate)) "${startDate.format(formatter)}\n～${endDate.format(formatter)}"
        else startDate.format(formatter)
}

@Composable
internal fun CountdownCards(
    items: List<OverviewItem>, onOpenDestination: (OverviewDestination) -> Unit,
    modifier: Modifier = Modifier, singleInstance: Boolean = false, showDate: Boolean = false,
) {
    // A grid widget fills its cell and may grow past it; the list form pairs cards per row.
    if (singleInstance) {
        items.firstOrNull()?.let { CountdownTile(it, onOpenDestination, showDate, modifier.fillMaxSize()) }
        return
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = if (maxWidth >= 320.dp && fontScale < 1.8f) 2 else 1
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items.chunked(columns).forEach { rowItems ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowItems.forEach { item ->
                        CountdownTile(item, onOpenDestination, showDate,
                            Modifier.weight(1f).fillMaxHeight())
                    }
                    if (rowItems.size < columns) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun CountdownTile(
    item: OverviewItem, onOpenDestination: (OverviewDestination) -> Unit,
    showDate: Boolean, modifier: Modifier,
) {
    val countdown = item.countdownText()
    val date = item.displayDate?.format(OverviewMonthDayZhFormat)
    Surface(
        onClick = { onOpenDestination(item.destination) },
        modifier = modifier.heightIn(min = 48.dp).semantics(mergeDescendants = true) {
            contentDescription = listOf(item.title, countdown).filter(String::isNotBlank).joinToString("，")
        },
        shape = PocketVisual.metricShape,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = if (showDate) Arrangement.spacedBy(8.dp)
                else Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        ) {
            CountdownValue(countdown, showDate)
            if (showDate) Spacer(Modifier.weight(1f))
            Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (showDate) date?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CountdownValue(text: String, expanded: Boolean) {
    val number = text.takeWhile(Char::isDigit)
    if (number.isEmpty()) {
        Text(text, style = if (expanded) MaterialTheme.typography.headlineLargeEmphasized
            else MaterialTheme.typography.headlineSmallEmphasized)
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
            Text(number, Modifier.alignByBaseline(), style = if (expanded) MaterialTheme.typography.displayMediumEmphasized
                else MaterialTheme.typography.headlineMediumEmphasized, softWrap = false)
            Text(text.removePrefix(number).trim(), Modifier.alignByBaseline(), style = MaterialTheme.typography.labelLarge)
        }
    }
}
