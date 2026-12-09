package com.clhs.score.data

import androidx.compose.runtime.Immutable
import com.clhs.score.domain.overview.WeatherSnapshot
import com.clhs.score.domain.overview.WeatherForecastPeriod
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

@Immutable
data class WeatherRepositoryState(
    val snapshot: WeatherSnapshot?,
    val isRefreshing: Boolean,
    val needsCwaApiKey: Boolean = false,
    val failed: Boolean = false,
)

internal enum class CwaKeyValidationResult {
    VALID,
    INVALID_FORMAT,
    INVALID_AUTHORIZATION,
    API_REJECTED,
    UNAVAILABLE,
}

class WeatherRepository internal constructor(
    cacheDirectory: File,
    keyStore: CwaApiKeyStore? = null,
    private val client: OkHttpClient = PublicNetworkClients.httpClient,
    private val now: () -> Instant = Instant::now,
    private val cwaKeyProvider: suspend () -> String? = { keyStore?.load() },
    private val openMeteoEndpoint: HttpUrl = OPEN_METEO_ENDPOINT,
    private val cwaEndpoint: HttpUrl = CWA_ENDPOINT,
) {
    private val cacheDirectory = cacheDirectory
    private val openMeteoCache = LatestCacheFile(cacheDirectory, "weather-open-meteo-clhs.json")
    private val cwaCache = LatestCacheFile(cacheDirectory, "weather-cwa-zhongli-district.json")
    private val locationCaches = ConcurrentHashMap<String, LatestCacheFile>()

    fun observe(source: WeatherSource, location: WeatherLocation = WeatherLocation.SCHOOL, forceRefresh: Boolean = false): Flow<WeatherRepositoryState> = flow {
        require(location.latitude.isFinite() && location.latitude in -90.0..90.0 && location.longitude.isFinite() && location.longitude in -180.0..180.0)
        ZoneId.of(location.timezoneId)
        require(source != WeatherSource.CWA || location.supportsCwa)
        val cache = cacheFor(source, location)
        val cached = readCache(cache, source, location)
        val age = cached?.let { Duration.between(it.fetchedAt, now()) }
        val usableCache = cached?.takeIf { age != null && !age.isNegative && age <= MAX_STALE_AGE }
        if (usableCache != null) emit(WeatherRepositoryState(usableCache, isRefreshing = forceRefresh || age!! > FRESH_AGE))
        if (usableCache != null && age!! <= FRESH_AGE && !forceRefresh) return@flow

        val key = if (source == WeatherSource.CWA) {
            try {
                cwaKeyProvider()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emit(WeatherRepositoryState(usableCache, isRefreshing = false, failed = true))
                return@flow
            }
        } else {
            null
        }
        if (source == WeatherSource.CWA && key == null) {
            emit(WeatherRepositoryState(usableCache, isRefreshing = false, needsCwaApiKey = true))
            return@flow
        }
        val generation = cache.beginWrite()
        try {
            val raw = fetch(source, key, location)
            val fetchedAt = now()
            val snapshot = withContext(Dispatchers.Default) { parse(source, raw, fetchedAt, location) }
            withContext(Dispatchers.IO) {
                cache.commit(raw.encodeToByteArray(), fetchedAt.toEpochMilli(), generation, currentCoroutineContext()).also { didCommit ->
                    if (didCommit && cache.file.isFile) {
                        val key = snapshotCacheKey(cache, source, location)
                        snapshotMemoryCache[key] = CachedWeatherEntry(
                            raw = raw,
                            lastModified = cache.file.lastModified(),
                            snapshot = snapshot,
                        )
                    }
                }
            }
            emit(WeatherRepositoryState(snapshot, isRefreshing = false))
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            emit(WeatherRepositoryState(usableCache, isRefreshing = false, failed = true))
        }
    }

    internal suspend fun validateCwaKey(rawKey: String): CwaKeyValidationResult {
        val key = runCatching { validateCwaApiKey(rawKey) }
            .getOrElse { return CwaKeyValidationResult.INVALID_FORMAT }
        return try {
            val raw = fetch(WeatherSource.CWA, key)
            val root = withContext(Dispatchers.Default) { SchoolJson.parseToJsonElement(raw) }
            val success = root.findPrimitive("success")?.booleanOrNull
                ?: root.findPrimitive("success")?.contentOrNull?.equals("true", ignoreCase = true)
            when (success) {
                true -> CwaKeyValidationResult.VALID
                false -> CwaKeyValidationResult.API_REJECTED
                null -> CwaKeyValidationResult.UNAVAILABLE
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: WeatherRequestException) {
            if (error.statusCode == 401 || error.statusCode == 403) {
                CwaKeyValidationResult.INVALID_AUTHORIZATION
            } else {
                CwaKeyValidationResult.UNAVAILABLE
            }
        } catch (_: Exception) {
            CwaKeyValidationResult.UNAVAILABLE
        }
    }

    private suspend fun fetch(source: WeatherSource, cwaKey: String?, location: WeatherLocation = WeatherLocation.SCHOOL): String = withContext(Dispatchers.IO) {
        val request = when (source) {
            WeatherSource.OPEN_METEO -> Request.Builder().url(openMeteoUrl(openMeteoEndpoint, location)).get().build()
            WeatherSource.CWA -> Request.Builder()
                .url(cwaUrl(cwaEndpoint, location))
                .header("Authorization", requireNotNull(cwaKey))
                .get()
                .build()
        }
        client.newCall(request).executeCancellable { response ->
            if (!response.isSuccessful) throw WeatherRequestException(response.code)
            val body = response.body
            val sourceBody = body.source()
            val buffer = Buffer()
            while (buffer.size <= MAX_RESPONSE_BYTES) {
                val read = sourceBody.read(buffer, minOf(8_192L, MAX_RESPONSE_BYTES + 1L - buffer.size))
                if (read == -1L) break
            }
            val bytes = buffer.readByteArray()
            require(bytes.size <= MAX_RESPONSE_BYTES) { "天氣資料超過大小限制" }
            bytes.decodeToString()
        }
    }

    private suspend fun readCache(
        cache: LatestCacheFile,
        source: WeatherSource,
        location: WeatherLocation,
    ): WeatherSnapshot? {
        val cacheKey = snapshotCacheKey(cache, source, location)
        val fileMetaAndRaw = withContext(Dispatchers.IO) {
            if (!cache.file.isFile) {
                snapshotMemoryCache.remove(cacheKey)
                return@withContext null
            }
            val len = cache.file.length()
            if (len !in 1..MAX_RESPONSE_BYTES.toLong()) {
                snapshotMemoryCache.remove(cacheKey)
                return@withContext null
            }
            val mod = cache.file.lastModified()
            try {
                val raw = cache.file.readText()
                snapshotMemoryCache[cacheKey]?.takeIf { it.lastModified == mod && it.raw == raw }?.let { cached ->
                    return@withContext Triple(mod, raw, cached.snapshot)
                }
                Triple(mod, raw, null)
            } catch (_: IOException) {
                null
            }
        } ?: return null
        val (mod, raw, cachedSnapshot) = fileMetaAndRaw
        cachedSnapshot?.let {
            return if (it.locationLabel == location.name) it else it.copy(locationLabel = location.name)
        }
        return withContext(Dispatchers.Default) {
            runCatching { parse(source, raw, Instant.ofEpochMilli(mod), location) }.getOrNull()?.also { snapshot ->
                snapshotMemoryCache[cacheKey] = CachedWeatherEntry(raw, mod, snapshot)
            }
        }
    }

    private fun snapshotCacheKey(
        cache: LatestCacheFile,
        source: WeatherSource,
        location: WeatherLocation,
    ): String = "${cache.file.canonicalPath}|$source|${location.latitude}|${location.longitude}"

    private fun parse(source: WeatherSource, raw: String, fetchedAt: Instant, location: WeatherLocation): WeatherSnapshot = when (source) {
        WeatherSource.OPEN_METEO -> parseOpenMeteo(raw, fetchedAt, location)
        WeatherSource.CWA -> parseCwa(raw, fetchedAt, location)
    }

    private fun parseOpenMeteo(raw: String, fetchedAt: Instant, location: WeatherLocation): WeatherSnapshot {
        val root = SchoolJson.parseToJsonElement(raw).jsonObject
        val current = root.requiredObject("current")
        val currentTime = LocalDateTime.parse(current.requiredText())
        val temperature = current.requiredTemperature()
        val apparent = current.optionalTemperature()
        val weatherCode = current.requiredInt()
        val hourly = root.requiredObject("hourly")
        val times = hourly.requiredArray("time")
        val probabilities = hourly.requiredArray("precipitation_probability")
        require(times.size == probabilities.size && times.size <= 384)
        val nextIndex = times.indices.firstOrNull {
            runCatching { LocalDateTime.parse(times[it].jsonPrimitive.content) >= currentTime }.getOrDefault(false)
        }
        val precipitation = nextIndex?.let { probabilities[it].jsonPrimitive.intOrNull }?.also {
            require(it in 0..100)
        }
        val precipitationStart = nextIndex?.let { LocalDateTime.parse(times[it].jsonPrimitive.content) }
        val daily = root["daily"] as? JsonObject
        val zoneId = ZoneId.of(location.timezoneId)
        val today = fetchedAt.atZone(zoneId).toLocalDate().toString()
        val dayIndex = (daily?.get("time") as? JsonArray)?.indexOfFirst { (it as? JsonPrimitive)?.contentOrNull == today }
            ?.takeIf { it >= 0 }
        fun dailyTemperature(name: String): Int? = dayIndex?.let { index ->
            ((daily.get(name) as? JsonArray)?.getOrNull(index) as? JsonPrimitive)?.doubleOrNull?.validTemperature()
        }
        val hourlyTemperatures = hourly["temperature_2m"] as? JsonArray
        val hourlyWeatherCodes = hourly["weather_code"] as? JsonArray
        return WeatherSnapshot(
            source = WeatherSource.OPEN_METEO,
            locationLabel = location.name,
            temperatureCelsius = temperature,
            apparentTemperatureCelsius = apparent,
            condition = weatherCodeLabel(weatherCode),
            precipitationProbability = precipitation,
            precipitationStart = precipitationStart,
            precipitationEndExclusive = precipitationStart?.plusHours(1),
            fetchedAt = fetchedAt,
            timezoneId = location.timezoneId,
            maximumTemperatureCelsius = dailyTemperature("temperature_2m_max"),
            minimumTemperatureCelsius = dailyTemperature("temperature_2m_min"),
            forecast = times.indices.mapNotNull { index ->
                val local = runCatching { LocalDateTime.parse(times[index].jsonPrimitive.content) }.getOrNull() ?: return@mapNotNull null
                val start = local.atZone(zoneId).toInstant()
                WeatherForecastPeriod(start, start.plusSeconds(3600),
                    hourlyTemperatures?.getOrNull(index)?.jsonPrimitive?.doubleOrNull?.validTemperature(),
                    hourlyWeatherCodes?.getOrNull(index)?.jsonPrimitive?.intOrNull?.let(::weatherCodeLabel),
                    probabilities[index].jsonPrimitive.intOrNull?.takeIf { it in 0..100 })
            },
        )
    }

    private fun parseCwa(raw: String, fetchedAt: Instant, requestedLocation: WeatherLocation): WeatherSnapshot {
        val root = SchoolJson.parseToJsonElement(raw)
        val success = root.findPrimitive("success")?.booleanOrNull
            ?: root.findPrimitive("success")?.contentOrNull?.equals("true", ignoreCase = true)
        require(success == true)
        val location = root.findObject { it["LocationName"]?.jsonPrimitive?.contentOrNull == requestedLocation.cwaLocationName }
            ?: root.findObject { it["locationName"]?.jsonPrimitive?.contentOrNull == requestedLocation.cwaLocationName }
            ?: error("中央氣象署資料缺少選定地點")
        val elements = (location["WeatherElement"] ?: location["weatherElement"])?.jsonArray
            ?: error("中央氣象署資料格式不符")
        val index = CwaElementIndex(elements)
        val reference = LocalDateTime.ofInstant(fetchedAt, TAIPEI_ZONE)
        val temperatureNames = listOf("溫度", "T")
        val weatherNames = listOf("天氣現象", "Wx")
        val probabilityNames = listOf("3小時降雨機率", "PoP6h", "PoP12h", "PoP")

        val temperature = index.valueForPoint(temperatureNames, reference)?.roundTemperature()
            ?: error("中央氣象署資料缺少溫度")
        val apparent = index.valueForPoint(listOf("體感溫度", "AT"), reference)?.toDoubleOrNull()?.validTemperature()
        val condition = index.valueForPoint(weatherNames, reference)
            ?.take(24)?.ifBlank { null } ?: "天氣狀況未提供"
        val probability = index.valueForPeriod(probabilityNames, reference)
            ?.toDoubleOrNull()?.toInt()?.also { require(it in 0..100) }
        val period = index.firstPeriodFor(probabilityNames, reference)
        // The three-day product has temperature points, not official daily extrema.
        val tempElement = index.elementNamed(temperatureNames)
        val windowEnd = reference.plusHours(24)
        var maxTemperature: Int? = null
        var minTemperature: Int? = null
        val forecastTimes = ArrayList<LocalDateTime>()
        if (tempElement != null) {
            for (entry in tempElement.times) {
                val point = entry.dataTime
                if (point != null && !point.isBefore(reference) && point.isBefore(windowEnd)) {
                    val temp = entry.temperatureValue
                    if (temp != null) {
                        maxTemperature = if (maxTemperature == null || temp > maxTemperature) temp else maxTemperature
                        minTemperature = if (minTemperature == null || temp < minTemperature) temp else minTemperature
                    }
                }
                val forecastPoint = entry.dataTime ?: entry.startTime
                if (forecastPoint != null) {
                    forecastTimes += forecastPoint
                }
            }
        }
        val distinctSortedTimes = if (forecastTimes.isEmpty()) emptyList() else forecastTimes.distinct().sorted()
        return WeatherSnapshot(
            source = WeatherSource.CWA,
            locationLabel = requestedLocation.name,
            temperatureCelsius = temperature,
            apparentTemperatureCelsius = apparent,
            condition = condition,
            precipitationProbability = probability,
            precipitationStart = period?.first,
            precipitationEndExclusive = period?.second,
            fetchedAt = fetchedAt,
            timezoneId = requestedLocation.timezoneId,
            maximumTemperatureCelsius = maxTemperature,
            minimumTemperatureCelsius = minTemperature,
            forecast = distinctSortedTimes.zipWithNext().map { (start, end) ->
                WeatherForecastPeriod(
                    start.atZone(TAIPEI_ZONE).toInstant(),
                    end.atZone(TAIPEI_ZONE).toInstant(),
                    index.valueForPoint(temperatureNames, start)?.toDoubleOrNull()?.validTemperature(),
                    index.valueForPoint(weatherNames, start)?.take(24),
                    index.valueForPeriod(probabilityNames, start)?.toIntOrNull()?.takeIf { it in 0..100 },
                )
            },
        )
    }

    private fun cacheFor(source: WeatherSource, location: WeatherLocation): LatestCacheFile {
        if (location != WeatherLocation.SCHOOL.copy(name = location.name)) {
            val identity = "$source|${location.latitude}|${location.longitude}|${location.timezoneId}|${location.cwaDataset}|${location.cwaLocationName}"
            return locationCaches.getOrPut(identity) {
                val digest = java.security.MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).joinToString("") { "%02x".format(it) }
                LatestCacheFile(cacheDirectory, "weather-$digest.json")
            }
        }
        return when (source) {
            WeatherSource.OPEN_METEO -> openMeteoCache
            WeatherSource.CWA -> cwaCache
        }
    }

    private data class CachedWeatherEntry(
        val raw: String,
        val lastModified: Long,
        val snapshot: WeatherSnapshot,
    )

    private companion object {
        const val MAX_RESPONSE_BYTES = 512 * 1024
        val FRESH_AGE: Duration = Duration.ofMinutes(30)
        val MAX_STALE_AGE: Duration = Duration.ofHours(6)
        val snapshotMemoryCache = ConcurrentHashMap<String, CachedWeatherEntry>()

        val OPEN_METEO_ENDPOINT: HttpUrl = HttpUrl.Builder().scheme("https").host("api.open-meteo.com").build()
        val CWA_ENDPOINT: HttpUrl = HttpUrl.Builder().scheme("https").host("opendata.cwa.gov.tw").build()
        val TAIPEI_ZONE: ZoneId = ZoneId.of("Asia/Taipei")

        fun openMeteoUrl(endpoint: HttpUrl, location: WeatherLocation): HttpUrl = endpoint.newBuilder()
            .addPathSegments("v1/forecast")
            .addQueryParameter("latitude", location.latitude.toString())
            .addQueryParameter("longitude", location.longitude.toString())
            .addQueryParameter("current", "temperature_2m,apparent_temperature,weather_code")
            .addQueryParameter("hourly", "temperature_2m,weather_code,precipitation_probability")
            .addQueryParameter("daily", "temperature_2m_max,temperature_2m_min")
            .addQueryParameter("forecast_days", "2")
            .addQueryParameter("timezone", location.timezoneId)
            .build()

        fun cwaUrl(endpoint: HttpUrl, location: WeatherLocation): HttpUrl = endpoint.newBuilder()
            .addPathSegments("api/v1/rest/datastore/${requireNotNull(location.cwaDataset)}")
            .addQueryParameter("LocationName", requireNotNull(location.cwaLocationName))
            .addQueryParameter("ElementName", "溫度,體感溫度,3小時降雨機率,天氣現象")
            .build()
    }
}

