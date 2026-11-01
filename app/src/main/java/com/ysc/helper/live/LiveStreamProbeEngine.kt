package com.ysc.helper.live

import com.ysc.helper.engine.ThreadPoolManager
import com.ysc.helper.model.LiveChannelGroup
import com.ysc.helper.model.LiveChannelItem
import com.ysc.helper.model.LiveScanSnapshot
import com.ysc.helper.model.ProbeSettings
import com.ysc.helper.model.ScanProgress
import com.ysc.helper.model.ScanStage
import com.ysc.helper.network.ProbeHttpClient
import com.ysc.helper.security.UrlSecurityValidator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * V3.0 多线程直播流探测引擎：
 * 1. 并发拉取内置与自定义 M3U / TXT 订阅源，统计源成功数 listsOk / listsTotal；
 * 2. 按央视/卫视/港澳台/影视优先级均衡采样候选流，多线程并发实测 HLS(.m3u8) / HTTP-FLV / MPEG-TS；
 * 3. 解析 #EXT-X-STREAM-INF BANDWIDTH & RESOLUTION 或实测分片吞吐速率，输出清晰度（4K/1080P/720P/HD）与码率（Kbps）及首包 TTFB；
 * 4. 支持中途点击「停止抓取」并完整保留已探测完成的可用频道与分组。
 */
