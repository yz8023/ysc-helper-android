package com.ysc.helper.novel

import com.ysc.helper.comic.ComicSourceEngine
import com.ysc.helper.engine.ThreadPoolManager
import com.ysc.helper.model.NovelAdInspectionReport
import com.ysc.helper.model.NovelBookItem
import com.ysc.helper.model.NovelChapterItem
import com.ysc.helper.model.NovelDownloadProgress
import com.ysc.helper.model.NovelScanSnapshot
import com.ysc.helper.model.NovelSourceItem
import com.ysc.helper.model.OfflineNovelRecord
import com.ysc.helper.model.ProbeSettings
import com.ysc.helper.model.ReadableSourceOption
import com.ysc.helper.model.ScanProgress
import com.ysc.helper.model.ScanStage
import com.ysc.helper.model.SourceCategoryOption
import com.ysc.helper.network.ProbeHttpClient
import com.ysc.helper.parser.DynamicSourceRuleEngine
import com.ysc.helper.security.UrlSecurityValidator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.io.File
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * V5.0 小说全能引擎：
 * 1. 小说书源抓取与可用性检测（支持悟道者 x.wudaozhe.net 书源库 + 开源阅读 Legado 格式导出 + 成人书源严格拦截）
 * 2. 内置双引擎实时搜书 / 榜单浏览 / 全量章节目录 / 正文纯净排版阅读：
 *    - 七猫免费小说直连 (PROVIDER_QIMAO = "qimao", api-bc.wtzw.com + api-ks.wtzw.com, MD5签名 + AES-CBC解密)
 *    - 酷喔读书直连 (PROVIDER_KUWO = "kuwo", appi.kuwo.cn/novels/api, 零门槛全本章节与正文 JSON)
 * 3. 多线程并发「下载整本 (.txt)」离线缓存与系统文件导出引擎（支持随时断网离线阅读与导出 TXT 到手机本地）
 */
