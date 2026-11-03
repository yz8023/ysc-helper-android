package com.ysc.helper.parser

import com.ysc.helper.comic.ComicSourceEngine
import com.ysc.helper.model.ComicBookItem
import com.ysc.helper.model.ComicChapterItem
import com.ysc.helper.model.ComicPageSet
import com.ysc.helper.model.ComicSourceItem
import com.ysc.helper.model.ComicSourceOrigin
import com.ysc.helper.model.NovelBookItem
import com.ysc.helper.model.NovelChapterItem
import com.ysc.helper.model.NovelSourceItem
import com.ysc.helper.network.ProbeHttpClient
import com.ysc.helper.novel.NovelEngine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.select.Elements
import java.net.URI
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * V5.1 动态书源/漫画源规则执行引擎（支持把「源中心」扫描出来的 开源阅读 Legado 书源 / 漫画源 与 异次元图源 直接桥接进「书漫阁」搜书、看漫、下载整本！）
 *
 * 支持特性：
 * 1. 自动识别 UTF-8 / GBK / GB18030 网页编码（解决大量中文笔趣阁系书源 GBK 乱码）
 * 2. 支持 Legado GET/POST 请求模板（`url,{"method":"POST","body":"searchkey={{key}}","charset":"gbk"}`）与异次元 `searchKey` 模板
 * 3. 完整支持 Jsoup DOM + Legado `@` 链式选择器（`class.x`、`id.x`、`tag.a.0`、`span.-1`、`@text`、`@textNodes`、`@html`、`@href`、`@data-src`）
 * 4. 支持 JSONPath 风格（`$.data.list[*]` / `@json:...`）、`||` 备选回退、`##regex##replacement` 清洗与正文分页 `nextContentUrl` 自动拼接
 */
object DynamicSourceRuleEngine {

    const val NOVEL_DYN_PREFIX = "legado_novel:"
    const val COMIC_DYN_PREFIX = "dyn_comic:"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val gbkCharset: Charset by lazy {
        runCatching { Charset.forName("GB18030") }
            .recoverCatching { Charset.forName("GBK") }
            .getOrDefault(StandardCharsets.UTF_8)
    }

    private val metaCharsetRegex = Regex(
        """charset\s*=\s*['"]?\s*([a-zA-Z0-9_-]+)""",
        RegexOption.IGNORE_CASE
    )
    private val imgUrlInHtmlRegex = Regex(
        """(?:data-original|data-src|data-lazy-src|data-echo|src)\s*=\s*["'](https?://[^"'<>]+|//[^"'<>]+|/[^"'<>\s]+\.(?:jpg|jpeg|png|webp)[^"'<>]*)["']""",
        RegexOption.IGNORE_CASE
    )
    private val literalUrlInJsRegex = Regex(
        """["'`](https?://[^"'`\s]+|/[^"'`\s]*\{\{key\}\}[^"'`\s]*)["'`]""",
        RegexOption.IGNORE_CASE
    )
    private val positionalSuffixRegex = Regex("""^(.*)\.(-?\d+)(?::(-?\d+))?$""")

    fun isDynamicNovelProvider(providerId: String): Boolean = providerId.startsWith(NOVEL_DYN_PREFIX)
    fun isDynamicComicProvider(providerId: String): Boolean = providerId.startsWith(COMIC_DYN_PREFIX)

    fun canExecuteNovelRule(item: NovelSourceItem): Boolean {
        if (!item.available || item.rawJsonText.isBlank()) return false
        val root = parseObj(item.rawJsonText) ?: return false
        val searchUrl = root.str("searchUrl")
        val exploreUrl = root.str("exploreUrl")
        if (searchUrl.isBlank() && exploreUrl.isBlank()) return false
        val ruleSearch = root["ruleSearch"] as? JsonObject
        val ruleExplore = root["ruleExplore"] as? JsonObject
        val hasListRule = !ruleSearch?.str("bookList").isNullOrBlank() || !ruleExplore?.str("bookList").isNullOrBlank()
        return hasListRule && !isPureUnresolvableJs(searchUrl.ifBlank { exploreUrl })
    }

    fun canExecuteComicRule(item: ComicSourceItem): Boolean {
        if (!item.available || item.rawJsonText.isBlank()) return false
        val root = parseObj(item.rawJsonText) ?: return false
        return if (item.origin == ComicSourceOrigin.YICIYUAN) {
            val sUrl = root.str("ruleSearchUrl").ifBlank { root.str("ruleFindUrl") }
            val sList = root.str("ruleSearchList").ifBlank { root.str("ruleSearchResultList") }
            sUrl.isNotBlank() && sList.isNotBlank() && !isPureUnresolvableJs(sUrl)
        } else {
            val sUrl = root.str("searchUrl").ifBlank { root.str("exploreUrl") }
            val ruleSearch = root["ruleSearch"] as? JsonObject
            sUrl.isNotBlank() && !ruleSearch?.str("bookList").isNullOrBlank() && !isPureUnresolvableJs(sUrl)
        }
    }

    private fun isPureUnresolvableJs(rawTemplate: String): Boolean {
        val t = rawTemplate.trim()
        if (!t.startsWith("@js:", ignoreCase = true) && !t.startsWith("<js>", ignoreCase = true)) {
            return false
        }
        // 若 @js: 中只是包装了一个字面量 URL 模板则仍可提取，若依赖 eval/cookie/bing 代理则跳过
        if (t.contains("bing.com", ignoreCase = true) || t.contains("eval(", ignoreCase = true)) return true
        val afterJs = if (t.startsWith("<js>", ignoreCase = true)) t.substringAfter("</js>", "") else ""
        if (afterJs.isNotBlank()) return false
        return literalUrlInJsRegex.find(t) == null
    }

    /* ==================== 1. 动态小说书源：搜索 / 发现 / 目录 / 正文 ==================== */

