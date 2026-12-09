package com.clhs.score.data

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.net.URI
import java.time.Instant
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

const val SCHOOL_ANNOUNCEMENTS_WEB_URL = "https://www.clhs.tyc.edu.tw/ischool/publish_page/0/"
const val SCHOOL_ANNOUNCEMENT_SEARCH_MAX_LENGTH = 100

@Immutable
data class SchoolAnnouncement(
    val id: String,
    val title: String,
    val date: String,
    val category: String,
    val unit: String,
    val issuer: String,
    val isPinned: Boolean,
    val contentType: String,
    val externalUrl: String? = null,
)

@Immutable
data class AnnouncementUnit(
    val id: String,
    val name: String,
)

@Immutable
data class AnnouncementCategory(val id: String, val name: String)

@Immutable
data class AnnouncementFilterOptions(
    val units: List<AnnouncementUnit> = defaultAnnouncementUnits(),
    val categories: List<AnnouncementCategory> = listOf(AnnouncementCategory(ALL_UNITS_ID, "全部")),
)

@Immutable
data class SchoolAnnouncementPage(
    val announcements: List<SchoolAnnouncement>,
    val pageIndex: Int,
    val totalPages: Int,
    val fetchedAt: Instant,
)

@Immutable
data class SchoolAnnouncementImage(
    val url: String,
    val description: String,
    val canPreview: Boolean,
)

@Immutable
data class SchoolAnnouncementAttachment(
    val name: String,
    val sizeBytes: Long?,
    val url: String,
)

@Immutable
data class SchoolAnnouncementDetail(
    val id: String,
    val title: String,
    val date: String,
    val category: String,
    val unit: String,
    val issuer: String,
    val htmlContent: String,
    val images: List<SchoolAnnouncementImage>,
    val attachments: List<SchoolAnnouncementAttachment>,
    val officialUrl: String,
    val isExternal: Boolean = false,
    val externalUrl: String? = null,
    val containsTables: Boolean = false,
    val isSummaryOnly: Boolean = false,
) {
    internal val marksReadOnDisplay: Boolean get() = !isExternal && !isSummaryOnly
}

interface SchoolAnnouncementsRepository {
    suspend fun loadCached(): SchoolAnnouncementPage?
    suspend fun loadPage(
        pageIndex: Int,
        keyword: String = "",
        unitId: String = ALL_UNITS_ID,
        categoryId: String = ALL_UNITS_ID,
    ): SchoolAnnouncementPage
    suspend fun loadCachedFilterOptions(): AnnouncementFilterOptions
    suspend fun loadFilterOptions(): AnnouncementFilterOptions
    suspend fun loadDetail(id: String, categoryHint: String = ""): SchoolAnnouncementDetail
}

internal fun schoolAnnouncementsRepository(
    cacheDirectory: File,
    useFakeData: Boolean,
    readRepository: AnnouncementReadRepository? = null,
    loadBookmark: suspend (String) -> AnnouncementBookmark? = { null },
): SchoolAnnouncementsRepository = if (useFakeData) {
    FakeSchoolAnnouncementsRepository(readRepository, loadBookmark)
} else {
    NetworkSchoolAnnouncementsRepository(cacheDirectory, readRepository = readRepository)
}