class NovelEngine(
    private val threadPoolManager: ThreadPoolManager,
    private val httpClient: ProbeHttpClient,
    private val offlineStorageDir: File
) {
    @Serializable
    private data class OfflineIndexPayload(
        val records: List<OfflineNovelRecord> = emptyList()
    )

    companion object {
        const val PROVIDER_QIMAO = "qimao"
        const val PROVIDER_KUWO = "kuwo"
        const val PROVIDER_ALL = "all"
        const val PROVIDER_CUSTOM_MULTI = "custom_multi"
        const val ADULT_GROUP_LABEL = "🔞 成人书源专组"

        val CATEGORIES = listOf("玄幻修仙", "都市生活", "历史军事", "科幻悬疑", "古代言情", "完本经典", ADULT_GROUP_LABEL)

        private const val MAX_NOVEL_SOURCE_CANDIDATES = 400
        private const val QIMAO_SIGN_KEY = "d3dGiJc651gSQ8w1"
        private const val QIMAO_AES_KEY = "242ccb8230d709e1"
        private const val QIMAO_SEARCH_URL = "https://api-bc.wtzw.com/api/v5/search/words"
        private const val QIMAO_TOC_URL = "https://api-ks.wtzw.com/api/v1/chapter/chapter-list"
        private const val QIMAO_CONTENT_URL = "https://api-ks.wtzw.com/api/v1/chapter/content"

        private const val KUWO_NOVEL_BASE = "http://appi.kuwo.cn/novels/api/book"
        private const val KUWO_UA = "Dalvik/2.1.0 (Linux; U; Android 8.0.0; LND-AL40 Build/HONORLND-AL40)"

        private const val CHAPTER_DELIMITER_PREFIX = "========== 【CHAPTER_"
        private const val CHAPTER_DELIMITER_MID = "】 "
        private const val CHAPTER_DELIMITER_SUFFIX = " =========="

        private val ADULT_NOVEL_KEYWORDS = listOf(
            "18禁", "海棠", "po18", "禁书", "御书屋", "第一版主", "肉文", "情色", "伦理",
            "福利小说", "老司机", "成人", "h文", "高辣", "淫", "乱伦", "nhentai", "69小说吧"
        )

        private val PARKED_KEYWORDS = listOf(
            "domain for sale", "buy this domain", "sedoparking", "hugedomains", "parkingcrew", "站点已关闭"
        )

        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            prettyPrint = false
            encodeDefaults = true
        }

        private val prettyJson = Json {
            ignoreUnknownKeys = true
            prettyPrint = true
        }

        fun md5Lower(input: String): String {
            val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray(StandardCharsets.UTF_8))
            val sb = StringBuilder(32)
            for (b in bytes) {
                sb.append(String.format("%02x", b.toInt() and 0xFF))
            }
            return sb.toString()
        }

        fun signQimaoMap(params: Map<String, String>): String {
            val joined = params.keys.sorted().joinToString("") { k -> "$k=${params[k].orEmpty()}" }
            return md5Lower(joined + QIMAO_SIGN_KEY)
        }

        fun decryptQimaoContent(encryptedBase64: String): String {
            val raw = Base64.getDecoder().decode(encryptedBase64.trim())
            require(raw.size > 16) { "七猫章节密文长度异常" }
            val iv = IvParameterSpec(raw.copyOfRange(0, 16))
            val keySpec = SecretKeySpec(QIMAO_AES_KEY.toByteArray(StandardCharsets.UTF_8), "AES")
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, keySpec, iv)
            val decrypted = cipher.doFinal(raw.copyOfRange(16, raw.size))
            return formatCleanNovelBody(String(decrypted, StandardCharsets.UTF_8))
        }

        fun formatCleanNovelBody(raw: String): String {
            val strippedHtml = raw
                .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
                .replace(Regex("</p>", RegexOption.IGNORE_CASE), "\n")
                .replace(Regex("<[^>]+>"), "")
                .replace("&nbsp;", " ")
                .replace("&ldquo;", "“")
                .replace("&rdquo;", "”")
                .replace("&hellip;", "…")
                .replace("\r\n", "\n")
                .replace('\r', '\n')

            val paragraphs = strippedHtml.lines()
                .map { it.trim().trim('\u3000') }
                .filter { it.isNotEmpty() }
            return paragraphs.joinToString("\n\n") { "　　$it" }
        }
    }

    private val idSeq = AtomicLong(1L)
    private val chapterCache = ConcurrentHashMap<String, List<NovelChapterItem>>()
    private val dynamicSourcesMap = ConcurrentHashMap<String, NovelSourceItem>()
    private val offlineLock = Any()
    private val offlineIndexFile get() = File(offlineStorageDir, "offline_novels_index.json")

    /**
     * 将「源中心」扫描并持久化的可用小说书源桥接注册进「书漫阁」，供一键全源搜索、自选多书源搜索与阅读/整本下载使用
     */
    fun registerScannedSources(items: List<NovelSourceItem>) {
        dynamicSourcesMap.clear()
        for (item in items) {
            if (DynamicSourceRuleEngine.canExecuteNovelRule(item)) {
                dynamicSourcesMap["${DynamicSourceRuleEngine.NOVEL_DYN_PREFIX}${item.id}"] = item
            }
        }
    }

    fun getAvailableSourceOptions(): List<ReadableSourceOption> {
        val out = ArrayList<ReadableSourceOption>()
        out.add(ReadableSourceOption(PROVIDER_QIMAO, "七猫精品", group = "内置直连", isBuiltIn = true))
        out.add(ReadableSourceOption(PROVIDER_KUWO, "酷喔书城", group = "内置直连", isBuiltIn = true))
        val dynSorted = dynamicSourcesMap.entries
            .sortedWith(compareBy<Map.Entry<String, NovelSourceItem>> { it.value.isAdultGroup }.thenBy { it.value.latencyMs })
        for ((pid, item) in dynSorted) {
            out.add(
                ReadableSourceOption(
                    providerId = pid,
                    name = item.name,
                    group = item.group,
                    isBuiltIn = false,
                    isAdult = item.isAdultGroup,
                    latencyMs = item.latencyMs
                )
            )
        }
        return out
    }

    /* ==================== Part A：独立小说源抓取、成人专组归类、并发测速与导出 ==================== */

    private data class CandidateNovelRule(
        val name: String,
        val group: String,
        val isAdultGroup: Boolean,
        val probeUrl: String,
        val normalizedKey: String,
        val userAgent: String,
        val searchRuleSummary: String,
        val rawJsonText: String
    )

    suspend fun executeNovelSourceScan(
        extraFeedUrls: List<String> = emptyList(),
        settings: ProbeSettings,
        onProgress: (ScanProgress) -> Unit
    ): NovelScanSnapshot {
        val startMs = System.currentTimeMillis()
        val lastEmit = AtomicLong(0L)

        fun emit(stage: ScanStage, cur: Int, total: Int, msg: String, force: Boolean = false) {
            val now = System.currentTimeMillis()
            if (force || now - lastEmit.get() >= 80L || (total > 0 && cur >= total)) {
                lastEmit.set(now)
                onProgress(
                    ScanProgress(
                        stage = stage,
                        completed = cur,
                        total = total.coerceAtLeast(cur),
                        currentUrl = msg,
                        elapsedMs = now - startMs
                    )
                )
            }
        }

        val feedUrls = LinkedHashSet<String>().apply {
            NovelSeedProvider.DEFAULT_NOVEL_FEED_URLS.forEach { u ->
                if (UrlSecurityValidator.validateAndPrepareUrl(u, settings.httpsOnly) is UrlSecurityValidator.ValidationResult.Valid) {
                    add(u)
                }
            }
            extraFeedUrls.forEach { u ->
                if (UrlSecurityValidator.validateAndPrepareUrl(u, settings.httpsOnly) is UrlSecurityValidator.ValidationResult.Valid) {
                    add(u.trim())
                }
            }
        }.toList()

        val filteredAdultCounter = AtomicInteger(0)
        val rawDiscoveredCounter = AtomicInteger(0)
        val candidatesByKey = ConcurrentHashMap<String, CandidateNovelRule>()
        val results = ArrayList<NovelSourceItem>()

        try {
            emit(ScanStage.SCRAPING, 0, feedUrls.size, "正在多线程拉取悟道者与开源阅读小说书源仓库...", force = true)
            coroutineScope {
                val sem = Semaphore(6)
                val doneFeeds = AtomicInteger(0)
                feedUrls.map { feedUrl ->
                    async(threadPoolManager.scrapeDispatcher) {
                        currentCoroutineContext().ensureActive()
                        sem.withPermit {
                            val resp = httpClient.fetch(
                                rawUrl = feedUrl,
                                connectTimeoutMs = 5000L,
                                readTimeoutMs = 9500L,
                                httpsOnly = settings.httpsOnly,
                                maxResponseBytes = 14 * 1024 * 1024
                            )
                            val done = doneFeeds.incrementAndGet()
                            emit(ScanStage.SCRAPING, done, feedUrls.size, "解析书源库: $feedUrl")
                            if (!resp.ok || resp.bodyBytes.isEmpty()) return@withPermit

                            val objects = withContext(threadPoolManager.cpuParseDispatcher) {
                                ComicSourceEngine.decodeComicPayloadToObjects(resp.bodyBytes)
                            }
                            for (obj in objects) {
                                rawDiscoveredCounter.incrementAndGet()
                                val name = obj.str("bookSourceName")
                                val group = obj.str("bookSourceGroup")
                                val rawUrl = obj.str("bookSourceUrl")
                                val comment = obj.str("bookSourceComment")
                                if (name.isBlank() || rawUrl.isBlank()) continue

                                // 严格仅保留可读纯文字小说书源：排除漫画/图源(bookSourceType!=0 或 imageStyle=FULL 如漫客栈🎃)及纯脚本空壳源
                                if (DynamicSourceRuleEngine.isComicOrUnreadableNovelRuleObj(obj)) continue

                                // V5.1 用户策略：小说源不净化/不丢弃成人书源，而是自动归入「🔞 成人书源专组」专门展示
                                val combinedLower = "$name $group $rawUrl $comment".lowercase(Locale.ROOT)
                                val isAdult = ADULT_NOVEL_KEYWORDS.any { combinedLower.contains(it) }
                                if (isAdult) {
                                    filteredAdultCounter.incrementAndGet()
                                }
                                val resolvedGroup = when {
                                    isAdult -> ADULT_GROUP_LABEL
                                    group.isNotBlank() -> group
                                    else -> "精品小说"
                                }

                                val probeUrl = ComicSourceEngine.extractProbeableHttpUrl(rawUrl) ?: continue
                                val v = UrlSecurityValidator.validateAndPrepareUrl(probeUrl, settings.httpsOnly)
                                if (v !is UrlSecurityValidator.ValidationResult.Valid) continue
                                if (candidatesByKey.size >= MAX_NOVEL_SOURCE_CANDIDATES && !candidatesByKey.containsKey(v.normalizedKey)) {
                                    continue
                                }

                                val cleanUa = ComicSourceEngine.extractCleanUserAgent(obj.str("header"))
                                val searchRule = obj.str("searchUrl").take(80)
                                candidatesByKey.putIfAbsent(
                                    v.normalizedKey,
                                    CandidateNovelRule(
                                        name = name,
                                        group = resolvedGroup,
                                        isAdultGroup = isAdult,
                                        probeUrl = probeUrl,
                                        normalizedKey = v.normalizedKey,
                                        userAgent = cleanUa,
                                        searchRuleSummary = searchRule,
                                        rawJsonText = json.encodeToString(JsonObject.serializer(), obj)
                                    )
                                )
                            }
                        }
                    }
                }.awaitAll()
            }

            val candidates = candidatesByKey.values.toList()
            val totalCand = candidates.size
            emit(ScanStage.PROBING, 0, totalCand, "已提取 $totalCand 条小说书源（含成人专组），开始并发测速...", force = true)

            val probeSem = Semaphore(settings.maxConcurrency.coerceIn(8, 36))
            val probedDone = AtomicInteger(0)
            val probedList = coroutineScope {
                candidates.map { cand ->
                    async(threadPoolManager.probeIoDispatcher) {
                        currentCoroutineContext().ensureActive()
                        probeSem.withPermit {
                            val item = runCatching {
                                probeSingleNovelCandidate(cand, settings.httpsOnly)
                            }.getOrElse { e ->
                                NovelSourceItem(
                                    id = "novel-src-${idSeq.getAndIncrement()}",
                                    name = cand.name,
                                    group = cand.group,
                                    url = cand.probeUrl,
                                    normalizedUrl = cand.normalizedKey,
                                    available = false,
                                    isAdultGroup = cand.isAdultGroup,
                                    searchUrlRule = cand.searchRuleSummary,
                                    rawJsonText = cand.rawJsonText,
                                    errorNote = e.message?.take(40) ?: "探测失败"
                                )
                            }
                            val d = probedDone.incrementAndGet()
                            emit(ScanStage.PROBING, d, totalCand, "书源测速: ${cand.name}")
                            item
                        }
                    }
                }.awaitAll()
            }
            results.addAll(probedList)
        } catch (_: CancellationException) {
            // 保留已完成部分
        }

        return withContext(NonCancellable) {
            val sorted = results.sortedWith(
                Comparator { a, b ->
                    if (a.available != b.available) {
                        if (a.available) -1 else 1
                    } else {
                        a.latencyMs.compareTo(b.latencyMs)
                    }
                }
            )
            registerScannedSources(sorted)
            val adultCnt = sorted.count { it.isAdultGroup }
            emit(ScanStage.COMPLETED, sorted.size, sorted.size, "小说源检测完成：可用 ${sorted.count { it.available }}/${sorted.size}", force = true)
            NovelScanSnapshot(
                timestamp = System.currentTimeMillis(),
                durationMs = System.currentTimeMillis() - startMs,
                totalDiscovered = rawDiscoveredCounter.get(),
                availableCount = sorted.count { it.available },
                filteredAdultCount = 0,
                adultGroupCount = adultCnt,
                items = sorted
            )
        }
    }

    private suspend fun probeSingleNovelCandidate(
        cand: CandidateNovelRule,
        httpsOnly: Boolean
    ): NovelSourceItem {
        val resp = httpClient.probeStreamPrefix(
            rawUrl = cand.probeUrl,
            maxBytes = 12 * 1024,
            connectTimeoutMs = 3000L,
            readTimeoutMs = 3500L,
            httpsOnly = httpsOnly,
            useRangeHeader = false,
            customUserAgent = cand.userAgent
        )
        val okStatus = resp.ok || resp.statusCode in listOf(401, 403, 405)
        if (!okStatus) {
            return NovelSourceItem(
                id = "novel-src-${idSeq.getAndIncrement()}",
                name = cand.name,
                group = cand.group,
                url = cand.probeUrl,
                normalizedUrl = cand.normalizedKey,
                available = false,
                latencyMs = resp.ttfbMs,
                isAdultGroup = cand.isAdultGroup,
                searchUrlRule = cand.searchRuleSummary,
                rawJsonText = cand.rawJsonText,
                errorNote = resp.error.ifBlank { "不可达" }
            )
        }
        val snippet = String(resp.prefixBytes, 0, minOf(resp.prefixBytes.size, 2048), StandardCharsets.UTF_8)
            .lowercase(Locale.ROOT)
        if (PARKED_KEYWORDS.any { snippet.contains(it) }) {
            return NovelSourceItem(
                id = "novel-src-${idSeq.getAndIncrement()}",
                name = cand.name,
                group = cand.group,
                url = cand.probeUrl,
                normalizedUrl = cand.normalizedKey,
                available = false,
                latencyMs = resp.ttfbMs,
                isAdultGroup = cand.isAdultGroup,
                searchUrlRule = cand.searchRuleSummary,
                rawJsonText = cand.rawJsonText,
                errorNote = "停靠失效域名"
            )
        }
        return NovelSourceItem(
            id = "novel-src-${idSeq.getAndIncrement()}",
            name = cand.name,
            group = cand.group,
            url = cand.probeUrl,
            normalizedUrl = cand.normalizedKey,
            available = true,
            latencyMs = resp.ttfbMs.coerceAtLeast(1L),
            isAdultGroup = cand.isAdultGroup,
            searchUrlRule = cand.searchRuleSummary,
            rawJsonText = cand.rawJsonText
        )
    }

    fun buildExportLegadoJson(items: List<NovelSourceItem>): String {
        val objs = items.filter { it.available }.ifEmpty { items }.mapNotNull { item ->
            runCatching { json.parseToJsonElement(item.rawJsonText) as? JsonObject }.getOrNull()
        }
        return prettyJson.encodeToString(JsonArray.serializer(), JsonArray(objs))
    }

    /* ==================== Part B：内置双引擎 + 已扫描开源阅读书源 全源/自选多源搜书、目录与正文阅读 ==================== */

    fun getCategoriesForProvider(providerFilter: String): List<SourceCategoryOption> {
        return when {
            providerFilter == PROVIDER_QIMAO -> listOf(
                SourceCategoryOption("qm:剑道", "大热仙侠", "剑道"),
                SourceCategoryOption("qm:玄幻", "玄幻奇幻", "玄幻"),
                SourceCategoryOption("qm:修仙", "长生修仙", "修仙"),
                SourceCategoryOption("qm:都市", "都市神豪", "都市"),
                SourceCategoryOption("qm:历史", "历史争霸", "历史"),
                SourceCategoryOption("qm:星际", "科幻末世", "星际"),
                SourceCategoryOption("qm:诡秘", "悬疑诡秘", "诡秘"),
                SourceCategoryOption("qm:锦绣", "古代言情", "锦绣"),
                SourceCategoryOption("qm:豪门", "现代言情", "豪门"),
                SourceCategoryOption("qm:无敌", "完本爽文", "无敌")
            )
            providerFilter == PROVIDER_KUWO -> listOf(
                SourceCategoryOption("kw:斗破", "热搜榜单", "斗破"),
                SourceCategoryOption("kw:玄幻", "玄幻魔法", "玄幻"),
                SourceCategoryOption("kw:修真", "武侠修真", "修真"),
                SourceCategoryOption("kw:都市", "都市生活", "都市"),
                SourceCategoryOption("kw:历史", "历史军事", "历史"),
                SourceCategoryOption("kw:网游", "网游竞技", "网游"),
                SourceCategoryOption("kw:科幻", "科幻灵异", "科幻"),
                SourceCategoryOption("kw:言情", "女生言情", "言情")
            )
            DynamicSourceRuleEngine.isDynamicNovelProvider(providerFilter) -> {
                val dyn = dynamicSourcesMap[providerFilter]
                if (dyn != null) DynamicSourceRuleEngine.getNovelSourceCategories(dyn)
                else CATEGORIES.filter { it != ADULT_GROUP_LABEL }.map { SourceCategoryOption(it, it) }
            }
            else -> CATEGORIES.filter { it != ADULT_GROUP_LABEL }.map { SourceCategoryOption(it, it) }
        }
    }

    suspend fun browseNovels(
        category: String = "玄幻修仙",
        providerFilter: String = PROVIDER_ALL,
        selectedProviderIds: Set<String> = emptySet()
    ): List<NovelBookItem> {
        if (category == ADULT_GROUP_LABEL) {
            val adultSources = dynamicSourcesMap.filter { it.value.isAdultGroup }.keys
            if (adultSources.isNotEmpty()) {
                return searchNovels("热门", PROVIDER_CUSTOM_MULTI, adultSources)
            }
        }
        if (DynamicSourceRuleEngine.isDynamicNovelProvider(providerFilter)) {
            val dyn = dynamicSourcesMap[providerFilter] ?: return emptyList()
            return runCatching {
                DynamicSourceRuleEngine.browseNovels(dyn, category, httpClient)
            }.getOrDefault(emptyList())
        }
        val nativeMatched = getCategoriesForProvider(providerFilter)
            .firstOrNull { it.id == category || it.label == category }
            ?.urlTemplate
            ?.takeIf { it.isNotBlank() }

        val seedKeyword = nativeMatched ?: when (category) {
            "玄幻修仙" -> "修仙"
            "都市生活" -> "都市"
            "历史军事" -> "历史"
            "科幻悬疑" -> "星际"
            "古代言情" -> "锦绣"
            "完本经典" -> "剑道"
            ADULT_GROUP_LABEL -> "豪门"
            else -> category.take(2).ifBlank { "玄幻" }
        }
        return searchNovels(seedKeyword, providerFilter, selectedProviderIds)
    }

    suspend fun searchNovels(
        keyword: String,
        providerFilter: String = PROVIDER_ALL,
        selectedProviderIds: Set<String> = emptySet(),
        onPartialResults: ((List<NovelBookItem>) -> Unit)? = null
    ): List<NovelBookItem> = coroutineScope {
        val kw = keyword.trim()
        if (kw.isEmpty()) return@coroutineScope browseNovels("玄幻修仙", providerFilter, selectedProviderIds)

        val targetIds: List<String> = when (providerFilter) {
            PROVIDER_ALL -> {
                // 全源并发搜：2个高速内置旗舰源 + 按延迟排序的前 24 个可用扫描书源
                val topScanned = dynamicSourcesMap.entries
                    .sortedBy { it.value.latencyMs }
                    .take(24)
                    .map { it.key }
                listOf(PROVIDER_QIMAO, PROVIDER_KUWO) + topScanned
            }
            PROVIDER_CUSTOM_MULTI -> {
                selectedProviderIds.toList().ifEmpty { listOf(PROVIDER_QIMAO, PROVIDER_KUWO) }
            }
            else -> listOf(providerFilter)
        }

        val sem = Semaphore(10)
        val partialLock = Any()
        val partialBuckets = ArrayList<List<NovelBookItem>>()

        val jobs = targetIds.map { pid ->
            async(threadPoolManager.probeIoDispatcher) {
                sem.withPermit {
                    val found = runCatching {
                        when (pid) {
                            PROVIDER_QIMAO -> searchQimaoNovels(kw)
                            PROVIDER_KUWO -> searchKuwoNovels(kw)
                            else -> {
                                val dyn = dynamicSourcesMap[pid]
                                if (dyn != null) DynamicSourceRuleEngine.searchNovels(dyn, kw, httpClient)
                                else emptyList()
                            }
                        }
                    }.getOrDefault(emptyList())
                    if (found.isNotEmpty() && onPartialResults != null) {
                        val mergedNow = synchronized(partialLock) {
                            partialBuckets.add(found)
                            interleaveBooks(partialBuckets)
                        }
                        onPartialResults(mergedNow)
                    }
                    found
                }
            }
        }
        interleaveBooks(jobs.awaitAll())
    }

    suspend fun loadChapters(book: NovelBookItem): List<NovelChapterItem> =
        withContext(threadPoolManager.probeIoDispatcher) {
            // 若本地已整本缓存且非空壳损坏缓存，优先毫秒级解析离线目录
            if (!isOfflineNovelCorrupted(book.id)) {
                parseOfflineChaptersIfExists(book.id)?.takeIf { it.isNotEmpty() }?.let { offlineChs ->
                    chapterCache[book.id] = offlineChs
                    return@withContext offlineChs
                }
            }
            chapterCache[book.id]?.takeIf { it.isNotEmpty() }?.let { return@withContext it }

            val loaded = fetchFreshOnlineChapters(book)
            if (loaded.isNotEmpty()) {
                chapterCache[book.id] = loaded
            }
            loaded
        }

    private suspend fun fetchFreshOnlineChapters(book: NovelBookItem): List<NovelChapterItem> {
        return when {
            book.providerId == PROVIDER_QIMAO -> fetchQimaoChapters(book.sourceBookId)
            book.providerId == PROVIDER_KUWO -> fetchKuwoChapters(book.sourceBookId)
            DynamicSourceRuleEngine.isDynamicNovelProvider(book.providerId) -> {
                val dyn = dynamicSourcesMap[book.providerId]
                if (dyn != null) DynamicSourceRuleEngine.loadNovelChapters(dyn, book, httpClient)
                else emptyList()
            }
            else -> emptyList()
        }
    }

    suspend fun loadChapterContent(
        book: NovelBookItem,
        chapter: NovelChapterItem
    ): Pair<String, Boolean> = withContext(threadPoolManager.probeIoDispatcher) {
        // 1. 若存在已下载整本 TXT 缓存，直接离线秒读（零流量！）
        readOfflineSingleChapter(book.id, chapter.index)?.let { cachedText ->
            return@withContext cachedText to true
        }
        // 2. 在线拉取章节正文
        val online = fetchOnlineChapterText(book, chapter)
        online to false
    }

    private suspend fun fetchOnlineChapterText(
        book: NovelBookItem,
        chapter: NovelChapterItem
    ): String {
        return when {
            book.providerId == PROVIDER_QIMAO -> fetchQimaoChapterContent(book.sourceBookId, chapter.chapterId)
            book.providerId == PROVIDER_KUWO -> fetchKuwoChapterContent(book.sourceBookId, chapter.chapterId)
            DynamicSourceRuleEngine.isDynamicNovelProvider(book.providerId) -> {
                val dyn = dynamicSourcesMap[book.providerId]
                if (dyn != null) DynamicSourceRuleEngine.loadNovelChapterContent(dyn, chapter, httpClient)
                else ""
            }
            else -> ""
        }
    }

    /* ==================== Part C：多线程并发「下载整本 (.txt)」离线缓存与导出引擎（V5.2 防空章增强版） ==================== */

    private val missingChapterPlaceholder = "　　[本章内容暂缺，请在线刷新重试]"

    private suspend fun fetchChapterWithBackoff(
        book: NovelBookItem,
        chapter: NovelChapterItem,
        maxAttempts: Int = 3
    ): String {
        for (attempt in 0 until maxAttempts) {
            currentCoroutineContext().ensureActive()
            if (attempt > 0) {
                delay(if (attempt == 1) 280L else 720L)
            }
            val text = runCatching { fetchOnlineChapterText(book, chapter) }.getOrDefault("").trim()
            if (text.length >= 16 && !text.contains("[本章内容暂缺")) {
                return text
            }
        }
        return ""
    }

    /**
     * 当用户点选的源为历史遗留伪装漫画源（如 `漫客栈🎃`）或防爬空正文源时，
     * 自动在七猫精品、酷喔书城及低延迟文字书源中检索同名真文字书籍并验证首章可读性。
     */
    private suspend fun findWorkingFallbackNovelBook(
        originalBook: NovelBookItem
    ): Triple<NovelBookItem, List<NovelChapterItem>, String>? {
        val cleanTargetTitle = originalBook.title
            .replace(Regex("[《》【】()（）\\s]"), "")
            .trim()
        if (cleanTargetTitle.isEmpty()) return null

        val candidateProviders = buildList {
            if (originalBook.providerId != PROVIDER_QIMAO) add(PROVIDER_QIMAO)
            if (originalBook.providerId != PROVIDER_KUWO) add(PROVIDER_KUWO)
            dynamicSourcesMap.entries
                .asSequence()
                .filter { it.key != originalBook.providerId && !it.value.isAdultGroup }
                .sortedBy { it.value.latencyMs }
                .take(10)
                .forEach { add(it.key) }
        }

        val candidates = searchNovels(
            keyword = originalBook.title.trim(),
            providerFilter = PROVIDER_CUSTOM_MULTI,
            selectedProviderIds = candidateProviders.toSet()
        )
        if (candidates.isEmpty()) return null

        val origAuthor = originalBook.author.trim()
        val ranked = candidates.sortedByDescending { cand ->
            val candTitle = cand.title.replace(Regex("[《》【】()（）\\s]"), "").trim()
            var score = 0
            if (candTitle.equals(cleanTargetTitle, ignoreCase = true)) score += 100
            else if (candTitle.contains(cleanTargetTitle, ignoreCase = true) || cleanTargetTitle.contains(candTitle, ignoreCase = true)) score += 50
            if (origAuthor.isNotBlank() && cand.author.isNotBlank() &&
                (origAuthor.contains(cand.author) || cand.author.contains(origAuthor))
            ) {
                score += 40
            }
            if (cand.providerId == PROVIDER_QIMAO || cand.providerId == PROVIDER_KUWO) score += 20
            score
        }.filter { cand ->
            val candTitle = cand.title.replace(Regex("[《》【】()（）\\s]"), "").trim()
            candTitle.contains(cleanTargetTitle, ignoreCase = true) || cleanTargetTitle.contains(candTitle, ignoreCase = true)
        }

        for (cand in ranked.take(5)) {
            currentCoroutineContext().ensureActive()
            val chs = runCatching { fetchFreshOnlineChapters(cand) }.getOrDefault(emptyList())
            if (chs.isEmpty()) continue
            val sampleBody = fetchChapterWithBackoff(cand, chs.first(), maxAttempts = 2)
            if (sampleBody.length >= 40) {
                return Triple(cand, chs, sampleBody)
            }
        }
        return null
    }

    suspend fun downloadFullNovelTxt(
        book: NovelBookItem,
        concurrency: Int = 10,
        onProgress: (NovelDownloadProgress) -> Unit
    ): OfflineNovelRecord = withContext(threadPoolManager.probeIoDispatcher) {
        onProgress(
            NovelDownloadProgress(
                running = true,
                bookId = book.id,
                bookTitle = book.title,
                completedChapters = 0,
                totalChapters = 0,
                statusText = "正在获取《${book.title}》全本目录并校验正文可读性..."
            )
        )

        var effectiveBook = book
        var chapters = runCatching { fetchFreshOnlineChapters(book) }.getOrDefault(emptyList())
        val preloadedBodies = ConcurrentHashMap<Int, String>()

        // 1. 首章正文探针：提前拦截漫画源（如漫客栈🎃）或正文防爬失效源，绝不盲目写出全本 `[本章内容暂缺]`！
        var probeOk = false
        if (chapters.isNotEmpty()) {
            val probeIndices = listOf(0, (chapters.size - 1).coerceAtMost(1)).distinct()
            for (pIdx in probeIndices) {
                val sample = fetchChapterWithBackoff(effectiveBook, chapters[pIdx], maxAttempts = 2)
                if (sample.length >= 25) {
                    preloadedBodies[pIdx] = sample
                    probeOk = true
                    break
                }
            }
        }

        if (!probeOk) {
            onProgress(
                NovelDownloadProgress(
                    running = true,
                    bookId = book.id,
                    bookTitle = book.title,
                    completedChapters = 0,
                    totalChapters = chapters.size,
                    statusText = "源「${book.providerName}」未返回有效小说文字，正在自动跨源检索同名真文字书源..."
                )
            )
            val fallbackHit = findWorkingFallbackNovelBook(book)
            if (fallbackHit != null) {
                val oldBrokenId = book.id
                effectiveBook = fallbackHit.first
                chapters = fallbackHit.second
                preloadedBodies.clear()
                preloadedBodies[0] = fallbackHit.third
                // 若此前保存过该空壳书籍（如旧版漫客栈《妖神记》），顺手清理损坏旧记录
                if (oldBrokenId != effectiveBook.id && isOfflineNovelCorrupted(oldBrokenId)) {
                    deleteOfflineNovel(oldBrokenId)
                }
            } else {
                throw IllegalStateException(
                    "源「${book.providerName}」未返回有效小说正文（可能为漫画图源或站点反爬拦截），且暂未找到《${book.title}》可用备用文字源"
                )
            }
        }

        val total = chapters.size
        val completed = AtomicInteger(0)
        // 内置 JSON 接口支持 8~10 高并发；第三方 HTML 站点自动降为 4 并发防止触发 Nginx/WAF 429 封禁导致后半本空章！
        val isBuiltInApi = effectiveBook.providerId == PROVIDER_QIMAO || effectiveBook.providerId == PROVIDER_KUWO
        val safeConcurrency = if (isBuiltInApi) {
            concurrency.coerceIn(4, 10)
        } else {
            concurrency.coerceAtMost(4).coerceAtLeast(2)
        }
        val sem = Semaphore(safeConcurrency)
        val lastReport = AtomicLong(0L)

        val chapterTexts = MutableList(total) { "" }
        coroutineScope {
            chapters.mapIndexed { idx, ch ->
                async(threadPoolManager.probeIoDispatcher) {
                    currentCoroutineContext().ensureActive()
                    val body = preloadedBodies[idx] ?: sem.withPermit {
                        fetchChapterWithBackoff(effectiveBook, ch, maxAttempts = 3)
                    }
                    chapterTexts[idx] = body
                    val done = completed.incrementAndGet()
                    val now = System.currentTimeMillis()
                    if (done == 1 || done == total || now - lastReport.get() >= 100L) {
                        lastReport.set(now)
                        onProgress(
                            NovelDownloadProgress(
                                running = true,
                                bookId = effectiveBook.id,
                                bookTitle = effectiveBook.title,
                                completedChapters = done,
                                totalChapters = total,
                                statusText = "正在下载《${effectiveBook.title}》(${effectiveBook.providerName}) $done/$total：${ch.title}"
                            )
                        )
                    }
                }
            }.awaitAll()
        }

        // 2. 二次低速补漏：若有少量章节因瞬时限流为空，以双并发慢速补抓一轮
        val missedIndices = chapterTexts.indices.filter { chapterTexts[it].isBlank() }
        if (missedIndices.isNotEmpty() && missedIndices.size <= (total / 2).coerceAtLeast(3)) {
            val retrySem = Semaphore(2)
            coroutineScope {
                missedIndices.map { mIdx ->
                    async(threadPoolManager.probeIoDispatcher) {
                        currentCoroutineContext().ensureActive()
                        retrySem.withPermit {
                            delay(320L)
                            val rescued = fetchChapterWithBackoff(effectiveBook, chapters[mIdx], maxAttempts = 2)
                            if (rescued.isNotBlank()) {
                                chapterTexts[mIdx] = rescued
                            }
                        }
                    }
                }.awaitAll()
            }
        }

        // 3. 严格质量门禁：有效章节低于 45% 时拒绝落盘污染离线书架
        val validChapterCount = chapterTexts.count { it.isNotBlank() }
        if (validChapterCount == 0 || (total >= 4 && validChapterCount * 100 / total < 45)) {
            throw IllegalStateException(
                "《${effectiveBook.title}》有效正文仅 $validChapterCount/$total 章（站点中途反爬限流），已拦截保存损坏文件，请切换其他书源重试"
            )
        }

        val validBodyChars = chapterTexts.sumOf { it.length.toLong() }
        val sb = StringBuilder((validBodyChars + total * 80L).coerceIn(4096L, 48_000_000L).toInt())
        sb.appendLine("《${effectiveBook.title}》")
        if (effectiveBook.author.isNotBlank()) sb.appendLine("作者：${effectiveBook.author}")
        sb.appendLine("来源：${effectiveBook.providerName}（影视仓接口助手 V5.2 全本离线导出）")
        sb.appendLine("总章节数：共 $total 章（有效正文 $validChapterCount 章）")
        if (effectiveBook.intro.isNotBlank()) {
            sb.appendLine("简介：${effectiveBook.intro.replace("\n", " ")}")
        }
        sb.appendLine()

        for (i in chapters.indices) {
            val ch = chapters[i]
            sb.appendLine("$CHAPTER_DELIMITER_PREFIX${ch.index}$CHAPTER_DELIMITER_MID${ch.title}$CHAPTER_DELIMITER_SUFFIX")
            sb.appendLine()
            val bodyText = chapterTexts[i].ifBlank { missingChapterPlaceholder }
            sb.appendLine(formatParagraphIndentsForExport(bodyText))
            sb.appendLine()
        }

        val fullText = sb.toString()
        val safeFileName = buildSafeNovelFileName(effectiveBook.id)

        val record = OfflineNovelRecord(
            book = effectiveBook,
            fileName = safeFileName,
            chapterCount = total,
            totalChars = validBodyChars.coerceAtLeast(1L),
            savedAtMs = System.currentTimeMillis()
        )

        synchronized(offlineLock) {
            offlineStorageDir.mkdirs()
            val targetFile = File(offlineStorageDir, safeFileName)
            val tmpFile = File(offlineStorageDir, "$safeFileName.tmp")
            tmpFile.writeText(fullText, StandardCharsets.UTF_8)
            if (!tmpFile.renameTo(targetFile)) {
                targetFile.writeText(fullText, StandardCharsets.UTF_8)
                tmpFile.delete()
            }

            chapterCache[effectiveBook.id] = chapters
            val existing = loadOfflineIndexLocked().filterNot { it.book.id == effectiveBook.id }
            saveOfflineIndexLocked(listOf(record) + existing)
        }

        onProgress(
            NovelDownloadProgress(
                running = false,
                bookId = effectiveBook.id,
                bookTitle = effectiveBook.title,
                completedChapters = total,
                totalChapters = total,
                statusText = "《${effectiveBook.title}》全本下载完成（有效 $validChapterCount/$total 章 · 约 ${(validBodyChars / 10000L).coerceAtLeast(1L)} 万字）"
            )
        )
        record
    }

    private fun formatParagraphIndentsForExport(body: String): String {
        if (body == missingChapterPlaceholder) return body
        return body.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n\n") { line ->
                val clean = line.trimStart('\u3000', ' ', '\t')
                "\u3000\u3000$clean"
            }
    }

    /**
     * 检测本地离线缓存是否为早期版本遗留的空壳损坏文件（例如 ≥30% 章节为 `[本章内容暂缺`）
     */
    fun isOfflineNovelCorrupted(bookId: String): Boolean {
        val bytes = readOfflineFullTxtBytes(bookId) ?: return false
        val text = String(bytes, StandardCharsets.UTF_8)
        val totalChapters = Regex("""========== 【CHAPTER_\d+】""").findAll(text).count()
        if (totalChapters <= 0) return false
        val missingCount = Regex("""\[本章内容暂缺""").findAll(text).count()
        return missingCount * 100 / totalChapters >= 30
    }

    fun getOfflineNovels(): List<OfflineNovelRecord> = synchronized(offlineLock) {
        loadOfflineIndexLocked().filter { File(offlineStorageDir, it.fileName).exists() }
    }

    fun isNovelDownloaded(bookId: String): Boolean = synchronized(offlineLock) {
        val rec = loadOfflineIndexLocked().firstOrNull { it.book.id == bookId } ?: return@synchronized false
        File(offlineStorageDir, rec.fileName).exists()
    }

    fun readOfflineFullTxtBytes(bookId: String): ByteArray? = synchronized(offlineLock) {
        val rec = loadOfflineIndexLocked().firstOrNull { it.book.id == bookId } ?: return@synchronized null
        val file = File(offlineStorageDir, rec.fileName)
        if (file.exists()) file.readBytes() else null
    }

    fun deleteOfflineNovel(bookId: String): List<OfflineNovelRecord> = synchronized(offlineLock) {
        val current = loadOfflineIndexLocked()
        current.firstOrNull { it.book.id == bookId }?.let { rec ->
            runCatching { File(offlineStorageDir, rec.fileName).delete() }
        }
        val next = current.filterNot { it.book.id == bookId }
        saveOfflineIndexLocked(next)
        next
    }

    /**
     * 对已离线缓存的整本小说执行四层「广告 / 黄色网站 / 平台引流水印 / 跨章植入」智能检测
     */
    suspend fun inspectOfflineNovelAds(bookId: String): NovelAdInspectionReport? =
        withContext(threadPoolManager.cpuParseDispatcher) {
            val rec = synchronized(offlineLock) {
                loadOfflineIndexLocked().firstOrNull { it.book.id == bookId }
            } ?: return@withContext null
            val bytes = readOfflineFullTxtBytes(bookId) ?: return@withContext null
            val fullText = String(bytes, StandardCharsets.UTF_8)
            NovelAdInspectorEngine.inspectDownloadedNovel(rec.book, fullText)
        }

    /**
     * 从已离线小说中批量剔除选中的广告/涉黄网址并覆盖更新纯净离线本
     */
    suspend fun stripAdsFromOfflineNovel(bookId: String, snippetsToRemove: Set<String>): OfflineNovelRecord? =
        withContext(threadPoolManager.cpuParseDispatcher) {
            if (snippetsToRemove.isEmpty()) return@withContext null
            synchronized(offlineLock) {
                val records = loadOfflineIndexLocked()
                val rec = records.firstOrNull { it.book.id == bookId } ?: return@synchronized null
                val file = File(offlineStorageDir, rec.fileName)
                if (!file.exists()) return@synchronized null
                val rawText = file.readText(StandardCharsets.UTF_8)
                val cleanedText = NovelAdInspectorEngine.stripAdsFromFullBookText(rawText, snippetsToRemove)
                file.writeText(cleanedText, StandardCharsets.UTF_8)
                val updated = rec.copy(totalChars = cleanedText.length.toLong(), savedAtMs = System.currentTimeMillis())
                val nextRecords = records.map { if (it.book.id == bookId) updated else it }
                saveOfflineIndexLocked(nextRecords)
                updated
            }
        }

    private fun parseOfflineChaptersIfExists(bookId: String): List<NovelChapterItem>? {
        val bytes = readOfflineFullTxtBytes(bookId) ?: return null
        val text = String(bytes, StandardCharsets.UTF_8)
        val out = ArrayList<NovelChapterItem>()
        for (line in text.lineSequence()) {
            if (line.startsWith(CHAPTER_DELIMITER_PREFIX) && line.endsWith(CHAPTER_DELIMITER_SUFFIX)) {
                val inner = line.removePrefix(CHAPTER_DELIMITER_PREFIX).removeSuffix(CHAPTER_DELIMITER_SUFFIX)
                val idxStr = inner.substringBefore(CHAPTER_DELIMITER_MID, "")
                val title = inner.substringAfter(CHAPTER_DELIMITER_MID, "").trim()
                val idx = idxStr.toIntOrNull() ?: out.size
                out.add(NovelChapterItem(index = idx, chapterId = "offline_$idx", title = title))
            }
        }
        return out
    }

    private fun readOfflineSingleChapter(bookId: String, chapterIndex: Int): String? {
        val bytes = readOfflineFullTxtBytes(bookId) ?: return null
        val text = String(bytes, StandardCharsets.UTF_8)
        val marker = "$CHAPTER_DELIMITER_PREFIX$chapterIndex$CHAPTER_DELIMITER_MID"
        val startLineIdx = text.indexOf(marker)
        if (startLineIdx < 0) return null
        val contentStart = text.indexOf('\n', startLineIdx)
        if (contentStart < 0) return null
        val nextMarkerIdx = text.indexOf(CHAPTER_DELIMITER_PREFIX, contentStart + 1)
        val rawSlice = if (nextMarkerIdx > contentStart) {
            text.substring(contentStart + 1, nextMarkerIdx)
        } else {
            text.substring(contentStart + 1)
        }
        return rawSlice.trim().takeIf { it.isNotEmpty() && !it.contains("[本章内容暂缺") }
    }

    private fun buildSafeNovelFileName(bookId: String): String {
        val sanitized = bookId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return "novel_${sanitized}.txt"
    }

    private fun loadOfflineIndexLocked(): List<OfflineNovelRecord> {
        if (!offlineIndexFile.exists()) return emptyList()
        return runCatching {
            json.decodeFromString(OfflineIndexPayload.serializer(), offlineIndexFile.readText(StandardCharsets.UTF_8)).records
        }.getOrDefault(emptyList())
    }

    private fun saveOfflineIndexLocked(records: List<OfflineNovelRecord>) {
        runCatching {
            offlineStorageDir.mkdirs()
            offlineIndexFile.writeText(
                json.encodeToString(OfflineIndexPayload(records)),
                StandardCharsets.UTF_8
            )
        }
    }

    /* ==================== 1. 七猫免费小说 (wtzw.com) 实现 ==================== */

    private fun qimaoHeaders(): Map<String, String> {
        val base = mapOf(
            "AUTHORIZATION" to "",
            "app-version" to "51110",
            "application-id" to "com.kmxs.reader",
            "channel" to "unknown",
            "net-env" to "1",
            "platform" to "android",
            "qm-params" to "",
            "reg" to "0"
        )
        return base + mapOf(
            "sign" to signQimaoMap(base),
            "User-Agent" to "okhttp/4.12.0"
        )
    }

    private suspend fun searchQimaoNovels(keyword: String): List<NovelBookItem> {
        val params = LinkedHashMap<String, String>().apply {
            put("gender", "3")
            put("imei_ip", "2937357107")
            put("page", "1")
            put("wd", keyword)
        }
        params["sign"] = signQimaoMap(params)
        val qs = params.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        val resp = httpClient.fetch(
            rawUrl = "$QIMAO_SEARCH_URL?$qs",
            connectTimeoutMs = 4500L,
            readTimeoutMs = 6000L,
            headers = qimaoHeaders()
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = runCatching {
            json.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return emptyList()
        val booksArr = (root["data"] as? JsonObject)?.get("books") as? JsonArray ?: return emptyList()
        val out = ArrayList<NovelBookItem>()
        for (el in booksArr) {
            val obj = el as? JsonObject ?: continue
            val bid = obj.str("id")
            val title = obj.str("original_title").ifBlank { obj.str("title") }.replace(Regex("<[^>]+>"), "")
            if (bid.isBlank() || title.isBlank()) continue
            val adultFlag = isAdultTitle(title)
            val words = obj.str("words_num").toLongOrNull()?.let { "${it / 10000}万字" } ?: obj.str("ptags")
            out.add(
                NovelBookItem(
                    id = "$PROVIDER_QIMAO:$bid",
                    providerId = PROVIDER_QIMAO,
                    providerName = "七猫精品",
                    sourceBookId = bid,
                    title = title,
                    author = obj.str("original_author").ifBlank { obj.str("author") },
                    coverUrl = obj.str("image_link"),
                    category = if (adultFlag) ADULT_GROUP_LABEL else obj.str("ptags").ifBlank { "热门连载" },
                    wordCountText = words,
                    intro = obj.str("intro"),
                    isAdult = adultFlag
                )
            )
        }
        return out
    }

    private suspend fun fetchQimaoChapters(bookId: String): List<NovelChapterItem> {
        val params = LinkedHashMap<String, String>().apply {
            put("id", bookId)
        }
        params["sign"] = signQimaoMap(params)
        val qs = params.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        val resp = httpClient.fetch(
            rawUrl = "$QIMAO_TOC_URL?$qs",
            connectTimeoutMs = 5000L,
            readTimeoutMs = 8000L,
            headers = qimaoHeaders(),
            maxResponseBytes = 10 * 1024 * 1024
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = runCatching {
            json.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return emptyList()
        val arr = (root["data"] as? JsonObject)?.get("chapter_lists") as? JsonArray ?: return emptyList()
        return arr.mapIndexedNotNull { idx, el ->
            val obj = el as? JsonObject ?: return@mapIndexedNotNull null
            val cid = obj.str("id")
            val title = obj.str("title")
            if (cid.isBlank()) null
            else NovelChapterItem(
                index = idx,
                chapterId = cid,
                title = title.ifBlank { "第${idx + 1}章" }
            )
        }
    }

    private suspend fun fetchQimaoChapterContent(bookId: String, chapterId: String): String {
        val params = LinkedHashMap<String, String>().apply {
            put("chapterId", chapterId)
            put("id", bookId)
        }
        params["sign"] = signQimaoMap(params)
        val qs = params.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        val resp = httpClient.fetch(
            rawUrl = "$QIMAO_CONTENT_URL?$qs",
            connectTimeoutMs = 4500L,
            readTimeoutMs = 6500L,
            headers = qimaoHeaders()
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return ""
        val root = runCatching {
            json.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return ""
        val enc = (root["data"] as? JsonObject)?.str("content").orEmpty()
        if (enc.isBlank()) return ""
        return runCatching { decryptQimaoContent(enc) }.getOrDefault("")
    }

    /* ==================== 2. 酷喔读书 (appi.kuwo.cn) 实现 ==================== */

    private suspend fun searchKuwoNovels(keyword: String): List<NovelBookItem> {
        val enc = URLEncoder.encode(keyword, "UTF-8")
        val resp = httpClient.fetch(
            rawUrl = "$KUWO_NOVEL_BASE/search?keyword=$enc&pi=1&ps=24",
            connectTimeoutMs = 4500L,
            readTimeoutMs = 6000L,
            headers = mapOf("User-Agent" to KUWO_UA, "Accept" to "*/*")
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = runCatching {
            json.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return emptyList()
        val arr = root["data"] as? JsonArray ?: return emptyList()
        val out = ArrayList<NovelBookItem>()
        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val bid = obj.str("book_id")
            val title = obj.str("title")
            if (bid.isBlank() || title.isBlank()) continue
            val adultFlag = isAdultTitle(title)
            out.add(
                NovelBookItem(
                    id = "$PROVIDER_KUWO:$bid",
                    providerId = PROVIDER_KUWO,
                    providerName = "酷喔书城",
                    sourceBookId = bid,
                    title = title,
                    author = obj.str("author_name"),
                    coverUrl = obj.str("cover_url"),
                    category = if (adultFlag) ADULT_GROUP_LABEL else obj.str("category_name").ifBlank { "全本畅读" },
                    wordCountText = obj.str("all_words").ifBlank { obj.str("words") }
                        .toLongOrNull()?.let { "${it / 10000}万字" }.orEmpty(),
                    intro = obj.str("intro"),
                    isAdult = adultFlag
                )
            )
        }
        return out
    }

    private suspend fun fetchKuwoChapters(bookId: String): List<NovelChapterItem> = coroutineScope {
        val pageSize = 500
        val headers = mapOf("User-Agent" to KUWO_UA, "Accept" to "*/*")

        suspend fun fetchPage(pi: Int): Pair<List<Pair<String, String>>, Int> {
            val resp = httpClient.fetch(
                rawUrl = "$KUWO_NOVEL_BASE/$bookId/chapters?pi=$pi&ps=$pageSize",
                connectTimeoutMs = 5000L,
                readTimeoutMs = 8000L,
                headers = headers,
                maxResponseBytes = 4 * 1024 * 1024
            )
            if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList<Pair<String, String>>() to 0
            val root = runCatching {
                json.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
            }.getOrNull() ?: return emptyList<Pair<String, String>>() to 0
            val totalCount = (root["paging"] as? JsonObject)?.str("count")?.toIntOrNull() ?: 0
            val arr = root["data"] as? JsonArray ?: return emptyList<Pair<String, String>>() to totalCount
            val items = arr.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val cid = obj.str("chapter_id")
                val cTitle = obj.str("chapter_title")
                if (cid.isBlank()) null else cid to cTitle
            }
            return items to totalCount
        }

        val (firstPageItems, totalCount) = fetchPage(1)
        if (firstPageItems.isEmpty()) return@coroutineScope emptyList()

        val allRaw = ArrayList<Pair<String, String>>(totalCount.coerceAtLeast(firstPageItems.size))
        allRaw.addAll(firstPageItems)

        val totalPages = if (totalCount > firstPageItems.size) {
            ((totalCount + pageSize - 1) / pageSize).coerceAtMost(12)
        } else {
            1
        }
        if (totalPages > 1) {
            val sem = Semaphore(4)
            val restPages = (2..totalPages).map { pi ->
                async(threadPoolManager.probeIoDispatcher) {
                    sem.withPermit {
                        pi to fetchPage(pi).first
                    }
                }
            }.awaitAll().sortedBy { it.first }
            for ((_, pItems) in restPages) {
                allRaw.addAll(pItems)
            }
        }

        val seen = HashSet<String>(allRaw.size)
        val deduped = ArrayList<NovelChapterItem>(allRaw.size)
        for ((cid, cTitle) in allRaw) {
            if (!seen.add(cid)) continue
            val idx = deduped.size
            deduped.add(
                NovelChapterItem(
                    index = idx,
                    chapterId = cid,
                    title = cTitle.ifBlank { "第${idx + 1}章" }
                )
            )
        }
        deduped
    }

    private suspend fun fetchKuwoChapterContent(bookId: String, chapterId: String): String {
        val resp = httpClient.fetch(
            rawUrl = "$KUWO_NOVEL_BASE/$bookId/chapters/$chapterId",
            connectTimeoutMs = 4500L,
            readTimeoutMs = 6500L,
            headers = mapOf("User-Agent" to KUWO_UA, "Accept" to "*/*")
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return ""
        val root = runCatching {
            json.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return ""
        val content = (root["data"] as? JsonObject)?.str("content").orEmpty()
        return if (content.isNotBlank()) formatCleanNovelBody(content) else ""
    }

    /* ==================== 辅助工具 ==================== */

    private fun isAdultTitle(title: String): Boolean {
        val low = title.lowercase(Locale.ROOT)
        return ADULT_NOVEL_KEYWORDS.any { low.contains(it) }
    }

    private fun interleaveBooks(lists: List<List<NovelBookItem>>): List<NovelBookItem> {
        val out = ArrayList<NovelBookItem>()
        val seen = HashSet<String>()
        val maxLen = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until maxLen) {
            for (list in lists) {
                if (i < list.size) {
                    val item = list[i]
                    if (seen.add(item.id)) out.add(item)
                }
            }
        }
        return out
    }

    private fun JsonObject.str(key: String): String {
        return (this[key] as? JsonPrimitive)?.content?.trim()?.takeIf { it != "null" }.orEmpty()
    }
}
