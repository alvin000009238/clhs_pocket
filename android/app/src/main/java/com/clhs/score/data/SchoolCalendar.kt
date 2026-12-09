package com.clhs.score.data

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap

const val SCHOOL_CALENDAR_ICS_URL =
    "https://calendar.google.com/calendar/ical/document%40clhs.tyc.edu.tw/public/basic.ics"
const val SCHOOL_CALENDAR_WEB_URL =
    "https://calendar.google.com/calendar/u/0/r?cid=document@clhs.tyc.edu.tw"
const val SCHOOL_CALENDAR_SEARCH_MAX_LENGTH = 100

@Immutable
data class SchoolCalendarEvent(
    val id: String,
    val title: String,
    val start: LocalDateTime,
    val endExclusive: LocalDateTime,
    val isAllDay: Boolean,
    val location: String? = null,
)

@Immutable
data class SchoolCalendarFeed(
    val events: List<SchoolCalendarEvent>,
    val skippedRecurringEvents: Int = 0,
)

@Immutable
data class SchoolCalendarSnapshot(
    val feed: SchoolCalendarFeed,
    val fetchedAt: Instant,
)

class NetworkSchoolCalendarRepository(
    cacheDirectory: File,
    private val client: OkHttpClient = PublicNetworkClients.httpClient.newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(true)
        .followSslRedirects(true)
        .build(),
    private val feedUrl: String = SCHOOL_CALENDAR_ICS_URL,
    private val nowProvider: () -> Instant = Instant::now,
) {
    private val cache = LatestCacheFile(cacheDirectory, CACHE_FILE_NAME)
    private val cacheFile = cache.file
    private val cacheKey by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { cacheFile.canonicalPath }
    private var decodedFeed: DecodedFeed? = null

    suspend fun loadCached(): SchoolCalendarSnapshot? = withContext(Dispatchers.IO) {
        readCache()
    }

    suspend fun load(forceRefresh: Boolean): SchoolCalendarSnapshot =
        loadInternal(forceRefresh = forceRefresh, onCached = {}, onFetching = {})

    internal suspend fun loadForCoordinator(
        onCached: suspend (SchoolCalendarSnapshot) -> Unit,
        onFetching: suspend () -> Unit,
    ): SchoolCalendarSnapshot = loadInternal(
        forceRefresh = false,
        onCached = onCached,
        onFetching = onFetching,
    )

    private suspend fun loadInternal(
        forceRefresh: Boolean,
        onCached: suspend (SchoolCalendarSnapshot) -> Unit,
        onFetching: suspend () -> Unit,
    ): SchoolCalendarSnapshot {
        val now = nowProvider()
        val cached = runInterruptibleHttp { readCache() }
        if (cached != null) {
            onCached(cached)
        }
        if (!forceRefresh && cached != null &&
            Duration.between(cached.fetchedAt, now).let { !it.isNegative && it <= CACHE_MAX_AGE }
        ) {
            return cached
        }
        val fetchMutex = fetchMutexes.getOrPut("$cacheKey|$feedUrl") { Mutex() }
        return fetchMutex.withLock {
            val freshCheckNow = nowProvider()
            val refreshedCache = runInterruptibleHttp { readCache() }
            if (!forceRefresh && refreshedCache != null &&
                Duration.between(refreshedCache.fetchedAt, freshCheckNow).let { !it.isNegative && it <= CACHE_MAX_AGE }
            ) {
                onCached(refreshedCache)
                return@withLock refreshedCache
            }
            onFetching()
            val cacheGeneration = cache.beginWrite()
            val requestContext = currentCoroutineContext()

            val request = Request.Builder().url(feedUrl).get().build()
            withContext(Dispatchers.IO) {
                client.newCall(request).executeCancellable { response ->
                    currentCoroutineContext().ensureActive()
                    if (!response.isSuccessful) {
                        throw IOException("Calendar request failed with HTTP ${response.code}")
                    }
                    val body = response.body
                    if (body.contentLength() > MAX_FEED_BYTES) {
                        throw IOException("Calendar response is too large")
                    }
                    val bytes = readLimited(body.source())
                    val sourceText = bytes.toString(Charsets.UTF_8)
                    val feed = decodeFeed(sourceText)
                    currentCoroutineContext().ensureActive()
                    val committed = cache.commit(bytes, freshCheckNow.toEpochMilli(), cacheGeneration, requestContext)
                    val snapshot = SchoolCalendarSnapshot(feed = feed, fetchedAt = freshCheckNow)
                    if (committed && cacheFile.isFile) {
                        snapshotMemoryCache[cacheKey] = CachedSnapshotEntry(
                            raw = sourceText,
                            lastModified = cacheFile.lastModified(),
                            snapshot = snapshot,
                        )
                    }
                    snapshot
                }
            }
        }
    }

    private fun readCache(): SchoolCalendarSnapshot? {
        if (!cacheFile.isFile) {
            snapshotMemoryCache.remove(cacheKey)
            return null
        }
        val len = cacheFile.length()
        if (len !in 1..MAX_FEED_BYTES) {
            snapshotMemoryCache.remove(cacheKey)
            return null
        }
        val mod = cacheFile.lastModified()
        return runCatching {
            val raw = cacheFile.readText(Charsets.UTF_8)
            snapshotMemoryCache[cacheKey]?.takeIf { it.lastModified == mod && it.raw == raw }?.let {
                return it.snapshot
            }
            val snapshot = SchoolCalendarSnapshot(
                feed = decodeFeed(raw),
                fetchedAt = Instant.ofEpochMilli(mod),
            )
            snapshotMemoryCache[cacheKey] = CachedSnapshotEntry(raw, mod, snapshot)
            snapshot
        }.getOrNull()
    }

    @Synchronized
    private fun decodeFeed(source: String): SchoolCalendarFeed {
        decodedFeed?.takeIf { it.source == source }?.let { return it.feed }
        return SchoolCalendarIcsParser.parse(source).also { decodedFeed = DecodedFeed(source, it) }
    }

    private data class DecodedFeed(val source: String, val feed: SchoolCalendarFeed)

    private fun readLimited(source: okio.BufferedSource): ByteArray {
        val buffer = Buffer()
        var total = 0L
        while (total <= MAX_FEED_BYTES) {
            val read = source.read(buffer, minOf(8_192L, MAX_FEED_BYTES + 1L - total))
            if (read == -1L) break
            total += read
        }
        if (total > MAX_FEED_BYTES) throw IOException("Calendar response is too large")
        return buffer.readByteArray()
    }

    private data class CachedSnapshotEntry(
        val raw: String,
        val lastModified: Long,
        val snapshot: SchoolCalendarSnapshot,
    )

    private companion object {
        const val CACHE_FILE_NAME = "school-calendar.ics"
        const val MAX_FEED_BYTES = 5L * 1024 * 1024
        val CACHE_MAX_AGE: Duration = Duration.ofHours(6)
        val snapshotMemoryCache = ConcurrentHashMap<String, CachedSnapshotEntry>()
        val fetchMutexes = ConcurrentHashMap<String, Mutex>()
    }
}