class NetworkSchoolAnnouncementsRepository(
    cacheDirectory: File,
    private val client: OkHttpClient = PublicNetworkClients.httpClient.newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false)
        .build(),
    private val baseUrl: HttpUrl = SCHOOL_BASE_URL,
    private val nowProvider: () -> Instant = Instant::now,
    private val readRepository: AnnouncementReadRepository? = null,
) : SchoolAnnouncementsRepository {
    private val cache = LatestCacheFile(cacheDirectory, CACHE_FILE_NAME)
    private val cacheFile = cache.file
    private val cacheKey by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { cacheFile.canonicalPath }
    private val unitsCache = LatestCacheFile(cacheDirectory, UNITS_CACHE_FILE_NAME)
    private val unitsCacheFile = unitsCache.file
    private val unitsCacheKey by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { unitsCacheFile.canonicalPath }

    override suspend fun loadCached(): SchoolAnnouncementPage? = withContext(Dispatchers.IO) {
        readCache()?.also { readRepository?.discoverForDisplay(it.announcements) }
    }

    override suspend fun loadPage(
        pageIndex: Int,
        keyword: String,
        unitId: String,
        categoryId: String,
    ): SchoolAnnouncementPage {
        require(pageIndex >= 0) { "pageIndex must not be negative" }
        val normalizedKeyword = keyword.trim()
        require(normalizedKeyword.length <= SCHOOL_ANNOUNCEMENT_SEARCH_MAX_LENGTH) {
            "keyword is too long"
        }
        require(ANNOUNCEMENT_UNIT_ID_REGEX.matches(unitId)) { "Invalid announcement unit" }
        require(ANNOUNCEMENT_UNIT_ID_REGEX.matches(categoryId)) { "Invalid announcement category" }
        val cacheGeneration = if (
            pageIndex == 0 && normalizedKeyword.isEmpty() && unitId == ALL_UNITS_ID && categoryId == ALL_UNITS_ID
        ) {
            cache.beginWrite()
        } else {
            null
        }
        val requestContext = currentCoroutineContext()
        return withContext(Dispatchers.IO) {
            val requestBody = FormBody.Builder()
                .add("auth_type", "user")
                .add("field", "time")
                .add("flock", listOfNotNull(
                    unitId.takeUnless { it == ALL_UNITS_ID }?.let { "unit_$it" },
                    categoryId.takeUnless { it == ALL_UNITS_ID }?.let { "attr_$it" },
                ).joinToString("-"))
                .add("keyword", normalizedKeyword)
                .add("maxRows", PAGE_SIZE.toString())
                .add("order", "DESC")
                .add("pageNum", pageIndex.toString())
                .add("tf", "1")
                .add("uid", LIST_WIDGET_UID)
                .add("use_cache", "0")
                .build()
            val request = Request.Builder()
                .url(endpoint("ischool/widget/site_news/news_query_json.php"))
                .post(requestBody)
                .build()
            client.newCall(request).executeCancellable { response ->
                currentCoroutineContext().ensureActive()
                val bytes = readResponseLimited(response, MAX_LIST_BYTES, "Announcement list")
                currentCoroutineContext().ensureActive()
                val fetchedAt = nowProvider()
                val page = SchoolAnnouncementParser.parsePage(bytes.toString(Charsets.UTF_8), fetchedAt)
                currentCoroutineContext().ensureActive()
                if (cacheGeneration != null) {
                    val committed = cache.commit(bytes, fetchedAt.toEpochMilli(), cacheGeneration, requestContext)
                    if (committed && cacheFile.isFile) {
                        pageMemoryCache[cacheKey] = CachedPageEntry(
                            raw = bytes.toString(Charsets.UTF_8),
                            lastModified = cacheFile.lastModified(),
                            page = page,
                        )
                    }
                }
                readRepository?.discoverForDisplay(page.announcements)
                page
            }
        }
    }

    suspend fun loadCachedUnits(): List<AnnouncementUnit> = withContext(Dispatchers.IO) {
        readFilterCache().units
    }

    suspend fun loadUnits(): List<AnnouncementUnit> = loadFilterOptions().units

    override suspend fun loadCachedFilterOptions(): AnnouncementFilterOptions = withContext(Dispatchers.IO) {
        readFilterCache()
    }

    override suspend fun loadFilterOptions(): AnnouncementFilterOptions {
        val generation = unitsCache.beginWrite()
        val requestContext = currentCoroutineContext()
        return withContext(Dispatchers.IO) {
            val request = Request.Builder().url(endpoint("home")).get().build()
            client.newCall(request).executeCancellable { response ->
                currentCoroutineContext().ensureActive()
                val bytes = readResponseLimited(response, MAX_HOME_BYTES, "Announcement units")
                currentCoroutineContext().ensureActive()
                val options = SchoolAnnouncementParser.parseFilterOptions(bytes.toString(Charsets.UTF_8))
                currentCoroutineContext().ensureActive()
                val committed = unitsCache.commit(bytes, nowProvider().toEpochMilli(), generation, requestContext)
                if (committed && unitsCacheFile.isFile) {
                    filterMemoryCache[unitsCacheKey] = CachedFilterEntry(
                        raw = bytes.toString(Charsets.UTF_8),
                        lastModified = unitsCacheFile.lastModified(),
                        options = options,
                    )
                }
                options
            }
        }
    }

    override suspend fun loadDetail(id: String, categoryHint: String): SchoolAnnouncementDetail {
        require(id.isNotBlank()) { "Announcement id is required" }
        val detailKey = "$cacheKey|$baseUrl|$id|$categoryHint"
        while (true) {
            currentCoroutineContext().ensureActive()
            val result = CompletableDeferred<SchoolAnnouncementDetail?>()
            val pending = detailRequests.putIfAbsent(detailKey, result)
            if (pending != null) {
                pending.await()?.let { return it }
                continue
            }
            val detail = try {
                fetchDetail(id, categoryHint)
            } catch (error: Throwable) {
                detailRequests.remove(detailKey, result)
                // An active waiter can retry if the original caller leaves the screen.
                if (error is CancellationException) result.complete(null)
                else result.completeExceptionally(error)
                throw error
            }
            detailRequests.remove(detailKey, result)
            result.complete(detail)
            return detail
        }
    }

    private suspend fun fetchDetail(id: String, categoryHint: String): SchoolAnnouncementDetail =
        withContext(Dispatchers.IO) {
            val officialUrl = announcementUrl(id, baseUrl)
            val viewRequest = Request.Builder().url(officialUrl).get().build()
            val viewHtml = client.newCall(viewRequest).executeCancellable { response ->
                currentCoroutineContext().ensureActive()
                readResponseLimited(response, MAX_VIEW_BYTES, "Announcement page")
            }.toString(Charsets.UTF_8)
            currentCoroutineContext().ensureActive()
            val uid = UNIQUE_ID_REGEX.find(viewHtml)?.groupValues?.getOrNull(1)
                ?.takeIf(String::isNotBlank)
                ?: throw IOException("Announcement identifier is missing")
            val contentUrl = endpoint("ischool/widget/site_news/news_query_json_content.php")
                .newBuilder()
                .addQueryParameter("nid", id)
                .addQueryParameter("dir", "0")
                .addQueryParameter("uid", uid)
                .build()
            val contentRequest = Request.Builder().url(contentUrl).get().build()
            val contentJson = client.newCall(contentRequest).executeCancellable { response ->
                currentCoroutineContext().ensureActive()
                readResponseLimited(response, MAX_DETAIL_BYTES, "Announcement detail")
            }.toString(Charsets.UTF_8)
            currentCoroutineContext().ensureActive()
            SchoolAnnouncementParser.parseDetail(contentJson, id, categoryHint)
        }

    private fun endpoint(path: String): HttpUrl = baseUrl.newBuilder().addPathSegments(path).build()

    private fun readResponseLimited(response: okhttp3.Response, maxBytes: Long, label: String): ByteArray {
        if (!response.isSuccessful) throw IOException("$label request failed with HTTP ${response.code}")
        val body = response.body
        if (body.contentLength() > maxBytes) throw IOException("$label response is too large")
        return readLimited(body.source(), maxBytes, label)
    }

    private fun readCache(): SchoolAnnouncementPage? {
        if (!cacheFile.isFile) {
            pageMemoryCache.remove(cacheKey)
            return null
        }
        val len = cacheFile.length()
        if (len !in 1..MAX_LIST_BYTES) {
            pageMemoryCache.remove(cacheKey)
            return null
        }
        val mod = cacheFile.lastModified()
        return runCatching {
            val raw = cacheFile.readText(Charsets.UTF_8)
            pageMemoryCache[cacheKey]?.takeIf { it.lastModified == mod && it.raw == raw }?.let {
                return it.page
            }
            val page = SchoolAnnouncementParser.parsePage(
                raw,
                Instant.ofEpochMilli(mod),
            )
            pageMemoryCache[cacheKey] = CachedPageEntry(raw, mod, page)
            page
        }.getOrNull()
    }

    private fun readFilterCache(): AnnouncementFilterOptions {
        if (!unitsCacheFile.isFile) {
            filterMemoryCache.remove(unitsCacheKey)
            return AnnouncementFilterOptions()
        }
        val len = unitsCacheFile.length()
        if (len !in 1..MAX_HOME_BYTES) {
            filterMemoryCache.remove(unitsCacheKey)
            return AnnouncementFilterOptions()
        }
        val mod = unitsCacheFile.lastModified()
        return runCatching {
            val raw = unitsCacheFile.readText(Charsets.UTF_8)
            filterMemoryCache[unitsCacheKey]?.takeIf { it.lastModified == mod && it.raw == raw }?.let {
                return it.options
            }
            val options = SchoolAnnouncementParser.parseFilterOptions(raw)
            filterMemoryCache[unitsCacheKey] = CachedFilterEntry(raw, mod, options)
            options
        }.getOrElse { AnnouncementFilterOptions() }
    }

    private fun readLimited(source: okio.BufferedSource, maxBytes: Long, label: String): ByteArray {
        val buffer = Buffer()
        var total = 0L
        while (total <= maxBytes) {
            val read = source.read(buffer, minOf(8_192L, maxBytes + 1L - total))
            if (read == -1L) break
            total += read
        }
        if (total > maxBytes) throw IOException("$label response is too large")
        return buffer.readByteArray()
    }

    private data class CachedPageEntry(
        val raw: String,
        val lastModified: Long,
        val page: SchoolAnnouncementPage,
    )

    private data class CachedFilterEntry(
        val raw: String,
        val lastModified: Long,
        val options: AnnouncementFilterOptions,
    )

    private companion object {
        const val CACHE_FILE_NAME = "school-announcements.json"
        const val UNITS_CACHE_FILE_NAME = "school-announcement-units.html"
        const val LIST_WIDGET_UID = "WID_549_2_3e2e399a2649fb6ba9918090490f4741fd4453bf"
        const val PAGE_SIZE = 20
        const val MAX_LIST_BYTES = 1024L * 1024
        const val MAX_VIEW_BYTES = 2L * 1024 * 1024
        const val MAX_DETAIL_BYTES = 2L * 1024 * 1024
        const val MAX_HOME_BYTES = 2L * 1024 * 1024
        val UNIQUE_ID_REGEX = Regex("""g_news_unique_id\s*=\s*["']([^"']+)["']""")
        val pageMemoryCache = ConcurrentHashMap<String, CachedPageEntry>()
        val filterMemoryCache = ConcurrentHashMap<String, CachedFilterEntry>()
        val detailRequests = ConcurrentHashMap<String, CompletableDeferred<SchoolAnnouncementDetail?>>()
    }
}