    suspend fun searchNovels(
        source: NovelSourceItem,
        keyword: String,
        httpClient: ProbeHttpClient,
        httpsOnly: Boolean = false
    ): List<NovelBookItem> {
        val root = parseObj(source.rawJsonText) ?: return emptyList()
        val baseUrl = cleanBaseUrl(root.str("bookSourceUrl").ifBlank { source.url })
        val rawSearchUrl = root.str("searchUrl")
        if (rawSearchUrl.isBlank()) return emptyList()

        val reqSpec = buildRequestSpec(
            baseUrl = baseUrl,
            rawTemplate = rawSearchUrl,
            keyword = keyword,
            page = 1,
            headerRaw = root.str("header")
        ) ?: return emptyList()

        val (bodyText, finalUrl) = executeSpecFetch(reqSpec, httpClient, httpsOnly) ?: return emptyList()
        val ruleSearch = root["ruleSearch"] as? JsonObject ?: return emptyList()
        return parseLegadoBookList(
            bodyText = bodyText,
            pageUrl = finalUrl.ifBlank { reqSpec.url },
            ruleObj = ruleSearch,
            providerId = "$NOVEL_DYN_PREFIX${source.id}",
            providerName = source.name,
            defaultCategory = source.group,
            isAdult = source.isAdultGroup
        )
    }

    suspend fun browseNovels(
        source: NovelSourceItem,
        categoryHint: String,
        httpClient: ProbeHttpClient,
        httpsOnly: Boolean = false
    ): List<NovelBookItem> {
        val root = parseObj(source.rawJsonText) ?: return emptyList()
        val baseUrl = cleanBaseUrl(root.str("bookSourceUrl").ifBlank { source.url })
        val exploreRaw = root.str("exploreUrl")
        val ruleExplore = root["ruleExplore"] as? JsonObject
        if (exploreRaw.isNotBlank() && ruleExplore != null && ruleExplore.str("bookList").isNotBlank() && !exploreRaw.trim().startsWith("@js:")) {
            val entries = parseExploreEntries(exploreRaw)
            val matchedEntry = entries.firstOrNull { (title, _) ->
                categoryHint.isNotBlank() && (title.contains(categoryHint.take(2)) || categoryHint.contains(title.take(2)))
            } ?: entries.firstOrNull()
            if (matchedEntry != null) {
                val spec = buildRequestSpec(baseUrl, matchedEntry.second, "", 1, root.str("header"))
                if (spec != null) {
                    val fetched = executeSpecFetch(spec, httpClient, httpsOnly)
                    if (fetched != null) {
                        val list = parseLegadoBookList(
                            bodyText = fetched.first,
                            pageUrl = fetched.second.ifBlank { spec.url },
                            ruleObj = ruleExplore,
                            providerId = "$NOVEL_DYN_PREFIX${source.id}",
                            providerName = source.name,
                            defaultCategory = matchedEntry.first.ifBlank { source.group },
                            isAdult = source.isAdultGroup
                        )
                        if (list.isNotEmpty()) return list
                    }
                }
            }
        }
        // 回退：使用分类词触发书源搜索
        val fallbackKw = categoryHint.take(2).ifBlank { "修仙" }
        return searchNovels(source, fallbackKw, httpClient, httpsOnly)
    }

    suspend fun loadNovelChapters(
        source: NovelSourceItem,
        book: NovelBookItem,
        httpClient: ProbeHttpClient,
        httpsOnly: Boolean = false
    ): List<NovelChapterItem> {
        val root = parseObj(source.rawJsonText) ?: return emptyList()
        val baseUrl = cleanBaseUrl(root.str("bookSourceUrl").ifBlank { source.url })
        val detailUrl = resolveUrl(baseUrl, book.sourceBookId)
        val headers = buildBaseHeaders(baseUrl, root.str("header"))

        val detailPair = fetchTextAutoCharset(detailUrl, headers, null, httpClient, httpsOnly) ?: return emptyList()
        var tocHtml = detailPair.first
        var tocPageUrl = detailPair.second.ifBlank { detailUrl }

        // 检查 ruleBookInfo.tocUrl 是否有独立目录页链接
        val ruleBookInfo = root["ruleBookInfo"] as? JsonObject
        val tocUrlRule = ruleBookInfo?.str("tocUrl").orEmpty()
        if (tocUrlRule.isNotBlank() && !tocUrlRule.startsWith("@js:")) {
            val subTocUrl = evalStringFromBody(tocHtml, tocUrlRule, tocPageUrl)
            if (subTocUrl.isNotBlank()) {
                val resolvedTocUrl = resolveUrl(tocPageUrl, subTocUrl)
                if (resolvedTocUrl != tocPageUrl) {
                    fetchTextAutoCharset(resolvedTocUrl, headers, null, httpClient, httpsOnly)?.let {
                        tocHtml = it.first
                        tocPageUrl = it.second.ifBlank { resolvedTocUrl }
                    }
                }
            }
        }

        val ruleToc = root["ruleToc"] as? JsonObject ?: return emptyList()
        val listRule = ruleToc.str("chapterList")
        val nameRule = ruleToc.str("chapterName")
        val urlRule = ruleToc.str("chapterUrl")
        if (listRule.isBlank()) return emptyList()

        val rawItems = evalItems(tocHtml, listRule)
        val out = ArrayList<NovelChapterItem>(rawItems.size)
        for (node in rawItems) {
            val cTitle = node.evalField(nameRule, tocPageUrl).ifBlank { "第${out.size + 1}章" }
            val cHref = node.evalField(urlRule, tocPageUrl, defaultAttr = "href")
            val fullHref = resolveUrl(tocPageUrl, cHref)
            if (fullHref.isBlank()) continue
            out.add(
                NovelChapterItem(
                    index = out.size,
                    chapterId = fullHref,
                    title = cTitle,
                    chapterUrl = fullHref
                )
            )
        }
        return out
    }