internal object SchoolCalendarIcsParser {
    private val schoolZone: ZoneId = ZoneId.of("Asia/Taipei")

    fun parse(source: String): SchoolCalendarFeed {
        val len = source.length
        var pos = if (len > 0 && source[0] == '\uFEFF') 1 else 0
        val unfoldBuf = StringBuilder(256)
        val zoneCache = HashMap<String, ZoneId>(4)
        var calendarZone = schoolZone

        var foundCalendar = false
        var inCalendar = false
        var inEvent = false
        var nestedDepth = 0
        var skippedRecurring = 0
        val events = ArrayList<SchoolCalendarEvent>(64)
        val seenIds = HashSet<String>(64)
        val scratch = EventBuilder()

        while (pos < len) {
            val lineStart = pos
            while (pos < len && source[pos] != '\n' && source[pos] != '\r') {
                pos++
            }
            var lineEnd = pos
            pos = advanceNewline(source, pos, len)

            val lineSeq: CharSequence
            val sIdx: Int
            val eIdx: Int
            if (pos < len && (source[pos] == ' ' || source[pos] == '\t')) {
                unfoldBuf.setLength(0)
                unfoldBuf.append(source, lineStart, lineEnd)
                while (pos < len && (source[pos] == ' ' || source[pos] == '\t')) {
                    pos++ // consume single folding whitespace per RFC 5545 Section 3.1
                    val contStart = pos
                    while (pos < len && source[pos] != '\n' && source[pos] != '\r') {
                        pos++
                    }
                    unfoldBuf.append(source, contStart, pos)
                    pos = advanceNewline(source, pos, len)
                }
                lineSeq = unfoldBuf
                sIdx = 0
                eIdx = unfoldBuf.length
            } else {
                lineSeq = source
                sIdx = lineStart
                eIdx = lineEnd
            }

            if (sIdx >= eIdx) continue

            val nameEnd = findNameEnd(lineSeq, sIdx, eIdx)
            if (nameEnd <= sIdx) continue
            val colonIdx = findValueColon(lineSeq, nameEnd, eIdx)
            if (colonIdx < 0) continue

            val valStart = colonIdx + 1
            val valEnd = eIdx

            if (!inCalendar) {
                if (!foundCalendar &&
                    equalsAsciiIgnoreCase(lineSeq, sIdx, nameEnd, "BEGIN") &&
                    equalsAsciiIgnoreCase(lineSeq, valStart, valEnd, "VCALENDAR")
                ) {
                    foundCalendar = true
                    inCalendar = true
                }
                continue
            }

            if (equalsAsciiIgnoreCase(lineSeq, sIdx, nameEnd, "BEGIN")) {
                if (!inEvent && nestedDepth == 0 && equalsAsciiIgnoreCase(lineSeq, valStart, valEnd, "VEVENT")) {
                    scratch.reset()
                    inEvent = true
                } else {
                    nestedDepth++
                }
                continue
            }

            if (equalsAsciiIgnoreCase(lineSeq, sIdx, nameEnd, "END")) {
                if (nestedDepth > 0) {
                    nestedDepth--
                } else if (inEvent && equalsAsciiIgnoreCase(lineSeq, valStart, valEnd, "VEVENT")) {
                    inEvent = false
                    if (scratch.isRecurring) {
                        skippedRecurring++
                    } else {
                        scratch.buildOrNull()?.let { event ->
                            if (seenIds.add(event.id)) {
                                events.add(event)
                            }
                        }
                    }
                } else if (!inEvent && equalsAsciiIgnoreCase(lineSeq, valStart, valEnd, "VCALENDAR")) {
                    inCalendar = false
                    break
                } else {
                    throw IOException("Invalid calendar data")
                }
                continue
            }

            if (!inEvent) {
                if (nestedDepth == 0 && equalsAsciiIgnoreCase(lineSeq, sIdx, nameEnd, "X-WR-TIMEZONE")) {
                    val tz = unescapeIcsText(lineSeq, valStart, valEnd).trim()
                    if (tz.isNotEmpty()) {
                        calendarZone = resolveZoneId(tz, zoneCache) ?: schoolZone
                    }
                }
                continue
            }

            if (nestedDepth > 0) continue

            when {
                equalsAsciiIgnoreCase(lineSeq, sIdx, nameEnd, "RRULE") ||
                    equalsAsciiIgnoreCase(lineSeq, sIdx, nameEnd, "EXRULE") ||
                    equalsAsciiIgnoreCase(lineSeq, sIdx, nameEnd, "RDATE") ||
                    equalsAsciiIgnoreCase(lineSeq, sIdx, nameEnd, "EXDATE") -> {
                    scratch.isRecurring = true
                }
                equalsAsciiIgnoreCase(lineSeq, sIdx, nameEnd, "STATUS") -> {
                    if (equalsAsciiIgnoreCase(lineSeq, valStart, valEnd, "CANCELLED")) {
                        scratch.isCancelled = true
                    }
                }
                equalsAsciiIgnoreCase(lineSeq, sIdx, nameEnd, "UID") -> {
                    scratch.uid = unescapeIcsText(lineSeq, valStart, valEnd)
                }
                equalsAsciiIgnoreCase(lineSeq, sIdx, nameEnd, "SUMMARY") -> {
                    scratch.summary = unescapeIcsText(lineSeq, valStart, valEnd)
                }
                equalsAsciiIgnoreCase(lineSeq, sIdx, nameEnd, "LOCATION") -> {
                    scratch.location = unescapeIcsText(lineSeq, valStart, valEnd)
                }
                equalsAsciiIgnoreCase(lineSeq, sIdx, nameEnd, "DTSTART") -> {
                    scratch.start = parseIcsDateTime(lineSeq, nameEnd, colonIdx, valStart, valEnd, calendarZone, zoneCache)
                }
                equalsAsciiIgnoreCase(lineSeq, sIdx, nameEnd, "DTEND") -> {
                    scratch.end = parseIcsDateTime(lineSeq, nameEnd, colonIdx, valStart, valEnd, calendarZone, zoneCache)
                }
                equalsAsciiIgnoreCase(lineSeq, sIdx, nameEnd, "DURATION") -> {
                    scratch.duration = parseIcsDuration(lineSeq, valStart, valEnd)
                }
            }
        }

        if (!foundCalendar || inCalendar || inEvent || nestedDepth != 0) {
            throw IOException("Invalid calendar data")
        }

        events.sortBy(SchoolCalendarEvent::start)
        return SchoolCalendarFeed(
            events = events,
            skippedRecurringEvents = skippedRecurring,
        )
    }

