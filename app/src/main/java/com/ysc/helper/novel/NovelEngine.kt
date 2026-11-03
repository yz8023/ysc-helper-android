package com.ysc.helper.novel

import com.ysc.helper.comic.ComicSourceEngine
import com.ysc.helper.engine.ThreadPoolManager
import com.ysc.helper.model.NovelBookItem
import com.ysc.helper.model.NovelChapterItem
import com.ysc.helper.model.NovelDownloadProgress
import com.ysc.helper.model.NovelScanSnapshot
import com.ysc.helper.model.NovelSourceItem
import com.ysc.helper.model.OfflineNovelRecord
import com.ysc.helper.model.ProbeSettings
import com.ysc.helper.model.ScanProgress
import com.ysc.helper.model.ScanStage
import com.ysc.helper.network.ProbeHttpClient
import com.ysc.helper.security.UrlSecurityValidator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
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

        val CATEGORIES = listOf("玄幻修仙", "都市生活", "历史军事", "科幻悬疑", "古代言情", "完本经典")

        private const val MAX_NOVEL_SOURCE_CANDIDATES = 240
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
    private val offlineLock = Any()
    private val offlineIndexFile get() = File(offlineStorageDir, "offline_novels_index.json")

    /* ==================== Part A：独立小说源抓取、净化、并发测速与导出 ==================== */

    private data class CandidateNovelRule(
        val name: String,
        val group: String,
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

                                // 仅保留文字小说书源（bookSourceType == 0 或缺省，排除漫画=2 / 音频=1）
                                val sourceType = (obj["bookSourceType"] as? JsonPrimitive)?.intOrNull ?: 0
                                if (sourceType != 0) continue

                                val combinedLower = "$name $group $rawUrl $comment".lowercase(Locale.ROOT)
                                if (ADULT_NOVEL_KEYWORDS.any { combinedLower.contains(it) }) {
                                    filteredAdultCounter.incrementAndGet()
                                    continue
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
                                        group = group.ifBlank { "精品小说" },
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
            emit(ScanStage.PROBING, 0, totalCand, "已提取 $totalCand 条纯净小说书源，开始并发测速...", force = true)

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
            emit(ScanStage.COMPLETED, sorted.size, sorted.size, "小说源检测完成：可用 ${sorted.count { it.available }}/${sorted.size}", force = true)
            NovelScanSnapshot(
                timestamp = System.currentTimeMillis(),
                durationMs = System.currentTimeMillis() - startMs,
                totalDiscovered = rawDiscoveredCounter.get(),
                availableCount = sorted.count { it.available },
                filteredAdultCount = filteredAdultCounter.get(),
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

    /* ==================== Part B：内置双引擎小说搜书、目录与正文阅读 ==================== */

    suspend fun browseNovels(
        category: String = "玄幻修仙",
        providerFilter: String = "all"
    ): List<NovelBookItem> {
        val seedKeyword = when (category) {
            "玄幻修仙" -> "修仙"
            "都市生活" -> "都市"
            "历史军事" -> "历史"
            "科幻悬疑" -> "星际"
            "古代言情" -> "锦绣"
            "完本经典" -> "剑道"
            else -> "玄幻"
        }
        return searchNovels(seedKeyword, providerFilter)
    }

    suspend fun searchNovels(
        keyword: String,
        providerFilter: String = "all"
    ): List<NovelBookItem> = coroutineScope {
        val kw = keyword.trim()
        if (kw.isEmpty()) return@coroutineScope browseNovels("玄幻修仙", providerFilter)

        fun want(pid: String) = providerFilter == "all" || providerFilter == pid
        val jobs = ArrayList<kotlinx.coroutines.Deferred<List<NovelBookItem>>>()

        if (want(PROVIDER_QIMAO)) {
            jobs.add(async(threadPoolManager.probeIoDispatcher) {
                runCatching { searchQimaoNovels(kw) }.getOrDefault(emptyList())
            })
        }
        if (want(PROVIDER_KUWO)) {
            jobs.add(async(threadPoolManager.probeIoDispatcher) {
                runCatching { searchKuwoNovels(kw) }.getOrDefault(emptyList())
            })
        }
        interleaveBooks(jobs.awaitAll())
    }

    suspend fun loadChapters(book: NovelBookItem): List<NovelChapterItem> =
        withContext(threadPoolManager.probeIoDispatcher) {
            // 若本地已整本缓存，优先毫秒级解析离线目录
            parseOfflineChaptersIfExists(book.id)?.takeIf { it.isNotEmpty() }?.let { offlineChs ->
                chapterCache[book.id] = offlineChs
                return@withContext offlineChs
            }
            chapterCache[book.id]?.takeIf { it.isNotEmpty() }?.let { return@withContext it }

            val loaded = when (book.providerId) {
                PROVIDER_QIMAO -> fetchQimaoChapters(book.sourceBookId)
                PROVIDER_KUWO -> fetchKuwoChapters(book.sourceBookId)
                else -> emptyList()
            }
            if (loaded.isNotEmpty()) {
                chapterCache[book.id] = loaded
            }
            loaded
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
        return when (book.providerId) {
            PROVIDER_QIMAO -> fetchQimaoChapterContent(book.sourceBookId, chapter.chapterId)
            PROVIDER_KUWO -> fetchKuwoChapterContent(book.sourceBookId, chapter.chapterId)
            else -> ""
        }
    }

    /* ==================== Part C：多线程并发「下载整本 (.txt)」离线缓存与导出引擎 ==================== */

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
                statusText = "正在获取《${book.title}》全本目录..."
            )
        )
        val chapters = loadChapters(book)
        if (chapters.isEmpty()) {
            throw IllegalStateException("未获取到《${book.title}》章节目录，请稍后重试")
        }

        val total = chapters.size
        val completed = AtomicInteger(0)
        val sem = Semaphore(concurrency.coerceIn(4, 16))
        val lastReport = AtomicLong(0L)

        val chapterTexts: List<String> = coroutineScope {
            chapters.map { ch ->
                async(threadPoolManager.probeIoDispatcher) {
                    currentCoroutineContext().ensureActive()
                    sem.withPermit {
                        var body = runCatching { fetchOnlineChapterText(book, ch) }.getOrDefault("")
                        if (body.isBlank()) {
                            // 单章瞬时网络抖动自动重试 1 次
                            body = runCatching { fetchOnlineChapterText(book, ch) }.getOrDefault("")
                        }
                        val done = completed.incrementAndGet()
                        val now = System.currentTimeMillis()
                        if (done == 1 || done == total || now - lastReport.get() >= 100L) {
                            lastReport.set(now)
                            onProgress(
                                NovelDownloadProgress(
                                    running = true,
                                    bookId = book.id,
                                    bookTitle = book.title,
                                    completedChapters = done,
                                    totalChapters = total,
                                    statusText = "多线程并发下载中 ($done/$total)：${ch.title}"
                                )
                            )
                        }
                        body.ifBlank { "　　[本章内容暂缺，请在线刷新重试]" }
                    }
                }
            }.awaitAll()
        }

        val sb = StringBuilder(total * 2200)
        sb.appendLine("《${book.title}》")
        if (book.author.isNotBlank()) sb.appendLine("作者：${book.author}")
        sb.appendLine("来源：${book.providerName}（影视仓接口助手 V5.0 全本离线导出）")
        sb.appendLine("总章节数：共 $total 章")
        if (book.intro.isNotBlank()) {
            sb.appendLine("简介：${book.intro.replace("\n", " ")}")
        }
        sb.appendLine()

        for (i in chapters.indices) {
            val ch = chapters[i]
            sb.appendLine("$CHAPTER_DELIMITER_PREFIX${ch.index}$CHAPTER_DELIMITER_MID${ch.title}$CHAPTER_DELIMITER_SUFFIX")
            sb.appendLine()
            sb.appendLine(chapterTexts[i])
            sb.appendLine()
        }

        val fullText = sb.toString()
        val safeFileName = buildSafeNovelFileName(book.id)

        val record = OfflineNovelRecord(
            book = book,
            fileName = safeFileName,
            chapterCount = total,
            totalChars = fullText.length.toLong(),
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

            val existing = loadOfflineIndexLocked().filterNot { it.book.id == book.id }
            saveOfflineIndexLocked(listOf(record) + existing)
        }

        onProgress(
            NovelDownloadProgress(
                running = false,
                bookId = book.id,
                bookTitle = book.title,
                completedChapters = total,
                totalChapters = total,
                statusText = "《${book.title}》全本 $total 章下载完成（共 ${fullText.length / 10000} 万字）"
            )
        )
        record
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
        return rawSlice.trim().takeIf { it.isNotEmpty() }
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
            if (bid.isBlank() || title.isBlank() || isAdultTitle(title)) continue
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
                    category = obj.str("ptags").ifBlank { "热门连载" },
                    wordCountText = words,
                    intro = obj.str("intro")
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
            if (bid.isBlank() || title.isBlank() || isAdultTitle(title)) continue
            out.add(
                NovelBookItem(
                    id = "$PROVIDER_KUWO:$bid",
                    providerId = PROVIDER_KUWO,
                    providerName = "酷喔书城",
                    sourceBookId = bid,
                    title = title,
                    author = obj.str("author_name"),
                    coverUrl = obj.str("cover_url"),
                    category = obj.str("category_name").ifBlank { "全本畅读" },
                    wordCountText = obj.str("words").toLongOrNull()?.let { "${it / 10000}万字" }.orEmpty(),
                    intro = obj.str("intro")
                )
            )
        }
        return out
    }

    private suspend fun fetchKuwoChapters(bookId: String): List<NovelChapterItem> {
        val resp = httpClient.fetch(
            rawUrl = "$KUWO_NOVEL_BASE/$bookId/chapters?paging=0",
            connectTimeoutMs = 5000L,
            readTimeoutMs = 8500L,
            headers = mapOf("User-Agent" to KUWO_UA, "Accept" to "*/*"),
            maxResponseBytes = 10 * 1024 * 1024
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = runCatching {
            json.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return emptyList()
        val arr = root["data"] as? JsonArray ?: return emptyList()
        return arr.mapIndexedNotNull { idx, el ->
            val obj = el as? JsonObject ?: return@mapIndexedNotNull null
            val cid = obj.str("chapter_id")
            val cTitle = obj.str("chapter_title")
            if (cid.isBlank()) null
            else NovelChapterItem(
                index = idx,
                chapterId = cid,
                title = cTitle.ifBlank { "第${idx + 1}章" }
            )
        }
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