internal object SchoolAnnouncementParser {
    private val json get() = IgnoreUnknownJson
    private val REMOVED_TAGS = setOf("script", "style", "iframe", "form", "object", "embed")
    private val HEADING_TAGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
    private val ALLOWED_ARTICLE_TAGS = setOf(
        "p", "div", "br", "b", "strong", "i", "em", "u", "h1", "h2", "h3", "h4",
        "h5", "h6", "ul", "ol", "li", "a", "span", "blockquote", "hr", "sub", "sup",
    )
    private val VOID_TAGS = setOf("br", "hr")
    private val BASE_URI = SCHOOL_BASE_URL.toString()

    fun parsePage(source: String, fetchedAt: Instant): SchoolAnnouncementPage {
        val array = parseArray(source, "Invalid announcement list")
        val metadata = array.firstOrNull() as? JsonObject
            ?: throw IOException("Invalid announcement list")
        val pageIndex = metadata.int("pageNum") ?: 0
        val totalPages = metadata.int("totalPages")?.coerceAtLeast(0) ?: 0
        val announcements = array.drop(1).mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val id = item.string("newsId")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val contentType = item.string("content_type").orEmpty().ifBlank { "content" }
            SchoolAnnouncement(
                id = id,
                title = item.string("title").orEmpty().ifBlank { "未命名消息" },
                date = item.string("time").orEmpty(),
                category = item.string("attr_name") ?: item.string("attr").orEmpty(),
                unit = item.string("name") ?: item.string("unit_name") ?: item.string("unit").orEmpty(),
                issuer = item.string("name") ?: item.string("issuer").orEmpty(),
                isPinned = item.isPinned(),
                contentType = contentType,
                externalUrl = if (contentType.equals("url", ignoreCase = true)) {
                    safeAnnouncementWebUrl(item.string("content"))
                } else {
                    null
                },
            )
        }
        return SchoolAnnouncementPage(
            announcements = announcements.distinctBy(SchoolAnnouncement::id),
            pageIndex = pageIndex,
            totalPages = totalPages,
            fetchedAt = fetchedAt,
        )
    }

    fun parseUnits(source: String): List<AnnouncementUnit> =
        parseFilterOptions(source).units

    fun parseFilterOptions(source: String): AnnouncementFilterOptions {
        val document = Jsoup.parse(source, BASE_URI)
        val units = LinkedHashMap<String, AnnouncementUnit>()
        val seenUnitNames = HashSet<String>()
        for (defaultUnit in defaultAnnouncementUnits()) {
            units[defaultUnit.id] = defaultUnit
            seenUnitNames.add(defaultUnit.name)
        }
        val categories = LinkedHashMap<String, AnnouncementCategory>()
        for (defaultCategory in AnnouncementFilterOptions().categories) {
            categories[defaultCategory.id] = defaultCategory
        }
        var foundUnit = false

        for (select in document.getElementsByTag("select")) {
            val isUnitSelect = select.hasClass("select-unit-x")
            val isAttrSelect = select.hasClass("select-attr-x")
            if (!isUnitSelect && !isAttrSelect) continue
            for (option in select.getElementsByTag("option")) {
                if (!option.hasAttr("value")) continue
                val id = option.attr("value").trim()
                val name = option.text().trim()
                if (!ANNOUNCEMENT_UNIT_ID_REGEX.matches(id) || name.isBlank()) continue
                if (isUnitSelect) {
                    foundUnit = true
                    if (id !in units && seenUnitNames.add(name)) {
                        units[id] = AnnouncementUnit(id, name)
                    }
                }
                if (isAttrSelect && id !in categories) {
                    categories[id] = AnnouncementCategory(id, name)
                }
            }
        }
        if (!foundUnit) throw IOException("Invalid announcement units")
        return AnnouncementFilterOptions(
            units = units.values.toList(),
            categories = categories.values.toList(),
        )
    }

    fun parseDetail(source: String, requestedId: String, categoryHint: String = ""): SchoolAnnouncementDetail {
        val item = parseArray(source, "Invalid announcement detail").firstOrNull() as? JsonObject
            ?: throw IOException("Invalid announcement detail")
        if (item.int("rcode")?.let { it != 200 } == true) throw IOException("Announcement detail is unavailable")
        val responseId = item.string("newsId")?.takeIf(String::isNotBlank)
        val title = item.string("title")?.takeIf(String::isNotBlank)
        if ((responseId != null && responseId != requestedId) || (responseId == null && title == null)) {
            throw IOException("Invalid announcement detail")
        }
        val id = requestedId
        val isExternal = item.string("content_type").equals("url", ignoreCase = true)
        val content = item.string("content").orEmpty()
        val decodedHtml = if (isExternal) "" else decodePercentEncoded(content)
        val article = parseArticle(decodedHtml)
        return SchoolAnnouncementDetail(
            id = id,
            title = title ?: "未命名消息",
            date = item.string("time").orEmpty(),
            category = categoryHint,
            unit = item.string("unit").orEmpty(),
            issuer = item.string("issuer").orEmpty(),
            htmlContent = article.html,
            images = article.images,
            attachments = parseAttachments(item.string("attachedfile"), id),
            officialUrl = announcementUrl(id),
            isExternal = isExternal,
            externalUrl = if (isExternal) safeAnnouncementWebUrl(content) else null,
            containsTables = article.containsTables,
        )
    }

    internal fun decodeLegacyFileName(source: String): String {
        val unicodeDecoded = if ("%u" in source || "%U" in source) {
            LEGACY_UNICODE_REGEX.replace(source) { match ->
                match.groupValues[1].toInt(16).toChar().toString()
            }
        } else {
            source
        }
        val escapedPlus = if ('+' in unicodeDecoded) unicodeDecoded.replace("+", "%2B") else unicodeDecoded
        return runCatching {
            URLDecoder.decode(escapedPlus, "UTF-8")
        }.getOrDefault(unicodeDecoded)
    }

    private fun parseArticle(source: String): ParsedArticle {
        if (source.isBlank()) return ParsedArticle("", emptyList(), false)
        val document = Jsoup.parseBodyFragment(source, BASE_URI)
        val body = document.body()
        val images = ArrayList<SchoolAnnouncementImage>()
        val seenImageUrls = HashSet<String>()
        var containsTables = false
        val out = StringBuilder(source.length)

        fun hasSingleStrongAfterUnwrappingSpan(el: Element): Boolean {
            var strongCount = 0
            for (child in el.childNodes()) {
                when (child) {
                    is Element -> {
                        val tag = child.normalName()
                        if (tag == "span") {
                            if (!hasSingleStrongAfterUnwrappingSpan(child)) return false
                            strongCount++
                        } else if (tag == "strong") {
                            strongCount++
                        } else {
                            return false
                        }
                        if (strongCount > 1) return false
                    }
                    is TextNode -> if (!child.isBlank) return false
                }
            }
            return strongCount == 1
        }

        fun visit(node: Node, insideHeading: Boolean, insideTable: Boolean = false) {
            when (node) {
                is TextNode -> if (!insideTable) appendEscapedHtml(out, node.wholeText, inAttribute = false)
                is Element -> {
                    val tag = node.normalName()
                    when {
                        tag in REMOVED_TAGS -> return
                        tag == "table" -> {
                            containsTables = true
                            node.childNodes().forEach { visit(it, insideHeading = false, insideTable = true) }
                            return
                        }
                        tag == "img" -> {
                            if (node.hasAttr("src")) {
                                val url = safeAnnouncementWebUrl(node.attr("src"))
                                if (url != null && seenImageUrls.add(url)) {
                                    images.add(
                                        SchoolAnnouncementImage(
                                            url = url,
                                            description = node.attr("alt").trim().ifBlank { "消息圖片" },
                                            canPreview = isOfficialPreviewImage(url),
                                        ),
                                    )
                                }
                            }
                            return
                        }
                        insideTable -> {
                            node.childNodes().forEach { visit(it, insideHeading = false, insideTable = true) }
                        }
                        tag in HEADING_TAGS -> {
                            val wrapStrong = !hasSingleStrongAfterUnwrappingSpan(node)
                            out.append("<p>")
                            if (wrapStrong) out.append("<strong>")
                            for (child in node.childNodes()) {
                                visit(child, insideHeading = true)
                            }
                            if (wrapStrong) out.append("</strong>")
                            out.append("</p>")
                        }
                        insideHeading && tag == "span" -> {
                            for (child in node.childNodes()) {
                                visit(child, insideHeading = true)
                            }
                        }
                        tag in ALLOWED_ARTICLE_TAGS -> {
                            out.append('<').append(tag)
                            if (tag == "a") {
                                val safeHref = if (node.hasAttr("href")) safeAnnouncementWebUrl(node.attr("href")) else null
                                if (safeHref != null) {
                                    out.append(" href=\"")
                                    appendEscapedHtml(out, safeHref, inAttribute = true)
                                    out.append('"')
                                }
                                if (node.hasAttr("title")) {
                                    out.append(" title=\"")
                                    appendEscapedHtml(out, node.attr("title"), inAttribute = true)
                                    out.append('"')
                                }
                            }
                            out.append('>')
                            if (tag !in VOID_TAGS) {
                                for (child in node.childNodes()) {
                                    visit(child, insideHeading = insideHeading)
                                }
                                out.append("</").append(tag).append('>')
                            }
                        }
                        else -> {
                            for (child in node.childNodes()) {
                                visit(child, insideHeading = insideHeading)
                            }
                        }
                    }
                }
            }
        }

        for (child in body.childNodes()) {
            visit(child, insideHeading = false)
        }
        return ParsedArticle(out.toString().trim(), images, containsTables)
    }

    private fun appendEscapedHtml(sb: StringBuilder, text: String, inAttribute: Boolean) {
        var lastCopied = 0
        for (i in 0 until text.length) {
            val replacement = when (text[i]) {
                '&' -> "&amp;"
                '<' -> "&lt;"
                '>' -> "&gt;"
                '"' -> if (inAttribute) "&quot;" else null
                '\u00A0' -> "&nbsp;"
                else -> null
            }
            if (replacement != null) {
                if (i > lastCopied) sb.append(text, lastCopied, i)
                sb.append(replacement)
                lastCopied = i + 1
            }
        }
        if (lastCopied < text.length) {
            sb.append(text, lastCopied, text.length)
        }
    }

    private fun parseAttachments(source: String?, newsId: String): List<SchoolAnnouncementAttachment> {
        if (source.isNullOrBlank()) return emptyList()
        val array = runCatching { json.parseToJsonElement(source) as? JsonArray }.getOrNull() ?: return emptyList()
        return array.mapNotNull { element ->
            val fields = element as? JsonArray ?: return@mapNotNull null
            val encodedName = (fields.getOrNull(2) as? JsonPrimitive)?.contentOrNull
                ?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val name = decodeLegacyFileName(encodedName).trim().ifBlank { return@mapNotNull null }
            SchoolAnnouncementAttachment(
                name = name,
                sizeBytes = (fields.getOrNull(1) as? JsonPrimitive)?.contentOrNull?.toLongOrNull(),
                url = attachmentUrl(newsId, name),
            )
        }.distinctBy(SchoolAnnouncementAttachment::url)
    }

    private fun parseArray(source: String, errorMessage: String): JsonArray =
        runCatching { json.parseToJsonElement(source) as? JsonArray }
            .getOrNull() ?: throw IOException(errorMessage)

    private fun decodePercentEncoded(source: String): String = runCatching {
        val escapedPlus = if ('+' in source) source.replace("+", "%2B") else source
        URLDecoder.decode(escapedPlus, "UTF-8")
    }.getOrElse { throw IOException("Invalid announcement content", it) }

    private data class ParsedArticle(
        val html: String,
        val images: List<SchoolAnnouncementImage>,
        val containsTables: Boolean,
    )

    private val LEGACY_UNICODE_REGEX = Regex("%u([0-9a-fA-F]{4})")
}

