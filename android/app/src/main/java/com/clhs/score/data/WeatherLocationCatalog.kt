package com.clhs.score.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.decodeFromStream
import java.util.Locale

private val WEATHER_QUERY_SEPARATOR = Regex("[\\s,，]+")

private data class IndexedWeatherLocation(
    val location: WeatherLocation,
    val normalizedName: String,
    val normalizedSearchTarget: String,
)

/** Taiwan township search uses only the bundled official administrative catalogue. */
class WeatherLocationCatalog internal constructor(context: Context) {
    private val assets = context.applicationContext.assets
    private val json get() = IgnoreUnknownJson

    @OptIn(ExperimentalSerializationApi::class)
    private val taiwanLocations: List<IndexedWeatherLocation> by lazy {
        assets.open("weather_locations.json").buffered().use { stream ->
            json.decodeFromStream<List<WeatherLocation>>(stream)
        }.asSequence()
            .filter { it.countryCode == "TW" }
            .map { location ->
                IndexedWeatherLocation(
                    location = location,
                    normalizedName = normalize(location.name),
                    normalizedSearchTarget = normalize(location.county + location.name),
                )
            }
            .toList()
    }

    suspend fun search(query: String): List<WeatherLocation> = withContext(Dispatchers.IO) {
        val input = query.trim()
        require(input.length <= MAX_QUERY_LENGTH) { "地點名稱過長" }
        if (input.isBlank()) return@withContext emptyList()
        currentCoroutineContext().ensureActive()
        val normalizedInput = normalize(input)
        val terms = normalizedInput.split(WEATHER_QUERY_SEPARATOR)
        val results = taiwanLocations.asSequence()
            .filter { entry -> terms.all(entry.normalizedSearchTarget::contains) }
            .sortedWith(
                compareByDescending<IndexedWeatherLocation> { it.normalizedName == normalizedInput }
                    .thenBy { it.location.id },
            )
            .take(40)
            .map { it.location }
            .toList()
        currentCoroutineContext().ensureActive()
        results
    }

    private companion object {
        const val MAX_QUERY_LENGTH = 120
    }
}

/** Search results carry only the CWA coverage already recorded in the catalogue. */
internal fun matchLocalWeatherLocations(locations: List<WeatherLocation>, query: String): List<WeatherLocation> {
    val input = query.trim()
    if (input.isBlank()) return emptyList()
    val normalizedInput = normalize(input)
    val terms = normalizedInput.split(WEATHER_QUERY_SEPARATOR)
    return locations.asSequence().filter { location ->
        if (location.countryCode != "TW") return@filter false
        val label = normalize(location.county + location.name)
        terms.all(label::contains)
    }.sortedWith(compareByDescending<WeatherLocation> {
        normalize(it.name) == normalizedInput
    }.thenBy { it.id }).take(40).toList()
}

private fun normalize(value: String): String = value.replace('台', '臺').lowercase(Locale.ROOT)
