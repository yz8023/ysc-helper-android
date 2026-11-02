package com.ysc.helper.comic

import com.ysc.helper.engine.ThreadPoolManager
import com.ysc.helper.model.ComicScanSnapshot
import com.ysc.helper.model.ComicSourceItem
import com.ysc.helper.model.ComicSourceOrigin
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

/**
 * V4.0 双格式漫画图源（异次元漫画 + 开源阅读 Legado bookSourceType=2）多线程抓取、解压、净化与测速引擎
 */
class ComicSourceEngine(
    private val threadPoolManager: ThreadPoolManager,
    private val httpClient: ProbeHttpClient
) {
    companion object {
        private const val MAX_DECOMPRESSED_BYTES = 8 * 1024 * 1024
        private const val MAX_COMIC_CANDIDATES = 220

        private val ADULT_FILTER_KEYWORDS = listOf(
            "18禁", "r18", "x18", "禁漫", "绅士", "本子", "里番", "肉漫", "色漫", "污漫",
            "h漫", "成人", "福利漫", "无修正", "同人志18", "韩漫18", "羞羞",
            "nhentai", "wnacg", "18comic", "jmcomic", "picacomic", "pica", "bika",
            "e-hentai", "exhentai", "hitomi", "hentai", "porn", "erotic", "nsfw"
        )

        private val PARKED_PAGE_KEYWORDS = listOf(
            "domain for sale", "buy this domain", "sedoparking", "hugedomains", "dan.com",
            "parkingcrew", "403 forbidden", "502 bad gateway", "error 522", "站点已关闭"
        )

        private val URL_EXTRACT_REGEX = Regex("""https?://[^\s,;#"'<>]+""", RegexOption.IGNORE_CASE)

        val relaxedJson = Json {
            ignoreUnknownKeys = true
            isLenient = true
            prettyPrint = false
        }

        val prettyJson = Json {
            ignoreUnknownKeys = true
            prettyPrint = true
        }

        /**
         * 支持自动识别并解码：
         * 1. 标准 UTF-8 JSON 数组 [...] 或对象 {...}
         * 2. 异次元漫画图源专用 Base64 + Zlib 压缩串（以 eNr / eJz / eNo 等开头）
         * 3. Base64 + GZIP 压缩串（以 H4sI 开头）或二进制 GZIP/Zlib 流
         */
        fun decodeComicPayloadToObjects(rawBytes: ByteArray): List<JsonObject> {
            if (rawBytes.isEmpty()) return emptyList()

            // 二进制 GZIP 魔数 0x1F 0x8B
            if (rawBytes.size >= 2 && rawBytes[0] == 0x1f.toByte() && rawBytes[1] == 0x8b.toByte()) {
                gunzipBytes(rawBytes)?.let { unzipped ->
                    parseJsonObjectsFromText(String(unzipped, StandardCharsets.UTF_8))?.let { return it }
                }
            }

            // 二进制 Zlib 魔数 0x78 (0x01 / 0x5E / 0x9C / 0xDA)
            if (rawBytes.size >= 2 && rawBytes[0] == 0x78.toByte()) {
                inflateZlibBytes(rawBytes)?.let { inflated ->
                    parseJsonObjectsFromText(String(inflated, StandardCharsets.UTF_8))?.let { return it }
                }
            }

            val rawText = String(rawBytes, StandardCharsets.UTF_8).removePrefix("\uFEFF").trim()
            if (rawText.isEmpty()) return emptyList()

            // 直接 JSON
            if (rawText.startsWith("[") || rawText.startsWith("{")) {
                parseJsonObjectsFromText(rawText)?.let { return it }
            }

            // 尝试去除异次元自定义前缀（如 yiciyuan:// 或 base64://）后进行 Base64 解码
            val cleanB64 = rawText
                .substringAfter("://", rawText)
                .replace("\r", "")
                .replace("\n", "")
                .replace(" ", "")
                .trim()

            val decodedBytes = tryDecodeBase64(cleanB64)
            if (decodedBytes != null && decodedBytes.isNotEmpty()) {
                // Base64 内嵌 Zlib (eNr...)
                inflateZlibBytes(decodedBytes)?.let { inflated ->
                    parseJsonObjectsFromText(String(inflated, StandardCharsets.UTF_8))?.let { return it }
                }
                // Base64 内嵌 GZIP (H4sI...)
                gunzipBytes(decodedBytes)?.let { unzipped ->
                    parseJsonObjectsFromText(String(unzipped, StandardCharsets.UTF_8))?.let { return it }
                }
                // 纯 Base64 JSON
                parseJsonObjectsFromText(String(decodedBytes, StandardCharsets.UTF_8))?.let { return it }
            }

            return emptyList()
        }

        fun isAdultOrNsfwComicRule(obj: JsonObject): Boolean {
            val name = obj.str("bookSourceName")
            val group = obj.str("bookSourceGroup")
            val url = obj.str("bookSourceUrl")
            val comment = obj.str("bookSourceComment")
            val combined = "$name $group $url $comment".lowercase(Locale.ROOT)
            return ADULT_FILTER_KEYWORDS.any { kw -> combined.contains(kw) }
        }

        fun detectComicOrigin(obj: JsonObject): ComicSourceOrigin? {
            val name = obj.str("bookSourceName")
            val url = obj.str("bookSourceUrl")
            if (name.isBlank() || url.isBlank()) return null

            // 异次元特征字段：ruleSearchUrl / ruleContentUrl / ruleChapterList / ruleIntroduce
            val hasYiciyuanRules = obj.containsKey("ruleSearchUrl") ||
                obj.containsKey("ruleBookUrlPattern") ||
                obj.containsKey("ruleContentUrl") ||
                obj.containsKey("ruleFindUrl")
            if (hasYiciyuanRules) return ComicSourceOrigin.YICIYUAN

            // 开源阅读 Legado 漫画书源特征：bookSourceType == 2 或群组含漫画
            val sourceType = (obj["bookSourceType"] as? JsonPrimitive)?.intOrNull
            val group = obj.str("bookSourceGroup")
            if (sourceType == 2 || group.contains("漫画") || group.contains("漫") || obj.containsKey("ruleContent")) {
                return ComicSourceOrigin.LEGADO
            }
            return null
        }

        fun extractProbeableHttpUrl(rawSourceUrl: String): String? {
            val trimmed = rawSourceUrl.trim()
            URL_EXTRACT_REGEX.find(trimmed)?.value?.let { matched ->
                val cleaned = matched.trimEnd('/', '#', '?')
                if (cleaned.toHttpUrlOrNull() != null) return cleaned
            }
            if (!trimmed.startsWith("http://", ignoreCase = true) &&
                !trimmed.startsWith("https://", ignoreCase = true) &&
                trimmed.contains('.')
            ) {
                val candidate = "https://${trimmed.substringBefore('#').substringBefore(',').trim()}"
                if (candidate.toHttpUrlOrNull() != null) return candidate
            }
            return null
        }

        private fun parseJsonObjectsFromText(text: String): List<JsonObject>? {
            val trimmed = text.removePrefix("\uFEFF").trim()
            return try {
                val el: JsonElement = relaxedJson.parseToJsonElement(trimmed)
                when (el) {
                    is JsonArray -> el.mapNotNull { it as? JsonObject }
                    is JsonObject -> {
                        val innerList = (el["list"] as? JsonArray)
                            ?: (el["sources"] as? JsonArray)
                            ?: (el["data"] as? JsonArray)
                        innerList?.mapNotNull { it as? JsonObject } ?: listOf(el)
                    }
                    else -> null
                }
            } catch (_: Exception) {
                null
            }
        }

        private fun tryDecodeBase64(b64: String): ByteArray? {
            if (b64.length < 8) return null
            return try {
                val padded = when (b64.length % 4) {
                    2 -> "$b64=="
                    3 -> "$b64="
                    else -> b64
                }
                Base64.getDecoder().decode(padded)
            } catch (_: Exception) {
                try {
                    Base64.getUrlDecoder().decode(b64)
                } catch (_: Exception) {
                    null
                }
            }
        }

        private fun inflateZlibBytes(data: ByteArray): ByteArray? {
            for (nowrap in listOf(false, true)) {
                try {
                    InflaterInputStream(ByteArrayInputStream(data), Inflater(nowrap)).use { ins ->
                        return readBoundedBytes(ins)
                    }
                } catch (_: Exception) {
                    // 尝试另一种 Zlib 头封装模式
                }
            }
            return null
        }

        private fun gunzipBytes(data: ByteArray): ByteArray? {
            return try {
                GZIPInputStream(ByteArrayInputStream(data)).use { ins ->
                    readBoundedBytes(ins)
                }
            } catch (_: Exception) {
                null
            }
        }

        private fun readBoundedBytes(ins: java.io.InputStream): ByteArray? {
            val out = ByteArrayOutputStream(32768)
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val r = ins.read(buf)
                if (r == -1) break
                total += r
                if (total > MAX_DECOMPRESSED_BYTES) return null
                out.write(buf, 0, r)
            }
            return out.toByteArray()
        }

        private fun JsonObject.str(key: String): String {
            return (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
        }
    }

    private data class CandidateRule(
        val name: String,
        val group: String,
        val probeUrl: String,
        val normalizedKey: String,
        val origin: ComicSourceOrigin,
        val userAgent: String,
        val searchRuleSummary: String,
        val rawJsonText: String
    )

    private val idSeq = AtomicLong(1L)

    suspend fun executeComicScan(
        extraFeedUrls: List<String>,
        settings: ProbeSettings,
        onProgress: (ScanProgress) -> Unit
    ): ComicScanSnapshot {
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
            ComicSeedProvider.DEFAULT_COMIC_FEED_URLS.forEach { u ->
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
        val candidatesByKey = ConcurrentHashMap<String, CandidateRule>()

        var wasCancelled = false
        val probedResults = ArrayList<ComicSourceItem>()

        try {
            emit(ScanStage.SCRAPING, 0, feedUrls.size, "正在多线程拉取并解压异次元与开源阅读图源库...", force = true)

            coroutineScope {
                val fetchSem = Semaphore(6)
                val doneFeeds = AtomicInteger(0)
                feedUrls.map { feedUrl ->
                    async(threadPoolManager.scrapeDispatcher) {
                        currentCoroutineContext().ensureActive()
                        fetchSem.withPermit {
                            val resp = httpClient.fetch(
                                rawUrl = feedUrl,
                                connectTimeoutMs = 4500L,
                                readTimeoutMs = 6500L,
                                httpsOnly = settings.httpsOnly
                            )
                            val curDone = doneFeeds.incrementAndGet()
                            emit(ScanStage.SCRAPING, curDone, feedUrls.size, "解析订阅: $feedUrl")
                            if (!resp.ok || resp.bodyBytes.isEmpty()) return@withPermit

                            val objects = withContext(threadPoolManager.cpuParseDispatcher) {
                                decodeComicPayloadToObjects(resp.bodyBytes)
                            }
                            for (obj in objects) {
                                rawDiscoveredCounter.incrementAndGet()
                                if (isAdultOrNsfwComicRule(obj)) {
                                    filteredAdultCounter.incrementAndGet()
                                    continue
                                }
                                val origin = detectComicOrigin(obj) ?: continue
                                val rawUrl = (obj["bookSourceUrl"] as? JsonPrimitive)?.content?.trim().orEmpty()
                                val probeUrl = extractProbeableHttpUrl(rawUrl) ?: continue
                                val v = UrlSecurityValidator.validateAndPrepareUrl(probeUrl, settings.httpsOnly)
                                if (v !is UrlSecurityValidator.ValidationResult.Valid) continue

                                val dedupKey = "${origin.name}|${v.normalizedKey}"
                                if (candidatesByKey.size >= MAX_COMIC_CANDIDATES && !candidatesByKey.containsKey(dedupKey)) {
                                    continue
                                }
                                val name = (obj["bookSourceName"] as? JsonPrimitive)?.content?.trim().orEmpty()
                                val group = (obj["bookSourceGroup"] as? JsonPrimitive)?.content?.trim().orEmpty()
                                    .ifBlank { origin.label }
                                val ua = ((obj["httpUserAgent"] as? JsonPrimitive)?.content
                                    ?: (obj["header"] as? JsonPrimitive)?.content).orEmpty().trim()
                                val searchSummary = ((obj["ruleSearchUrl"] as? JsonPrimitive)?.content
                                    ?: (obj["searchUrl"] as? JsonPrimitive)?.content).orEmpty().trim().take(80)

                                candidatesByKey.putIfAbsent(
                                    dedupKey,
                                    CandidateRule(
                                        name = name,
                                        group = group,
                                        probeUrl = probeUrl,
                                        normalizedKey = v.normalizedKey,
                                        origin = origin,
                                        userAgent = ua,
                                        searchRuleSummary = searchSummary,
                                        rawJsonText = relaxedJson.encodeToString(JsonObject.serializer(), obj)
                                    )
                                )
                            }
                        }
                    }
                }.awaitAll()
            }

            // 交替排列异次元与开源阅读候选，保证两类格式均获得充分验证
            val yiciList = candidatesByKey.values.filter { it.origin == ComicSourceOrigin.YICIYUAN }
            val legadoList = candidatesByKey.values.filter { it.origin == ComicSourceOrigin.LEGADO }
            val interleaved = ArrayList<CandidateRule>(candidatesByKey.size)
            val maxLen = maxOf(yiciList.size, legadoList.size)
            for (i in 0 until maxLen) {
                if (i < yiciList.size) interleaved.add(yiciList[i])
                if (i < legadoList.size) interleaved.add(legadoList[i])
            }

            val totalToProbe = interleaved.size
            val doneProbe = AtomicInteger(0)
            val concurrency = settings.maxConcurrency.coerceIn(8, 28)

            emit(ScanStage.PROBING, 0, totalToProbe.coerceAtLeast(1), "启动 $concurrency 线程漫画源站点连通测速...", force = true)

            val results = coroutineScope {
                val probeSem = Semaphore(concurrency)
                interleaved.map { cand ->
                    async(threadPoolManager.probeIoDispatcher) {
                        currentCoroutineContext().ensureActive()
                        probeSem.withPermit {
                            val item = probeSingleComicCandidate(cand, settings.httpsOnly)
                            val cur = doneProbe.incrementAndGet()
                            emit(
                                ScanStage.PROBING,
                                cur,
                                totalToProbe,
                                "${cand.name} (${cand.origin.label}) · ${if (item.available) "${item.latencyMs}ms" else item.errorNote}"
                            )
                            item
                        }
                    }
                }.awaitAll()
            }
            probedResults.addAll(results)
        } catch (_: CancellationException) {
            wasCancelled = true
            httpClient.cancelAllCalls()
        }

        return withContext(NonCancellable + threadPoolManager.cpuParseDispatcher) {
            val sorted = probedResults.sortedWith(
                Comparator { a, b ->
                    if (a.available != b.available) {
                        if (a.available) -1 else 1
                    } else {
                        val ta = if (a.latencyMs > 0) a.latencyMs else Long.MAX_VALUE
                        val tb = if (b.latencyMs > 0) b.latencyMs else Long.MAX_VALUE
                        ta.compareTo(tb)
                    }
                }
            )
            val okCnt = sorted.count { it.available }
            emit(
                stage = if (wasCancelled) ScanStage.CANCELLED else ScanStage.COMPLETED,
                cur = sorted.size,
                total = sorted.size.coerceAtLeast(1),
                msg = "",
                force = true
            )
            ComicScanSnapshot(
                timestamp = System.currentTimeMillis(),
                durationMs = System.currentTimeMillis() - startMs,
                totalDiscovered = rawDiscoveredCounter.get(),
                availableCount = okCnt,
                filteredAdultCount = filteredAdultCounter.get(),
                items = sorted
            )
        }
    }

    private suspend fun probeSingleComicCandidate(
        cand: CandidateRule,
        httpsOnly: Boolean
    ): ComicSourceItem {
        val headers = if (cand.userAgent.isNotBlank() && !cand.userAgent.startsWith("{")) {
            mapOf("User-Agent" to cand.userAgent)
        } else {
            mapOf(
                "User-Agent" to "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            )
        }

        val resp = httpClient.probeStreamPrefix(
            rawUrl = cand.probeUrl,
            maxBytes = 16 * 1024,
            connectTimeoutMs = 3000L,
            readTimeoutMs = 3500L,
            httpsOnly = httpsOnly,
            customUserAgent = headers["User-Agent"].orEmpty()
        )

        if (!resp.ok || resp.prefixBytes.isEmpty()) {
            return ComicSourceItem(
                id = "comic-${idSeq.getAndIncrement()}",
                name = cand.name,
                group = cand.group,
                url = cand.probeUrl,
                normalizedUrl = cand.normalizedKey,
                origin = cand.origin,
                available = false,
                latencyMs = resp.ttfbMs,
                httpUserAgent = cand.userAgent,
                searchUrlRule = cand.searchRuleSummary,
                rawJsonText = cand.rawJsonText,
                errorNote = resp.error.ifBlank { "连接失败" }
            )
        }

        val snippet = String(resp.prefixBytes, 0, minOf(resp.prefixBytes.size, 4096), StandardCharsets.UTF_8)
            .lowercase(Locale.ROOT)
        val isParked = PARKED_PAGE_KEYWORDS.any { kw -> snippet.contains(kw) }
        if (isParked) {
            return ComicSourceItem(
                id = "comic-${idSeq.getAndIncrement()}",
                name = cand.name,
                group = cand.group,
                url = cand.probeUrl,
                normalizedUrl = cand.normalizedKey,
                origin = cand.origin,
                available = false,
                latencyMs = resp.ttfbMs,
                httpUserAgent = cand.userAgent,
                searchUrlRule = cand.searchRuleSummary,
                rawJsonText = cand.rawJsonText,
                errorNote = "域名已停靠失效"
            )
        }

        return ComicSourceItem(
            id = "comic-${idSeq.getAndIncrement()}",
            name = cand.name,
            group = cand.group,
            url = cand.probeUrl,
            normalizedUrl = cand.normalizedKey,
            origin = cand.origin,
            available = true,
            latencyMs = resp.ttfbMs.coerceAtLeast(1L),
            httpUserAgent = cand.userAgent,
            searchUrlRule = cand.searchRuleSummary,
            rawJsonText = cand.rawJsonText
        )
    }

    /**
     * 导出标准异次元漫画图源 JSON 数组（支持剪贴板导入 / 本地文件导入 / 网络 URL 导入）
     */
    fun buildExportJson(items: List<ComicSourceItem>, targetOrigin: ComicSourceOrigin?): String {
        val matched = items.filter { targetOrigin == null || it.origin == targetOrigin }
        val elements = matched.mapNotNull { item ->
            try {
                relaxedJson.parseToJsonElement(item.rawJsonText) as? JsonObject
            } catch (_: Exception) {
                null
            }
        }
        return prettyJson.encodeToString(JsonArray.serializer(), JsonArray(elements))
    }
}