    suspend fun loadNovelChapterContent(
        source: NovelSourceItem,
        chapter: NovelChapterItem,
        httpClient: ProbeHttpClient,
        httpsOnly: Boolean = false
    ): String {
        val root = parseObj(source.rawJsonText) ?: return ""
        val baseUrl = cleanBaseUrl(root.str("bookSourceUrl").ifBlank { source.url })
        val headers = buildBaseHeaders(baseUrl, root.str("header"))
        val ruleContent = root["ruleContent"] as? JsonObject ?: return ""
        val contentSelector = ruleContent.str("content")
        val nextUrlSelector = ruleContent.str("nextContentUrl")
        val replaceRule = ruleContent.str("replaceRegex")

        var currentUrl = resolveUrl(baseUrl, chapter.chapterUrl.ifBlank { chapter.chapterId })
        val visited = HashSet<String>()
        val combinedBuilder = StringBuilder()

        // 支持最多 4 分页自动合并（如 12345.html -> 12345_2.html -> 12345_3.html）
        for (subPage in 0 until 4) {
            if (currentUrl.isBlank() || !visited.add(currentUrl)) break
            val fetched = fetchTextAutoCharset(currentUrl, headers, null, httpClient, httpsOnly) ?: break
            val html = fetched.first
            val effectiveUrl = fetched.second.ifBlank { currentUrl }
            val chunk = evalContentHtmlOrText(html, contentSelector, effectiveUrl)
            if (chunk.isNotBlank()) {
                if (combinedBuilder.isNotEmpty()) combinedBuilder.append("\n")
                combinedBuilder.append(chunk)
            }
            if (nextUrlSelector.isBlank() || nextUrlSelector.startsWith("@js:")) break
            val nextHref = evalStringFromBody(html, nextUrlSelector, effectiveUrl, defaultAttr = "href")
            val resolvedNext = resolveUrl(effectiveUrl, nextHref)
            // 仅当下一页同属当前章节前缀（包含 '_' 或 page 参数）时才合并，防止误跳到下一章
            val curStem = currentUrl.substringBeforeLast('.').substringBefore('_')
            if (resolvedNext.isBlank() || !resolvedNext.startsWith(curStem)) break
            currentUrl = resolvedNext
        }

        var cleaned = combinedBuilder.toString()
        if (replaceRule.isNotBlank()) {
            cleaned = applyReplaceRegexRule(cleaned, replaceRule)
        }
        return NovelEngine.formatCleanNovelBody(cleaned)
    }

    /* ==================== 2. 动态漫画源（异次元 + Legado 漫画）：搜索 / 目录 / 图页 ==================== */

    suspend fun searchComics(
        source: ComicSourceItem,
        keyword: String,
        httpClient: ProbeHttpClient,
        httpsOnly: Boolean = false
    ): List<ComicBookItem> {
        val root = parseObj(source.rawJsonText) ?: return emptyList()
        return if (source.origin == ComicSourceOrigin.YICIYUAN) {
            searchYiciyuanComics(source, root, keyword, httpClient, httpsOnly)
        } else {
            searchLegadoComics(source, root, keyword, httpClient, httpsOnly)
        }
    }

    suspend fun browseComics(
        source: ComicSourceItem,
        categoryHint: String,
        httpClient: ProbeHttpClient,
        httpsOnly: Boolean = false
    ): List<ComicBookItem> {
        val root = parseObj(source.rawJsonText) ?: return emptyList()
        val baseUrl = cleanBaseUrl(root.str("bookSourceUrl").ifBlank { root.str("sourceUrl") }.ifBlank { source.url })
        val findRaw = if (source.origin == ComicSourceOrigin.YICIYUAN) root.str("ruleFindUrl") else root.str("exploreUrl")
        if (findRaw.isNotBlank() && !findRaw.trim().startsWith("@js:")) {
            val entries = parseExploreEntries(findRaw)
            val chosen = entries.firstOrNull { (t, _) ->
                categoryHint.isNotBlank() && t.contains(categoryHint.take(2))
            } ?: entries.firstOrNull()
            if (chosen != null) {
                val urlTemplate = chosen.second.replace("searchPage-1", "0").replace("searchPage", "1")
                val spec = buildRequestSpec(baseUrl, urlTemplate, "", 1, root.str("httpUserAgent").ifBlank { root.str("header") })
                if (spec != null) {
                    val fetched = executeSpecFetch(spec, httpClient, httpsOnly)
                    if (fetched != null) {
                        val list = if (source.origin == ComicSourceOrigin.YICIYUAN) {
                            parseYiciyuanComicList(source, root, fetched.first, fetched.second.ifBlank { spec.url })
                        } else {
                            val rExplore = (root["ruleExplore"] as? JsonObject) ?: (root["ruleSearch"] as? JsonObject)
                            if (rExplore != null) parseLegadoComicList(source, rExplore, fetched.first, fetched.second.ifBlank { spec.url })
                            else emptyList()
                        }
                        if (list.isNotEmpty()) return list
                    }
                }
            }
        }
        return searchComics(source, "恋爱", httpClient, httpsOnly)
    }

    suspend fun loadComicChapters(
        source: ComicSourceItem,
        comic: ComicBookItem,
        httpClient: ProbeHttpClient,
        httpsOnly: Boolean = false
    ): List<ComicChapterItem> {
        val root = parseObj(source.rawJsonText) ?: return emptyList()
        val baseUrl = cleanBaseUrl(root.str("bookSourceUrl").ifBlank { root.str("sourceUrl") }.ifBlank { source.url })
        val detailUrl = resolveUrl(baseUrl, comic.detailUrl.ifBlank { comic.sourceComicId })
        val headers = buildBaseHeaders(baseUrl, root.str("httpUserAgent").ifBlank { root.str("header") })

        val detailFetched = fetchTextAutoCharset(detailUrl, headers, null, httpClient, httpsOnly) ?: return emptyList()
        var html = detailFetched.first
        var pageUrl = detailFetched.second.ifBlank { detailUrl }

        if (source.origin == ComicSourceOrigin.YICIYUAN) {
            val chUrlRule = root.str("ruleChapterUrl")
            if (chUrlRule.isNotBlank() && !chUrlRule.startsWith("@js:")) {
                val subUrl = evalStringFromBody(html, chUrlRule, pageUrl, defaultAttr = "href")
                val resolvedSub = resolveUrl(pageUrl, subUrl)
                if (resolvedSub.isNotBlank() && resolvedSub != pageUrl) {
                    fetchTextAutoCharset(resolvedSub, headers, null, httpClient, httpsOnly)?.let {
                        html = it.first
                        pageUrl = it.second.ifBlank { resolvedSub }
                    }
                }
            }
            val listRule = root.str("ruleChapterList")
            val nameRule = root.str("ruleChapterName").ifBlank { "a@text" }
            val urlRule = root.str("ruleContentUrl").ifBlank { "a@href" }
            val nodes = evalItems(html, listRule)
            val rawChapters = nodes.mapIndexedNotNull { idx, n ->
                val title = n.evalField(nameRule, pageUrl).ifBlank { "第${idx + 1}话" }
                val href = resolveUrl(pageUrl, n.evalField(urlRule, pageUrl, defaultAttr = "href"))
                if (href.isBlank()) null
                else ComicChapterItem(index = idx, chapterId = href, title = title, chapterUrl = href)
            }
            return normalizeChapterOrder(rawChapters)
        } else {
            val ruleToc = root["ruleToc"] as? JsonObject ?: return emptyList()
            val listRule = ruleToc.str("chapterList")
            val nameRule = ruleToc.str("chapterName").ifBlank { "a@text" }
            val urlRule = ruleToc.str("chapterUrl").ifBlank { "a@href" }
            val nodes = evalItems(html, listRule)
            val rawChapters = nodes.mapIndexedNotNull { idx, n ->
                val title = n.evalField(nameRule, pageUrl).ifBlank { "第${idx + 1}话" }
                val href = resolveUrl(pageUrl, n.evalField(urlRule, pageUrl, defaultAttr = "href"))
                if (href.isBlank()) null
                else ComicChapterItem(index = idx, chapterId = href, title = title, chapterUrl = href)
            }
            return normalizeChapterOrder(rawChapters)
        }
    }

