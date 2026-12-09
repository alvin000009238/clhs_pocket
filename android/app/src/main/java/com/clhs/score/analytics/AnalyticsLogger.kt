package com.clhs.score.analytics

import androidx.compose.runtime.Stable

@Stable
interface AnalyticsLogger {
    fun logEvent(name: String, parameters: Map<String, Any?> = emptyMap())
}

@Stable
object NoOpAnalyticsLogger : AnalyticsLogger {
    override fun logEvent(name: String, parameters: Map<String, Any?>) = Unit
}
