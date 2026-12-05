package com.clhs.score.domain.overview

import androidx.compose.runtime.Immutable
import java.time.Instant

/** Native source periods; precipitation is never interpolated to a different interval. */
@Immutable
data class WeatherForecastPeriod(
    val startsAt: Instant,
    val endsAtExclusive: Instant,
    val temperatureCelsius: Int?,
    val condition: String?,
    val precipitationProbability: Int?,
)