internal fun safeAnnouncementWebUrl(value: String?): String? {
    val raw = value?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val url = when {
        raw.startsWith("http:", ignoreCase = true) || raw.startsWith("https:", ignoreCase = true) ->
            SCHOOL_BASE_URL.resolve(raw)
        hasExplicitScheme(raw) -> return null
        else -> SCHOOL_BASE_URL.resolve(raw)
    } ?: return null
    if (url.scheme !in ALLOWED_WEB_SCHEMES) return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    return url.toString()
}

private fun hasExplicitScheme(raw: String): Boolean {
    for (i in 0 until raw.length) {
        val c = raw[i]
        when {
            c == ':' -> return i > 0
            c == '/' || c == '?' || c == '#' -> return false
            i == 0 && !(c in 'a'..'z' || c in 'A'..'Z') -> return false
            i > 0 && !(c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '+' || c == '-' || c == '.') -> {
                // Control chars or spaces before ':' (e.g. "java\tscript:") still count as scheme attempt if ':' follows,
                // fallback to URI check to preserve exact rejection behavior.
                val explicit = runCatching { URI(raw).scheme?.lowercase() }.getOrNull()
                return explicit != null && explicit !in ALLOWED_WEB_SCHEMES
            }
        }
    }
    return false
}

private val ALLOWED_WEB_SCHEMES = setOf("http", "https")

