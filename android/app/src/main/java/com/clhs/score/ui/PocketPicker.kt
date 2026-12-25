@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.clhs.score.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.clhs.score.ui.theme.PocketMotion

@Composable
internal fun PocketPicker(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    expanded: Boolean = false,
    supportingText: String? = null,
    arrowDescription: String? = null,
    fillLabel: Boolean = false,
) {
    val rotation = animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = PocketMotion.selection(),
        label = "選單箭頭",
    )
    FilledTonalButton(
        onClick = hapticClick(onClick),
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shapes = ButtonDefaults.shapes(
            shape = MaterialTheme.shapes.large,
            pressedShape = MaterialTheme.shapes.small,
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Column(Modifier.weight(1f, fill = fillLabel)) {
            Text(label, style = MaterialTheme.typography.titleMediumEmphasized)
            if (supportingText != null) {
                Text(supportingText, style = MaterialTheme.typography.labelSmall)
            }
        }
        Spacer(Modifier.width(6.dp))
        OutlinedRoundedSymbol(
            "keyboard_arrow_down",
            modifier = Modifier.graphicsLayer { rotationZ = rotation.value },
            size = 20.dp,
            contentDescription = arrowDescription,
        )
    }
}

@Composable
internal fun PocketSheetHeader(
    title: String,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        PocketSectionTitle(title, Modifier.weight(1f))
        actions()
    }
}
