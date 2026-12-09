package com.clhs.score.analytics

import android.content.Context
import android.os.Bundle
import androidx.compose.runtime.Stable
import com.clhs.score.BuildConfig
import com.google.firebase.analytics.FirebaseAnalytics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@Stable
class FirebaseAnalyticsLogger(
    context: Context,
) : AnalyticsLogger {
    private val appContext = context.applicationContext
    private val analytics by lazy {
        FirebaseAnalytics.getInstance(appContext)
    }
    private val usageStatistics by lazy {
        UsageStatisticsStore(appContext)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val logDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val logScope = CoroutineScope(SupervisorJob() + logDispatcher)

    override fun logEvent(name: String, parameters: Map<String, Any?>) {
        if (!isValidEventName(name)) {
            return
        }
        val paramsSnapshot = if (parameters.isEmpty()) emptyMap() else LinkedHashMap(parameters)
        logScope.launch {
            runCatching { usageStatistics.recordEvent(name, paramsSnapshot) }
            if (!BuildConfig.USE_FAKE_DATA) {
                runCatching {
                    analytics.logEvent(name, AnalyticsParameterSanitizer.sanitize(paramsSnapshot).toBundle())
                }
            }
        }
    }

    private fun Map<String, Any>.toBundle(): Bundle =
        Bundle().also { bundle ->
            forEach { (key, value) ->
                when (value) {
                    is Long -> bundle.putLong(key, value)
                    is Double -> bundle.putDouble(key, value)
                    is String -> bundle.putString(key, value)
                }
            }
        }

    private fun isValidEventName(name: String): Boolean =
        name.length in 1..40 && EVENT_NAME_PATTERN.matches(name)

    companion object {
        private val EVENT_NAME_PATTERN = Regex("[a-z][a-z0-9_]*")

        @Volatile
        private var instance: FirebaseAnalyticsLogger? = null

        fun get(context: Context): FirebaseAnalyticsLogger = instance ?: synchronized(this) {
            instance ?: FirebaseAnalyticsLogger(context.applicationContext).also { instance = it }
        }
    }
}