    private fun advanceNewline(source: String, pos: Int, len: Int): Int {
        if (pos >= len) return pos
        return if (source[pos] == '\r' && pos + 1 < len && source[pos + 1] == '\n') {
            pos + 2
        } else {
            pos + 1
        }
    }

    private fun findNameEnd(seq: CharSequence, start: Int, end: Int): Int {
        var i = start
        while (i < end) {
            val c = seq[i]
            if (c == ':' || c == ';') return i
            i++
        }
        return -1
    }

    private fun findValueColon(seq: CharSequence, from: Int, end: Int): Int {
        if (from < 0 || from >= end) return -1
        if (seq[from] == ':') return from
        var i = from + 1
        var inQuotes = false
        while (i < end) {
            val c = seq[i]
            if (c == '"') {
                inQuotes = !inQuotes
            } else if (c == ':' && !inQuotes) {
                return i
            }
            i++
        }
        return -1
    }

    private fun parseIcsDateTime(
        seq: CharSequence,
        nameEnd: Int,
        colonIdx: Int,
        valStart: Int,
        valEnd: Int,
        defaultZone: ZoneId,
        zoneCache: HashMap<String, ZoneId>,
    ): ParsedDateTime? {
        var isValueDate = false
        var tzid: String? = null
        if (nameEnd < colonIdx) {
            var pStart = nameEnd + 1
            var inQuotes = false
            var i = pStart
            while (i <= colonIdx) {
                val c = if (i < colonIdx) seq[i] else ';'
                if (c == '"' && i < colonIdx) {
                    inQuotes = !inQuotes
                } else if (c == ';' && !inQuotes) {
                    val eqIdx = indexOfChar(seq, '=', pStart, i)
                    if (eqIdx > pStart) {
                        if (equalsAsciiIgnoreCase(seq, pStart, eqIdx, "VALUE")) {
                            isValueDate = equalsAsciiIgnoreCase(seq, eqIdx + 1, i, "DATE")
                        } else if (equalsAsciiIgnoreCase(seq, pStart, eqIdx, "TZID")) {
                            var vs = eqIdx + 1
                            var ve = i
                            if (ve - vs >= 2 && seq[vs] == '"' && seq[ve - 1] == '"') {
                                vs++
                                ve--
                            }
                            if (ve > vs) tzid = seq.subSequence(vs, ve).toString()
                        }
                    }
                    pStart = i + 1
                }
                i++
            }
        }

        var vs = valStart
        var ve = valEnd
        while (vs < ve && seq[vs] <= ' ') vs++
        while (ve > vs && seq[ve - 1] <= ' ') ve--
        val vLen = ve - vs
        if (vLen < 8) return null

        val year = parseDigits(seq, vs, 4) ?: return null
        val month = parseDigits(seq, vs + 4, 2) ?: return null
        val day = parseDigits(seq, vs + 6, 2) ?: return null

        if (vLen == 8) {
            val date = runCatching { LocalDate.of(year, month, day) }.getOrNull() ?: return null
            return ParsedDateTime(date.atStartOfDay(schoolZone), isAllDay = true)
        }

        if (vLen < 15 || (seq[vs + 8] != 'T' && seq[vs + 8] != 't')) return null
        val hour = parseDigits(seq, vs + 9, 2) ?: return null
        val minute = parseDigits(seq, vs + 11, 2) ?: return null
        val second = parseDigits(seq, vs + 13, 2) ?: return null
        val ldt = runCatching { LocalDateTime.of(year, month, day, hour, minute, second) }.getOrNull() ?: return null

        val isUtc = vLen >= 16 && (seq[vs + 15] == 'Z' || seq[vs + 15] == 'z')
        val zone = when {
            isUtc -> ZoneOffset.UTC
            tzid != null -> resolveZoneId(tzid, zoneCache) ?: return null
            else -> defaultZone
        }
        return ParsedDateTime(ldt.atZone(zone), isAllDay = isValueDate)
    }