private class WeatherRequestException(val statusCode: Int) : Exception("天氣資料暫時無法取得")

private fun JsonObject.requiredObject(name: String): JsonObject = this[name]?.jsonObject ?: error("Missing $name")
private fun JsonObject.requiredArray(name: String): JsonArray = this[name]?.jsonArray ?: error("Missing $name")
private fun JsonObject.requiredText(): String = this["time"]?.jsonPrimitive?.contentOrNull ?: error("Missing time")
private fun JsonObject.requiredInt(): Int =
    this["weather_code"]?.jsonPrimitive?.intOrNull?.also { require(it in 0..99) } ?: error("Missing weather_code")
private fun JsonObject.requiredTemperature(): Int =
    this["temperature_2m"]?.jsonPrimitive?.doubleOrNull?.roundTemperature() ?: error("Missing temperature_2m")
private fun JsonObject.optionalTemperature(): Int? =
    this["apparent_temperature"]?.jsonPrimitive?.doubleOrNull?.roundTemperature()
private fun Double.roundTemperature(): Int = roundToInt().also { require(it in -100..70) }
private fun Double.validTemperature(): Int? = takeIf { it.isFinite() && it in -100.0..70.0 }?.roundToInt()
private fun String.roundTemperature(): Int = requireNotNull(toDoubleOrNull()).roundTemperature()