private fun isOfficialPreviewImage(value: String): Boolean =
    value.toHttpUrlOrNull()?.let { url ->
        url.isHttps && url.host.equals(SCHOOL_BASE_URL.host, ignoreCase = true)
    } == true

private fun announcementUrl(id: String, baseUrl: HttpUrl = SCHOOL_BASE_URL): String =
    baseUrl.newBuilder()
        .addPathSegments("ischool/public/news_view/show.php")
        .addQueryParameter("nid", id)
        .build()
        .toString()

internal fun schoolAnnouncementOfficialUrl(id: String): String = announcementUrl(id)

const val ALL_UNITS_ID = "-1"
internal val ANNOUNCEMENT_UNIT_ID_REGEX = Regex("-1|[0-9]+")

internal fun defaultAnnouncementUnits(): List<AnnouncementUnit> = listOf(AnnouncementUnit(ALL_UNITS_ID, "全部"))

private fun attachmentUrl(newsId: String, fileName: String): String =
    SCHOOL_BASE_URL.newBuilder()
        .addPathSegments("ischool/news/attached")
        .addPathSegment(newsId)
        .addPathSegment(fileName)
        .build()
        .toString()

private fun JsonObject.string(name: String): String? =
    (this[name] as? JsonPrimitive)?.contentOrNull?.takeUnless { it == "null" }

private fun JsonObject.isPinned(): Boolean =
    string("top")?.let { it == "1" || it.equals("true", ignoreCase = true) } == true

private val SCHOOL_BASE_URL = "https://www.clhs.tyc.edu.tw/".toHttpUrl()