    private fun resolveZoneId(
        tzid: String,
        cache: HashMap<String, ZoneId>,
    ): ZoneId? {
        cache[tzid]?.let { return it }
        val resolved = runCatching { ZoneId.of(tzid) }.getOrNull()
            ?: runCatching { ZoneId.of(tzid, ZoneId.SHORT_IDS) }.getOrNull()
            ?: return null
        cache[tzid] = resolved
        return resolved
    }

    private fun parseIcsDuration(seq: CharSequence, start: Int, end: Int): CalendarDuration? {
        var i = start
        while (i < end && seq[i] <= ' ') i++
        var lim = end
        while (lim > i && seq[lim - 1] <= ' ') lim--
        if (i >= lim) return null

        var sign = 1L
        when (seq[i]) {
            '+' -> i++
            '-' -> {
                sign = -1L
                i++
            }
        }
        if (i >= lim || (seq[i] != 'P' && seq[i] != 'p')) return null
        i++
        if (i >= lim) return null

        var days = 0L
        var seconds = 0L
        var inTime = false
        var hasComponent = false
        while (i < lim) {
            val c = seq[i]
            if (c == 'T' || c == 't') {
                if (inTime) return null
                inTime = true
                i++
                continue
            }
            if (c < '0' || c > '9') return null
            var num = 0L
            while (i < lim && seq[i] in '0'..'9') {
                num = num * 10L + (seq[i] - '0')
                i++
            }
            if (i >= lim) return null
            val unit = seq[i++]
            when {
                !inTime && (unit == 'W' || unit == 'w') -> days += num * 7
                !inTime && (unit == 'D' || unit == 'd') -> days += num
                inTime && (unit == 'H' || unit == 'h') -> seconds += num * 3_600
                inTime && (unit == 'M' || unit == 'm') -> seconds += num * 60
                inTime && (unit == 'S' || unit == 's') -> seconds += num
                else -> return null
            }
            hasComponent = true
        }
        return if (hasComponent) CalendarDuration(sign * days, sign * seconds) else null
    }

