package com.ysc.helper.comic

import android.util.LruCache
import com.ysc.helper.engine.ThreadPoolManager
import com.ysc.helper.model.ComicBookItem
import com.ysc.helper.model.ComicChapterItem
import com.ysc.helper.model.ComicPageSet
import com.ysc.helper.model.ComicSourceItem
import com.ysc.helper.model.ReadableSourceOption
import com.ysc.helper.network.ProbeHttpClient
import com.ysc.helper.parser.DynamicSourceRuleEngine
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

/**
 * V5.0 内置绿色漫画在线浏览 / 多源并发搜索 / 章节目录 / 高清防盗链图页阅读引擎：
 *
 * 1. 漫客栈高清直连 (PROVIDER_MKZHAN = "mkzhan", comic.mkzcdn.com)
 *    - JSON 接口直出人气榜、最新更新、关键词搜索、完整章节列表与高清 JPG 图页序列
 * 2. 包子漫画多域名防失联直连 (PROVIDER_BAOZI = "baozimh", cn.webmota.com / www.bzmgcn.com / cn.kukuc.co)
 *    - 自动择优可用镜像域名 + 失效图床自动重写至 s2.baozimh.com，支持国漫/日漫/韩漫/欧美漫与全站搜索
 * 3. 内置有界 LRU 字节缓存与自定义 Referer/UA 异步拉图器，保障 2GB 内存机型条漫流畅滑动不 OOM
 */
