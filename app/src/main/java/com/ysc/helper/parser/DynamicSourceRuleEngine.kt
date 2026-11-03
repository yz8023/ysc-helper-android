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
import com.ysc.helper.model.SourceCategoryOption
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
import java.util.Base64
import java.util.Locale

/**
 * V5.1.1 动态书源/漫画源规则执行引擎：
 *
 * 1. 按源动态提取原生分类目录（异次元 `ruleFindUrl` / 开源阅读 `exploreUrl`：支持 `标题::url` 多行与 `&&` 分隔而绝不误切 URL `&` 参数、
 *    支持 JSON 数组分类并自动跳过空 URL 分组标题、支持简单 `<js>` 静态分类提取，纯搜索源自动生成关键词分类兜底）
 * 2. 完整兼容 Legado / 异次元选择器语法：
 *    - 单词终端属性（`text`、`href`、`html`、`src`、`textNodes`、`ownText`）与链式选择器（`id.catalog.0@tag.ul.0@tag.a[-1:0]`）
 *    - 绝不将末尾 HTML 标签名（如 `.chapter-list@li@a`、`#list@dd@a`、`#content@p`）误判为属性
 *    - 支持前导 `-` 倒序列表、切片与排除下标（`.0`、`.-1`、`[-1:0]`、`!0`、`[!0]`）、`&&` 合并、XPath（`//div[...]`）
 *    - 支持 `<js>...</js>` 前置过滤块剥离、JSONPath 通配符 `.*`、`{{$.id}}` 模板插值与 URL 尾部 `,{"webView":true}` 参数清洗
 * 3. 智能章节/正文/图页兜底提取（含 JSON 图页数组、`qTcms_S_m_murl_e` Base64 图组与 `<script>` 图床数组提取）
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
        """(?:data-original|data-src|data-lazy-src|data-echo|data-url|real-src|_src|src)\s*=\s*["'](https?://[^"'<>]+|//[^"'<>]+|/[^"'<>\s]+\.(?:jpg|jpeg|png|webp)[^"'<>]*)["']""",
        RegexOption.IGNORE_CASE
    )
    private val scriptImgUrlRegex = Regex(
        """["'](https?:\\?/\\?/[^"'\s<>]+?\.(?:jpg|jpeg|png|webp)(?:\?[^"'\s<>]*)?)["']""",
        RegexOption.IGNORE_CASE
    )
    private val qtcmsBase64Regex = Regex(
        """qTcms_S_m_murl_e\s*=\s*["']([A-Za-z0-9+/=]{16,})["']"""
    )
    private val literalUrlInJsRegex = Regex(
        """["'`](https?://[^"'`\s]+|/[^"'`\s]*\{\{key\}\}[^"'`\s]*)["'`]""",
        RegexOption.IGNORE_CASE
    )
    private val jsBlockRegex = Regex("""<js>[\s\S]*?</js>""", RegexOption.IGNORE_CASE)
    private val jsPushCategoryRegex = Regex(
        """push\s*\(\s*["']([^"']{1,24})["']\s*,\s*["']([^"']+)["']""",
        RegexOption.IGNORE_CASE
    )
    private val jsonPlaceholderRegex = Regex("""\{\{\s*\$\.([a-zA-Z0-9_.\[\]]+)\s*\}\}""")
    private val inlineHeaderRegex = Regex("""@Header:\s*(\{[^\r\n]+\})""", RegexOption.IGNORE_CASE)
    private val decorativeBulletRegex = Regex("""^[◯⚪︎⚬🔹☄️▪•·★☆\s]+""")

    private val terminalAttrs = setOf(
        "text", "textnodes", "owntext", "html", "all",
        "href", "src", "data-src", "data-original", "data-lazy-src",
        "data-echo", "data-url", "data-img", "real-src", "_src",
        "content", "title", "alt", "value"
    )

    private val DEFAULT_COMIC_SEARCH_FALLBACKS = listOf(
        "恋爱", "热血", "玄幻", "奇幻", "冒险", "古风", "都市", "搞笑"
    )
    private val DEFAULT_NOVEL_SEARCH_FALLBACKS = listOf(
        "玄幻", "修仙", "都市", "仙侠", "历史", "科幻", "言情", "悬疑"
    )

    fun isDynamicNovelProvider(providerId: String): Boolean = providerId.startsWith(NOVEL_DYN_PREFIX)
    fun isDynamicComicProvider(providerId: String): Boolean = providerId.startsWith(COMIC_DYN_PREFIX)

    private val disguisedComicKeywords = listOf(
        "漫客栈", "爱优漫", "大魔兔", "禁嫚", "禁漫", "包子漫画", "快看漫画",
        "哔哩哔哩漫画", "腾讯动漫", "拷贝漫画", "漫画台", "动漫之家", "韩漫", "本子"
    )

    /**
     * 严格判定某条开源阅读规则是否为伪装成 `bookSourceType=0` 的漫画/图片源或纯 Rhino JS 空壳源：
     * 直接阻断《妖神记》被路由到 `漫客栈🎃`（imageStyle=FULL 图源）导致 973 章全写出 `[本章内容暂缺]` 的核心隐患！
     */
    internal fun isComicOrUnreadableNovelRuleObj(root: JsonObject): Boolean {
        val sourceType = (root["bookSourceType"] as? JsonPrimitive)?.content?.trim()?.toIntOrNull() ?: 0
        if (sourceType != 0) return true

        val name = root.str("bookSourceName")
        val group = root.str("bookSourceGroup")
        val nameAndGroup = "$name $group".lowercase(Locale.ROOT)
        if (disguisedComicKeywords.any { nameAndGroup.contains(it.lowercase(Locale.ROOT)) }) return true
        if (group.contains("漫画") || group.contains("图源") || group.contains("有声") || group.contains("听书")) return true

        val ruleContent = root["ruleContent"] as? JsonObject
        val imgStyle = ruleContent?.str("imageStyle").orEmpty()
        if (imgStyle.equals("FULL", ignoreCase = true)) return true

        val rawContentRule = ruleContent?.str("content").orEmpty().trim()
        val lowContent = rawContentRule.lowercase(Locale.ROOT)
        if (lowContent.contains("<img") || lowContent.contains("@img@") ||
            lowContent.contains("@data-src") || lowContent.contains("$..image") ||
            lowContent.contains("page[*]image")
        ) {
            return true
        }
        // 正文规则完全是纯 JS 动态解密且剥离后无任何静态选择器时，静态引擎无法提取文字，提前剔除避免空章
        if (rawContentRule.isNotEmpty() && stripJsWrappersAndHeaders(rawContentRule).isBlank()) {
            return true
        }

        val rawTocList = (root["ruleToc"] as? JsonObject)?.str("chapterList").orEmpty().trim()
        if (rawTocList.startsWith("+@js:", ignoreCase = true) ||
            rawTocList.startsWith("+<js>", ignoreCase = true) ||
            (rawTocList.isNotEmpty() && stripJsWrappersAndHeaders(rawTocList).isBlank())
        ) {
            return true
        }
        return false
    }

    /**
     * 判断开源阅读 JSON 对象是否为伪装在 `bookSourceType=0` 下的漫画规则（可转交给漫画引擎复用）
     */
    fun isLegadoComicRuleObj(root: JsonObject): Boolean {
        val sourceType = (root["bookSourceType"] as? JsonPrimitive)?.content?.trim()?.toIntOrNull() ?: 0
        if (sourceType == 2) return true
        val ruleContent = root["ruleContent"] as? JsonObject
        if (ruleContent?.str("imageStyle").equals("FULL", ignoreCase = true)) return true
        val group = root.str("bookSourceGroup")
        return group.contains("漫画") || group.contains("图源")
    }

    fun canExecuteNovelRule(item: NovelSourceItem): Boolean {
        if (!item.available || item.rawJsonText.isBlank()) return false
        val root = parseObj(item.rawJsonText) ?: return false
        if (isComicOrUnreadableNovelRuleObj(root)) return false
        val searchUrl = root.str("searchUrl")
        val exploreUrl = root.str("exploreUrl")
        if (searchUrl.isBlank() && exploreUrl.isBlank()) return false
        val ruleSearch = root["ruleSearch"] as? JsonObject
        val ruleExplore = root["ruleExplore"] as? JsonObject
        val hasListRule = !ruleSearch?.str("bookList").isNullOrBlank() || !ruleExplore?.str("bookList").isNullOrBlank()
        return hasListRule && (!isPureUnresolvableJs(searchUrl) || !isPureUnresolvableJs(exploreUrl))
    }

    fun canExecuteComicRule(item: ComicSourceItem): Boolean {
        if (!item.available || item.rawJsonText.isBlank()) return false
        val root = parseObj(item.rawJsonText) ?: return false
        return if (item.origin == ComicSourceOrigin.YICIYUAN) {
            val sUrl = root.str("ruleSearchUrl")
            val fUrl = root.str("ruleFindUrl")
            val sList = root.str("ruleSearchList")
                .ifBlank { root.str("ruleFindList") }
                .ifBlank { root.str("ruleSearchResultList") }
            (sUrl.isNotBlank() || fUrl.isNotBlank()) && sList.isNotBlank() &&
                (!isPureUnresolvableJs(sUrl) || fUrl.isNotBlank())
        } else {
            val sUrl = root.str("searchUrl")
            val eUrl = root.str("exploreUrl")
            val ruleSearch = root["ruleSearch"] as? JsonObject
            val ruleExplore = root["ruleExplore"] as? JsonObject
            val hasList = !ruleSearch?.str("bookList").isNullOrBlank() || !ruleExplore?.str("bookList").isNullOrBlank()
            (sUrl.isNotBlank() || eUrl.isNotBlank()) && hasList &&
                (!isPureUnresolvableJs(sUrl) || eUrl.isNotBlank())
        }
    }

    private fun isPureUnresolvableJs(rawTemplate: String): Boolean {
        val t = rawTemplate.trim()
        if (t.isEmpty()) return true
        if (!t.startsWith("@js:", ignoreCase = true) && !t.startsWith("<js>", ignoreCase = true)) {
            return false
        }
        if (t.contains("bing.com", ignoreCase = true) || t.contains("eval(", ignoreCase = true)) return true
        val afterJs = if (t.startsWith("<js>", ignoreCase = true)) t.substringAfter("</js>", "") else ""
        if (afterJs.isNotBlank()) return false
        return literalUrlInJsRegex.find(t) == null && jsPushCategoryRegex.find(t) == null
    }

    /* ==================== 0. 按源动态提取原生分类列表（解决“该分类没有东西”） ==================== */

    fun getComicSourceCategories(source: ComicSourceItem): List<SourceCategoryOption> {
        val root = parseObj(source.rawJsonText) ?: return buildSearchFallbackCategories(isComic = true)
        val rawExplore = if (source.origin == ComicSourceOrigin.YICIYUAN) {
            root.str("ruleFindUrl")
        } else {
            root.str("exploreUrl")
        }
        val parsed = parseExploreEntries(rawExplore)
        if (parsed.isNotEmpty()) {
            return buildOrderedCategoryOptions(parsed)
        }
        return buildSearchFallbackCategories(isComic = true)
    }

    fun getNovelSourceCategories(source: NovelSourceItem): List<SourceCategoryOption> {
        val root = parseObj(source.rawJsonText) ?: return buildSearchFallbackCategories(isComic = false)
        val parsed = parseExploreEntries(root.str("exploreUrl"))
        if (parsed.isNotEmpty()) {
            return buildOrderedCategoryOptions(parsed)
        }
        return buildSearchFallbackCategories(isComic = false)
    }

    private fun buildOrderedCategoryOptions(entries: List<Pair<String, String>>): List<SourceCategoryOption> {
        val normal = ArrayList<SourceCategoryOption>()
        val rootHomeOnly = ArrayList<SourceCategoryOption>()
        val seenLabels = HashSet<String>()

        entries.forEachIndexed { idx, (rawTitle, urlTpl) ->
            val cleanTitle = rawTitle.replace(decorativeBulletRegex, "").trim().ifBlank { "分类${idx + 1}" }
            if (!seenLabels.add("$cleanTitle|$urlTpl")) return@forEachIndexed
            val opt = SourceCategoryOption(
                id = "explore::$idx::$cleanTitle",
                label = cleanTitle,
                urlTemplate = urlTpl,
                isSearchFallback = false
            )
            // 异次元常见第1项 `◯ 主页 ::https://xxx.com/` 指向纯首页根路径而非分类列表，将其排在真实分类之后，确保默认首项即有内容
            if (isBareHomepageEntry(cleanTitle, urlTpl) && entries.size > 1) {
                rootHomeOnly.add(opt)
            } else {
                normal.add(opt)
            }
        }
        return (normal + rootHomeOnly).take(36)
    }

    private fun isBareHomepageEntry(title: String, urlTpl: String): Boolean {
        if (!title.contains("主页") && !title.contains("首页")) return false
        val stripped = urlTpl.substringBefore("@Header:").substringBefore(",{").trim()
        val pathPart = if (stripped.startsWith("http", ignoreCase = true)) {
            stripped.substringAfter("://").substringAfter('/', "")
        } else {
            stripped.trimStart('/')
        }
        return pathPart.isEmpty() || pathPart.equals("index.html", ignoreCase = true)
    }

    private fun buildSearchFallbackCategories(isComic: Boolean): List<SourceCategoryOption> {
        val kws = if (isComic) DEFAULT_COMIC_SEARCH_FALLBACKS else DEFAULT_NOVEL_SEARCH_FALLBACKS
        return kws.map { kw ->
            SourceCategoryOption(
                id = "kw::$kw",
                label = kw,
                urlTemplate = kw,
                isSearchFallback = true
            )
        }
    }

    /**
     * 解析异次元 `ruleFindUrl` 或开源阅读 `exploreUrl`：
     * - 支持 JSON 数组 `[{"title":"...", "url":"..."}]`（自动跳过 `url == ""` 的分组标题行）
     * - 支持多行 `\n` 或双与号 `&&` 分隔的 `标题::url`（绝不按单 `&` 切割，完整保留 URL 查询参数！）
     * - 支持简单 `<js>` 脚本中的 `push("标题", "url")` 静态分类提取
     */
    internal fun parseExploreEntries(raw: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return out

        // 1. 若主体（或剥离前置 <js> 后）是 JSON 数组
        val afterJs = trimmed.replace(jsBlockRegex, "").trim()
        val jsonCandidate = when {
            trimmed.startsWith("[") -> trimmed
            afterJs.startsWith("[") -> afterJs
            else -> ""
        }
        if (jsonCandidate.isNotEmpty()) {
            val arr = runCatching { json.parseToJsonElement(jsonCandidate) as? JsonArray }.getOrNull()
            arr?.forEach { el ->
                val o = el as? JsonObject ?: return@forEach
                val t = o.str("title")
                val u = o.str("url")
                if (u.isNotBlank() && !u.startsWith("javascript:", ignoreCase = true)) {
                    out.add(t.ifBlank { "精选" } to u)
                }
            }
            if (out.isNotEmpty()) return out
        }

        // 2. 标准 `标题::url` 格式（仅按换行或 `&&` 分割，严禁切割单 `&` 查询参数！）
        val textToSplit = if (afterJs.contains("::")) afterJs else trimmed
        if (!textToSplit.startsWith("@js:", ignoreCase = true)) {
            for (segment in textToSplit.split(Regex("""\r?\n|&&"""))) {
                val seg = segment.trim()
                if (seg.contains("::")) {
                    val title = seg.substringBefore("::").trim()
                    val url = seg.substringAfter("::").trim()
                    if (url.isNotEmpty() && !url.startsWith("javascript:", ignoreCase = true)) {
                        out.add(title.ifBlank { "分类" } to url)
                    }
                }
            }
            if (out.isNotEmpty()) return out
        }

        // 3. 简单 JS `push("排行", "/manga-rank/")` 静态分类提取
        for (m in jsPushCategoryRegex.findAll(trimmed)) {
            val t = m.groupValues[1].trim()
            val u = m.groupValues[2].trim()
            if (t.isNotEmpty() && u.isNotEmpty() && !u.contains("' +") && !u.contains("\"+")) {
                out.add(t to u)
            }
        }
        return out
    }

    /* ==================== 1. 动态小说书源：搜索 / 按源分类浏览 / 目录 / 正文 ==================== */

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
            primaryRule = ruleSearch,
            fallbackRule = null,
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
        val categories = getNovelSourceCategories(source)
        val chosen = resolveChosenCategory(categories, categoryHint)

        if (chosen != null && chosen.isSearchFallback) {
            return searchNovels(source, chosen.urlTemplate, httpClient, httpsOnly)
        }

        val ruleExplore = root["ruleExplore"] as? JsonObject
        val ruleSearch = root["ruleSearch"] as? JsonObject
        val candidateCategories = buildList {
            if (chosen != null) add(chosen)
            categories.filter { !it.isSearchFallback && it != chosen }.take(2).forEach { add(it) }
        }

        for (catOpt in candidateCategories) {
            if (catOpt.urlTemplate.isBlank()) continue
            val spec = buildRequestSpec(baseUrl, catOpt.urlTemplate, "", 1, root.str("header")) ?: continue
            val fetched = executeSpecFetch(spec, httpClient, httpsOnly) ?: continue
            val list = parseLegadoBookList(
                bodyText = fetched.first,
                pageUrl = fetched.second.ifBlank { spec.url },
                primaryRule = ruleExplore ?: ruleSearch,
                fallbackRule = ruleSearch,
                providerId = "$NOVEL_DYN_PREFIX${source.id}",
                providerName = source.name,
                defaultCategory = catOpt.label.ifBlank { source.group },
                isAdult = source.isAdultGroup
            )
            if (list.isNotEmpty()) return list
        }

        val cleanKw = (chosen?.label ?: categoryHint)
            .replace(decorativeBulletRegex, "")
            .replace("精选", "")
            .replace("热门", "")
            .trim()
            .take(2)
            .ifBlank { "玄幻" }
        return searchNovels(source, cleanKw, httpClient, httpsOnly)
    }

    suspend fun loadNovelChapters(
        source: NovelSourceItem,
        book: NovelBookItem,
        httpClient: ProbeHttpClient,
        httpsOnly: Boolean = false
    ): List<NovelChapterItem> {
        val root = parseObj(source.rawJsonText) ?: return emptyList()
        val baseUrl = cleanBaseUrl(root.str("bookSourceUrl").ifBlank { source.url })
        val headerRaw = root.str("header")

        val detailPair = fetchUrlOrTemplate(
            baseUrl = baseUrl,
            rawUrlOrSpec = book.sourceBookId,
            headerRaw = headerRaw,
            httpClient = httpClient,
            httpsOnly = httpsOnly,
            maxBytes = 8 * 1024 * 1024
        ) ?: return emptyList()
        var tocHtml = detailPair.first
        var tocPageUrl = detailPair.second

        // 检查 ruleBookInfo.tocUrl 是否有独立目录页链接
        val ruleBookInfo = root["ruleBookInfo"] as? JsonObject
        val tocUrlRule = ruleBookInfo?.str("tocUrl").orEmpty()
        if (tocUrlRule.isNotBlank() && !isPureUnresolvableJs(tocUrlRule)) {
            val subTocUrl = evalStringFromBody(tocHtml, tocUrlRule, tocPageUrl, defaultAttr = "href")
            if (subTocUrl.isNotBlank()) {
                val resolvedTocUrl = resolveUrl(tocPageUrl, stripUrlSpecSuffix(subTocUrl))
                if (resolvedTocUrl.isNotBlank() && resolvedTocUrl != tocPageUrl) {
                    fetchUrlOrTemplate(tocPageUrl, subTocUrl, headerRaw, httpClient, httpsOnly, maxBytes = 8 * 1024 * 1024)?.let {
                        tocHtml = it.first
                        tocPageUrl = it.second
                    }
                }
            }
        }

        val ruleToc = root["ruleToc"] as? JsonObject
        val listRule = ruleToc?.str("chapterList").orEmpty()
        val nameRule = ruleToc?.str("chapterName").orEmpty().ifBlank { "text" }
        val urlRule = ruleToc?.str("chapterUrl").orEmpty().ifBlank { "href" }

        val out = ArrayList<NovelChapterItem>()
        if (listRule.isNotBlank()) {
            val rawItems = evalItems(tocHtml, listRule)
            for (node in rawItems) {
                val cTitle = node.evalField(nameRule, tocPageUrl, defaultAttr = "text")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                val cHrefRaw = node.evalField(urlRule, tocPageUrl, defaultAttr = "href")
                val fullHref = resolveUrlWithOptionalSpec(tocPageUrl, cHrefRaw)
                if (fullHref.isBlank() || fullHref.startsWith("javascript:", ignoreCase = true)) continue
                out.add(
                    NovelChapterItem(
                        index = out.size,
                        chapterId = fullHref,
                        title = cTitle.ifBlank { "第${out.size + 1}章" },
                        chapterUrl = fullHref
                    )
                )
            }
        }

        // 智能目录兜底：若站点改版导致自定义规则未命中，自动扫描常见小说目录容器链接
        if (out.isEmpty() && !tocHtml.trimStart().startsWith("{")) {
            val fallbackChapters = extractFallbackHtmlNovelChapters(tocHtml, tocPageUrl)
            out.addAll(fallbackChapters)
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
        val headerRaw = root.str("header")
        val ruleContent = root["ruleContent"] as? JsonObject
        val contentSelector = ruleContent?.str("content").orEmpty()
        val nextUrlSelector = ruleContent?.str("nextContentUrl").orEmpty()
        val replaceRule = ruleContent?.str("replaceRegex").orEmpty()

        var currentUrlOrSpec = chapter.chapterUrl.ifBlank { chapter.chapterId }
        val visited = HashSet<String>()
        val combinedBuilder = StringBuilder()

        // 支持最多 4 分页自动合并（如 12345.html -> 12345_2.html -> 12345_3.html）
        for (subPage in 0 until 4) {
            val cleanUrlKey = stripUrlSpecSuffix(currentUrlOrSpec)
            if (cleanUrlKey.isBlank() || !visited.add(cleanUrlKey)) break
            val fetched = fetchUrlOrTemplate(baseUrl, currentUrlOrSpec, headerRaw, httpClient, httpsOnly) ?: break
            val html = fetched.first
            val effectiveUrl = fetched.second
            val chunk = evalContentHtmlOrText(html, contentSelector, effectiveUrl)
            if (chunk.isNotBlank()) {
                if (combinedBuilder.isNotEmpty()) combinedBuilder.append("\n")
                combinedBuilder.append(chunk)
            }
            if (nextUrlSelector.isBlank() || isPureUnresolvableJs(nextUrlSelector)) break
            val nextHref = evalStringFromBody(html, nextUrlSelector, effectiveUrl, defaultAttr = "href")
            val resolvedNext = resolveUrl(effectiveUrl, stripUrlSpecSuffix(nextHref))
            val curStem = stripUrlSpecSuffix(effectiveUrl).substringBeforeLast('.').substringBefore('_')
            if (resolvedNext.isBlank() || !resolvedNext.startsWith(curStem)) break
            currentUrlOrSpec = resolvedNext
        }

        var cleaned = combinedBuilder.toString()
        if (replaceRule.isNotBlank()) {
            cleaned = applyReplaceRegexRule(cleaned, replaceRule)
        }
        return NovelEngine.formatCleanNovelBody(cleaned)
    }

    /* ==================== 2. 动态漫画源（异次元 + Legado 漫画）：搜索 / 按源分类 / 目录 / 图页 ==================== */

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
        val categories = getComicSourceCategories(source)
        val chosen = resolveChosenCategory(categories, categoryHint)

        if (chosen != null && chosen.isSearchFallback) {
            return searchComics(source, chosen.urlTemplate, httpClient, httpsOnly)
        }

        val headerRaw = root.str("httpUserAgent").ifBlank { root.str("header") }
        val candidateCategories = buildList {
            if (chosen != null) add(chosen)
            categories.filter { !it.isSearchFallback && it != chosen }.take(2).forEach { add(it) }
        }

        for (catOpt in candidateCategories) {
            if (catOpt.urlTemplate.isBlank()) continue
            val spec = buildRequestSpec(baseUrl, catOpt.urlTemplate, "", 1, headerRaw) ?: continue
            val fetched = executeSpecFetch(spec, httpClient, httpsOnly) ?: continue
            val pageUrl = fetched.second.ifBlank { spec.url }
            val list = if (source.origin == ComicSourceOrigin.YICIYUAN) {
                parseYiciyuanComicList(source, root, fetched.first, pageUrl, preferFindRules = true)
            } else {
                val rExplore = root["ruleExplore"] as? JsonObject
                val rSearch = root["ruleSearch"] as? JsonObject
                parseLegadoComicList(source, rExplore ?: rSearch, rSearch, fetched.first, pageUrl)
            }
            if (list.isNotEmpty()) return list
        }

        val fallbackKw = (chosen?.label ?: categoryHint)
            .replace(decorativeBulletRegex, "")
            .replace("精选", "")
            .replace("热门", "")
            .replace("全部", "")
            .trim()
            .take(2)
            .ifBlank { "恋爱" }
        return searchComics(source, fallbackKw, httpClient, httpsOnly)
    }

    suspend fun loadComicChapters(
        source: ComicSourceItem,
        comic: ComicBookItem,
        httpClient: ProbeHttpClient,
        httpsOnly: Boolean = false
    ): List<ComicChapterItem> {
        val root = parseObj(source.rawJsonText) ?: return emptyList()
        val baseUrl = cleanBaseUrl(root.str("bookSourceUrl").ifBlank { root.str("sourceUrl") }.ifBlank { source.url })
        val headerRaw = root.str("httpUserAgent").ifBlank { root.str("header") }
        val rawDetailTarget = comic.detailUrl.ifBlank { comic.sourceComicId }

        val detailFetched = fetchUrlOrTemplate(
            baseUrl = baseUrl,
            rawUrlOrSpec = rawDetailTarget,
            headerRaw = headerRaw,
            httpClient = httpClient,
            httpsOnly = httpsOnly,
            maxBytes = 6 * 1024 * 1024
        ) ?: return emptyList()
        var html = detailFetched.first
        var pageUrl = detailFetched.second

        if (source.origin == ComicSourceOrigin.YICIYUAN) {
            val chUrlRule = root.str("ruleChapterUrl")
            if (chUrlRule.isNotBlank() && !isPureUnresolvableJs(chUrlRule)) {
                val subUrl = evalStringFromBody(html, chUrlRule, pageUrl, defaultAttr = "href")
                val resolvedSub = resolveUrl(pageUrl, stripUrlSpecSuffix(subUrl))
                if (resolvedSub.isNotBlank() && resolvedSub != pageUrl) {
                    fetchUrlOrTemplate(pageUrl, subUrl, headerRaw, httpClient, httpsOnly)?.let {
                        html = it.first
                        pageUrl = it.second
                    }
                }
            }
            val listRule = root.str("ruleChapterList")
            val nameRule = root.str("ruleChapterName").ifBlank { "a@text||text" }
            val urlRule = root.str("ruleContentUrl").ifBlank { "a@href||href" }
            val nodes = evalItems(html, listRule)
            val rawChapters = nodes.mapIndexedNotNull { idx, n ->
                val title = n.evalField(nameRule, pageUrl, defaultAttr = "text").replace(Regex("\\s+"), " ").trim()
                    .ifBlank { "第${idx + 1}话" }
                val rawHref = n.evalField(urlRule, pageUrl, defaultAttr = "href")
                val href = resolveUrlWithOptionalSpec(pageUrl, rawHref)
                if (href.isBlank() || href.startsWith("javascript:", ignoreCase = true)) null
                else ComicChapterItem(index = idx, chapterId = href, title = title, chapterUrl = href)
            }
            if (rawChapters.isNotEmpty()) return normalizeChapterOrder(rawChapters)
        } else {
            val ruleBookInfo = root["ruleBookInfo"] as? JsonObject
            val tocUrlRule = ruleBookInfo?.str("tocUrl").orEmpty()
            if (tocUrlRule.isNotBlank() && !isPureUnresolvableJs(tocUrlRule)) {
                val subToc = evalStringFromBody(html, tocUrlRule, pageUrl, defaultAttr = "href")
                val resolvedToc = resolveUrl(pageUrl, stripUrlSpecSuffix(subToc))
                if (resolvedToc.isNotBlank() && resolvedToc != pageUrl) {
                    fetchUrlOrTemplate(pageUrl, subToc, headerRaw, httpClient, httpsOnly)?.let {
                        html = it.first
                        pageUrl = it.second
                    }
                }
            }

            val ruleToc = root["ruleToc"] as? JsonObject
            val listRule = ruleToc?.str("chapterList").orEmpty()
            val nameRule = ruleToc?.str("chapterName").orEmpty().ifBlank { "text" }
            val urlRule = ruleToc?.str("chapterUrl").orEmpty().ifBlank { "href" }
            if (listRule.isNotBlank()) {
                val nodes = evalItems(html, listRule)
                val rawChapters = nodes.mapIndexedNotNull { idx, n ->
                    val title = n.evalField(nameRule, pageUrl, defaultAttr = "text").replace(Regex("\\s+"), " ").trim()
                        .ifBlank { "第${idx + 1}话" }
                    val rawHref = n.evalField(urlRule, pageUrl, defaultAttr = "href")
                    val href = resolveUrlWithOptionalSpec(pageUrl, rawHref)
                    if (href.isBlank() || href.startsWith("javascript:", ignoreCase = true)) null
                    else ComicChapterItem(index = idx, chapterId = href, title = title, chapterUrl = href)
                }
                if (rawChapters.isNotEmpty()) return normalizeChapterOrder(rawChapters)
            }
        }

        // HTML 章节容器智能兜底
        if (!html.trimStart().startsWith("{")) {
            val fb = extractFallbackHtmlComicChapters(html, pageUrl)
            if (fb.isNotEmpty()) return normalizeChapterOrder(fb)
        }
        return emptyList()
    }

    suspend fun loadComicChapterPages(
        source: ComicSourceItem,
        chapter: ComicChapterItem,
        httpClient: ProbeHttpClient,
        httpsOnly: Boolean = false
    ): ComicPageSet {
        val root = parseObj(source.rawJsonText) ?: return ComicPageSet(emptyList())
        val baseUrl = cleanBaseUrl(root.str("bookSourceUrl").ifBlank { root.str("sourceUrl") }.ifBlank { source.url })
        val rawHeader = root.str("httpUserAgent").ifBlank { root.str("header") }
        val ua = ComicSourceEngine.extractCleanUserAgent(rawHeader)
        val rawChTarget = chapter.chapterUrl.ifBlank { chapter.chapterId }

        val fetched = fetchUrlOrTemplate(
            baseUrl = baseUrl,
            rawUrlOrSpec = rawChTarget,
            headerRaw = rawHeader,
            httpClient = httpClient,
            httpsOnly = httpsOnly,
            maxBytes = 6 * 1024 * 1024
        ) ?: return ComicPageSet(emptyList(), referer = "$baseUrl/", userAgent = ua)

        val html = fetched.first
        val pageUrl = fetched.second

        val contentRule = if (source.origin == ComicSourceOrigin.YICIYUAN) {
            root.str("ruleBookContent")
        } else {
            (root["ruleContent"] as? JsonObject)?.str("content").orEmpty()
        }

        val inlineHdr = extractInlineHeaders(contentRule, pageUrl)
        val effectiveReferer = inlineHdr["Referer"]
            ?.takeIf { it.startsWith("http", ignoreCase = true) }
            ?: "$baseUrl/"

        val urls = extractImageUrlsFromContentRule(html, contentRule, pageUrl)
        return ComicPageSet(
            imageUrls = urls,
            referer = effectiveReferer,
            userAgent = ua
        )
    }

    private fun resolveChosenCategory(
        categories: List<SourceCategoryOption>,
        hint: String
    ): SourceCategoryOption? {
        if (categories.isEmpty()) return null
        if (hint.isBlank()) return categories.first()
        categories.firstOrNull { it.id == hint || it.label == hint }?.let { return it }
        val cleanHint = hint.replace(decorativeBulletRegex, "").trim()
        categories.firstOrNull {
            cleanHint.isNotEmpty() && (it.label.contains(cleanHint.take(2)) || cleanHint.contains(it.label.take(2)))
        }?.let { return it }
        return categories.first()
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

    private suspend fun fetchUrlOrTemplate(
        baseUrl: String,
        rawUrlOrSpec: String,
        headerRaw: String,
        httpClient: ProbeHttpClient,
        httpsOnly: Boolean,
        maxBytes: Int = 4 * 1024 * 1024
    ): Pair<String, String>? {
        val spec = buildRequestSpec(baseUrl, rawUrlOrSpec, "", 1, headerRaw)
        if (spec != null) {
            return executeSpecFetch(spec, httpClient, httpsOnly, maxBytes)
        }
        val cleanUrl = resolveUrl(baseUrl, stripUrlSpecSuffix(rawUrlOrSpec))
        if (!cleanUrl.startsWith("http", ignoreCase = true)) return null
        return fetchTextAutoCharset(cleanUrl, buildBaseHeaders(baseUrl, headerRaw), null, httpClient, httpsOnly, maxBytes)
    }

    private fun buildRequestSpec(
        baseUrl: String,
        rawTemplate: String,
        keyword: String,
        page: Int,
        headerRaw: String
    ): RequestSpec? {
        var tpl = rawTemplate.trim()
        if (tpl.isEmpty()) return null

        val inlineHeaders = extractInlineHeaders(tpl, baseUrl)
        tpl = tpl.replace(inlineHeaderRegex, "").trim()

        if (tpl.startsWith("<js>", ignoreCase = true) && tpl.contains("</js>", ignoreCase = true)) {
            val after = tpl.substringAfter("</js>").trim()
            tpl = after.ifBlank { literalUrlInJsRegex.find(tpl)?.groupValues?.getOrNull(1).orEmpty() }
        } else if (tpl.startsWith("@js:", ignoreCase = true)) {
            tpl = literalUrlInJsRegex.find(tpl)?.groupValues?.getOrNull(1).orEmpty()
        }
        if (tpl.isBlank()) return null

        // 分离 Legado 尾部选项 JSON：url,{"method":"POST","body":"...","charset":"gbk","webView":true}
        var urlPart = tpl
        var optObj: JsonObject? = null
        val splitIdx = findUrlOptionJsonSplitIndex(tpl)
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
                .replace("{{page-1}}", (page - 1).coerceAtLeast(0).toString())
                .replace("{{page}}", page.toString())
                .replace("searchPage-1", (page - 1).coerceAtLeast(0).toString())
                .replace("searchPage", page.toString())
        }

        val finalUrl = resolveUrl(baseUrl, fillPlaceholders(urlPart))
        if (!finalUrl.startsWith("http://", ignoreCase = true) && !finalUrl.startsWith("https://", ignoreCase = true)) {
            return null
        }

        val headers = buildBaseHeaders(baseUrl, headerRaw).toMutableMap()
        headers.putAll(inlineHeaders)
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
        httpsOnly: Boolean,
        maxBytes: Int = 4 * 1024 * 1024
    ): Pair<String, String>? {
        val resp = httpClient.fetch(
            rawUrl = spec.url,
            connectTimeoutMs = 4500L,
            readTimeoutMs = 6000L,
            httpsOnly = httpsOnly,
            headers = spec.headers,
            method = spec.method,
            postBodyBytes = spec.postBodyBytes,
            postContentType = spec.contentType,
            maxResponseBytes = maxBytes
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
        httpsOnly: Boolean,
        maxBytes: Int = 4 * 1024 * 1024
    ): Pair<String, String>? {
        val resp = httpClient.fetch(
            rawUrl = url,
            connectTimeoutMs = 4500L,
            readTimeoutMs = 6500L,
            httpsOnly = httpsOnly,
            headers = headers,
            maxResponseBytes = maxBytes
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
        val utf8Valid = runCatching {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrNull()
        return utf8Valid ?: String(bytes, gbkCharset)
    }

    private fun ruleField(primary: JsonObject?, fallback: JsonObject?, key: String): String {
        return primary?.str(key).orEmpty().ifBlank { fallback?.str(key).orEmpty() }
    }

    private fun parseLegadoBookList(
        bodyText: String,
        pageUrl: String,
        primaryRule: JsonObject?,
        fallbackRule: JsonObject?,
        providerId: String,
        providerName: String,
        defaultCategory: String,
        isAdult: Boolean
    ): List<NovelBookItem> {
        if (primaryRule == null && fallbackRule == null) return emptyList()
        val listRule = ruleField(primaryRule, fallbackRule, "bookList")
        if (listRule.isBlank()) return emptyList()

        val nameRule = ruleField(primaryRule, fallbackRule, "name").ifBlank { "a@text||h3@text||h4@text" }
        val urlRule = ruleField(primaryRule, fallbackRule, "bookUrl").ifBlank { "a@href||href" }
        val authorRule = ruleField(primaryRule, fallbackRule, "author")
        val coverRule = ruleField(primaryRule, fallbackRule, "coverUrl").ifBlank { "img@data-original||img@data-src||img@src" }
        val kindRule = ruleField(primaryRule, fallbackRule, "kind")
        val wordsRule = ruleField(primaryRule, fallbackRule, "wordCount")
        val introRule = ruleField(primaryRule, fallbackRule, "intro")
        val latestRule = ruleField(primaryRule, fallbackRule, "lastChapter")

        val nodes = evalItems(bodyText, listRule)
        val out = ArrayList<NovelBookItem>()
        for (node in nodes.take(36)) {
            val title = node.evalField(nameRule, pageUrl, defaultAttr = "text").replace(Regex("<[^>]+>"), "").trim()
            val rawHref = node.evalField(urlRule, pageUrl, defaultAttr = "href")
            val bookUrl = resolveUrlWithOptionalSpec(pageUrl, rawHref)
            if (title.isBlank() || bookUrl.isBlank()) continue
            val author = node.evalField(authorRule, pageUrl)
                .replace("作者：", "")
                .replace("作者:", "")
                .trim()
            val cover = resolveUrl(pageUrl, stripUrlSpecSuffix(node.evalField(coverRule, pageUrl, defaultAttr = "src")))
            val kind = node.evalField(kindRule, pageUrl).ifBlank { defaultCategory }
            val words = node.evalField(wordsRule, pageUrl)
            val intro = node.evalField(introRule, pageUrl)
            val latest = node.evalField(latestRule, pageUrl)
            out.add(
                NovelBookItem(
                    id = "$providerId|${stripUrlSpecSuffix(bookUrl)}",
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
        return parseYiciyuanComicList(source, root, fetched.first, fetched.second.ifBlank { spec.url }, preferFindRules = false)
    }

    private fun parseYiciyuanComicList(
        source: ComicSourceItem,
        root: JsonObject,
        bodyText: String,
        pageUrl: String,
        preferFindRules: Boolean
    ): List<ComicBookItem> {
        val baseUrl = cleanBaseUrl(root.str("bookSourceUrl").ifBlank { root.str("sourceUrl") }.ifBlank { source.url })
        val listRule = if (preferFindRules) {
            root.str("ruleFindList").ifBlank { root.str("ruleSearchList") }.ifBlank { root.str("ruleSearchResultList") }
        } else {
            root.str("ruleSearchList").ifBlank { root.str("ruleSearchResultList") }.ifBlank { root.str("ruleFindList") }
        }
        val nameRule = (if (preferFindRules) root.str("ruleFindName") else "").ifBlank { root.str("ruleSearchName") }.ifBlank { "a@title||a@text||h3@text||text" }
        val urlRule = (if (preferFindRules) root.str("ruleFindNoteUrl") else "").ifBlank { root.str("ruleSearchNoteUrl") }.ifBlank { "a@href||href" }
        val coverRule = (if (preferFindRules) root.str("ruleFindCoverUrl") else "").ifBlank { root.str("ruleSearchCoverUrl") }.ifBlank { "img@data-original||img@data-src||amp-img@src||img@src" }
        val authorRule = (if (preferFindRules) root.str("ruleFindAuthor") else "").ifBlank { root.str("ruleSearchAuthor") }
        val kindRule = (if (preferFindRules) root.str("ruleFindKind").ifBlank { root.str("ruleFindLastChapter") } else "")
            .ifBlank { root.str("ruleSearchKind") }
            .ifBlank { root.str("ruleSearchLastChapter") }

        val nodes = evalItems(bodyText, listRule)
        val out = ArrayList<ComicBookItem>()
        for (n in nodes.take(36)) {
            val title = n.evalField(nameRule, pageUrl, defaultAttr = "text").replace(Regex("<[^>]+>"), "").trim()
            val rawHref = n.evalField(urlRule, pageUrl, defaultAttr = "href")
            val href = resolveUrlWithOptionalSpec(pageUrl, rawHref)
            if (title.isBlank() || href.isBlank()) continue
            val cover = resolveUrl(pageUrl, stripUrlSpecSuffix(n.evalField(coverRule, pageUrl, defaultAttr = "src")))
            val author = n.evalField(authorRule, pageUrl)
            val tags = n.evalField(kindRule, pageUrl)
            out.add(
                ComicBookItem(
                    id = "$COMIC_DYN_PREFIX${source.id}|${stripUrlSpecSuffix(href)}",
                    providerId = "$COMIC_DYN_PREFIX${source.id}",
                    providerName = source.name,
                    sourceComicId = href,
                    title = title,
                    author = author,
                    coverUrl = if (cover.startsWith("http", ignoreCase = true)) cover else "",
                    coverReferer = "$baseUrl/",
                    tags = tags.ifBlank { source.name },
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
        return parseLegadoComicList(source, ruleSearch, null, fetched.first, fetched.second.ifBlank { spec.url })
    }

    private fun parseLegadoComicList(
        source: ComicSourceItem,
        primaryRule: JsonObject?,
        fallbackRule: JsonObject?,
        bodyText: String,
        pageUrl: String
    ): List<ComicBookItem> {
        if (primaryRule == null && fallbackRule == null) return emptyList()
        val baseUrl = cleanBaseUrl(source.url)
        val listRule = ruleField(primaryRule, fallbackRule, "bookList")
        if (listRule.isBlank()) return emptyList()

        val nameRule = ruleField(primaryRule, fallbackRule, "name").ifBlank { "a@title||a@text||h3@text||text" }
        val urlRule = ruleField(primaryRule, fallbackRule, "bookUrl").ifBlank { "a@href||href" }
        val coverRule = ruleField(primaryRule, fallbackRule, "coverUrl").ifBlank { "img@data-original||img@data-src||img@src" }
        val authorRule = ruleField(primaryRule, fallbackRule, "author")
        val kindRule = ruleField(primaryRule, fallbackRule, "kind")
        val introRule = ruleField(primaryRule, fallbackRule, "intro")

        val nodes = evalItems(bodyText, listRule)
        val out = ArrayList<ComicBookItem>()
        for (n in nodes.take(36)) {
            val title = n.evalField(nameRule, pageUrl, defaultAttr = "text").replace(Regex("<[^>]+>"), "").trim()
            val rawHref = n.evalField(urlRule, pageUrl, defaultAttr = "href")
            val href = resolveUrlWithOptionalSpec(pageUrl, rawHref)
            if (title.isBlank() || href.isBlank()) continue
            val cover = resolveUrl(pageUrl, stripUrlSpecSuffix(n.evalField(coverRule, pageUrl, defaultAttr = "src")))
            out.add(
                ComicBookItem(
                    id = "$COMIC_DYN_PREFIX${source.id}|${stripUrlSpecSuffix(href)}",
                    providerId = "$COMIC_DYN_PREFIX${source.id}",
                    providerName = source.name,
                    sourceComicId = href,
                    title = title,
                    author = n.evalField(authorRule, pageUrl),
                    coverUrl = if (cover.startsWith("http", ignoreCase = true)) cover else "",
                    coverReferer = "$baseUrl/",
                    tags = n.evalField(kindRule, pageUrl).ifBlank { source.name },
                    intro = n.evalField(introRule, pageUrl),
                    detailUrl = href
                )
            )
        }
        return out
    }

    /* ==================== 通用 DOM / XPath / JSON 选择器求值器 ==================== */

    private sealed class EvalNode {
        data class Dom(val element: Element) : EvalNode()
        data class JsonNode(val element: JsonElement) : EvalNode()

        fun evalField(rawRule: String, pageUrl: String, defaultAttr: String = "text"): String {
            if (rawRule.isBlank()) {
                return when (this) {
                    is Dom -> evalDomTerminal(Elements(element), defaultAttr)
                    is JsonNode -> ""
                }
            }
            val cleanRule = stripJsWrappersAndHeaders(rawRule)
            if (cleanRule.isBlank()) return ""
            val (selectorPart, regexTransform) = splitRegexTransform(cleanRule)
            val alternatives = splitFallbackAlternatives(selectorPart)
            for (alt in alternatives) {
                val subParts = if (alt.contains("&&")) alt.split("&&") else listOf(alt)
                val joined = subParts.mapNotNull { sp ->
                    val trimmedSp = sp.trim()
                    if (trimmedSp.isEmpty()) null
                    else when (this) {
                        is Dom -> evalDomString(element, trimmedSp, defaultAttr)
                        is JsonNode -> evalJsonFieldOrTemplate(element, trimmedSp)
                    }.trim().takeIf { it.isNotEmpty() }
                }.joinToString(" ")
                if (joined.isNotEmpty()) {
                    return if (regexTransform != null) applySingleTransform(joined, regexTransform, pageUrl) else joined
                }
            }
            return ""
        }
    }

    private fun evalItems(bodyText: String, rawListRule: String): List<EvalNode> {
        var cleanRule = stripJsWrappersAndHeaders(rawListRule)
        if (cleanRule.isBlank()) return emptyList()

        var reverseList = false
        if (cleanRule.startsWith("-") && cleanRule.length > 1) {
            reverseList = true
            cleanRule = cleanRule.substring(1).trim()
        }

        val trimmedBody = bodyText.trimStart()
        val looksJson = (trimmedBody.startsWith("{") || trimmedBody.startsWith("[")) &&
            (cleanRule.startsWith("$") || cleanRule.startsWith("*.") ||
                cleanRule.startsWith("@json:", ignoreCase = true) || !cleanRule.contains("@"))
        if (looksJson) {
            val rootEl = runCatching { json.parseToJsonElement(trimmedBody) }.getOrNull()
            if (rootEl != null) {
                for (alt in splitFallbackAlternatives(cleanRule)) {
                    var altClean = alt.trim()
                    val localRev = reverseList || altClean.startsWith("-")
                    altClean = altClean.removePrefix("-").removePrefix("@json:").removePrefix("$.")
                    val found = selectJsonArray(rootEl, altClean)
                    if (found.isNotEmpty()) {
                        val mapped = found.map { EvalNode.JsonNode(it) }
                        return if (localRev) mapped.asReversed() else mapped
                    }
                }
            }
        }

        val doc = runCatching { Jsoup.parse(bodyText) }.getOrNull() ?: return emptyList()
        for (alt in splitFallbackAlternatives(cleanRule)) {
            var altTrim = alt.trim()
            val localRev = reverseList || altTrim.startsWith("-")
            if (altTrim.startsWith("-")) altTrim = altTrim.substring(1).trim()

            // 支持 `&&` 组合多个选择器
            val combined = Elements()
            val andParts = if (altTrim.contains("&&")) altTrim.split("&&") else listOf(altTrim)
            for (part in andParts) {
                val p = part.trim()
                if (p.isEmpty()) continue
                val els = if (p.startsWith("//") || p.startsWith("@xpath:", ignoreCase = true)) {
                    val xp = p.removePrefix("@xpath:").removePrefix("@XPath:").trim()
                    runCatching { doc.selectXpath(xp) }.getOrNull() ?: Elements()
                } else {
                    selectLegadoDomElements(Elements(doc), p)
                }
                combined.addAll(els)
            }
            if (combined.isNotEmpty()) {
                val nodes = combined.map { EvalNode.Dom(it) }
                return if (localRev) nodes.asReversed() else nodes
            }
        }
        return emptyList()
    }

    private fun evalStringFromBody(bodyText: String, rawRule: String, pageUrl: String, defaultAttr: String = "text"): String {
        val trimmed = bodyText.trimStart()
        val clean = stripJsWrappersAndHeaders(rawRule)
        if ((trimmed.startsWith("{") || trimmed.startsWith("[")) &&
            (clean.startsWith("$") || clean.startsWith("@json:", ignoreCase = true) || clean.contains("{{$."))
        ) {
            val rootEl = runCatching { json.parseToJsonElement(trimmed) }.getOrNull()
            if (rootEl != null) {
                return EvalNode.JsonNode(rootEl).evalField(rawRule, pageUrl, defaultAttr)
            }
        }
        val doc = runCatching { Jsoup.parse(bodyText) }.getOrNull() ?: return ""
        return EvalNode.Dom(doc).evalField(rawRule, pageUrl, defaultAttr)
    }

    private fun evalContentHtmlOrText(html: String, rawRule: String, pageUrl: String): String {
        val trimmed = html.trimStart()
        val cleanRule = stripJsWrappersAndHeaders(rawRule)

        // 1. JSON 接口型正文（如 `$.data.content` / `@json:$.content`）
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val rootEl = runCatching { json.parseToJsonElement(trimmed) }.getOrNull()
            if (rootEl != null) {
                if (cleanRule.isNotBlank()) {
                    val jsonVal = EvalNode.JsonNode(rootEl).evalField(cleanRule, pageUrl, "text")
                    if (jsonVal.isNotBlank()) return jsonVal
                }
                for (fbPath in listOf("data.content", "content", "data.body", "data.text", "result.content")) {
                    val fbVal = evalJsonString(rootEl, fbPath)
                    if (fbVal.length > 20) return fbVal
                }
            }
        }

        // 2. HTML DOM 正文提取 + 常见正文容器自动回退
        val doc = runCatching { Jsoup.parse(html) }.getOrNull() ?: return ""
        doc.select("script, style, iframe, noscript").remove()

        if (cleanRule.isNotBlank()) {
            val (selectorPart, transform) = splitRegexTransform(cleanRule)
            for (alt in splitFallbackAlternatives(selectorPart)) {
                val v = evalDomString(doc, alt.trim(), defaultAttr = "html")
                if (v.isNotBlank()) {
                    return if (transform != null) applySingleTransform(v, transform, pageUrl) else v
                }
            }
        }

        // 常见中文小说站正文节点兜底
        val fallbackSelectors = listOf(
            "#content", "#chaptercontent", "#BookText", ".Readarea",
            ".txtnav", ".read-content", "#booktxt", ".booktxt",
            "#nr1", "#nr_content", ".novelcontent", ".noveContent",
            ".myContent", ".co-by", ".word_read", "#zjny",
            "#ChapterBody", "#ccontent", ".article-content", ".con",
            ".yd_text2", "div[style*=text-indent]", "article"
        )
        for (sel in fallbackSelectors) {
            val el = doc.selectFirst(sel)
            if (el != null && el.text().trim().length >= 30) {
                return el.html()
            }
        }

        // Readability 文本密度兜底：自动定位全页中文字符最密集且超链接占比低的块级正文容器
        var bestEl: Element? = null
        var bestScore = 0
        for (cand in doc.select("div, article, section, td")) {
            val fullLen = cand.text().trim().length
            if (fullLen < 75 || fullLen > 80_000) continue
            val linkLen = cand.select("a").sumOf { it.text().length }
            if (linkLen * 4 > fullLen) continue
            val ownAndP = cand.ownText().length + cand.select("> p, > br").size * 35
            val score = ownAndP + (fullLen / 4) - linkLen * 2
            if (score > bestScore) {
                bestScore = score
                bestEl = cand
            }
        }
        if (bestEl != null && bestScore >= 70) {
            return bestEl.html()
        }
        return ""
    }

    private fun extractImageUrlsFromContentRule(html: String, rawRule: String, pageUrl: String): List<String> {
        val cleanRule = stripJsWrappersAndHeaders(rawRule)
        val (selectorPart, transform) = splitRegexTransform(cleanRule)
        val urls = LinkedHashSet<String>()

        fun addCandidateUrl(raw: String) {
            val unescaped = raw.replace("\\/", "/").replace("&amp;", "&").trim()
            if (unescaped.isEmpty()) return
            var resolved = resolveUrl(pageUrl, unescaped)
            if (transform != null) resolved = applySingleTransform(resolved, transform, pageUrl)
            val low = resolved.lowercase(Locale.ROOT)
            if (!low.startsWith("http://") && !low.startsWith("https://")) return
            if (low.contains("logo") || low.contains("avatar") || low.contains("loading.") || low.contains("pixel.gif")) return
            urls.add(resolved)
        }

        // 1. JSON 响应图页提取（如 `*.data.page_url.*` 或 `$.data.images`）
        val trimmed = html.trimStart()
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val rootEl = runCatching { json.parseToJsonElement(trimmed) }.getOrNull()
            if (rootEl != null) {
                if (selectorPart.isNotBlank()) {
                    for (alt in splitFallbackAlternatives(selectorPart)) {
                        val path = alt.trim().removePrefix("@json:").removePrefix("$.")
                        selectJsonArray(rootEl, path).forEach { el ->
                            when (el) {
                                is JsonPrimitive -> addCandidateUrl(el.content)
                                is JsonObject -> {
                                    for (k in listOf("url", "image", "img", "src", "page_url")) {
                                        el.str(k).takeIf { it.isNotEmpty() }?.let(::addCandidateUrl)
                                    }
                                }
                                else -> {}
                            }
                        }
                    }
                }
                if (urls.isEmpty()) {
                    collectJsonImageStringsRecursive(rootEl, ::addCandidateUrl)
                }
                if (urls.isNotEmpty()) return urls.toList()
            }
        }

        // 2. HTML / XPath 规则图页提取（支持 `&&` 组合与多懒加载属性）
        val doc = runCatching { Jsoup.parse(html) }.getOrNull()
        if (doc != null && selectorPart.isNotBlank() && !selectorPart.startsWith("@js:")) {
            for (alt in splitFallbackAlternatives(selectorPart)) {
                val andSubRules = if (alt.contains("&&")) alt.split("&&") else listOf(alt)
                for (sub in andSubRules) {
                    val subTrim = sub.trim()
                    if (subTrim.isEmpty()) continue
                    if (subTrim.startsWith("//") || subTrim.startsWith("@xpath:", ignoreCase = true)) {
                        var xp = subTrim.removePrefix("@xpath:").removePrefix("@XPath:").trim()
                        var xpAttr = "src"
                        val attrMatch = Regex("""//@([a-zA-Z0-9_-]+)$""").find(xp)
                        if (attrMatch != null) {
                            xpAttr = attrMatch.groupValues[1]
                            xp = xp.substring(0, attrMatch.range.first)
                        }
                        val xpEls = runCatching { doc.selectXpath(xp.ifBlank { "//img" }) }.getOrNull() ?: Elements()
                        for (el in xpEls) {
                            extractImgSrcFromElement(el, xpAttr).forEach(::addCandidateUrl)
                        }
                    } else {
                        val steps = subTrim.split('@').map { it.trim() }.filter { it.isNotEmpty() }
                        val lastLow = steps.lastOrNull()?.lowercase(Locale.ROOT).orEmpty()
                        val isImgAttr = lastLow in setOf(
                            "src", "data-src", "data-original", "data-lazy-src",
                            "data-echo", "data-url", "real-src", "_src", "html"
                        )
                        val attrName = if (isImgAttr) steps.last() else "src"
                        val elemSteps = if (steps.isNotEmpty() && isImgAttr) steps.dropLast(1) else steps
                        val elements = if (elemSteps.isEmpty()) Elements(doc) else selectLegadoDomElements(Elements(doc), elemSteps.joinToString("@"))
                        for (el in elements) {
                            if (attrName.equals("html", ignoreCase = true)) {
                                imgUrlInHtmlRegex.findAll(el.html()).forEach { m -> addCandidateUrl(m.groupValues[1]) }
                            } else {
                                extractImgSrcFromElement(el, attrName).forEach(::addCandidateUrl)
                            }
                        }
                    }
                }
                if (urls.isNotEmpty()) return urls.toList()
            }
        }

        // 3. 晴天 CMS Base64 图组 (`qTcms_S_m_murl_e = "..."`) 解码支持
        qtcmsBase64Regex.find(html)?.groupValues?.getOrNull(1)?.let { b64 ->
            val decoded = runCatching { String(Base64.getDecoder().decode(b64), StandardCharsets.UTF_8) }.getOrNull()
            decoded?.split("\$qingtiandy\$", "|", "\n")?.forEach(::addCandidateUrl)
            if (urls.isNotEmpty()) return urls.toList()
        }

        // 4. `<script>` 内嵌图床 URL 数组与全页 `<img>/<amp-img>` 扫描兜底
        imgUrlInHtmlRegex.findAll(html).forEach { m ->
            val u = m.groupValues[1]
            if (!u.contains("/cover/", ignoreCase = true)) addCandidateUrl(u)
        }
        if (urls.isEmpty()) {
            scriptImgUrlRegex.findAll(html).forEach { m ->
                val u = m.groupValues[1]
                if (!u.contains("/cover/", ignoreCase = true)) addCandidateUrl(u)
            }
        }
        return urls.toList()
    }

    private fun extractImgSrcFromElement(el: Element, preferredAttr: String): List<String> {
        val candidates = if (el.tagName().equals("img", ignoreCase = true) || el.tagName().equals("amp-img", ignoreCase = true)) {
            Elements(el)
        } else {
            val innerImgs = el.select("amp-img, img")
            if (innerImgs.isNotEmpty()) innerImgs else Elements(el)
        }
        val found = ArrayList<String>(candidates.size)
        val attrsOrder = listOf(
            preferredAttr, "data-original", "data-src", "data-lazy-src", "data-echo", "data-url", "real-src", "_src", "src"
        ).distinct()
        for (node in candidates) {
            val picked = attrsOrder.firstNotNullOfOrNull { a -> node.attr(a).trim().takeIf { it.isNotEmpty() && !it.startsWith("data:image", ignoreCase = true) } }
            if (picked != null) found.add(picked)
        }
        return found
    }

    private fun collectJsonImageStringsRecursive(el: JsonElement, sink: (String) -> Unit) {
        when (el) {
            is JsonPrimitive -> {
                val c = el.content
                if ((c.startsWith("http://", ignoreCase = true) || c.startsWith("https://", ignoreCase = true)) &&
                    Regex("""\.(?:jpg|jpeg|png|webp)(?:\?|$)""", RegexOption.IGNORE_CASE).containsMatchIn(c)
                ) {
                    sink(c)
                }
            }
            is JsonArray -> el.forEach { collectJsonImageStringsRecursive(it, sink) }
            is JsonObject -> el.values.forEach { collectJsonImageStringsRecursive(it, sink) }
        }
    }

    private fun evalDomString(root: Element, chain: String, defaultAttr: String): String {
        if (chain.isBlank()) return ""
        if (chain.startsWith("//") || chain.startsWith("@xpath:", ignoreCase = true)) {
            var xp = chain.removePrefix("@xpath:").removePrefix("@XPath:").trim()
            var xpAttr = defaultAttr
            val attrMatch = Regex("""//@?([a-zA-Z0-9_-]+)$""").find(xp)
            if (attrMatch != null && attrMatch.groupValues[1].lowercase(Locale.ROOT) in terminalAttrs) {
                xpAttr = attrMatch.groupValues[1]
                xp = xp.substring(0, attrMatch.range.first)
            }
            val els = if (xp.isBlank()) Elements(root) else (runCatching { root.selectXpath(xp) }.getOrNull() ?: Elements())
            return evalDomTerminal(els, xpAttr)
        }

        val cleanChain = chain.removePrefix("@css:").trim()
        val parts = cleanChain.split('@').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return ""

        val lastRaw = parts.last()
        val lastLower = lastRaw.lowercase(Locale.ROOT)
        // 修复关键 Bug：
        // 1) 当规则仅有单个词如 `text`、`href`、`html`、`src`（parts.size == 1）时，它本身就是终端属性，绝不能交给 Jsoup select("href")！
        // 2) 当规则以 HTML 标签结尾如 `.chapter-list@li@a`、`#list@dd@a`、`#content@p` 时，`a`/`p` 不是属性，必须作为选择器求值后取 defaultAttr！
        val isTerminalAttr = lastLower in terminalAttrs ||
            lastLower.startsWith("data-") ||
            lastLower.startsWith("abs:")
        val attr = if (isTerminalAttr) lastRaw else defaultAttr
        val selectorChain = if (isTerminalAttr) parts.dropLast(1).joinToString("@") else cleanChain

        val targetElements = if (selectorChain.isBlank()) {
            Elements(root)
        } else {
            selectLegadoDomElements(Elements(root), selectorChain)
        }
        return evalDomTerminal(targetElements, attr)
    }

    private fun evalDomTerminal(targetElements: Elements, attr: String): String {
        if (targetElements.isEmpty()) return ""
        val cleanAttr = attr.removePrefix("abs:").lowercase(Locale.ROOT)
        return when (cleanAttr) {
            "text" -> {
                if (targetElements.size == 1) targetElements[0].text().trim()
                else targetElements.mapNotNull { it.text().trim().takeIf { s -> s.isNotEmpty() } }.joinToString("\n")
            }
            "owntext" -> {
                if (targetElements.size == 1) targetElements[0].ownText().trim()
                else targetElements.mapNotNull { it.ownText().trim().takeIf { s -> s.isNotEmpty() } }.joinToString("\n")
            }
            "textnodes" -> targetElements.flatMap { it.textNodes() }
                .mapNotNull { it.text().trim().takeIf { s -> s.isNotEmpty() } }
                .joinToString("\n")
            "html", "all" -> targetElements.joinToString("\n") { it.html() }
            "href" -> targetElements.firstNotNullOfOrNull { el ->
                val direct = el.attr("href").trim()
                if (direct.isNotEmpty()) direct
                else el.selectFirst("a[href]")?.attr("href")?.trim()?.takeIf { it.isNotEmpty() }
            }.orEmpty()
            "src" -> targetElements.firstNotNullOfOrNull { el ->
                el.attr("data-original").trim().takeIf { it.isNotEmpty() }
                    ?: el.attr("data-src").trim().takeIf { it.isNotEmpty() }
                    ?: el.attr("src").trim().takeIf { it.isNotEmpty() }
                    ?: el.selectFirst("img, amp-img")?.let { img ->
                        img.attr("data-original").ifBlank { img.attr("data-src") }.ifBlank { img.attr("src") }.trim()
                            .takeIf { it.isNotEmpty() }
                    }
            }.orEmpty()
            else -> targetElements.firstNotNullOfOrNull { el ->
                el.attr(cleanAttr).trim().takeIf { it.isNotEmpty() }
            }.orEmpty()
        }
    }

    /**
     * 解析单步选择器末尾的 Legado 位置/切片/排除修饰符：
     * 支持 `.0`、`.-1`、`[0]`、`[-1:0]`、`[1:5]`、`!0`、`!0:1`、`[!0]`
     */
    private data class StepIndexSpec(
        val cleanStep: String,
        val singleIndex: Int? = null,
        val sliceRange: Pair<Int, Int?>? = null,
        val excludeIndices: Set<Int> = emptySet()
    )

    private val bracketSliceRegex = Regex("""^(.*?)\[(!?[-\d:,\s]+)\]$""")
    private val bangExcludeRegex = Regex("""^(.*?)!([-\d:]+)$""")
    private val dotIndexRegex = Regex("""^(.*)\.(-?\d+)$""")

    private fun parseStepIndexSpec(rawStep: String): StepIndexSpec {
        // 1. `[...]` 形式：`tag.a[-1:0]`、`li[0]`、`div[!0]`
        val bm = bracketSliceRegex.matchEntire(rawStep)
        if (bm != null) {
            val base = bm.groupValues[1].trim()
            val expr = bm.groupValues[2].trim()
            if (expr.startsWith("!")) {
                val ex = expr.removePrefix("!").split(':', ',')
                    .mapNotNull { it.trim().toIntOrNull() }.toSet()
                return StepIndexSpec(base, excludeIndices = ex)
            }
            if (expr.contains(':')) {
                val sp = expr.split(':')
                val s = sp[0].trim().toIntOrNull() ?: 0
                val e = sp.getOrNull(1)?.trim()?.toIntOrNull()
                return StepIndexSpec(base, sliceRange = s to e)
            }
            val single = expr.toIntOrNull()
            if (single != null) return StepIndexSpec(base, singleIndex = single)
        }

        // 2. `!0` / `!0:1` / `.!-1` 排除形式（如 `.pure-g!0`、`tag.p.!-1`）
        val bang = bangExcludeRegex.matchEntire(rawStep)
        if (bang != null && bang.groupValues[1].isNotEmpty()) {
            val cleanBase = bang.groupValues[1].trimEnd('.')
            if (cleanBase.isNotEmpty()) {
                val ex = bang.groupValues[2].split(':')
                    .mapNotNull { it.trim().toIntOrNull() }.toSet()
                return StepIndexSpec(cleanBase, excludeIndices = ex)
            }
        }

        // 3. `.0` / `.-1` 尾部数字下标（如 `id.catalog.0`、`class.con.0`、`tag.a.0`）
        val dm = dotIndexRegex.matchEntire(rawStep)
        if (dm != null && dm.groupValues[1].isNotEmpty()) {
            return StepIndexSpec(dm.groupValues[1], singleIndex = dm.groupValues[2].toIntOrNull())
        }

        return StepIndexSpec(rawStep)
    }

    private fun applyStepIndexSpec(found: Elements, spec: StepIndexSpec): List<Element> {
        if (found.isEmpty()) return emptyList()
        val n = found.size
        fun normIdx(i: Int): Int = if (i < 0) n + i else i

        if (spec.singleIndex != null) {
            val idx = normIdx(spec.singleIndex)
            return if (idx in 0 until n) listOf(found[idx]) else emptyList()
        }
        if (spec.excludeIndices.isNotEmpty()) {
            val resolvedEx = spec.excludeIndices.map(::normIdx).toSet()
            return found.filterIndexed { idx, _ -> idx !in resolvedEx }
        }
        if (spec.sliceRange != null) {
            val (rawStart, rawEnd) = spec.sliceRange
            // Legado 经典反序写法 `[-1:0]` 表示从末尾倒序取到第 0 项
            if (rawStart == -1 && rawEnd == 0) {
                return found.asReversed()
            }
            val s = normIdx(rawStart).coerceIn(0, n - 1)
            val e = (rawEnd?.let(::normIdx) ?: (n - 1)).coerceIn(0, n - 1)
            return if (s <= e) found.subList(s, e + 1) else found.subList(e, s + 1).asReversed()
        }
        return found
    }

    private fun selectLegadoDomElements(initial: Elements, chain: String): Elements {
        var cleanChain = chain.trim()
        var reverseFinal = false
        if (cleanChain.startsWith("-") && cleanChain.length > 1) {
            reverseFinal = true
            cleanChain = cleanChain.substring(1).trim()
        }

        var current = initial
        val steps = cleanChain.split('@').map { it.trim() }.filter { it.isNotEmpty() }
        for (rawStep in steps) {
            if (current.isEmpty()) break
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

            val spec = parseStepIndexSpec(rawStep)
            val baseStep = spec.cleanStep.trim()
            if (baseStep.equals("children", ignoreCase = true)) {
                val nextKids = Elements()
                for (el in current) {
                    nextKids.addAll(applyStepIndexSpec(el.children(), spec))
                }
                current = nextKids
                continue
            }
            val cssQuery = when {
                baseStep.startsWith("class.") -> {
                    val cls = baseStep.removePrefix("class.").trim()
                    "." + cls.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(".")
                }
                baseStep.startsWith("id.") -> {
                    "#" + baseStep.removePrefix("id.").trim()
                }
                baseStep.startsWith("tag.") -> {
                    baseStep.removePrefix("tag.").trim()
                }
                else -> baseStep
            }
            if (cssQuery.isBlank()) continue

            val next = Elements()
            for (el in current) {
                val found = runCatching { el.select(cssQuery) }.getOrNull() ?: continue
                next.addAll(applyStepIndexSpec(found, spec))
            }
            current = next
        }
        return if (reverseFinal) Elements(current.asReversed()) else current
    }

    private fun selectJsonArray(root: JsonElement, path: String): List<JsonElement> {
        val cleanPath = path.replace("[*]", "").trim()
        if (cleanPath.isEmpty() || cleanPath == "$" || cleanPath == "*") {
            return (root as? JsonArray)?.toList() ?: listOf(root)
        }
        var cur: List<JsonElement> = listOf(root)
        val tokens = cleanPath.split('.').map { it.trim() }.filter { it.isNotEmpty() && it != "$" }
        for (tk in tokens) {
            val next = ArrayList<JsonElement>()
            for (item in cur) {
                if (tk == "*") {
                    when (item) {
                        is JsonArray -> next.addAll(item)
                        is JsonObject -> item.values.forEach { v ->
                            if (v is JsonArray) next.addAll(v) else next.add(v)
                        }
                        else -> {}
                    }
                    continue
                }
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

    private fun evalJsonFieldOrTemplate(node: JsonElement, ruleOrTpl: String): String {
        if (ruleOrTpl.contains("{{$.")) {
            return jsonPlaceholderRegex.replace(ruleOrTpl) { m ->
                evalJsonString(node, m.groupValues[1])
            }
        }
        return evalJsonString(node, ruleOrTpl)
    }

    private fun evalJsonString(node: JsonElement, path: String): String {
        val noPrefix = path.trim().replace(Regex("^@json:", RegexOption.IGNORE_CASE), "").trim()
        if (noPrefix.startsWith("$..")) {
            val targetKey = noPrefix.removePrefix("$..").substringBefore('.').substringBefore('[').trim()
            if (targetKey.isNotEmpty()) {
                val found = ArrayList<String>()
                collectJsonKeyPrimitivesRecursive(node, targetKey, found)
                if (found.isNotEmpty()) return found.joinToString("\n")
            }
        }
        val clean = noPrefix.removePrefix("$.").removePrefix("$").trim()
        if (clean.isEmpty() || clean == "*") {
            return (node as? JsonPrimitive)?.content?.takeIf { it != "null" }.orEmpty()
        }
        var cur: JsonElement? = node
        for (tk in clean.split('.')) {
            if (tk.isEmpty()) continue
            cur = when (val c = cur) {
                is JsonObject -> if (tk == "*") c.values.firstOrNull() else c[tk]
                is JsonArray -> tk.toIntOrNull()?.let { c.getOrNull(it) } ?: c.firstOrNull()
                else -> null
            }
        }
        return (cur as? JsonPrimitive)?.content?.takeIf { it != "null" }.orEmpty()
    }

    private fun collectJsonKeyPrimitivesRecursive(el: JsonElement, key: String, out: MutableList<String>) {
        when (el) {
            is JsonObject -> {
                el[key]?.let { v ->
                    when (v) {
                        is JsonPrimitive -> v.content.takeIf { it != "null" && it.isNotBlank() }?.let(out::add)
                        is JsonArray -> v.forEach { item ->
                            (item as? JsonPrimitive)?.content?.takeIf { it != "null" && it.isNotBlank() }?.let(out::add)
                        }
                        else -> {}
                    }
                }
                el.values.forEach { collectJsonKeyPrimitivesRecursive(it, key, out) }
            }
            is JsonArray -> el.forEach { collectJsonKeyPrimitivesRecursive(it, key, out) }
            else -> {}
        }
    }

    /* ==================== HTML 智能目录兜底提取器 ==================== */

    private fun extractFallbackHtmlNovelChapters(html: String, pageUrl: String): List<NovelChapterItem> {
        val doc = runCatching { Jsoup.parse(html) }.getOrNull() ?: return emptyList()
        val selectors = listOf(
            "#list dd a", ".listmain dd a", "#catalog a", ".catalog a",
            ".chapter-list a", "#chapterlist a", ".section-list a", "dl dd a"
        )
        for (sel in selectors) {
            val links = doc.select(sel)
            if (links.size >= 3) {
                val seen = HashSet<String>()
                val items = ArrayList<NovelChapterItem>()
                for (a in links) {
                    val href = resolveUrl(pageUrl, a.attr("href"))
                    val title = a.text().trim()
                    if (href.isNotBlank() && title.isNotBlank() && !href.startsWith("javascript:", true) && seen.add(href)) {
                        items.add(NovelChapterItem(index = items.size, chapterId = href, title = title, chapterUrl = href))
                    }
                }
                if (items.size >= 3) return items
            }
        }
        return emptyList()
    }

    private fun extractFallbackHtmlComicChapters(html: String, pageUrl: String): List<ComicChapterItem> {
        val doc = runCatching { Jsoup.parse(html) }.getOrNull() ?: return emptyList()
        val selectors = listOf(
            "#detail-list-select a", ".chapter-list a", ".chapterList a",
            "#js_chapters a", ".comics-chapters a", "#chapter-items a",
            "ul[id*=chapter] a", "div[class*=chapter] a"
        )
        for (sel in selectors) {
            val links = doc.select(sel)
            if (links.isNotEmpty()) {
                val seen = HashSet<String>()
                val items = ArrayList<ComicChapterItem>()
                for (a in links) {
                    val href = resolveUrl(pageUrl, a.attr("href"))
                    val title = a.text().trim().ifBlank { a.attr("title").trim() }
                    if (href.isNotBlank() && title.isNotBlank() && !href.startsWith("javascript:", true) && seen.add(href)) {
                        items.add(ComicChapterItem(index = items.size, chapterId = href, title = title, chapterUrl = href))
                    }
                }
                if (items.isNotEmpty()) return items
            }
        }
        return emptyList()
    }

    /* ==================== 字符串与 URL 规范化辅助工具 ==================== */

    private fun stripJsWrappersAndHeaders(raw: String): String {
        val withoutJsBlocks = raw.replace(jsBlockRegex, "")
        return withoutJsBlocks
            .substringBefore("\n@js:")
            .substringBefore("@js:")
            .substringBefore("<js>")
            .substringBefore("\n@Header:")
            .substringBefore("@Header:")
            .trim()
    }

    private fun extractInlineHeaders(raw: String, pageUrl: String): Map<String, String> {
        val m = inlineHeaderRegex.find(raw) ?: return emptyMap()
        val rawObjText = m.groupValues[1]
            .replace("host", pageUrl)
            .replace(Regex("""([{,]\s*)([A-Za-z0-9_-]+)\s*:"""), """$1"$2":""")
        val obj = parseObj(rawObjText) ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for ((k, v) in obj) {
            val ck = ProbeHttpClient.sanitizeHeaderName(k)
            val cv = ProbeHttpClient.sanitizeHeaderValue((v as? JsonPrimitive)?.content.orEmpty())
            if (ck.isNotBlank() && cv.isNotBlank()) out[ck] = cv
        }
        return out
    }

    private fun findUrlOptionJsonSplitIndex(raw: String): Int {
        val m = Regex(""",\s*\{""").find(raw) ?: return -1
        val tail = raw.substring(m.range.first + 1).trim()
        return if (tail.endsWith("}")) m.range.first else -1
    }

    private fun stripUrlSpecSuffix(rawUrl: String): String {
        val clean = rawUrl.replace(inlineHeaderRegex, "").trim()
        val idx = findUrlOptionJsonSplitIndex(clean)
        return if (idx > 0) clean.substring(0, idx).trim() else clean
    }

    private fun resolveUrlWithOptionalSpec(baseUrl: String, rawHrefOrSpec: String): String {
        val trimmed = rawHrefOrSpec.trim()
        if (trimmed.isEmpty()) return ""
        val idx = findUrlOptionJsonSplitIndex(trimmed)
        return if (idx > 0) {
            val urlOnly = resolveUrl(baseUrl, trimmed.substring(0, idx).trim())
            val optPart = trimmed.substring(idx)
            // 若尾部仅是 `{'webView': true}` 则直接剥离为纯净 URL；若含 method/body/headers 则保留给 buildRequestSpec
            if (optPart.contains("method", ignoreCase = true) || optPart.contains("headers", ignoreCase = true)) {
                "$urlOnly$optPart"
            } else {
                urlOnly
            }
        } else {
            resolveUrl(baseUrl, trimmed)
        }
    }

    private fun splitFallbackAlternatives(rule: String): List<String> {
        if (rule.contains("||")) return rule.split("||").map { it.trim() }.filter { it.isNotEmpty() }
        if (rule.contains("|\n") || rule.contains("|.") || rule.contains("|#") || rule.contains("|class.") || rule.contains("|id.")) {
            return rule.split('|').map { it.trim() }.filter { it.isNotEmpty() }
        }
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
        val sharpCount = rule.count { it == '#' }
        if (sharpCount >= 2 && !rule.trimStart().startsWith("#")) {
            val firstSharp = rule.indexOf('#')
            val before = rule.substring(0, firstSharp)
            // 仅当 `#` 不在选择器 `id.` / `@#` 位置时才视为异次元正则替换 `img@data-src#https#http`
            if (!before.endsWith("@")) {
                val parts = rule.substring(firstSharp + 1).split('#')
                if (parts.size >= 2 && parts[0].isNotEmpty()) {
                    return before to (parts[0] to parts[1])
                }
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

    /* ==================== 单元测试内部验证入口 ==================== */

    internal fun parseChaptersForUnitTest(
        bodyText: String,
        listRule: String,
        nameRule: String,
        urlRule: String,
        pageUrl: String
    ): List<Pair<String, String>> {
        val nodes = evalItems(bodyText, listRule)
        return nodes.mapNotNull { n ->
            val title = n.evalField(nameRule.ifBlank { "text" }, pageUrl, defaultAttr = "text").trim()
            val href = resolveUrlWithOptionalSpec(pageUrl, n.evalField(urlRule.ifBlank { "href" }, pageUrl, defaultAttr = "href"))
            if (href.isBlank()) null else title to href
        }
    }

    internal fun parseNovelContentForUnitTest(
        bodyText: String,
        contentRule: String,
        pageUrl: String
    ): String {
        val raw = evalContentHtmlOrText(bodyText, contentRule, pageUrl)
        return NovelEngine.formatCleanNovelBody(raw)
    }

    internal fun parseComicImagesForUnitTest(
        bodyText: String,
        contentRule: String,
        pageUrl: String
    ): List<String> {
        return extractImageUrlsFromContentRule(bodyText, contentRule, pageUrl)
    }

    private fun parseObj(raw: String): JsonObject? =
        runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.content?.trim()?.takeIf { it != "null" }.orEmpty()
}