    private fun unescapeIcsText(seq: CharSequence, start: Int, end: Int): String {
        val backslashIdx = indexOfChar(seq, '\\', start, end)
        if (backslashIdx < 0) {
            return seq.subSequence(start, end).toString()
        }
        val sb = StringBuilder(end - start)
        var cursor = start
        var i = backslashIdx
        while (i < end) {
            if (seq[i] == '\\' && i + 1 < end) {
                if (i > cursor) sb.append(seq, cursor, i)
                when (val next = seq[i + 1]) {
                    'n', 'N' -> sb.append('\n')
                    '\\', ',', ';' -> sb.append(next)
                    else -> sb.append(next)
                }
                i += 2
                cursor = i
            } else {
                i++
            }
        }
        if (cursor < end) sb.append(seq, cursor, end)
        return sb.toString()
    }

    private fun indexOfChar(seq: CharSequence, target: Char, start: Int, end: Int): Int {
        for (i in start until end) {
            if (seq[i] == target) return i
        }
        return -1
    }

    private fun parseDigits(seq: CharSequence, start: Int, count: Int): Int? {
        var value = 0
        for (i in start until start + count) {
            val c = seq[i]
            if (c < '0' || c > '9') return null
            value = value * 10 + (c - '0')
        }
        return value
    }