private fun JsonElement.findPrimitive(name: String): JsonPrimitive? = when (this) {
    is JsonObject -> this[name]?.let { it as? JsonPrimitive } ?: values.firstNotNullOfOrNull { it.findPrimitive(name) }
    is JsonArray -> firstNotNullOfOrNull { it.findPrimitive(name) }
    else -> null
}

private fun JsonElement.findObject(predicate: (JsonObject) -> Boolean): JsonObject? = when (this) {
    is JsonObject -> if (predicate(this)) this else values.firstNotNullOfOrNull { it.findObject(predicate) }
    is JsonArray -> firstNotNullOfOrNull { it.findObject(predicate) }
    else -> null
}

private val CWA_VALUE_KEYS = listOf("Temperature", "ApparentTemperature", "Weather", "ProbabilityOfPrecipitation", "value")

private class ParsedCwaTime(
    val dataTime: LocalDateTime?,
    val startTime: LocalDateTime?,
    val endTime: LocalDateTime?,
    val displayValue: String?,
    val temperatureValue: Int?,
)

private class ParsedCwaElement(
    val timeCount: Int,
    val times: List<ParsedCwaTime>,
) {
    fun dataPointTimeAt(reference: LocalDateTime): ParsedCwaTime? {
        require(timeCount <= 128)
        var bestFuture: ParsedCwaTime? = null
        var bestFutureDt: LocalDateTime? = null
        var bestSameDay: ParsedCwaTime? = null
        var bestSameDayDt: LocalDateTime? = null
        val referenceDate = reference.toLocalDate()
        for (entry in times) {
            val dt = entry.dataTime ?: continue
            if (!dt.isBefore(reference)) {
                if (bestFutureDt == null || dt.isBefore(bestFutureDt)) {
                    bestFuture = entry
                    bestFutureDt = dt
                }
            } else if (bestFuture == null && dt.toLocalDate() == referenceDate) {
                if (bestSameDayDt == null || dt.isAfter(bestSameDayDt)) {
                    bestSameDay = entry
                    bestSameDayDt = dt
                }
            }
        }
        return bestFuture ?: bestSameDay
    }

    fun periodTimeAt(reference: LocalDateTime): ParsedCwaTime? {
        require(timeCount <= 128)
        var bestFuture: ParsedCwaTime? = null
        var bestFutureStart: LocalDateTime? = null
        for (entry in times) {
            val start = entry.startTime ?: continue
            val end = entry.endTime ?: continue
            if (!end.isAfter(start)) continue
            if (!reference.isBefore(start) && reference.isBefore(end)) {
                return entry
            }
            if (!start.isBefore(reference) && (bestFutureStart == null || start.isBefore(bestFutureStart))) {
                bestFuture = entry
                bestFutureStart = start
            }
        }
        return bestFuture
    }

    fun pointTimeAt(reference: LocalDateTime): ParsedCwaTime? =
        dataPointTimeAt(reference) ?: periodTimeAt(reference)

    fun periodValueTimeAt(reference: LocalDateTime): ParsedCwaTime? =
        periodTimeAt(reference) ?: dataPointTimeAt(reference)
}

