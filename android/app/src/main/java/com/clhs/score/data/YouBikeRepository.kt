package com.clhs.score.data

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.withIndex
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import okio.ForwardingSource
import okio.Source
import okio.buffer
import java.io.Reader
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.concurrent.TimeUnit

@Immutable
@Serializable
data class YouBikeStation(val id: String, val name: String, val latitude: Double? = null, val longitude: Double? = null, val district: String = "", val address: String = "") {
    companion object { val SCHOOL = YouBikeStation("500304002", "中壢高中", 24.9621, 121.2112) }
}

@Immutable
data class YouBikeSnapshot(
    val availableBikes: Int,
    val emptyDocks: Int,
    val totalDocks: Int,
    val ordinaryBikes: Int?,
    val electricBikes: Int?,
    val isOperating: Boolean,
    val updatedAt: Instant,
    val fetchedAt: Instant,
) {
    fun isStale(now: Instant): Boolean = Duration.between(updatedAt, now).let {
        it.isNegative || it > Duration.ofMinutes(5)
    }
}

@Immutable
data class YouBikeState(
    val snapshot: YouBikeSnapshot? = null,
    val isRefreshing: Boolean = false,
    val failed: Boolean = false,
    val isManuallyRefreshing: Boolean = false,
)

class YouBikeRepository internal constructor(
    private val useFakeData: Boolean = false,
    private val client: OkHttpClient = PublicNetworkClients.httpClient.newBuilder()
        .callTimeout(15, TimeUnit.SECONDS)
        .build(),
    private val endpoint: HttpUrl = ENDPOINT,
    private val now: () -> Instant = Instant::now,
) {
    private val cacheLock = Any()
    @Volatile
    private var latest = YouBikeState()
    @Volatile
    private var stationStates: Map<String, YouBikeState> = emptyMap()
    private data class StationIndex(val stations: List<YouBikeStation>, val fetchedAt: Instant, val etag: String?)

    private var stationIndex: StationIndex? = null
    private var snapshotEtag: String? = null
    private var snapshotEtagCache: Map<String, YouBikeSnapshot> = emptyMap()

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeStations(stations: Flow<List<YouBikeStation>>, enabled: Flow<Boolean>, refreshes: Flow<Unit>): Flow<Map<String, YouBikeState>> =
        combine(stations, enabled) { selected, active -> selected.distinctBy { it.id } to active }
            .distinctUntilChanged().flatMapLatest { (selected, active) ->
                if (!active || selected.isEmpty()) flowOf(selected.associate { it.id to (stationStates[it.id] ?: YouBikeState()).copy(isRefreshing = false, failed = false) })
                else refreshes.withIndex().flatMapLatest { request ->
                    flow {
                        // The refresh StateFlow's first emission starts the silent poll.
                        var manual = request.index > 0
                        while (true) {
                            emit(selected.associate { it.id to (stationStates[it.id] ?: YouBikeState()).copy(isRefreshing = true, isManuallyRefreshing = manual) })
                            stationStates = try {
                                if (useFakeData) {
                                    val fetchedAt = now()
                                    currentCoroutineContext().ensureActive()
                                    selected.associate { station -> station.id to YouBikeState(fakeYouBikeSnapshot(fetchedAt)) }
                                } else {
                                    val targetIds = selected.mapTo(LinkedHashSet(selected.size)) { it.id }
                                    val parsed = fetchSnapshots(targetIds)
                                    currentCoroutineContext().ensureActive()
                                    selected.associate { station ->
                                        station.id to try {
                                            YouBikeState(requireNotNull(parsed[station.id]).getOrThrow())
                                        } catch (error: Exception) {
                                            if (error is CancellationException) throw error
                                            (stationStates[station.id] ?: YouBikeState()).copy(isRefreshing = false, failed = true)
                                        }
                                    }
                                }
                            } catch (error: Exception) {
                                if (error is CancellationException) throw error
                                selected.associate { it.id to (stationStates[it.id] ?: YouBikeState()).copy(isRefreshing = false, failed = true) }
                            }
                            emit(stationStates)
                            manual = false
                            delay(60_000)
                        }
                    }
                }
            }

    suspend fun searchStations(query: String): List<YouBikeStation> {
        val input = query.trim()
        require(input.length <= 120)
        if (input.isBlank()) return emptyList()
        if (useFakeData) return listOf(YouBikeStation.SCHOOL).filter { it.matches(input) }
        val index = fetchStationIndex()
        return withContext(Dispatchers.Default) {
            val normalizedQuery = input.replace('台', '臺')
            var useExactContains = true
            var normalizeStationTai = false
            for (character in normalizedQuery) {
                if (character == '臺') normalizeStationTai = true
                if (character !in '\u4E00'..'\u9FFF' && character !in '0'..'9') useExactContains = false
            }
            buildList(SEARCH_RESULT_LIMIT) {
                val seenIds = HashSet<String>()
                for (station in index) {
                    currentCoroutineContext().ensureActive()
                    if (station.matchesNormalized(normalizedQuery, useExactContains, normalizeStationTai) && seenIds.add(station.id)) {
                        add(station)
                        if (size >= SEARCH_RESULT_LIMIT) break
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(enabled: Flow<Boolean>, refreshes: Flow<Unit>): Flow<YouBikeState> =
        enabled.distinctUntilChanged().flatMapLatest { active ->
            if (!active) flowOf(latest.copy(isRefreshing = false, failed = false)) else refreshes.flatMapLatest {
                flow {
                    while (true) {
                        emit(latest.copy(isRefreshing = true))
                        latest = try {
                            val snapshot = if (useFakeData) fakeYouBikeSnapshot(now()) else fetch()
                            currentCoroutineContext().ensureActive()
                            YouBikeState(snapshot)
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            latest.copy(isRefreshing = false, failed = true)
                        }
                        emit(latest)
                        delay(60_000)
                    }
                }
            }
        }

    private suspend fun fetch(): YouBikeSnapshot {
        val parsed = fetchSnapshots(SCHOOL_ID_SET)
        return requireNotNull(parsed[YouBikeStation.SCHOOL.id]).getOrThrow()
    }

    private suspend fun fetchSnapshots(targetIds: Set<String>): Map<String, Result<YouBikeSnapshot>?> =
        withContext(Dispatchers.IO) {
            val (etagHeader, cachedSnapshots) = synchronized(cacheLock) {
                val etag = snapshotEtag
                val cache = snapshotEtagCache
                val usableEtag = if (etag != null && targetIds.isNotEmpty() && targetIds.all { it in cache }) etag else null
                usableEtag to cache
            }
            fetchBoundedStream(
                ifNoneMatch = etagHeader,
                onNotModified = { newEtag ->
                    val fetchedAt = now()
                    val reused = targetIds.associateWith { id ->
                        Result.success(cachedSnapshots.getValue(id).copy(fetchedAt = fetchedAt))
                    }
                    synchronized(cacheLock) {
                        if (snapshotEtagCache === cachedSnapshots && snapshotEtag == etagHeader) {
                            snapshotEtag = newEtag ?: etagHeader
                        }
                        refreshMatchingStationIndex(etagHeader, newEtag, fetchedAt)
                    }
                    reused
                },
                onBody = { reader, newEtag ->
                    val parsed = parseYouBikeSnapshots(JsonStreamCursor.fromReader(reader), Instant.EPOCH, targetIds)
                    val fetchedAt = now()
                    val stamped = parsed.mapValues { (_, res) ->
                        res?.map { it.copy(fetchedAt = fetchedAt) }
                    }
                    synchronized(cacheLock) {
                        refreshMatchingStationIndex(newEtag, newEtag, fetchedAt)
                        if (newEtag != null && targetIds.isNotEmpty()) {
                            val successful = buildMap {
                                for ((id, res) in stamped) {
                                    val snap = res?.getOrNull()
                                    if (snap != null) put(id, snap)
                                }
                            }
                            if (successful.size == targetIds.size) {
                                snapshotEtag = newEtag
                                snapshotEtagCache = successful
                            } else {
                                snapshotEtag = null
                                snapshotEtagCache = emptyMap()
                            }
                        } else {
                            snapshotEtag = null
                            snapshotEtagCache = emptyMap()
                        }
                    }
                    stamped
                },
            )
        }

    private suspend fun fetchStationIndex(): List<YouBikeStation> = withContext(Dispatchers.IO) {
        val cached = synchronized(cacheLock) { stationIndex }
        if (cached != null && isWithinSearchTtl(cached.fetchedAt, now())) {
            return@withContext cached.stations
        }
        fetchBoundedStream(
            ifNoneMatch = cached?.etag,
            onNotModified = { newEtag ->
                val fetchedAt = now()
                synchronized(cacheLock) {
                    if (stationIndex === cached && cached != null) {
                        stationIndex = cached.copy(fetchedAt = fetchedAt, etag = newEtag ?: cached.etag)
                    }
                    checkNotNull(stationIndex).stations
                }
            },
            onBody = { reader, newEtag ->
                val stations = parseYouBikeStationIndex(JsonStreamCursor.fromReader(reader))
                val fetchedAt = now()
                synchronized(cacheLock) {
                    if (stationIndex === cached) stationIndex = StationIndex(stations, fetchedAt, newEtag)
                    checkNotNull(stationIndex).stations
                }
            },
        )
    }

    private fun refreshMatchingStationIndex(etag: String?, newEtag: String?, fetchedAt: Instant) {
        val index = stationIndex ?: return
        if (etag != null && index.etag == etag) {
            stationIndex = index.copy(fetchedAt = fetchedAt, etag = newEtag ?: etag)
        }
    }

    private suspend inline fun <T> fetchBoundedStream(
        ifNoneMatch: String?,
        crossinline onNotModified: (newEtag: String?) -> T,
        crossinline onBody: (Reader, newEtag: String?) -> T,
    ): T {
        val requestBuilder = Request.Builder().url(endpoint).get()
        if (ifNoneMatch != null) {
            requestBuilder.header("If-None-Match", ifNoneMatch)
        }
        return client.newCall(requestBuilder.build()).executeCancellable { response ->
            val newEtag = response.header("ETag")?.takeIf { it.isNotBlank() }
            if (response.code == 304 && ifNoneMatch != null) {
                return@executeCancellable onNotModified(newEtag)
            }
            check(response.isSuccessful)
            require(response.body.contentLength() <= MAX_RESPONSE_BYTES)
            val bounded = BoundedSource(response.body.source(), MAX_RESPONSE_BYTES)
            bounded.buffer().inputStream().bufferedReader(Charsets.UTF_8).use { reader ->
                onBody(reader, newEtag)
            }
        }
    }

    private fun isWithinSearchTtl(fetchedAt: Instant?, current: Instant): Boolean =
        fetchedAt != null && Duration.between(fetchedAt, current).let {
            !it.isNegative && it <= SEARCH_CACHE_TTL
        }

    internal companion object {
        const val MAX_RESPONSE_BYTES = 8_388_608L
        private const val SEARCH_RESULT_LIMIT = 40
        private val SEARCH_CACHE_TTL = Duration.ofMinutes(5)
        private val SCHOOL_ID_SET = setOf(YouBikeStation.SCHOOL.id)
        val ENDPOINT = "https://apis.youbike.com.tw/json/station-yb2.json".toHttpUrl()
        val UPDATED_AT_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(ResolverStyle.STRICT)
        val TAIPEI_ZONE: ZoneId = ZoneId.of("Asia/Taipei")
    }
}

private class BoundedSource(
    delegate: Source,
    private val maxBytes: Long,
) : ForwardingSource(delegate) {
    private var totalBytes = 0L

    override fun read(sink: Buffer, byteCount: Long): Long {
        val read = super.read(sink, byteCount)
        if (read > 0L) {
            totalBytes += read
            require(totalBytes <= maxBytes) { "Response exceeded $maxBytes bytes" }
        }
        return read
    }
}

private fun YouBikeStation.matches(query: String): Boolean =
    matchesNormalized(query.replace('台', '臺'))

private fun YouBikeStation.matchesNormalized(normalizedQuery: String): Boolean =
    matchesNormalized(normalizedQuery, useExactContains = false, normalizeStationTai = true)

private fun YouBikeStation.matchesNormalized(
    normalizedQuery: String,
    useExactContains: Boolean,
    normalizeStationTai: Boolean,
): Boolean =
    name.containsNormalized(normalizedQuery, useExactContains, normalizeStationTai) ||
        district.containsNormalized(normalizedQuery, useExactContains, normalizeStationTai) ||
        address.containsNormalized(normalizedQuery, useExactContains, normalizeStationTai)

private fun String.containsNormalized(
    normalizedQuery: String,
    useExactContains: Boolean,
    normalizeStationTai: Boolean,
): Boolean {
    val candidate = if (normalizeStationTai && indexOf('台') >= 0) replace('台', '臺') else this
    return if (useExactContains) candidate.contains(normalizedQuery) else candidate.contains(normalizedQuery, ignoreCase = true)
}

internal fun parseYouBikeSnapshot(
    raw: String,
    fetchedAt: Instant,
    stationId: String = YouBikeStation.SCHOOL.id,
): YouBikeSnapshot {
    val parsed = parseYouBikeSnapshots(JsonStreamCursor.fromString(raw), fetchedAt, setOf(stationId))
    return requireNotNull(parsed[stationId]).getOrThrow()
}

private fun parseYouBikeSnapshots(
    cursor: JsonStreamCursor,
    fetchedAt: Instant,
    targetIds: Set<String>,
): Map<String, Result<YouBikeSnapshot>?> {
    val results = HashMap<String, Result<YouBikeSnapshot>?>(targetIds.size * 2)
    val keyBuf = StringBuilder(32)
    val valBuf = StringBuilder(64)
    val scratch = ScratchStationSnapshot()
    val singleTarget = if (targetIds.size == 1) targetIds.first() else null

    cursor.expectArrayStart()
    var firstElement = true
    while (cursor.hasNextArrayElement(firstElement)) {
        firstElement = false
        if (cursor.peek() != '{'.code) {
            cursor.skipValue(0)
            continue
        }
        scratch.reset()
        cursor.readObject(keyBuf) { key ->
            if (scratch.skipRest) {
                cursor.skipValue(0)
                return@readObject
            }
            when {
                key.contentEquals("station_no") -> {
                    if (cursor.readPrimitiveInto(valBuf)) {
                        val matched = if (singleTarget != null) {
                            if (valBuf.contentEquals(singleTarget)) singleTarget else null
                        } else {
                            targetIds.firstOrNull { valBuf.contentEquals(it) }
                        }
                        if (matched != null) {
                            scratch.matchedId = matched
                        } else {
                            scratch.skipRest = true
                        }
                    } else {
                        scratch.skipRest = true
                    }
                }
                key.contentEquals("parking_spaces") -> {
                    scratch.parkingSpaces = if (cursor.readPrimitiveInto(valBuf)) parseStrictInt(valBuf) ?: INVALID_INT else INVALID_INT
                }
                key.contentEquals("available_spaces") -> {
                    scratch.availableSpaces = if (cursor.readPrimitiveInto(valBuf)) parseStrictInt(valBuf) ?: INVALID_INT else INVALID_INT
                }
                key.contentEquals("empty_spaces") -> {
                    scratch.emptySpaces = if (cursor.readPrimitiveInto(valBuf)) parseStrictInt(valBuf) ?: INVALID_INT else INVALID_INT
                }
                key.contentEquals("status") -> {
                    scratch.status = if (cursor.readPrimitiveInto(valBuf)) parseStrictInt(valBuf) ?: INVALID_INT else INVALID_INT
                }
                key.contentEquals("updated_at") -> {
                    scratch.hasUpdatedAt = cursor.readPrimitiveInto(scratch.updatedAtBuf)
                }
                key.contentEquals("available_spaces_detail") -> {
                    cursor.skipWhitespace()
                    if (cursor.peek() == '{'.code) {
                        var yb2 = MISSING_INT
                        var eyb = MISSING_INT
                        var valid = true
                        cursor.readObject(keyBuf) { detailKey ->
                            when {
                                detailKey.contentEquals("yb2") -> {
                                    yb2 = if (cursor.readPrimitiveInto(valBuf)) parseStrictInt(valBuf) ?: INVALID_INT else INVALID_INT
                                    if (yb2 == INVALID_INT) valid = false
                                }
                                detailKey.contentEquals("eyb") -> {
                                    eyb = if (cursor.readPrimitiveInto(valBuf)) parseStrictInt(valBuf) ?: INVALID_INT else INVALID_INT
                                    if (eyb == INVALID_INT) valid = false
                                }
                                else -> cursor.skipValue(0)
                            }
                        }
                        if (valid && yb2 >= 0 && eyb >= 0) {
                            scratch.yb2 = yb2
                            scratch.eyb = eyb
                            scratch.hasDetail = true
                        } else {
                            scratch.hasDetail = false
                        }
                    } else {
                        cursor.skipValue(0)
                        scratch.hasDetail = false
                    }
                }
                else -> cursor.skipValue(0)
            }
        }

        val id = scratch.matchedId ?: continue
        // A duplicate identity is ambiguous, so only that station becomes unavailable.
        results[id] = if (id in results) null else runCatching { scratch.toSnapshot(fetchedAt) }
    }
    return results
}

private fun parseYouBikeStationIndex(cursor: JsonStreamCursor): List<YouBikeStation> {
    val stations = ArrayList<YouBikeStation>(512)
    val keyBuf = StringBuilder(32)
    val idBuf = StringBuilder(16)
    val nameBuf = StringBuilder(32)
    val districtBuf = StringBuilder(16)
    val addressBuf = StringBuilder(64)

    cursor.expectArrayStart()
    var firstElement = true
    while (cursor.hasNextArrayElement(firstElement)) {
        firstElement = false
        if (cursor.peek() != '{'.code) {
            cursor.skipValue(0)
            continue
        }
        var hasId = false
        var hasName = false
        var hasDistrict = false
        var hasAddress = false
        cursor.readObject(keyBuf) { key ->
            when {
                key.contentEquals("station_no") -> hasId = cursor.readPrimitiveInto(idBuf)
                key.contentEquals("name_tw") -> hasName = cursor.readPrimitiveInto(nameBuf)
                key.contentEquals("district_tw") -> hasDistrict = cursor.readPrimitiveInto(districtBuf)
                key.contentEquals("address_tw") -> hasAddress = cursor.readPrimitiveInto(addressBuf)
                else -> cursor.skipValue(0)
            }
        }
        if (hasId && hasName) {
            stations.add(
                YouBikeStation(
                    id = idBuf.toString(),
                    name = nameBuf.toString(),
                    district = if (hasDistrict) districtBuf.toString() else "",
                    address = if (hasAddress) addressBuf.toString() else "",
                ),
            )
        }
    }
    return stations
}

private const val MISSING_INT = Int.MIN_VALUE
private const val INVALID_INT = Int.MIN_VALUE + 1

private class ScratchStationSnapshot {
    var matchedId: String? = null
    var skipRest: Boolean = false
    var parkingSpaces: Int = MISSING_INT
    var availableSpaces: Int = MISSING_INT
    var emptySpaces: Int = MISSING_INT
    var status: Int = MISSING_INT
    var hasUpdatedAt: Boolean = false
    val updatedAtBuf = StringBuilder(24)
    var hasDetail: Boolean = false
    var yb2: Int = MISSING_INT
    var eyb: Int = MISSING_INT

    fun reset() {
        matchedId = null
        skipRest = false
        parkingSpaces = MISSING_INT
        availableSpaces = MISSING_INT
        emptySpaces = MISSING_INT
        status = MISSING_INT
        hasUpdatedAt = false
        updatedAtBuf.setLength(0)
        hasDetail = false
        yb2 = MISSING_INT
        eyb = MISSING_INT
    }

    fun toSnapshot(fetchedAt: Instant): YouBikeSnapshot {
        require(parkingSpaces >= 0)
        val total = parkingSpaces
        require(availableSpaces in 0..total)
        val bikes = availableSpaces
        require(emptySpaces in 0..total)
        val empty = emptySpaces
        require(status in 1..2)
        val operating = status == 1
        val detailValid = hasDetail &&
            yb2 in 0..bikes &&
            eyb in 0..bikes &&
            yb2.toLong() + eyb == bikes.toLong()
        require(hasUpdatedAt)
        val updatedAt = LocalDateTime.parse(
            updatedAtBuf,
            YouBikeRepository.UPDATED_AT_FORMATTER,
        ).atZone(YouBikeRepository.TAIPEI_ZONE).toInstant()
        return YouBikeSnapshot(
            availableBikes = bikes,
            emptyDocks = empty,
            totalDocks = total,
            ordinaryBikes = if (detailValid) yb2 else null,
            electricBikes = if (detailValid) eyb else null,
            isOperating = operating,
            updatedAt = updatedAt,
            fetchedAt = fetchedAt,
        )
    }
}

private fun parseStrictInt(cs: CharSequence): Int? {
    val len = cs.length
    if (len == 0) return null
    var idx = 0
    var negative = false
    val first = cs[0]
    if (first == '-') {
        negative = true
        idx = 1
    } else if (first == '+') {
        idx = 1
    }
    if (idx >= len) return null
    var limit = -Int.MAX_VALUE
    if (negative) {
        limit = Int.MIN_VALUE
    }
    val multmin = limit / 10
    var result = 0
    while (idx < len) {
        val c = cs[idx++]
        if (c < '0' || c > '9') return null
        val digit = c - '0'
        if (result < multmin) return null
        result *= 10
        if (result < limit + digit) return null
        result -= digit
    }
    return if (negative) result else -result
}

private class JsonStreamCursor private constructor(
    private val reader: Reader?,
    private val text: String?,
) {
    private val buf = CharArray(8_192)
    private var pos = 0
    private var limit = 0
    private var textOffset = 0

    companion object {
        private const val MAX_JSON_DEPTH = 64

        fun fromReader(reader: Reader): JsonStreamCursor = JsonStreamCursor(reader, null)
        fun fromString(text: String): JsonStreamCursor = JsonStreamCursor(null, text)
    }

    private fun refill(): Boolean {
        if (pos < limit) return true
        pos = 0
        if (text != null) {
            val remaining = text.length - textOffset
            if (remaining <= 0) {
                limit = 0
                return false
            }
            val count = minOf(buf.size, remaining)
            text.toCharArray(buf, 0, textOffset, textOffset + count)
            textOffset += count
            limit = count
            return true
        }
        val r = reader ?: return false
        val read = r.read(buf, 0, buf.size)
        if (read <= 0) {
            limit = 0
            return false
        }
        limit = read
        return true
    }

    fun peek(): Int {
        if (pos < limit) return buf[pos].code
        return if (refill()) buf[pos].code else -1
    }

    private fun next(): Int {
        if (pos < limit) return buf[pos++].code
        return if (refill()) buf[pos++].code else -1
    }

    fun skipWhitespace() {
        while (true) {
            while (pos < limit) {
                val c = buf[pos]
                if (c != ' ' && c != '\n' && c != '\r' && c != '\t') return
                pos++
            }
            if (!refill()) return
        }
    }

    fun expectArrayStart() {
        skipWhitespace()
        require(next() == '['.code) { "Expected JSON array" }
    }

    fun hasNextArrayElement(first: Boolean): Boolean {
        skipWhitespace()
        if (first) {
            if (peek() == ']'.code) {
                pos++
                skipWhitespace()
                require(peek() == -1) { "Unexpected trailing JSON content" }
                return false
            }
            return true
        }
        val sep = next()
        if (sep == ']'.code) {
            skipWhitespace()
            require(peek() == -1) { "Unexpected trailing JSON content" }
            return false
        }
        require(sep == ','.code) { "Expected ',' or ']' in JSON array" }
        skipWhitespace()
        require(peek() != ']'.code) { "Trailing comma in JSON array" }
        return true
    }

    inline fun readObject(keyBuf: StringBuilder, onField: (CharSequence) -> Unit) {
        skipWhitespace()
        require(nextCharCode() == '{'.code) { "Expected JSON object" }
        skipWhitespace()
        if (peek() == '}'.code) {
            consumePeeked()
            return
        }
        while (true) {
            skipWhitespace()
            readStringInto(keyBuf)
            skipWhitespace()
            require(nextCharCode() == ':'.code) { "Expected ':' in JSON object" }
            onField(keyBuf)
            skipWhitespace()
            val sep = nextCharCode()
            if (sep == '}'.code) return
            require(sep == ','.code) { "Expected ',' or '}' in JSON object" }
            skipWhitespace()
            require(peek() != '}'.code) { "Trailing comma in JSON object" }
        }
    }

    fun nextCharCode(): Int = next()

    fun consumePeeked() {
        pos++
    }

    fun readStringInto(sb: StringBuilder?) {
        sb?.setLength(0)
        skipWhitespace()
        require(next() == '"'.code) { "Expected JSON string" }
        while (true) {
            if (pos >= limit && !refill()) {
                throw IllegalArgumentException("Unterminated JSON string")
            }
            var i = pos
            val lim = limit
            while (i < lim) {
                val ch = buf[i]
                if (ch == '"') {
                    if (sb != null && i > pos) sb.appendRange(buf, pos, i)
                    pos = i + 1
                    return
                }
                if (ch == '\\') {
                    if (sb != null && i > pos) sb.appendRange(buf, pos, i)
                    pos = i + 1
                    val escaped = readEscapeChar()
                    sb?.append(escaped)
                    break
                }
                require(ch >= ' ') { "Unescaped control character in JSON string" }
                i++
            }
            if (i == lim) {
                if (sb != null && lim > pos) sb.appendRange(buf, pos, lim)
                pos = lim
            }
        }
    }

    private fun skipString() = readStringInto(null)

    private fun readEscapeChar(): Char {
        return when (val esc = next()) {
            '"'.code -> '"'
            '\\'.code -> '\\'
            '/'.code -> '/'
            'b'.code -> '\b'
            'f'.code -> '\u000C'
            'n'.code -> '\n'
            'r'.code -> '\r'
            't'.code -> '\t'
            'u'.code -> {
                var code = 0
                repeat(4) {
                    val d = next()
                    val hex = when (d) {
                        in '0'.code..'9'.code -> d - '0'.code
                        in 'a'.code..'f'.code -> d - 'a'.code + 10
                        in 'A'.code..'F'.code -> d - 'A'.code + 10
                        else -> throw IllegalArgumentException("Invalid unicode escape in JSON string")
                    }
                    code = (code shl 4) or hex
                }
                code.toChar()
            }
            else -> throw IllegalArgumentException("Invalid escape in JSON string: $esc")
        }
    }

    fun readPrimitiveInto(sb: StringBuilder): Boolean {
        skipWhitespace()
        return when (peek()) {
            '"'.code -> {
                readStringInto(sb)
                true
            }
            '-'.code, in '0'.code..'9'.code -> {
                sb.setLength(0)
                readNumberInto(sb)
                true
            }
            't'.code -> {
                expectLiteral("true")
                sb.setLength(0)
                sb.append("true")
                true
            }
            'f'.code -> {
                expectLiteral("false")
                sb.setLength(0)
                sb.append("false")
                true
            }
            'n'.code -> {
                expectLiteral("null")
                false
            }
            '{'.code, '['.code -> {
                skipValue(0)
                false
            }
            else -> throw IllegalArgumentException("Unexpected JSON token")
        }
    }

    fun skipValue(depth: Int) {
        require(depth < MAX_JSON_DEPTH) { "JSON nesting depth exceeded $MAX_JSON_DEPTH" }
        skipWhitespace()
        when (peek()) {
            '{'.code -> {
                pos++
                skipWhitespace()
                if (peek() == '}'.code) {
                    pos++
                    return
                }
                while (true) {
                    skipWhitespace()
                    skipString()
                    skipWhitespace()
                    require(next() == ':'.code) { "Expected ':' in JSON object" }
                    skipValue(depth + 1)
                    skipWhitespace()
                    val sep = next()
                    if (sep == '}'.code) return
                    require(sep == ','.code) { "Expected ',' or '}' in JSON object" }
                    skipWhitespace()
                    require(peek() != '}'.code) { "Trailing comma in JSON object" }
                }
            }
            '['.code -> {
                pos++
                skipWhitespace()
                if (peek() == ']'.code) {
                    pos++
                    return
                }
                while (true) {
                    skipValue(depth + 1)
                    skipWhitespace()
                    val sep = next()
                    if (sep == ']'.code) return
                    require(sep == ','.code) { "Expected ',' or ']' in JSON array" }
                    skipWhitespace()
                    require(peek() != ']'.code) { "Trailing comma in JSON array" }
                }
            }
            '"'.code -> skipString()
            't'.code -> expectLiteral("true")
            'f'.code -> expectLiteral("false")
            'n'.code -> expectLiteral("null")
            '-'.code, in '0'.code..'9'.code -> readNumberInto(null)
            else -> throw IllegalArgumentException("Unexpected JSON token")
        }
    }

    private fun readNumberInto(sb: StringBuilder?) {
        if (peek() == '-'.code) {
            pos++
            sb?.append('-')
        }
        val first = next()
        if (first == '0'.code) {
            sb?.append('0')
            require(peek() !in '0'.code..'9'.code) { "Leading zero in JSON number" }
        } else if (first in '1'.code..'9'.code) {
            sb?.append(first.toChar())
            consumeDigits(sb)
        } else {
            throw IllegalArgumentException("Invalid JSON number")
        }
        if (peek() == '.'.code) {
            pos++
            sb?.append('.')
            val fracFirst = next()
            require(fracFirst in '0'.code..'9'.code) { "Invalid fraction in JSON number" }
            sb?.append(fracFirst.toChar())
            consumeDigits(sb)
        }
        val exp = peek()
        if (exp == 'e'.code || exp == 'E'.code) {
            pos++
            sb?.append(exp.toChar())
            val sign = peek()
            if (sign == '+'.code || sign == '-'.code) {
                pos++
                sb?.append(sign.toChar())
            }
            val expFirst = next()
            require(expFirst in '0'.code..'9'.code) { "Invalid exponent in JSON number" }
            sb?.append(expFirst.toChar())
            consumeDigits(sb)
        }
    }

    private fun consumeDigits(sb: StringBuilder?) {
        while (true) {
            if (pos >= limit && !refill()) return
            var i = pos
            val lim = limit
            while (i < lim) {
                val c = buf[i]
                if (c < '0' || c > '9') {
                    if (sb != null && i > pos) sb.appendRange(buf, pos, i)
                    pos = i
                    return
                }
                i++
            }
            if (sb != null && lim > pos) sb.appendRange(buf, pos, lim)
            pos = lim
        }
    }

    private fun expectLiteral(literal: String) {
        for (i in 0 until literal.length) {
            require(next() == literal[i].code) { "Expected '$literal' in JSON" }
        }
    }
}