    private fun equalsAsciiIgnoreCase(seq: CharSequence, start: Int, end: Int, target: String): Boolean {
        if (end - start != target.length) return false
        for (i in 0 until target.length) {
            val a = seq[start + i]
            val b = target[i]
            if (a != b && !(a in 'a'..'z' && a.code - 32 == b.code)) return false
        }
        return true
    }

    private data class ParsedDateTime(val zoned: java.time.ZonedDateTime, val isAllDay: Boolean) {
        val dateTime: LocalDateTime get() = zoned.withZoneSameInstant(schoolZone).toLocalDateTime()
    }

    private data class CalendarDuration(val days: Long, val seconds: Long)

    private class EventBuilder {
        var isRecurring = false
        var isCancelled = false
        var uid: String? = null
        var summary: String? = null
        var location: String? = null
        var start: ParsedDateTime? = null
        var end: ParsedDateTime? = null
        var duration: CalendarDuration? = null

        fun reset() {
            isRecurring = false
            isCancelled = false
            uid = null
            summary = null
            location = null
            start = null
            end = null
            duration = null
        }

        fun buildOrNull(): SchoolCalendarEvent? {
            if (isCancelled) return null
            val startValue = start ?: return null
            val isAllDay = startValue.isAllDay
            val startTime = startValue.dateTime
            val parsedEnd = end?.dateTime
            val durationEnd = if (parsedEnd == null) duration?.let {
                runCatching {
                    startValue.zoned.plusDays(it.days).plusSeconds(it.seconds)
                        .withZoneSameInstant(schoolZone).toLocalDateTime()
                }.getOrNull()
            } else null
            val defaultEnd = if (isAllDay) startTime.plusDays(1) else startTime
            val endExclusive = (parsedEnd ?: durationEnd)?.takeIf { !it.isBefore(startTime) } ?: defaultEnd
            val title = summary?.takeIf(String::isNotBlank) ?: "未命名活動"
            return SchoolCalendarEvent(
                id = uid?.takeIf(String::isNotBlank) ?: "$startTime-$title",
                title = title,
                start = startTime,
                endExclusive = endExclusive,
                isAllDay = isAllDay,
                location = location?.takeIf(String::isNotBlank),
            )
        }
    }
}
