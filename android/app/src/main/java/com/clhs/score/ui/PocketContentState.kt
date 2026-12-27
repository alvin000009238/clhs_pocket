@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.clhs.score.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
internal fun PocketLoadingRow(label: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PocketSpacing.item),
    ) {
        LoadingIndicator(Modifier.size(24.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun PocketRetryMessage(message: String, onRetry: () -> Unit) {
    Column {
        Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onRetry) { Text("重試") }
    }
}

@Composable
internal fun PocketPageMessage(
    icon: String,
    message: String,
    detail: String? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = PocketSpacing.page, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(PocketSpacing.item),
    ) {
        Surface(
            modifier = Modifier.size(80.dp),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                OutlinedRoundedSymbol(icon, size = 36.dp, contentDescription = null)
            }
        }
        Text(message, style = MaterialTheme.typography.titleMediumEmphasized, textAlign = TextAlign.Center)
        if (detail != null) {
            Text(
                detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        action?.invoke()
    }
}

@Composable
internal fun PocketMessageCard(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actions: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            Modifier.padding(PocketSpacing.summary),
            verticalArrangement = Arrangement.spacedBy(PocketSpacing.item),
        ) {
            PocketSectionTitle(title)
            Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = actions)
        }
    }
}

@androidx.compose.ui.tooling.preview.Preview(name = "更新與重試", widthDp = 390)
@androidx.compose.ui.tooling.preview.Preview(name = "更新與重試 · 深色大字", widthDp = 320, fontScale = 1.5f, uiMode = 32)
@Composable
private fun PocketContentStatePreview() {
    com.clhs.score.ui.theme.ScoreTheme {
        Surface {
            Column(Modifier.padding(PocketSpacing.page), verticalArrangement = Arrangement.spacedBy(PocketSpacing.section)) {
                PocketLoadingRow("正在查詢")
                PocketRetryMessage("暫時無法讀取資料") {}
                PocketMessageCard("暫時無法取得行事曆", "無法同步學校行程，請檢查網路後再試。") {
                    androidx.compose.material3.Button(onClick = {}, modifier = Modifier.fillMaxWidth()) { Text("重新整理") }
                    androidx.compose.material3.FilledTonalButton(onClick = {}, modifier = Modifier.fillMaxWidth()) { Text("Google 行事曆") }
                }
            }
        }
    }
}