private class CwaElementIndex(private val elements: JsonArray) {
    private val elementNames = arrayOfNulls<String>(elements.size)
    private val parsed = arrayOfNulls<ParsedCwaElement>(elements.size)
    private val initialized = BooleanArray(elements.size)

    init {
        for (i in 0 until elements.size) {
            val obj = elements[i] as? JsonObject ?: continue
            elementNames[i] = (obj["ElementName"] ?: obj["elementName"])?.jsonPrimitive?.contentOrNull
        }
    }

    fun elementNamed(names: List<String>): ParsedCwaElement? {
        for (i in 0 until elements.size) {
            val name = elementNames[i]
            if (name != null && name in names) {
                if (!initialized[i]) {
                    initialized[i] = true
                    val obj = elements[i] as? JsonObject
                    val array = obj?.timeArray()
                    if (array != null) {
                        val parsedTimes = ArrayList<ParsedCwaTime>(array.size)
                        for (item in array) {
                            val timeObj = item as? JsonObject ?: continue
                            parsedTimes += ParsedCwaTime(
                                dataTime = timeObj.cwaTime("DataTime", "dataTime"),
                                startTime = timeObj.cwaTime("StartTime", "startTime"),
                                endTime = timeObj.cwaTime("EndTime", "endTime"),
                                displayValue = CWA_VALUE_KEYS.firstNotNullOfOrNull { timeObj.findPrimitive(it)?.contentOrNull },
                                temperatureValue = (timeObj.findPrimitive("Temperature") ?: timeObj.findPrimitive("value"))
                                    ?.doubleOrNull?.validTemperature(),
                            )
                        }
                        parsed[i] = ParsedCwaElement(array.size, parsedTimes)
                    }
                }
                return parsed[i]
            }
        }
        return null
    }