class LiveStreamProbeEngine(
    private val threadPoolManager: ThreadPoolManager,
    private val httpClient: ProbeHttpClient
) {
    companion object {
        private const val MAX_CANDIDATE_STREAMS = 480
        private val BANDWIDTH_REGEX = Regex("""BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE)
        private val RESOLUTION_REGEX = Regex("""RESOLUTION=(\d+)x(\d+)""", RegexOption.IGNORE_CASE)

        /** MPEG-TS 同步字节检测：0x47 ('G') 每 188 字节重复出现 */
        fun isMpegTsPacket(bytes: ByteArray): Boolean {
            if (bytes.size < 189) return bytes.isNotEmpty() && bytes[0] == 0x47.toByte()
            return (bytes[0] == 0x47.toByte() && bytes[188] == 0x47.toByte()) ||
                (bytes.size >= 377 && bytes[188] == 0x47.toByte() && bytes[376] == 0x47.toByte())
        }

        /** HTTP-FLV 魔数头检测：'F' 'L' 'V' (0x46 0x4C 0x56) */
        fun isFlvHeader(bytes: ByteArray): Boolean {
            return bytes.size >= 4 &&
                bytes[0] == 0x46.toByte() &&
                bytes[1] == 0x4C.toByte() &&
                bytes[2] == 0x56.toByte()
        }

        /** fMP4 / MP4 Box 头检测：bytes[4..7] == "ftyp" or "moof" or "styp" */
        fun isMp4BoxHeader(bytes: ByteArray): Boolean {
            if (bytes.size < 8) return false
            val box = String(bytes, 4, 4, StandardCharsets.US_ASCII)
            return box == "ftyp" || box == "moof" || box == "styp"
        }

        fun inferQualityFromHint(name: String, url: String, height: Int, bitrateKbps: Int): String {
            if (height >= 2160) return "4K"
            if (height >= 1080) return "1080P"
            if (height >= 720) return "720P"
            if (height in 1..576) return "576P"

            val combined = "$name $url".uppercase(Locale.ROOT)
            return when {
                combined.contains("4K") || combined.contains("UHD") || combined.contains("2160") -> "4K"
                combined.contains("1080") || combined.contains("FHD") || combined.contains("蓝光") -> "1080P"
                combined.contains("720") -> "720P"
                combined.contains("高清") || combined.contains("HD") || bitrateKbps >= 3500 -> "HD"
                else -> "SD"
            }
        }

        private fun estimateThroughputKbps(byteCount: Int, transferMs: Long): Int {
            if (byteCount <= 0) return 0
            val safeMs = transferMs.coerceAtLeast(8L)
            val kbps = (byteCount.toLong() * 8L) / safeMs
            return kbps.toInt().coerceIn(300, 25000)
        }

        private fun resolveFirstNonCommentUri(baseUrl: String, m3uText: String): String? {
            val baseHttp = baseUrl.toHttpUrlOrNull()
            for (raw in m3uText.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                if (line.startsWith("http://", ignoreCase = true) || line.startsWith("https://", ignoreCase = true)) {
                    return line
                }
                if (baseHttp != null) {
                    return baseHttp.resolve(line)?.toString()
                }
            }
            return null
        }
    }

    data class StreamInspection(
        val ok: Boolean,
        val quality: String = "",
        val bitrateKbps: Int = 0,
        val ttfbMs: Long = 0L,
        val isHttps: Boolean = false,
        val note: String = ""
    )

    private val itemIdSeq = AtomicLong(1L)

    suspend fun executeLiveScan(
        extraPlaylistUrls: List<String>,
        settings: ProbeSettings,
        onProgress: (ScanProgress) -> Unit
    ): LiveScanSnapshot {
        val startMs = System.currentTimeMillis()
        val lastEmitMs = AtomicLong(0L)

        fun emitThrottled(stage: ScanStage, cur: Int, total: Int, info: String, force: Boolean = false) {
            val now = System.currentTimeMillis()
            if (force || now - lastEmitMs.get() >= 80L || cur >= total) {
                lastEmitMs.set(now)
                onProgress(
                    ScanProgress(
                        stage = stage,
                        completed = cur,
                        total = total,
                        currentUrl = info,
                        elapsedMs = now - startMs
                    )
                )
            }
        }

        val playlistUrls = LinkedHashSet<String>().apply {
            extraPlaylistUrls.forEach { u ->
                if (UrlSecurityValidator.validateAndPrepareUrl(u, settings.httpsOnly) is UrlSecurityValidator.ValidationResult.Valid) {
                    add(u.trim())
                }
            }
            LiveSeedProvider.DEFAULT_LIVE_LIST_URLS.forEach { u ->
                if (UrlSecurityValidator.validateAndPrepareUrl(u, settings.httpsOnly) is UrlSecurityValidator.ValidationResult.Valid) {
                    add(u)
                }
            }
        }.toList()

        val listsOkCounter = AtomicInteger(0)
        val completedItemsMap = ConcurrentHashMap<Int, LiveChannelItem>()
        var rawCandidateTotal = 0
        var selectedCandidates: List<LivePlaylistParser.RawLiveCandidate> = emptyList()
        var wasCancelled = false

        try {
            // ==================== 阶段 1：并发拉取订阅列表 ====================
            emitThrottled(ScanStage.LIVE_FETCHING, 0, playlistUrls.size, "正在并发获取直播源订阅列表...", force = true)
            val listFetchDone = AtomicInteger(0)
            val listSem = Semaphore(8)

            val parsedLists = supervisorScope {
                playlistUrls.map { listUrl ->
                    async(threadPoolManager.scrapeDispatcher) {
                        currentCoroutineContext().ensureActive()
                        val candidates = listSem.withPermit {
                            val resp = httpClient.fetch(
                                rawUrl = listUrl,
                                connectTimeoutMs = 4500L,
                                readTimeoutMs = 6000L,
                                httpsOnly = settings.httpsOnly
                            )
                            if (resp.ok && resp.bodyBytes.isNotEmpty()) {
                                withContext(threadPoolManager.cpuParseDispatcher) {
                                    val content = String(resp.bodyBytes, StandardCharsets.UTF_8)
                                    val parsed = LivePlaylistParser.parsePlaylist(content)
                                    if (parsed.isNotEmpty()) {
                                        listsOkCounter.incrementAndGet()
                                    }
                                    parsed
                                }
                            } else {
                                emptyList()
                            }
                        }
                        val done = listFetchDone.incrementAndGet()
                        emitThrottled(ScanStage.LIVE_FETCHING, done, playlistUrls.size, listUrl)
                        candidates
                    }
                }.awaitAll()
            }

            // 去重并按核心分组优先级采样（确保央视、卫视、港澳台、影视优先进入探测池）
            selectedCandidates = withContext(threadPoolManager.cpuParseDispatcher) {
                val allFlat = parsedLists.flatten()
                rawCandidateTotal = allFlat.size
                val seenUrls = HashSet<String>()
                val deduped = ArrayList<LivePlaylistParser.RawLiveCandidate>()
                for (c in allFlat) {
                    val v = UrlSecurityValidator.validateAndPrepareUrl(c.url, settings.httpsOnly)
                    if (v is UrlSecurityValidator.ValidationResult.Valid && seenUrls.add(v.normalizedKey)) {
                        deduped.add(c)
                    }
                }
                val groupRank = LivePlaylistParser.STANDARD_GROUP_ORDER
                    .withIndex()
                    .associate { it.value to it.index }
                deduped
                    .sortedBy { groupRank[it.groupName] ?: 99 }
                    .take(MAX_CANDIDATE_STREAMS)
            }

            // ==================== 阶段 2：多线程实测视频流可用性、清晰度与码率 ====================
            val totalToProbe = selectedCandidates.size
            val probeDone = AtomicInteger(0)
            val streamConcurrency = (settings.maxConcurrency * 3 / 2).coerceIn(8, 32)
            val streamSem = Semaphore(streamConcurrency)

            emitThrottled(ScanStage.LIVE_PROBING, 0, totalToProbe, "启动 $streamConcurrency 线程实测视频流...", force = true)

            supervisorScope {
                selectedCandidates.mapIndexed { idx, cand ->
                    async(threadPoolManager.probeIoDispatcher) {
                        currentCoroutineContext().ensureActive()
                        val inspection = streamSem.withPermit {
                            probeSingleLiveStream(cand.displayName, cand.url, settings.httpsOnly)
                        }
                        val item = LiveChannelItem(
                            id = "live-${itemIdSeq.getAndIncrement()}",
                            name = cand.displayName,
                            canonicalKey = cand.canonicalKey,
                            url = cand.url,
                            groupName = cand.groupName,
                            ok = inspection.ok,
                            quality = inspection.quality,
                            bitrateKbps = inspection.bitrateKbps,
                            ttfbMs = inspection.ttfbMs,
                            isHttps = inspection.isHttps,
                            note = inspection.note
                        )
                        completedItemsMap[idx] = item
                        val done = probeDone.incrementAndGet()
                        emitThrottled(ScanStage.LIVE_PROBING, done, totalToProbe, "${cand.displayName} · ${cand.url}")
                        item
                    }
                }.awaitAll()
            }
        } catch (_: CancellationException) {
            wasCancelled = true
            httpClient.cancelAllCalls()
        }

        // ==================== 阶段 3：NonCancellable 聚合分组（中途停止亦保留已测结果） ====================
        return withContext(NonCancellable + threadPoolManager.cpuParseDispatcher) {
            val probedItems = completedItemsMap.entries.sortedBy { it.key }.map { it.value }
            val incomplete = (selectedCandidates.size - probedItems.size).coerceAtLeast(0)

            val groupedMap = probedItems.groupBy { it.groupName }
            val orderedGroups = ArrayList<LiveChannelGroup>()

            for (groupName in LivePlaylistParser.STANDARD_GROUP_ORDER) {
                val rawList = groupedMap[groupName] ?: continue
                if (rawList.isEmpty()) continue

                // 组内排序：可用排前 -> 码率降序 -> 延迟升序
                val sortedItems = rawList.sortedWith(
                    Comparator { a, b ->
                        if (a.ok != b.ok) {
                            if (a.ok) -1 else 1
                        } else if (a.bitrateKbps != b.bitrateKbps) {
                            b.bitrateKbps.compareTo(a.bitrateKbps)
                        } else {
                            val ta = if (a.ttfbMs > 0) a.ttfbMs else Long.MAX_VALUE
                            val tb = if (b.ttfbMs > 0) b.ttfbMs else Long.MAX_VALUE
                            ta.compareTo(tb)
                        }
                    }
                )
                val okCnt = sortedItems.count { it.ok }
                orderedGroups.add(
                    LiveChannelGroup(
                        name = groupName,
                        okCount = okCnt,
                        items = sortedItems
                    )
                )
            }

            val totalAvailable = orderedGroups.sumOf { it.okCount }
            val cctvOk = orderedGroups.firstOrNull { it.name == LivePlaylistParser.GROUP_CCTV }?.okCount ?: 0
            val duration = System.currentTimeMillis() - startMs

            emitThrottled(
                stage = if (wasCancelled) ScanStage.CANCELLED else ScanStage.COMPLETED,
                cur = probedItems.size,
                total = selectedCandidates.size.coerceAtLeast(1),
                info = "",
                force = true
            )

            LiveScanSnapshot(
                timestamp = System.currentTimeMillis(),
                durationMs = duration,
                rawCandidateCount = rawCandidateTotal,
                probedCount = probedItems.size,
                availableCount = totalAvailable,
                cctvAvailableCount = cctvOk,
                listsOk = listsOkCounter.get(),
                listsTotal = playlistUrls.size,
                incompleteCount = incomplete,
                groups = orderedGroups
            )
        }
    }

    /**
     * 精准检测单条直播流（支持 HLS Master / HLS Media / HTTP-FLV / MPEG-TS / fMP4）
     */
    suspend fun probeSingleLiveStream(
        channelName: String,
        streamUrl: String,
        httpsOnly: Boolean
    ): StreamInspection {
        val resp = httpClient.probeStreamPrefix(
            rawUrl = streamUrl,
            maxBytes = 48 * 1024,
            connectTimeoutMs = 3000L,
            readTimeoutMs = 3200L,
            httpsOnly = httpsOnly
        )
        if (!resp.ok || resp.prefixBytes.isEmpty()) {
            return StreamInspection(
                ok = false,
                ttfbMs = resp.ttfbMs,
                note = resp.error.ifBlank { "不可用" }
            )
        }

        return inspectStreamBytesAndFollowUp(
            channelName = channelName,
            baseUrl = resp.finalUrl.ifBlank { streamUrl },
            contentType = resp.contentType,
            bytes = resp.prefixBytes,
            ttfbMs = resp.ttfbMs,
            transferMs = resp.transferMs,
            isHttps = resp.isHttps,
            httpsOnly = httpsOnly
        )
    }

    internal suspend fun inspectStreamBytesAndFollowUp(
        channelName: String,
        baseUrl: String,
        contentType: String,
        bytes: ByteArray,
        ttfbMs: Long,
        transferMs: Long,
        isHttps: Boolean,
        httpsOnly: Boolean
    ): StreamInspection {
        // 1. 检查是否为二进制音视频封装格式（MPEG-TS / FLV / MP4）
        if (isMpegTsPacket(bytes) || isFlvHeader(bytes) || isMp4BoxHeader(bytes)) {
            val measuredKbps = estimateThroughputKbps(bytes.size, transferMs)
            val quality = inferQualityFromHint(channelName, baseUrl, height = 0, bitrateKbps = measuredKbps)
            return StreamInspection(
                ok = true,
                quality = quality,
                bitrateKbps = measuredKbps,
                ttfbMs = ttfbMs,
                isHttps = isHttps
            )
        }

        val headText = String(bytes, 0, minOf(bytes.size, 16384), StandardCharsets.UTF_8).trimStart()

        // 拦截返回 HTTP 200 的防盗链网页或错误 HTML 页
        if (headText.startsWith("<!DOCTYPE", ignoreCase = true) ||
            headText.startsWith("<html", ignoreCase = true)
        ) {
            return StreamInspection(ok = false, ttfbMs = ttfbMs, note = "返回网页(非视频流)")
        }

        // 2. HLS (#EXTM3U) 协议深度解析
        if (headText.contains("#EXTM3U", ignoreCase = true) || headText.contains("#EXTINF", ignoreCase = true)) {
            // 2a. Master Playlist（含 #EXT-X-STREAM-INF 分辨率与声明码率）
            if (headText.contains("#EXT-X-STREAM-INF", ignoreCase = true)) {
                val maxBw = BANDWIDTH_REGEX.findAll(headText)
                    .mapNotNull { it.groupValues[1].toLongOrNull() }
                    .maxOrNull() ?: 0L
                val maxHeight = RESOLUTION_REGEX.findAll(headText)
                    .mapNotNull { it.groupValues[2].toIntOrNull() }
                    .maxOrNull() ?: 0

                val subPlaylistUrl = resolveFirstNonCommentUri(baseUrl, headText)
                if (subPlaylistUrl != null) {
                    val subResp = httpClient.probeStreamPrefix(
                        rawUrl = subPlaylistUrl,
                        maxBytes = 16 * 1024,
                        connectTimeoutMs = 2500L,
                        readTimeoutMs = 2500L,
                        httpsOnly = httpsOnly
                    )
                    if (!subResp.ok) {
                        return StreamInspection(ok = false, ttfbMs = ttfbMs, note = "子流不可达(${subResp.error})")
                    }
                }

                val kbps = if (maxBw > 0) (maxBw / 1000L).toInt() else 2500
                val quality = inferQualityFromHint(channelName, baseUrl, maxHeight, kbps)
                return StreamInspection(
                    ok = true,
                    quality = quality,
                    bitrateKbps = kbps,
                    ttfbMs = ttfbMs,
                    isHttps = isHttps
                )
            }

            // 2b. Media Playlist（含 #EXTINF 切片列表）：抽检首个媒体分片验证真流并测算实时吞吐码率
            if (headText.contains("#EXTINF", ignoreCase = true)) {
                val firstSegUrl = resolveFirstNonCommentUri(baseUrl, headText)
                if (firstSegUrl != null) {
                    val segResp = httpClient.probeStreamPrefix(
                        rawUrl = firstSegUrl,
                        maxBytes = 48 * 1024,
                        connectTimeoutMs = 2600L,
                        readTimeoutMs = 2800L,
                        httpsOnly = httpsOnly
                    )
                    if (!segResp.ok || segResp.prefixBytes.isEmpty()) {
                        return StreamInspection(ok = false, ttfbMs = ttfbMs, note = "切片失效(${segResp.error})")
                    }
                    val kbps = estimateThroughputKbps(segResp.prefixBytes.size, segResp.transferMs)
                    val quality = inferQualityFromHint(channelName, baseUrl, 0, kbps)
                    return StreamInspection(
                        ok = true,
                        quality = quality,
                        bitrateKbps = kbps,
                        ttfbMs = ttfbMs,
                        isHttps = isHttps
                    )
                }
                return StreamInspection(
                    ok = true,
                    quality = inferQualityFromHint(channelName, baseUrl, 0, 2000),
                    bitrateKbps = 2000,
                    ttfbMs = ttfbMs,
                    isHttps = isHttps
                )
            }
        }

        // 3. Content-Type 明确为 video/* 或 audio/* 且有一定字节流
        if ((contentType.contains("video/", ignoreCase = true) ||
                contentType.contains("mpegurl", ignoreCase = true) ||
                contentType.contains("octet-stream", ignoreCase = true)) && bytes.size >= 1024
        ) {
            val kbps = estimateThroughputKbps(bytes.size, transferMs)
            return StreamInspection(
                ok = true,
                quality = inferQualityFromHint(channelName, baseUrl, 0, kbps),
                bitrateKbps = kbps,
                ttfbMs = ttfbMs,
                isHttps = isHttps
            )
        }

        return StreamInspection(ok = false, ttfbMs = ttfbMs, note = "非有效音视频流")
    }
}
