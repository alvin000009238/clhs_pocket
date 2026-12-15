package com.clhs.score.ui.overview

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.clhs.score.domain.overview.OverviewHero
import com.clhs.score.domain.overview.OverviewItem
import com.clhs.score.ui.theme.PocketMotion
import com.clhs.score.ui.theme.PocketVisual
import java.time.LocalDateTime

private val NextClassTimePrefixPattern = Regex("^\\d{2}:\\d{2}[-–]\\d{2}:\\d{2}( · )?")

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun HeroCard(
    hero: OverviewHero?, now: LocalDateTime, hasSchedule: Boolean,
    needsSetup: Boolean, nextClass: OverviewItem?, onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = PocketVisual.heroShape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(top = 20.dp, bottom = if (nextClass == null) 20.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    hero?.statusText(now) ?: when {
                        needsSetup -> "課表尚未設定"
                        hasSchedule -> "目前沒有待上課程"
                        else -> "暫無可用課表"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                if (hero == null) {
                    Text(
                        when {
                            needsSetup -> "選擇學期與班級後，就能查看現在與下一節課。"
                            hasSchedule -> "目前課表範圍內沒有下一節課。"
                            else -> "前往課表重新查詢，取得最新課程資訊。"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                } else {
                    Crossfade(targetState = hero.courseName, animationSpec = PocketMotion.stateChange(), label = "課程名稱") { name ->
                        Text(name, style = MaterialTheme.typography.headlineLargeEmphasized,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text(listOf(hero.courseLabel, hero.supportingText).filter(String::isNotBlank).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
                hero?.courseProgress?.let { progress ->
                    LinearWavyProgressIndicator(progress = { progress },
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        trackColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.2f),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "課程進度" })
                }
                if (needsSetup && hero == null) Text("設定課表", Modifier.align(Alignment.End),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            nextClass?.let { upcoming ->
                val details = listOf(
                    upcoming.label,
                    upcoming.supportingText.replace(NextClassTimePrefixPattern, ""),
                ).filter(String::isNotBlank).joinToString(" · ")
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .background(
                            MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.09f),
                            RoundedCornerShape(
                                topStart = 16.dp,
                                topEnd = 16.dp,
                                bottomEnd = 20.dp,
                                bottomStart = 8.dp,
                            ),
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text("下一節課", style = MaterialTheme.typography.labelMedium)
                    Text(upcoming.title.removePrefix("下一節 "), style = MaterialTheme.typography.titleMedium)
                    if (details.isNotBlank()) {
                        Text(details, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