    fun valueForPoint(elementNames: List<String>, reference: LocalDateTime): String? =
        elementNamed(elementNames)?.pointTimeAt(reference)?.displayValue

    fun valueForPeriod(elementNames: List<String>, reference: LocalDateTime): String? =
        elementNamed(elementNames)?.periodValueTimeAt(reference)?.displayValue

    fun firstPeriodFor(names: List<String>, reference: LocalDateTime): Pair<LocalDateTime, LocalDateTime>? {
        val time = elementNamed(names)?.periodTimeAt(reference) ?: return null
        val start = time.startTime ?: return null
        val end = time.endTime ?: return null
        return start to end
    }
}

private fun JsonObject.timeArray(): JsonArray? = (this["Time"] ?: this["time"]) as? JsonArray

private fun JsonObject.cwaTime(vararg names: String): LocalDateTime? = names.firstNotNullOfOrNull { name ->
    (this[name] as? JsonPrimitive)?.contentOrNull?.let { value ->
        runCatching { java.time.OffsetDateTime.parse(value).toLocalDateTime() }
            .getOrElse { runCatching { LocalDateTime.parse(value) }.getOrNull() }
    }
}

private fun weatherCodeLabel(code: Int): String = when (code) {
    0 -> "晴朗"
    1, 2 -> "晴時多雲"
    3 -> "陰天"
    45, 48 -> "有霧"
    in 51..57 -> "毛毛雨"
    in 61..67, in 80..82 -> "有雨"
    in 71..77, in 85..86 -> "降雪"
    in 95..99 -> "雷雨"
    else -> "天氣狀況未提供"
}