    suspend fun loadComicChapterPages(
        source: ComicSourceItem,
        chapter: ComicChapterItem,
        httpClient: ProbeHttpClient,
        httpsOnly: Boolean = false
    ): ComicPageSet {
        val root = parseObj(source.rawJsonText) ?: return ComicPageSet(emptyList())
        val baseUrl = cleanBaseUrl(root.str("bookSourceUrl").ifBlank { root.str("sourceUrl") }.ifBlank { source.url })
        val ua = ComicSourceEngine.extractCleanUserAgent(root.str("httpUserAgent").ifBlank { root.str("header") })
        val headers = buildBaseHeaders(baseUrl, ua)
        val chUrl = resolveUrl(baseUrl, chapter.chapterUrl.ifBlank { chapter.chapterId })

        val fetched = fetchTextAutoCharset(chUrl, headers, null, httpClient, httpsOnly)
            ?: return ComicPageSet(emptyList(), referer = baseUrl, userAgent = ua)
        val html = fetched.first
        val pageUrl = fetched.second.ifBlank { chUrl }

        val contentRule = if (source.origin == ComicSourceOrigin.YICIYUAN) {
            root.str("ruleBookContent")
        } else {
            (root["ruleContent"] as? JsonObject)?.str("content").orEmpty()
        }

        val urls = extractImageUrlsFromContentRule(html, contentRule, pageUrl)
        return ComicPageSet(
            imageUrls = urls,
            referer = "$baseUrl/",
            userAgent = ua
        )
    }

    /* ==================== 内部：请求构建、编码自动识别与选择器引擎 ==================== */

    private data class RequestSpec(
        val url: String,
        val method: String = "GET",
        val postBodyBytes: ByteArray? = null,
        val contentType: String = "application/x-www-form-urlencoded",
        val charsetName: String? = null,
        val headers: Map<String, String> = emptyMap()
    )

    private fun buildRequestSpec(
        baseUrl: String,
        rawTemplate: String,
        keyword: String,
        page: Int,
        headerRaw: String
    ): RequestSpec? {
        var tpl = rawTemplate.trim()
        if (tpl.startsWith("<js>", ignoreCase = true) && tpl.contains("</js>", ignoreCase = true)) {
            tpl = tpl.substringAfter("</js>").trim()
        } else if (tpl.startsWith("@js:", ignoreCase = true)) {
            tpl = literalUrlInJsRegex.find(tpl)?.groupValues?.getOrNull(1).orEmpty()
        }
        if (tpl.isBlank()) return null

        // 分离 Legado 尾部选项 JSON：url,{"method":"POST","body":"...","charset":"gbk"}
        var urlPart = tpl
        var optObj: JsonObject? = null
        val commaBraceIdx = tpl.indexOf(",{")
        val commaSpaceBraceIdx = Regex(""",\s*\{""").find(tpl)?.range?.first ?: -1
        val splitIdx = if (commaBraceIdx >= 0) commaBraceIdx else commaSpaceBraceIdx
        if (splitIdx > 0) {
            urlPart = tpl.substring(0, splitIdx).trim()
            val jsonPart = tpl.substring(splitIdx + 1).trim().replace('\'', '"')
            optObj = parseObj(jsonPart)
        }

        val charsetHint = optObj?.str("charset")?.takeIf { it.isNotBlank() }
        val encodeCs = if (charsetHint != null && charsetHint.lowercase(Locale.ROOT).startsWith("gb")) {
            gbkCharset
        } else {
            StandardCharsets.UTF_8
        }
        val encodedKey = if (keyword.isNotEmpty()) URLEncoder.encode(keyword, encodeCs.name()) else ""

        fun fillPlaceholders(s: String): String {
            return s
                .replace("{{key}}", encodedKey)
                .replace("searchKey", encodedKey)
                .replace("{{page}}", page.toString())
                .replace("searchPage-1", (page - 1).coerceAtLeast(0).toString())
                .replace("searchPage", page.toString())
        }

        val finalUrl = resolveUrl(baseUrl, fillPlaceholders(urlPart))
        if (!finalUrl.startsWith("http://", ignoreCase = true) && !finalUrl.startsWith("https://", ignoreCase = true)) {
            return null
        }

        val headers = buildBaseHeaders(baseUrl, headerRaw).toMutableMap()
        (optObj?.get("headers") as? JsonObject)?.entries?.forEach { (k, v) ->
            val cleanK = ProbeHttpClient.sanitizeHeaderName(k)
            val cleanV = ProbeHttpClient.sanitizeHeaderValue((v as? JsonPrimitive)?.content.orEmpty())
            if (cleanK.isNotBlank() && cleanV.isNotBlank()) headers[cleanK] = cleanV
        }

        val method = optObj?.str("method")?.uppercase(Locale.ROOT)?.ifBlank { "GET" } ?: "GET"
        val bodyStr = optObj?.str("body")?.let(::fillPlaceholders).orEmpty()
        val bodyBytes = if (method == "POST") bodyStr.toByteArray(encodeCs) else null
        val contentType = if (bodyStr.trim().startsWith("{")) {
            "application/json; charset=${encodeCs.name()}"
        } else {
            "application/x-www-form-urlencoded; charset=${encodeCs.name()}"
        }

        return RequestSpec(
            url = finalUrl,
            method = method,
            postBodyBytes = bodyBytes,
            contentType = contentType,
            charsetName = charsetHint,
            headers = headers
        )
    }