class ComicReaderEngine(
    private val threadPoolManager: ThreadPoolManager,
    private val httpClient: ProbeHttpClient
) {
    companion object {
        const val PROVIDER_MKZHAN = "mkzhan"
        const val PROVIDER_BAOZI = "baozimh"
        const val PROVIDER_ALL = "all"
        const val PROVIDER_CUSTOM_MULTI = "custom_multi"

        const val CAT_HOT = "人气热门"
        const val CAT_LATEST = "最近更新"
        const val CAT_CN = "国漫精选"
        const val CAT_JP = "日漫精选"

        private const val MKZ_BASE_URL = "https://comic.mkzcdn.com"
        private const val BAOZI_CDN = "https://s2.baozimh.com"
        private val BAOZI_HOSTS = listOf(
            "cn.webmota.com",
            "www.bzmgcn.com",
            "cn.kukuc.co",
            "cn.baozimhcn.com"
        )
        private val BAOZI_DEAD_CDN_KEYWORDS = listOf(
            ".bzcdn.net",
            "baozicdn.com",
            "static-tw.baozimh",
            "static.baozimh.com",
            "xgcartoon.com"
        )

        const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

        private val ADULT_TITLES = listOf(
            "18禁", "禁漫", "韩漫18", "无修正", "本子", "里番", "绅士", "色漫", "肉漫", "羞羞", "秘密教学", "继母"
        )

        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        private val baoziChapterAnchorRegex = Regex(
            """<a\b([^>]*?(?:comics-chapters__item|page_direct|/comic/chapter/)[^>]*)>([\s\S]{0,500}?)</a>""",
            RegexOption.IGNORE_CASE
        )
        private val baoziCardRegex = Regex(
            """<div[^>]+class=["'][^"']*comics-card[^"']*["'][^>]*>([\s\S]{0,1400}?)</div>\s*</div>""",
            RegexOption.IGNORE_CASE
        )
        private val baoziImgAttrRegex = Regex(
            """(?:data-src|src)=["'](https?://[^"']+\.(?:jpg|jpeg|webp|png)[^"']*)["']""",
            RegexOption.IGNORE_CASE
        )

        fun rewriteBaoziImageCdn(rawUrl: String): String {
            val cleaned = rawUrl.replace("&amp;", "&").trim()
            if (!cleaned.startsWith("http://", ignoreCase = true) &&
                !cleaned.startsWith("https://", ignoreCase = true)
            ) {
                return cleaned
            }
            val lower = cleaned.lowercase()
            val shouldRewrite = lower.contains("/scomic/") ||
                lower.contains("/cover/") ||
                BAOZI_DEAD_CDN_KEYWORDS.any { lower.contains(it) }
            if (!shouldRewrite || lower.startsWith(BAOZI_CDN)) return cleaned
            val pathPart = cleaned.substringAfter("://").substringAfter('/', "")
            return if (pathPart.isNotEmpty()) "$BAOZI_CDN/$pathPart" else cleaned
        }
    }

    @Volatile
    private var preferredBaoziHost: String = BAOZI_HOSTS.first()

    private val chapterListCache = ConcurrentHashMap<String, List<ComicChapterItem>>()
    private val chapterPagesCache = ConcurrentHashMap<String, ComicPageSet>()
    private val dynamicSourcesMap = ConcurrentHashMap<String, ComicSourceItem>()

    /** 24 MB 上限的内存图片字节缓存，兼顾条漫预加载丝滑度与低内存安全性 */
    private val imageByteCache = object : LruCache<String, ByteArray>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size.coerceAtLeast(1)
    }

    /**
     * 将「源中心」扫描并验证可用的漫画图源（异次元 + 开源阅读漫画）动态桥接进「书漫阁 -> 看漫画」
     */
    fun registerScannedSources(items: List<ComicSourceItem>) {
        dynamicSourcesMap.clear()
        for (item in items) {
            if (DynamicSourceRuleEngine.canExecuteComicRule(item)) {
                dynamicSourcesMap["${DynamicSourceRuleEngine.COMIC_DYN_PREFIX}${item.id}"] = item
            }
        }
    }

    fun getAvailableSourceOptions(): List<ReadableSourceOption> {
        val out = ArrayList<ReadableSourceOption>()
        out.add(ReadableSourceOption(PROVIDER_MKZHAN, "漫客栈高清", group = "内置直连", isBuiltIn = true))
        out.add(ReadableSourceOption(PROVIDER_BAOZI, "包子漫画", group = "内置多镜像", isBuiltIn = true))
        val dynSorted = dynamicSourcesMap.entries.sortedBy { it.value.latencyMs }
        for ((pid, item) in dynSorted) {
            out.add(
                ReadableSourceOption(
                    providerId = pid,
                    name = item.name,
                    group = item.origin.label,
                    isBuiltIn = false,
                    latencyMs = item.latencyMs
                )
            )
        }
        return out
    }

    suspend fun browseComics(
        category: String = CAT_HOT,
        providerFilter: String = PROVIDER_ALL,
        selectedProviderIds: Set<String> = emptySet(),
        page: Int = 1
    ): List<ComicBookItem> = coroutineScope {
        if (DynamicSourceRuleEngine.isDynamicComicProvider(providerFilter)) {
            val dyn = dynamicSourcesMap[providerFilter] ?: return@coroutineScope emptyList()
            return@coroutineScope runCatching {
                DynamicSourceRuleEngine.browseComics(dyn, category, httpClient)
            }.getOrDefault(emptyList())
        }

        val targetIds = when (providerFilter) {
            PROVIDER_ALL -> listOf(PROVIDER_MKZHAN, PROVIDER_BAOZI) +
                dynamicSourcesMap.entries.sortedBy { it.value.latencyMs }.take(8).map { it.key }
            PROVIDER_CUSTOM_MULTI -> selectedProviderIds.toList().ifEmpty { listOf(PROVIDER_MKZHAN, PROVIDER_BAOZI) }
            else -> listOf(providerFilter)
        }

        val sem = Semaphore(6)
        val tasks = targetIds.map { pid ->
            async(threadPoolManager.probeIoDispatcher) {
                sem.withPermit {
                    when (pid) {
                        PROVIDER_MKZHAN -> {
                            val order = if (category == CAT_LATEST) "2" else "1"
                            runCatching { fetchMkzRecommend(order = order, page = page) }.getOrDefault(emptyList())
                        }
                        PROVIDER_BAOZI -> {
                            val region = when (category) {
                                CAT_JP -> "jp"
                                CAT_CN -> "cn"
                                else -> "all"
                            }
                            runCatching { fetchBaoziRecommend(region = region, page = page) }.getOrDefault(emptyList())
                        }
                        else -> {
                            val dyn = dynamicSourcesMap[pid]
                            if (dyn != null) runCatching { DynamicSourceRuleEngine.browseComics(dyn, category, httpClient) }.getOrDefault(emptyList())
                            else emptyList()
                        }
                    }
                }
            }
        }
        interleaveComics(tasks.awaitAll())
    }

    suspend fun searchComics(
        keyword: String,
        providerFilter: String = PROVIDER_ALL,
        selectedProviderIds: Set<String> = emptySet(),
        onPartialResults: ((List<ComicBookItem>) -> Unit)? = null
    ): List<ComicBookItem> = coroutineScope {
        val kw = keyword.trim()
        if (kw.isEmpty()) return@coroutineScope browseComics(CAT_HOT, providerFilter, selectedProviderIds)

        val targetIds = when (providerFilter) {
            PROVIDER_ALL -> listOf(PROVIDER_MKZHAN, PROVIDER_BAOZI) +
                dynamicSourcesMap.entries.sortedBy { it.value.latencyMs }.take(18).map { it.key }
            PROVIDER_CUSTOM_MULTI -> selectedProviderIds.toList().ifEmpty { listOf(PROVIDER_MKZHAN, PROVIDER_BAOZI) }
            else -> listOf(providerFilter)
        }

        val sem = Semaphore(8)
        val partialLock = Any()
        val partialBuckets = ArrayList<List<ComicBookItem>>()

        val jobs = targetIds.map { pid ->
            async(threadPoolManager.probeIoDispatcher) {
                sem.withPermit {
                    val found = runCatching {
                        when (pid) {
                            PROVIDER_MKZHAN -> searchMkz(kw)
                            PROVIDER_BAOZI -> searchBaozi(kw)
                            else -> {
                                val dyn = dynamicSourcesMap[pid]
                                if (dyn != null) DynamicSourceRuleEngine.searchComics(dyn, kw, httpClient)
                                else emptyList()
                            }
                        }
                    }.getOrDefault(emptyList())
                    if (found.isNotEmpty() && onPartialResults != null) {
                        val merged = synchronized(partialLock) {
                            partialBuckets.add(found)
                            interleaveComics(partialBuckets)
                        }
                        onPartialResults(merged)
                    }
                    found
                }
            }
        }
        interleaveComics(jobs.awaitAll())
    }

    suspend fun loadChapters(comic: ComicBookItem): List<ComicChapterItem> =
        withContext(threadPoolManager.probeIoDispatcher) {
            chapterListCache[comic.id]?.takeIf { it.isNotEmpty() }?.let { return@withContext it }
            val loaded = when {
                comic.providerId == PROVIDER_MKZHAN -> fetchMkzChapters(comic.sourceComicId)
                comic.providerId == PROVIDER_BAOZI -> fetchBaoziChapters(comic.sourceComicId)
                DynamicSourceRuleEngine.isDynamicComicProvider(comic.providerId) -> {
                    val dyn = dynamicSourcesMap[comic.providerId]
                    if (dyn != null) DynamicSourceRuleEngine.loadComicChapters(dyn, comic, httpClient)
                    else emptyList()
                }
                else -> emptyList()
            }
            if (loaded.isNotEmpty()) {
                chapterListCache[comic.id] = loaded
            }
            loaded
        }

    suspend fun loadChapterPages(
        comic: ComicBookItem,
        chapter: ComicChapterItem
    ): ComicPageSet = withContext(threadPoolManager.probeIoDispatcher) {
        val cacheKey = "${comic.id}|${chapter.chapterId}"
        chapterPagesCache[cacheKey]?.takeIf { it.imageUrls.isNotEmpty() }?.let { return@withContext it }

        val loaded = when {
            comic.providerId == PROVIDER_MKZHAN -> fetchMkzChapterPages(comic.sourceComicId, chapter.chapterId)
            comic.providerId == PROVIDER_BAOZI -> fetchBaoziChapterPages(comic.sourceComicId, chapter)
            DynamicSourceRuleEngine.isDynamicComicProvider(comic.providerId) -> {
                val dyn = dynamicSourcesMap[comic.providerId]
                if (dyn != null) DynamicSourceRuleEngine.loadComicChapterPages(dyn, chapter, httpClient)
                else ComicPageSet(emptyList())
            }
            else -> ComicPageSet(emptyList())
        }
        if (loaded.imageUrls.isNotEmpty()) {
            if (chapterPagesCache.size > 80) chapterPagesCache.clear()
            chapterPagesCache[cacheKey] = loaded
        }
        loaded
    }

    /**
     * 在当前话尚未看完时提前预加载下一话的图页序列，并将前 warmImageCount 张图片提前拉入 24MB LRU 内存缓存
     */
    suspend fun preloadChapterAndWarmImages(
        comic: ComicBookItem,
        chapter: ComicChapterItem,
        warmImageCount: Int = 4
    ): ComicPageSet = coroutineScope {
        val pageSet = loadChapterPages(comic, chapter)
        if (pageSet.imageUrls.isNotEmpty()) {
            pageSet.imageUrls.take(warmImageCount).map { imgUrl ->
                async(threadPoolManager.probeIoDispatcher) {
                    runCatching { fetchComicImageBytes(imgUrl, pageSet.referer, pageSet.userAgent) }
                }
            }.awaitAll()
        }
        pageSet
    }

    /**
     * 带防盗链 Referer / User-Agent 与 LRU 缓存的单张漫画图片字节拉取（供内置阅读器渲染与预加载）
     */
    suspend fun fetchComicImageBytes(
        imageUrl: String,
        referer: String = "",
        userAgent: String = DESKTOP_UA
    ): ByteArray? = withContext(threadPoolManager.probeIoDispatcher) {
        if (imageUrl.isBlank()) return@withContext null
        synchronized(imageByteCache) {
            imageByteCache.get(imageUrl)
        }?.let { return@withContext it }

        val headers = LinkedHashMap<String, String>()
        headers["User-Agent"] = userAgent.ifBlank { DESKTOP_UA }
        headers["Accept"] = "image/webp,image/apng,image/*,*/*;q=0.8"
        if (referer.isNotBlank()) {
            headers["Referer"] = referer
        }
        val resp = httpClient.fetch(
            rawUrl = imageUrl,
            connectTimeoutMs = 5500L,
            readTimeoutMs = 9500L,
            headers = headers,
            maxResponseBytes = 6 * 1024 * 1024
        )
        if (resp.ok && resp.bodyBytes.size > 128) {
            synchronized(imageByteCache) {
                imageByteCache.put(imageUrl, resp.bodyBytes)
            }
            resp.bodyBytes
        } else {
            null
        }
    }

    /* ==================== 1. 漫客栈 (mkzcdn.com) 实现 ==================== */

    private suspend fun fetchMkzRecommend(order: String, page: Int): List<ComicBookItem> {
        val url = "$MKZ_BASE_URL/search/filter/?order=$order&page_num=$page&page_size=20"
        val resp = httpClient.fetch(
            rawUrl = url,
            connectTimeoutMs = 4500L,
            readTimeoutMs = 6000L,
            headers = mapOf("User-Agent" to DESKTOP_UA, "Referer" to "https://www.mkzhan.com/")
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        return parseMkzListJson(String(resp.bodyBytes, StandardCharsets.UTF_8))
    }

    private suspend fun searchMkz(keyword: String): List<ComicBookItem> {
        val enc = URLEncoder.encode(keyword, "UTF-8")
        val url = "$MKZ_BASE_URL/search/keyword/?keyword=$enc&page_num=1&page_size=24"
        val resp = httpClient.fetch(
            rawUrl = url,
            connectTimeoutMs = 4500L,
            readTimeoutMs = 6000L,
            headers = mapOf("User-Agent" to DESKTOP_UA, "Referer" to "https://www.mkzhan.com/")
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        return parseMkzListJson(String(resp.bodyBytes, StandardCharsets.UTF_8))
    }

    private fun parseMkzListJson(rawText: String): List<ComicBookItem> {
        val root = runCatching { json.parseToJsonElement(rawText) as? JsonObject }.getOrNull() ?: return emptyList()
        val dataObj = root["data"] as? JsonObject ?: return emptyList()
        val arr = dataObj["list"] as? JsonArray ?: return emptyList()
        val out = ArrayList<ComicBookItem>()
        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val cid = obj.str("comic_id")
            val title = obj.str("title")
            if (cid.isBlank() || title.isBlank() || isAdultTitle(title)) continue
            out.add(
                ComicBookItem(
                    id = "$PROVIDER_MKZHAN:$cid",
                    providerId = PROVIDER_MKZHAN,
                    providerName = "漫客栈",
                    sourceComicId = cid,
                    title = title,
                    author = obj.str("author_title"),
                    coverUrl = obj.str("cover").replace("\\/", "/"),
                    coverReferer = "https://www.mkzhan.com/",
                    tags = obj.str("theme_title").ifBlank { "国漫高清" },
                    intro = obj.str("feature").ifBlank { obj.str("content") }
                )
            )
        }
        return out
    }

    private suspend fun fetchMkzChapters(comicId: String): List<ComicChapterItem> {
        val url = "$MKZ_BASE_URL/chapter/v1/?comic_id=$comicId"
        val resp = httpClient.fetch(
            rawUrl = url,
            connectTimeoutMs = 5000L,
            readTimeoutMs = 6500L,
            headers = mapOf("User-Agent" to DESKTOP_UA, "Referer" to "https://www.mkzhan.com/")
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = runCatching {
            json.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return emptyList()
        val arr = root["data"] as? JsonArray ?: return emptyList()
        val out = ArrayList<ComicChapterItem>(arr.size)
        for ((idx, el) in arr.withIndex()) {
            val obj = el as? JsonObject ?: continue
            val chId = obj.str("chapter_id")
            val title = obj.str("title")
            if (chId.isBlank()) continue
            out.add(
                ComicChapterItem(
                    index = idx,
                    chapterId = chId,
                    title = title.ifBlank { "第${idx + 1}话" }
                )
            )
        }
        return out
    }

    private suspend fun fetchMkzChapterPages(comicId: String, chapterId: String): ComicPageSet {
        val url = "$MKZ_BASE_URL/chapter/content/?chapter_id=$chapterId&comic_id=$comicId"
        val resp = httpClient.fetch(
            rawUrl = url,
            connectTimeoutMs = 5000L,
            readTimeoutMs = 7000L,
            headers = mapOf("User-Agent" to DESKTOP_UA, "Referer" to "https://www.mkzhan.com/")
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return ComicPageSet(emptyList())
        val root = runCatching {
            json.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return ComicPageSet(emptyList())
        val arr = root["data"] as? JsonArray
            ?: ((root["data"] as? JsonObject)?.get("page") as? JsonArray)
            ?: return ComicPageSet(emptyList())
        val urls = arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            obj.str("image").replace("\\/", "/").takeIf { it.startsWith("http", ignoreCase = true) }
        }
        return ComicPageSet(
            imageUrls = urls,
            referer = "https://www.mkzhan.com/",
            userAgent = DESKTOP_UA
        )
    }

    /* ==================== 2. 包子漫画多域名防失联直连实现 ==================== */

    private suspend fun fetchFromBaoziMirrors(pathAndQuery: String): Pair<String, String>? {
        val orderedHosts = buildList {
            add(preferredBaoziHost)
            BAOZI_HOSTS.forEach { if (it !in this) add(it) }
        }
        for (host in orderedHosts) {
            val fullUrl = "https://$host/${pathAndQuery.trimStart('/')}"
                .replace("{ORIGIN}", "https://$host")
            val resp = httpClient.fetch(
                rawUrl = fullUrl,
                connectTimeoutMs = 4500L,
                readTimeoutMs = 6500L,
                headers = mapOf(
                    "User-Agent" to DESKTOP_UA,
                    "Referer" to "https://$host/",
                    "Accept-Language" to "zh-CN,zh;q=0.9"
                )
            )
            if (resp.ok && resp.bodyBytes.isNotEmpty()) {
                val text = String(resp.bodyBytes, StandardCharsets.UTF_8)
                if (!text.take(2048).contains("Just a moment", ignoreCase = true)) {
                    preferredBaoziHost = host
                    return host to text
                }
            }
        }
        return null
    }

    private suspend fun fetchBaoziRecommend(region: String, page: Int): List<ComicBookItem> {
        val path = "api/bzmhq/amp_comic_list?type=all&region=$region&state=all&filter=*&page=$page&limit=24&language=cn&__amp_source_origin={ORIGIN}"
        val (host, body) = fetchFromBaoziMirrors(path) ?: return emptyList()
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return emptyList()
        val items = root["items"] as? JsonArray ?: return emptyList()
        val out = ArrayList<ComicBookItem>()
        for (el in items) {
            val obj = el as? JsonObject ?: continue
            val slug = obj.str("comic_id")
            val title = obj.str("name")
            if (slug.isBlank() || title.isBlank() || isAdultTitle(title)) continue
            val topicImg = obj.str("topic_img").ifBlank { "$slug.jpg" }
            val cover = rewriteBaoziImageCdn("$BAOZI_CDN/cover/$topicImg?w=285&h=375&q=95")
            val tagsArr = (obj["type_names"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.content }
                ?.joinToString(" · ")
                .orEmpty()
            out.add(
                ComicBookItem(
                    id = "$PROVIDER_BAOZI:$slug",
                    providerId = PROVIDER_BAOZI,
                    providerName = "包子漫画",
                    sourceComicId = slug,
                    title = title,
                    author = obj.str("author"),
                    coverUrl = cover,
                    coverReferer = "https://$host/",
                    tags = tagsArr.ifBlank { "热门连载" },
                    detailUrl = "https://$host/comic/$slug"
                )
            )
        }
        return out
    }

    private suspend fun searchBaozi(keyword: String): List<ComicBookItem> {
        val enc = URLEncoder.encode(keyword, "UTF-8")
        val (host, html) = fetchFromBaoziMirrors("search?q=$enc") ?: return emptyList()
        val out = ArrayList<ComicBookItem>()
        val seen = HashSet<String>()
        for (m in baoziCardRegex.findAll(html)) {
            val block = m.groupValues[1]
            val slug = Regex("""href=["']/comic/([^/"'?#]+)["']""").find(block)?.groupValues?.getOrNull(1) ?: continue
            if (slug.contains("operation_v2", ignoreCase = true) || !seen.add(slug)) continue
            val title = Regex("""<h3[^>]*>([^<]+)</h3>""").find(block)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            if (title.isBlank() || isAdultTitle(title)) continue
            val rawCover = Regex("""(?:amp-img|img)[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(block)?.groupValues?.getOrNull(1).orEmpty()
            val author = Regex("""class=["'][^"']*tags[^"']*["'][^>]*>([^<]+)<""")
                .find(block)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            out.add(
                ComicBookItem(
                    id = "$PROVIDER_BAOZI:$slug",
                    providerId = PROVIDER_BAOZI,
                    providerName = "包子漫画",
                    sourceComicId = slug,
                    title = title,
                    author = author,
                    coverUrl = rewriteBaoziImageCdn(rawCover),
                    coverReferer = "https://$host/",
                    tags = "包子搜索",
                    detailUrl = "https://$host/comic/$slug"
                )
            )
        }
        return out
    }

    private suspend fun fetchBaoziChapters(slug: String): List<ComicChapterItem> {
        val (_, html) = fetchFromBaoziMirrors("comic/$slug") ?: return emptyList()
        val markerIdx = html.indexOf("chapter-items", ignoreCase = true)
        val targetHtml = if (markerIdx >= 0) html.substring(markerIdx) else html

        data class ParsedSlot(val sSlot: Int, val cSlot: Int, val title: String)
        val parsed = ArrayList<ParsedSlot>()
        val seenSlots = HashSet<String>()

        for (m in baoziChapterAnchorRegex.findAll(targetHtml)) {
            val attrs = m.groupValues[1].replace("&amp;", "&")
            val inner = m.groupValues[2]
            if (attrs.contains("ttkan.co", ignoreCase = true) || attrs.contains("novel", ignoreCase = true)) continue

            val slotMatch = Regex("""section_slot=(\d+).*?chapter_slot=(\d+)""").find(attrs)
                ?: Regex("""/comic/chapter/[^/]+/(\d+)_(\d+)(?:_\d+)?\.html""").find(attrs)
                ?: continue
            val sSlot = slotMatch.groupValues[1].toIntOrNull() ?: 0
            val cSlot = slotMatch.groupValues[2].toIntOrNull() ?: 0
            val key = "${sSlot}_$cSlot"
            if (!seenSlots.add(key)) continue
            val spanTitle = Regex("""<span[^>]*>\s*([^<]+?)\s*</span>""").find(inner)?.groupValues?.getOrNull(1)
                ?: inner.replace(Regex("<[^>]+>"), "").trim()
            val cleanTitle = spanTitle.replace(Regex("\\s+"), " ").trim()
            if (cleanTitle.isNotEmpty()) {
                parsed.add(ParsedSlot(sSlot, cSlot, cleanTitle))
            }
        }

        val sorted = parsed.sortedWith(compareBy<ParsedSlot> { it.sSlot }.thenBy { it.cSlot })
        return sorted.mapIndexed { idx, slot ->
            ComicChapterItem(
                index = idx,
                chapterId = "${slot.sSlot}_${slot.cSlot}",
                title = slot.title,
                chapterUrl = "comic/chapter/$slug/${slot.sSlot}_${slot.cSlot}.html"
            )
        }
    }

    private suspend fun fetchBaoziChapterPages(slug: String, chapter: ComicChapterItem): ComicPageSet {
        val urls = ArrayList<String>()
        val seen = HashSet<String>()
        var currentPath = chapter.chapterUrl.ifBlank { "comic/chapter/$slug/${chapter.chapterId}.html" }
        var activeHost = preferredBaoziHost

        // 最多自动追踪同一话的分页（如 0_0.html -> 0_0_2.html -> 0_0_3.html）
        val visitedPages = HashSet<String>()
        for (step in 0 until 8) {
            val cleanKey = currentPath.substringBefore('#')
            if (!visitedPages.add(cleanKey)) break
            val (host, html) = fetchFromBaoziMirrors(cleanKey) ?: break
            activeHost = host
            for (imgMatch in baoziImgAttrRegex.findAll(html)) {
                val rawSrc = imgMatch.groupValues[1]
                val low = rawSrc.lowercase()
                if (low.contains("pixel.gif") || low.contains("loading.gif") || low.contains("/cover/")) continue
                if (!low.contains("/scomic/") && !low.contains("baozimh") && !low.contains("bzcdn")) continue
                val rewritten = rewriteBaoziImageCdn(rawSrc)
                if (seen.add(rewritten)) {
                    urls.add(rewritten)
                }
            }
            val nextPageRegex = Regex(
                """href=["']([^"']*?/comic/chapter/${Regex.escape(slug)}/${Regex.escape(chapter.chapterId)}_(\d+)\.html)["']""",
                RegexOption.IGNORE_CASE
            )
            val curPageNum = Regex("""_(\d+)\.html$""").find(cleanKey)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?.takeIf { cleanKey.count { ch -> ch == '_' } >= 2 } ?: 1
            val nextCandidate = nextPageRegex.findAll(html)
                .mapNotNull { nm ->
                    val pg = nm.groupValues[2].toIntOrNull() ?: return@mapNotNull null
                    val href = nm.groupValues[1].replace("&amp;", "&")
                    val rel = href.substringAfter(host, href).trimStart('/')
                    if (pg > curPageNum) pg to rel else null
                }
                .minByOrNull { it.first }
                ?.second
            if (nextCandidate == null) break
            currentPath = nextCandidate
        }

        return ComicPageSet(
            imageUrls = urls,
            referer = "https://$activeHost/",
            userAgent = DESKTOP_UA
        )
    }

    /* ==================== 辅助工具 ==================== */

    private fun isAdultTitle(title: String): Boolean {
        val low = title.lowercase()
        return ADULT_TITLES.any { low.contains(it) }
    }

    private fun interleaveComics(lists: List<List<ComicBookItem>>): List<ComicBookItem> {
        val out = ArrayList<ComicBookItem>()
        val seen = HashSet<String>()
        val maxLen = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until maxLen) {
            for (list in lists) {
                if (i < list.size) {
                    val item = list[i]
                    if (seen.add(item.id)) {
                        out.add(item)
                    }
                }
            }
        }
        return out
    }

    private fun JsonObject.str(key: String): String {
        return (this[key] as? JsonPrimitive)?.content?.trim()?.takeIf { it != "null" }.orEmpty()
    }
}
