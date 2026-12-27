package com.clhs.score.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.clhs.score.ui.theme.ScoreTheme

@Composable
private fun menuBorder() = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f))

// Keep Material's popup positioning, scrolling and keyboard dismissal.
@Composable
internal fun PocketSelectionMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset.Zero,
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        offset = offset,
        shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 8.dp,
        border = menuBorder(),
        content = content,
    )
}

@Composable
internal fun PocketSelectionItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    isSelected: Boolean? = null,
) {
    val colors = MaterialTheme.colorScheme
    val active = isSelected == true
    val foreground = if (active) colors.onSecondaryContainer else colors.onSurface
    DropdownMenuItem(
        text = text,
        onClick = onClick,
        modifier = Modifier
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(if (active) colors.secondaryContainer else Color.Transparent)
            .heightIn(min = 48.dp)
            .semantics { if (isSelected != null) selected = isSelected },
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        colors = MenuDefaults.itemColors(textColor = foreground, trailingIconColor = foreground),
        trailingIcon = if (isSelected != null) {
            {
                if (active) OutlinedRoundedSymbol("check", contentDescription = null)
                else Spacer(Modifier.width(24.dp))
            }
        } else null,
    )
}

@Preview(name = "成績排序", showBackground = true)
@Preview(name = "成績排序大字", fontScale = 1.5f, widthDp = 260, showBackground = true)
@Preview(name = "成績排序深色", uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SelectionMenuPreview() {
    ScoreTheme {
        Box(Modifier.padding(8.dp), contentAlignment = Alignment.TopStart) {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = menuBorder(),
            ) {
                Column(Modifier.width(IntrinsicSize.Max).padding(vertical = 8.dp)) {
                    GradeSubjectSort.entries.forEach { option ->
                        PocketSelectionItem(
                            text = { Text(option.label) },
                            isSelected = option == GradeSubjectSort.DeltaDescending,
                            onClick = {},
                        )
                    }
                }
            }
        }
    }
}