    private suspend fun executeSpecFetch(
        spec: RequestSpec,
        httpClient: ProbeHttpClient,
        httpsOnly: Boolean
    ): Pair<String, String>? {
        val resp = httpClient.fetch(
            rawUrl = spec.url,
            connectTimeoutMs = 4200L,
            readTimeoutMs = 5500L,
            httpsOnly = httpsOnly,
            headers = spec.headers,
            method = spec.method,
            postBodyBytes = spec.postBodyBytes,
            postContentType = spec.contentType,
            maxResponseBytes = 4 * 1024 * 1024
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return null
        val decoded = decodeBytesSmartCharset(resp.bodyBytes, spec.charsetName)
        return decoded to resp.finalUrl.ifBlank { spec.url }
    }

    private suspend fun fetchTextAutoCharset(
        url: String,
        headers: Map<String, String>,
        charsetHint: String?,
        httpClient: ProbeHttpClient,
        httpsOnly: Boolean
    ): Pair<String, String>? {
        val resp = httpClient.fetch(
            rawUrl = url,
            connectTimeoutMs = 4500L,
            readTimeoutMs = 6500L,
            httpsOnly = httpsOnly,
            headers = headers,
            maxResponseBytes = 4 * 1024 * 1024
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return null
        return decodeBytesSmartCharset(resp.bodyBytes, charsetHint) to resp.finalUrl.ifBlank { url }
    }

    internal fun decodeBytesSmartCharset(bytes: ByteArray, charsetHint: String? = null): String {
        if (bytes.isEmpty()) return ""
        if (!charsetHint.isNullOrBlank()) {
            val cs = if (charsetHint.lowercase(Locale.ROOT).startsWith("gb")) gbkCharset
            else runCatching { Charset.forName(charsetHint) }.getOrDefault(StandardCharsets.UTF_8)
            return String(bytes, cs)
        }
        val asciiHead = String(bytes, 0, minOf(bytes.size, 2048), StandardCharsets.ISO_8859_1)
        val metaCs = metaCharsetRegex.find(asciiHead)?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT).orEmpty()
        if (metaCs.startsWith("gb")) {
            return String(bytes, gbkCharset)
        }
        // 严格校验是否合法 UTF-8，若含非 UTF-8 字节序列则自动回退 GB18030
        val utf8Valid = runCatching {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrNull()
        return utf8Valid ?: String(bytes, gbkCharset)
    }

    private fun parseLegadoBookList(
        bodyText: String,
        pageUrl: String,
        ruleObj: JsonObject,
        providerId: String,
        providerName: String,
        defaultCategory: String,
        isAdult: Boolean
    ): List<NovelBookItem> {
        val listRule = ruleObj.str("bookList")
        if (listRule.isBlank()) return emptyList()
        val nodes = evalItems(bodyText, listRule)
        val out = ArrayList<NovelBookItem>()
        for (node in nodes.take(30)) {
            val title = node.evalField(ruleObj.str("name"), pageUrl).replace(Regex("<[^>]+>"), "").trim()
            val rawHref = node.evalField(ruleObj.str("bookUrl"), pageUrl, defaultAttr = "href")
            val bookUrl = resolveUrl(pageUrl, rawHref)
            if (title.isBlank() || bookUrl.isBlank()) continue
            val author = node.evalField(ruleObj.str("author"), pageUrl)
                .replace("作者：", "")
                .replace("作者:", "")
                .trim()
            val cover = resolveUrl(pageUrl, node.evalField(ruleObj.str("coverUrl"), pageUrl, defaultAttr = "src"))
            val kind = node.evalField(ruleObj.str("kind"), pageUrl).ifBlank { defaultCategory }
            val words = node.evalField(ruleObj.str("wordCount"), pageUrl)
            val intro = node.evalField(ruleObj.str("intro"), pageUrl)
            val latest = node.evalField(ruleObj.str("lastChapter"), pageUrl)
            out.add(
                NovelBookItem(
                    id = "$providerId|$bookUrl",
                    providerId = providerId,
                    providerName = providerName,
                    sourceBookId = bookUrl,
                    title = title,
                    author = author,
                    coverUrl = if (cover.startsWith("http", ignoreCase = true)) cover else "",
                    category = kind,
                    wordCountText = words,
                    intro = intro,
                    latestChapter = latest,
                    isAdult = isAdult
                )
            )
        }
        return out
    }

    private suspend fun searchYiciyuanComics(
        source: ComicSourceItem,
        root: JsonObject,
        keyword: String,
        httpClient: ProbeHttpClient,
        httpsOnly: Boolean
    ): List<ComicBookItem> {
        val baseUrl = cleanBaseUrl(root.str("bookSourceUrl").ifBlank { root.str("sourceUrl") }.ifBlank { source.url })
        val sUrl = root.str("ruleSearchUrl")
        val spec = buildRequestSpec(baseUrl, sUrl, keyword, 1, root.str("httpUserAgent")) ?: return emptyList()
        val fetched = executeSpecFetch(spec, httpClient, httpsOnly) ?: return emptyList()
        return parseYiciyuanComicList(source, root, fetched.first, fetched.second.ifBlank { spec.url })
    }

    private fun parseYiciyuanComicList(
        source: ComicSourceItem,
        root: JsonObject,
        bodyText: String,
        pageUrl: String
    ): List<ComicBookItem> {
        val baseUrl = cleanBaseUrl(root.str("bookSourceUrl").ifBlank { root.str("sourceUrl") }.ifBlank { source.url })
        val listRule = root.str("ruleSearchList").ifBlank { root.str("ruleSearchResultList") }
        val nodes = evalItems(bodyText, listRule)
        val out = ArrayList<ComicBookItem>()
        for (n in nodes.take(28)) {
            val title = n.evalField(root.str("ruleSearchName").ifBlank { "a@text" }, pageUrl).trim()
            val href = resolveUrl(pageUrl, n.evalField(root.str("ruleSearchNoteUrl").ifBlank { "a@href" }, pageUrl, defaultAttr = "href"))
            if (title.isBlank() || href.isBlank()) continue
            val cover = resolveUrl(pageUrl, n.evalField(root.str("ruleSearchCoverUrl").ifBlank { "img@src" }, pageUrl, defaultAttr = "src"))
            val author = n.evalField(root.str("ruleSearchAuthor"), pageUrl)
            val tags = n.evalField(root.str("ruleSearchKind").ifBlank { root.str("ruleSearchLastChapter") }, pageUrl)
            out.add(
                ComicBookItem(
                    id = "$COMIC_DYN_PREFIX${source.id}|$href",
                    providerId = "$COMIC_DYN_PREFIX${source.id}",
                    providerName = source.name,
                    sourceComicId = href,
                    title = title,
                    author = author,
                    coverUrl = if (cover.startsWith("http", ignoreCase = true)) cover else "",
                    coverReferer = "$baseUrl/",
                    tags = tags.ifBlank { "异次元图源" },
                    detailUrl = href
                )
            )
        }
        return out
    }

    private suspend fun searchLegadoComics(
        source: ComicSourceItem,
        root: JsonObject,
        keyword: String,
        httpClient: ProbeHttpClient,
        httpsOnly: Boolean
    ): List<ComicBookItem> {
        val baseUrl = cleanBaseUrl(root.str("bookSourceUrl").ifBlank { source.url })
        val spec = buildRequestSpec(baseUrl, root.str("searchUrl"), keyword, 1, root.str("header")) ?: return emptyList()
        val fetched = executeSpecFetch(spec, httpClient, httpsOnly) ?: return emptyList()
        val ruleSearch = root["ruleSearch"] as? JsonObject ?: return emptyList()
        return parseLegadoComicList(source, ruleSearch, fetched.first, fetched.second.ifBlank { spec.url })
    }

    private fun parseLegadoComicList(
        source: ComicSourceItem,
        ruleObj: JsonObject,
        bodyText: String,
        pageUrl: String
    ): List<ComicBookItem> {
        val baseUrl = cleanBaseUrl(source.url)
        val nodes = evalItems(bodyText, ruleObj.str("bookList"))
        val out = ArrayList<ComicBookItem>()
        for (n in nodes.take(28)) {
            val title = n.evalField(ruleObj.str("name"), pageUrl).trim()
            val href = resolveUrl(pageUrl, n.evalField(ruleObj.str("bookUrl"), pageUrl, defaultAttr = "href"))
            if (title.isBlank() || href.isBlank()) continue
            val cover = resolveUrl(pageUrl, n.evalField(ruleObj.str("coverUrl"), pageUrl, defaultAttr = "src"))
            out.add(
                ComicBookItem(
                    id = "$COMIC_DYN_PREFIX${source.id}|$href",
                    providerId = "$COMIC_DYN_PREFIX${source.id}",
                    providerName = source.name,
                    sourceComicId = href,
                    title = title,
                    author = n.evalField(ruleObj.str("author"), pageUrl),
                    coverUrl = if (cover.startsWith("http", ignoreCase = true)) cover else "",
                    coverReferer = "$baseUrl/",
                    tags = n.evalField(ruleObj.str("kind"), pageUrl).ifBlank { "阅读漫画源" },
                    intro = n.evalField(ruleObj.str("intro"), pageUrl),
                    detailUrl = href
                )
            )
        }
        return out
    }

    /* ==================== 通用 DOM / JSON 选择器求值器 ==================== */

    private sealed class EvalNode {
        data class Dom(val element: Element) : EvalNode()
        data class JsonNode(val element: JsonElement) : EvalNode()

        fun evalField(rawRule: String, pageUrl: String, defaultAttr: String = "text"): String {
            if (rawRule.isBlank()) return ""
            val cleanRule = stripTrailingJsAndHeader(rawRule)
            if (cleanRule.isBlank()) return ""
            val (selectorPart, regexTransform) = splitRegexTransform(cleanRule)
            val alternatives = splitFallbackAlternatives(selectorPart)
            for (alt in alternatives) {
                val v = when (this) {
                    is Dom -> evalDomString(element, alt.trim(), defaultAttr)
                    is JsonNode -> evalJsonString(element, alt.trim())
                }.trim()
                if (v.isNotEmpty()) {
                    return if (regexTransform != null) applySingleTransform(v, regexTransform, pageUrl) else v
                }
            }
            return ""
        }
    }

    private fun evalItems(bodyText: String, rawListRule: String): List<EvalNode> {
        val cleanRule = stripTrailingJsAndHeader(rawListRule)
        if (cleanRule.isBlank()) return emptyList()
        val trimmedBody = bodyText.trimStart()
        val looksJson = (trimmedBody.startsWith("{") || trimmedBody.startsWith("[")) &&
            (cleanRule.startsWith("$") || cleanRule.startsWith("@json:", ignoreCase = true) || !cleanRule.contains("@"))
        if (looksJson) {
            val rootEl = runCatching { json.parseToJsonElement(trimmedBody) }.getOrNull()
            if (rootEl != null) {
                for (alt in splitFallbackAlternatives(cleanRule)) {
                    val found = selectJsonArray(rootEl, alt.removePrefix("@json:").removePrefix("$."))
                    if (found.isNotEmpty()) return found.map { EvalNode.JsonNode(it) }
                }
            }
        }
        val doc = runCatching { Jsoup.parse(bodyText) }.getOrNull() ?: return emptyList()
        for (alt in splitFallbackAlternatives(cleanRule)) {
            val els = selectLegadoDomElements(Elements(doc), alt.trim())
            if (els.isNotEmpty()) return els.map { EvalNode.Dom(it) }
        }
        return emptyList()
    }

    private fun evalStringFromBody(bodyText: String, rawRule: String, pageUrl: String, defaultAttr: String = "text"): String {
        val doc = runCatching { Jsoup.parse(bodyText) }.getOrNull() ?: return ""
        return EvalNode.Dom(doc).evalField(rawRule, pageUrl, defaultAttr)
    }

    private fun evalContentHtmlOrText(html: String, rawRule: String, pageUrl: String): String {
        val doc = runCatching { Jsoup.parse(html) }.getOrNull() ?: return ""
        val cleanRule = stripTrailingJsAndHeader(rawRule).ifBlank { "#content||.content||#chaptercontent||article" }
        val (selectorPart, transform) = splitRegexTransform(cleanRule)
        for (alt in splitFallbackAlternatives(selectorPart)) {
            val v = evalDomString(doc, alt.trim(), defaultAttr = "html")
            if (v.isNotBlank()) {
                return if (transform != null) applySingleTransform(v, transform, pageUrl) else v
            }
        }
        return ""
    }

    private fun extractImageUrlsFromContentRule(html: String, rawRule: String, pageUrl: String): List<String> {
        val cleanRule = stripTrailingJsAndHeader(rawRule)
        val (_, transform) = splitRegexTransform(cleanRule)
        val urls = LinkedHashSet<String>()

        val doc = runCatching { Jsoup.parse(html) }.getOrNull()
        if (doc != null && cleanRule.isNotBlank() && !cleanRule.startsWith("@js:")) {
            val (selectorPart, _) = splitRegexTransform(cleanRule)
            for (alt in splitFallbackAlternatives(selectorPart)) {
                val steps = alt.split('@').map { it.trim() }.filter { it.isNotEmpty() }
                val attrName = steps.lastOrNull()?.takeIf {
                    it in setOf("src", "data-src", "data-original", "data-lazy-src", "html")
                } ?: "src"
                val elemSteps = if (steps.size > 1 && steps.last() == attrName) steps.dropLast(1) else steps
                val elements = selectLegadoDomElements(Elements(doc), elemSteps.joinToString("@"))
                for (el in elements) {
                    if (attrName == "html") {
                        imgUrlInHtmlRegex.findAll(el.html()).forEach { m ->
                            val u = resolveUrl(pageUrl, m.groupValues[1])
                            if (u.startsWith("http", ignoreCase = true)) urls.add(u)
                        }
                    } else {
                        val rawSrc = el.attr(attrName)
                            .ifBlank { el.attr("data-original") }
                            .ifBlank { el.attr("data-src") }
                            .ifBlank { el.attr("src") }
                        var resolved = resolveUrl(pageUrl, rawSrc)
                        if (transform != null) resolved = applySingleTransform(resolved, transform, pageUrl)
                        if (resolved.startsWith("http", ignoreCase = true)) urls.add(resolved)
                    }
                }
                if (urls.isNotEmpty()) break
            }
        }

        // 通用图片扫描兜底
        if (urls.isEmpty()) {
            imgUrlInHtmlRegex.findAll(html).forEach { m ->
                val u = resolveUrl(pageUrl, m.groupValues[1])
                if (u.startsWith("http", ignoreCase = true) && !u.contains("logo", ignoreCase = true) && !u.contains("avatar", ignoreCase = true)) {
                    urls.add(u)
                }
            }
        }
        return urls.toList()
    }

    private fun evalDomString(root: Element, chain: String, defaultAttr: String): String {
        if (chain.isBlank()) return ""
        val cleanChain = chain.removePrefix("@css:")
        val parts = cleanChain.split('@').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return ""

        val terminalAttrs = setOf(
            "text", "textnodes", "owntext", "html", "all",
            "href", "src", "data-src", "data-original", "data-lazy-src", "content", "title", "alt", "value"
        )
        val lastLower = parts.last().lowercase(Locale.ROOT)
        val isTerminalAttr = parts.size > 1 && (lastLower in terminalAttrs || !lastLower.contains('.'))
        val attr = if (isTerminalAttr) parts.last() else defaultAttr
        val selectorChain = if (isTerminalAttr) parts.dropLast(1).joinToString("@") else cleanChain

        val targetElements = if (selectorChain.isBlank()) Elements(root) else selectLegadoDomElements(Elements(root), selectorChain)
        if (targetElements.isEmpty()) return ""

        return when (attr.lowercase(Locale.ROOT)) {
            "text" -> targetElements.joinToString(" ") { it.text() }.trim()
            "owntext" -> targetElements.joinToString(" ") { it.ownText() }.trim()
            "textnodes" -> targetElements.flatMap { it.textNodes() }.joinToString("\n") { it.text().trim() }.trim()
            "html", "all" -> targetElements.joinToString("\n") { it.html() }
            else -> targetElements.firstNotNullOfOrNull { el ->
                el.attr(attr).trim().takeIf { it.isNotEmpty() }
            }.orEmpty()
        }
    }

    private fun selectLegadoDomElements(initial: Elements, chain: String): Elements {
        var current = initial
        val steps = chain.split('@').map { it.trim() }.filter { it.isNotEmpty() }
        for (rawStep in steps) {
            if (current.isEmpty()) break
            if (rawStep.equals("children", ignoreCase = true)) {
                val kids = Elements()
                current.forEach { kids.addAll(it.children()) }
                current = kids
                continue
            }
            if (rawStep.startsWith("text.")) {
                val targetText = rawStep.removePrefix("text.").trim()
                val matched = Elements()
                current.forEach { el ->
                    el.select("a, button, span").forEach { cand ->
                        if (cand.text().contains(targetText)) matched.add(cand)
                    }
                }
                current = matched
                continue
            }

            // 解析位置下标后缀（如 .section-list.1 / a.0 / td.-1）
            var stepBody = rawStep
            var pickIndex: Int? = null
            when {
                stepBody.startsWith("class.") -> {
                    val rest = stepBody.removePrefix("class.")
                    val pm = positionalSuffixRegex.matchEntire(rest)
                    val cls = if (pm != null) {
                        pickIndex = pm.groupValues[2].toIntOrNull()
                        pm.groupValues[1]
                    } else rest
                    stepBody = "." + cls.trim().split(Regex("\\s+")).joinToString(".")
                }
                stepBody.startsWith("id.") -> {
                    stepBody = "#" + stepBody.removePrefix("id.").trim()
                }
                stepBody.startsWith("tag.") -> {
                    val rest = stepBody.removePrefix("tag.")
                    val pm = positionalSuffixRegex.matchEntire(rest)
                    stepBody = if (pm != null) {
                        pickIndex = pm.groupValues[2].toIntOrNull()
                        pm.groupValues[1]
                    } else rest
                }
                else -> {
                    val pm = positionalSuffixRegex.matchEntire(stepBody)
                    if (pm != null) {
                        pickIndex = pm.groupValues[2].toIntOrNull()
                        stepBody = pm.groupValues[1]
                    }
                }
            }

            val next = Elements()
            for (el in current) {
                val found = runCatching { el.select(stepBody) }.getOrNull() ?: continue
                if (pickIndex != null && found.isNotEmpty()) {
                    val idx = if (pickIndex < 0) found.size + pickIndex else pickIndex
                    if (idx in found.indices) next.add(found[idx])
                } else {
                    next.addAll(found)
                }
            }
            current = next
        }
        return current
    }

    private fun selectJsonArray(root: JsonElement, path: String): List<JsonElement> {
        var cur: List<JsonElement> = listOf(root)
        val tokens = path.replace("[*]", "").split('.').map { it.trim() }.filter { it.isNotEmpty() && it != "$" }
        for (tk in tokens) {
            val next = ArrayList<JsonElement>()
            for (item in cur) {
                when (item) {
                    is JsonObject -> item[tk]?.let { v ->
                        if (v is JsonArray) next.addAll(v) else next.add(v)
                    }
                    is JsonArray -> item.forEach { sub ->
                        (sub as? JsonObject)?.get(tk)?.let { v ->
                            if (v is JsonArray) next.addAll(v) else next.add(v)
                        }
                    }
                    else -> {}
                }
            }
            cur = next
        }
        return if (cur.size == 1 && cur[0] is JsonArray) (cur[0] as JsonArray).toList() else cur
    }

    private fun evalJsonString(node: JsonElement, path: String): String {
        val clean = path.removePrefix("$.").trim()
        if (clean.isEmpty()) return (node as? JsonPrimitive)?.content.orEmpty()
        var cur: JsonElement? = node
        for (tk in clean.split('.')) {
            if (tk.isEmpty()) continue
            cur = (cur as? JsonObject)?.get(tk)
        }
        return (cur as? JsonPrimitive)?.content?.takeIf { it != "null" }.orEmpty()
    }

    private fun stripTrailingJsAndHeader(raw: String): String {
        return raw
            .substringBefore("\n@js:")
            .substringBefore("@js:")
            .substringBefore("<js>")
            .substringBefore("\n@Header:")
            .substringBefore("@Header:")
            .trim()
    }

    private fun splitFallbackAlternatives(rule: String): List<String> {
        if (rule.contains("||")) return rule.split("||").map { it.trim() }.filter { it.isNotEmpty() }
        if (rule.contains("|\n") || rule.contains("|.")) return rule.split('|').map { it.trim() }.filter { it.isNotEmpty() }
        return listOf(rule)
    }

    private fun splitRegexTransform(rule: String): Pair<String, Pair<String, String>?> {
        if (rule.contains("##")) {
            val parts = rule.split("##")
            val sel = parts[0]
            val pat = parts.getOrNull(1).orEmpty()
            val rep = parts.getOrNull(2).orEmpty()
            return if (pat.isNotEmpty()) sel to (pat to rep) else sel to null
        }
        // 异次元常见 img@data-src#https#http
        val sharpCount = rule.count { it == '#' }
        if (sharpCount >= 2 && !rule.trimStart().startsWith("#")) {
            val firstSharp = rule.indexOf('#')
            val parts = rule.substring(firstSharp + 1).split('#')
            if (parts.size >= 2 && parts[0].isNotEmpty()) {
                return rule.substring(0, firstSharp) to (parts[0] to parts[1])
            }
        }
        return rule to null
    }

    private fun applySingleTransform(value: String, transform: Pair<String, String>, pageUrl: String): String {
        return runCatching {
            value.replace(Regex(transform.first), transform.second.replace("host", pageUrl))
        }.getOrDefault(value)
    }

    private fun applyReplaceRegexRule(text: String, replaceRule: String): String {
        var result = text
        val segments = replaceRule.removePrefix("##").split("##")
        if (segments.isNotEmpty() && segments[0].isNotEmpty()) {
            val pat = segments[0]
            val rep = segments.getOrNull(1).orEmpty()
            result = runCatching { result.replace(Regex(pat), rep) }.getOrDefault(result)
        }
        return result
    }

    private fun normalizeChapterOrder(chapters: List<ComicChapterItem>): List<ComicChapterItem> {
        if (chapters.size < 3) return chapters
        // 若第 1 项标题数字明显大于最后一项（如“第120话”排在“第1话”前），自动反转为从第1话开始的正序
        val numRegex = Regex("""(\d+)""")
        val firstNum = numRegex.find(chapters.first().title)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val lastNum = numRegex.find(chapters.last().title)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val ordered = if (firstNum != null && lastNum != null && firstNum > lastNum + 1) {
            chapters.asReversed()
        } else {
            chapters
        }
        return ordered.mapIndexed { idx, c -> c.copy(index = idx) }
    }

    private fun parseExploreEntries(raw: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        // 支持 `标题::url` 行或 JSON 数组 `[{"title":"...","url":"..."}]`
        val trimmed = raw.trim()
        if (trimmed.startsWith("[")) {
            val arr = runCatching { json.parseToJsonElement(trimmed) as? JsonArray }.getOrNull()
            arr?.forEach { el ->
                val o = el as? JsonObject ?: return@forEach
                val t = o.str("title")
                val u = o.str("url")
                if (u.isNotBlank()) out.add(t to u)
            }
            return out
        }
        for (line in trimmed.split('\n', '&')) {
            val l = line.trim()
            if (l.contains("::")) {
                val title = l.substringBefore("::").trim()
                val url = l.substringAfter("::").trim()
                if (url.isNotBlank()) out.add(title to url)
            }
        }
        return out
    }

    private fun cleanBaseUrl(raw: String): String {
        return raw.substringBefore('#').substringBefore(',').trim().trimEnd('/')
    }

    private fun resolveUrl(baseUrl: String, href: String): String {
        val h = href.trim()
        if (h.isEmpty()) return ""
        if (h.startsWith("http://", ignoreCase = true) || h.startsWith("https://", ignoreCase = true)) return h
        if (h.startsWith("//")) {
            val scheme = if (baseUrl.startsWith("http://", ignoreCase = true)) "http:" else "https:"
            return "$scheme$h"
        }
        return runCatching { URI(baseUrl.trimEnd('/') + "/").resolve(h).toString() }
            .getOrDefault(if (h.startsWith("/")) "${baseUrl.substringBefore("/", baseUrl)}$h" else "$baseUrl/$h")
    }

    private fun buildBaseHeaders(baseUrl: String, headerRaw: String): Map<String, String> {
        val ua = ComicSourceEngine.extractCleanUserAgent(headerRaw)
        val out = LinkedHashMap<String, String>()
        out["User-Agent"] = ua
        if (baseUrl.startsWith("http", ignoreCase = true)) {
            out["Referer"] = "${baseUrl.trimEnd('/')}/"
        }
        return out
    }

    private fun parseObj(raw: String): JsonObject? =
        runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.content?.trim()?.takeIf { it != "null" }.orEmpty()
}
