package com.clhs.score.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

internal enum class PocketOptionIconTone {
    Primary,
    Blue,
    Sky,
    Indigo,
    Purple,
    Teal,
    Green,
    Amber,
    Rose,
    Slate,
}

internal fun defaultOptionIconTone(icon: String): PocketOptionIconTone = when (icon) {
    "system_update", "download", "person", "account_circle", "compare_arrows" -> PocketOptionIconTone.Blue
    "info", "refresh", "swap_horiz", "partly_cloudy_day", "sunny", "cloud", "trending_up" -> PocketOptionIconTone.Sky
    "dark_mode", "code", "school", "local_library", "calculate" -> PocketOptionIconTone.Indigo
    "palette", "science", "meeting_room", "insights" -> PocketOptionIconTone.Purple
    "calendar_view_week", "calendar_today", "event", "data_usage", "bar_chart", "tune" -> PocketOptionIconTone.Teal
    "alarm", "fingerprint", "battery_saver", "lock", "key" -> PocketOptionIconTone.Green
    "notifications", "notifications_active", "license", "description", "campaign", "pedal_bike", "workspace_premium" -> PocketOptionIconTone.Amber
    "schedule", "thumbs_up_down", "warning" -> PocketOptionIconTone.Rose
    "settings" -> PocketOptionIconTone.Slate
    else -> PocketOptionIconTone.Primary
}

@Composable
private fun PocketOptionIconTone.colors(): Pair<Color, Color> {
    if (this == PocketOptionIconTone.Primary) {
        return MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    }
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return when (this) {
        PocketOptionIconTone.Primary -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        PocketOptionIconTone.Blue -> if (dark) Color(0xFF1A3A63) to Color(0xFFA8C7FA) else Color(0xFFD3E3FD) to Color(0xFF0B4699)
        PocketOptionIconTone.Sky -> if (dark) Color(0xFF103F57) to Color(0xFF8FD3F4) else Color(0xFFCBEBF9) to Color(0xFF074B6B)
        PocketOptionIconTone.Indigo -> if (dark) Color(0xFF2B3166) to Color(0xFFBDC2FF) else Color(0xFFDFE0FF) to Color(0xFF2E3580)
        PocketOptionIconTone.Purple -> if (dark) Color(0xFF47285C) to Color(0xFFE5B8FF) else Color(0xFFF3DAFF) to Color(0xFF5D1F7A)
        PocketOptionIconTone.Teal -> if (dark) Color(0xFF10423E) to Color(0xFF87DCD3) else Color(0xFFC4EFEA) to Color(0xFF005049)
        PocketOptionIconTone.Green -> if (dark) Color(0xFF184229) to Color(0xFF9ADFA8) else Color(0xFFC7EED0) to Color(0xFF0F5223)
        PocketOptionIconTone.Amber -> if (dark) Color(0xFF523510) to Color(0xFFFFCC80) else Color(0xFFFFE2B8) to Color(0xFF7A4100)
        PocketOptionIconTone.Rose -> if (dark) Color(0xFF59233A) to Color(0xFFFFB1C8) else Color(0xFFFFD8E4) to Color(0xFF7D2446)
        PocketOptionIconTone.Slate -> if (dark) Color(0xFF313945) to Color(0xFFC3CDD9) else Color(0xFFDFE4EC) to Color(0xFF394554)
    }
}

@Composable
internal fun PocketOptionIcon(
    icon: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tone: PocketOptionIconTone? = null,
) {
    val resolvedTone = tone ?: defaultOptionIconTone(icon)
    val (container, content) = resolvedTone.colors()
    val alpha = if (enabled) 1f else 0.38f
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = container.copy(alpha = alpha),
    ) {
        Box(modifier = Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            OutlinedRoundedSymbol(
                icon,
                size = 24.dp,
                tint = content.copy(alpha = alpha),
                contentDescription = null,
            )
        }
    }
}
