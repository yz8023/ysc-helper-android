package com.ysc.helper.live

import com.ysc.helper.engine.ThreadPoolManager
import com.ysc.helper.model.LiveChannelGroup
import com.ysc.helper.model.LiveChannelItem
import com.ysc.helper.model.LiveProbeMode
import com.ysc.helper.model.LiveScanSnapshot
import com.ysc.helper.model.ProbeSettings
import com.ysc.helper.model.ScanProgress
import com.ysc.helper.model.ScanStage
import com.ysc.helper.network.NetworkCapabilityDetector
import com.ysc.helper.network.ProbeHttpClient
import com.ysc.helper.security.UrlSecurityValidator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * V4.0 极速流水线多线程直播流探测与防盗链假流净化引擎：
 *
 * 1. 生产者-消费者边拉边测流水线（最高 64 路并发探测）
 * 2. 防盗链 302 测试片（如肥羊左声道/右声道声道试音样片 feiyang666999/testvideo）实时指纹拦截
 * 3. 跨频道同源 302 蜜罐自动识别器（RedirectHoneypotTracker）：>=3 个不同标准频道跳转到同一最终流地址时整批剔除
 * 4. 频道级专属 http-user-agent 透传与同源网关宕机熔断器
 */
class LiveStreamProbeEngine(
    private val threadPoolManager: ThreadPoolManager,
    private val httpClient: ProbeHttpClient
) {
    companion object {
        private const val FAST_MODE_MAX_CANDIDATES = 960
        private const val DEEP_MODE_MAX_CANDIDATES = 1600
        private const val FAST_MODE_PER_CHANNEL_OK_QUOTA = 4
        private const val HONEYPOT_SAME_REDIRECT_THRESHOLD = 3

        private val BANDWIDTH_REGEX = Regex("""BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE)
        private val RESOLUTION_REGEX = Regex("""RESOLUTION=(\d+)x(\d+)""", RegexOption.IGNORE_CASE)

        fun isMpegTsPacket(bytes: ByteArray): Boolean {
            if (bytes.size < 189) return bytes.isNotEmpty() && bytes[0] == 0x47.toByte()
            return (bytes[0] == 0x47.toByte() && bytes[188] == 0x47.toByte()) ||
                (bytes.size >= 377 && bytes[188] == 0x47.toByte() && bytes[376] == 0x47.toByte())
        }

        fun isFlvHeader(bytes: ByteArray): Boolean {
            return bytes.size >= 4 &&
                bytes[0] == 0x46.toByte() &&
                bytes[1] == 0x4C.toByte() &&
                bytes[2] == 0x56.toByte()
        }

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

        internal fun extractHostPortKey(url: String): String {
            val httpUrl = url.toHttpUrlOrNull() ?: return ""
            return "${httpUrl.host.lowercase(Locale.ROOT)}:${httpUrl.port}"
        }

        internal fun normalizeRedirectTargetKey(finalUrl: String): String {
            val parsed = finalUrl.toHttpUrlOrNull() ?: return finalUrl.trim().lowercase(Locale.ROOT)
            return "${parsed.scheme}://${parsed.host.lowercase(Locale.ROOT)}:${parsed.port}${parsed.encodedPath}"
        }
    }

    /**
     * 跨频道同目标 302 蜜罐检测器：
     * 当 >=3 个不同名称的频道通过 HTTP 301/302 重定向到完全相同的最终流路径（例如未授权全部跳往声道试音样片）时，
     * 自动标记该目标地址为防盗链占位蜜罐，确保任何试音假流绝不混入可用频道列表。
     */
    class RedirectHoneypotTracker(private val threshold: Int = HONEYPOT_SAME_REDIRECT_THRESHOLD) {
        private val targetToChannels = ConcurrentHashMap<String, MutableSet<String>>()
        private val itemUrlToTarget = ConcurrentHashMap<String, String>()

        fun recordRedirect(originalUrl: String, finalUrl: String, canonicalChannelKey: String): Boolean {
            if (finalUrl.isBlank()) return false
            val origKey = normalizeRedirectTargetKey(originalUrl)
            val destKey = normalizeRedirectTargetKey(finalUrl)
            if (origKey == destKey) return false

            itemUrlToTarget[originalUrl] = destKey
            val channels = targetToChannels.computeIfAbsent(destKey) { ConcurrentHashMap.newKeySet() }
            channels.add(canonicalChannelKey.uppercase(Locale.ROOT))
            return channels.size >= threshold
        }

        fun isHoneypotItemUrl(originalUrl: String): Boolean {
            val destKey = itemUrlToTarget[originalUrl] ?: return false
            val channels = targetToChannels[destKey] ?: return false
            return channels.size >= threshold
        }
    }

    class HostCircuitBreaker(private val failureThreshold: Int = 4) {
        private class HostState {
            val consecutiveFailures = AtomicInteger(0)
            val totalSuccesses = AtomicInteger(0)
        }

        private val states = ConcurrentHashMap<String, HostState>()

        fun isTripped(hostPortKey: String): Boolean {
            if (hostPortKey.isEmpty()) return false
            val st = states[hostPortKey] ?: return false
            return st.totalSuccesses.get() == 0 && st.consecutiveFailures.get() >= failureThreshold
        }

        fun record(hostPortKey: String, ok: Boolean) {
            if (hostPortKey.isEmpty()) return
            val st = states.computeIfAbsent(hostPortKey) { HostState() }
            if (ok) {
                st.totalSuccesses.incrementAndGet()
                st.consecutiveFailures.set(0)
            } else {
                st.consecutiveFailures.incrementAndGet()
            }
        }
    }

    data class StreamInspection(
        val ok: Boolean,
        val quality: String = "",
        val bitrateKbps: Int = 0,
        val ttfbMs: Long = 0L,
        val isHttps: Boolean = false,
        val finalUrl: String = "",
        val note: String = ""
    )

    private val itemIdSeq = AtomicLong(1L)

    suspend fun executeLiveScan(
        extraPlaylistUrls: List<String>,
        settings: ProbeSettings,
        onProgress: (ScanProgress) -> Unit,
        onIncrementalSnapshot: ((LiveScanSnapshot) -> Unit)? = null
    ): LiveScanSnapshot {
        val startMs = System.currentTimeMillis()
        val lastEmitMs = AtomicLong(0L)
        val lastSnapshotEmitMs = AtomicLong(0L)
        val isFastMode = settings.liveProbeMode == LiveProbeMode.FAST_TURBO
        val maxCandidatesCap = if (isFastMode) FAST_MODE_MAX_CANDIDATES else DEEP_MODE_MAX_CANDIDATES

        threadPoolManager.updateConcurrency(settings.maxConcurrency)
        val streamConcurrency = (settings.maxConcurrency * 2).coerceIn(16, 64)
        val deviceHasIpv6 = NetworkCapabilityDetector.hasGlobalUnicastIpv6()

        fun emitProgress(stage: ScanStage, cur: Int, total: Int, info: String, force: Boolean = false) {
            val now = System.currentTimeMillis()
            if (force || now - lastEmitMs.get() >= 75L || (total > 0 && cur >= total)) {
                lastEmitMs.set(now)
                onProgress(
                    ScanProgress(
                        stage = stage,
                        completed = cur,
                        total = total.coerceAtLeast(cur),
                        currentUrl = info,
                        elapsedMs = now - startMs
                    )
                )
            }
        }

        val playlistUrls = LinkedHashSet<String>().apply {
            LiveSeedProvider.DEFAULT_LIVE_LIST_URLS.forEach { u ->
                if (UrlSecurityValidator.validateAndPrepareUrl(u, settings.httpsOnly) is UrlSecurityValidator.ValidationResult.Valid) {
                    add(u)
                }
            }
            extraPlaylistUrls.forEach { u ->
                if (UrlSecurityValidator.validateAndPrepareUrl(u, settings.httpsOnly) is UrlSecurityValidator.ValidationResult.Valid) {
                    add(u.trim())
                }
            }
        }.toList()

        val listsOkCounter = AtomicInteger(0)
        val rawCandidateCounter = AtomicInteger(0)
        val enqueuedCounter = AtomicInteger(0)
        val finishedCounter = AtomicInteger(0)
        val skippedSmartCounter = AtomicInteger(0)

        val seenUrls = ConcurrentHashMap.newKeySet<String>()
        val okCountPerCanonical = ConcurrentHashMap<String, AtomicInteger>()
        val circuitBreaker = HostCircuitBreaker(failureThreshold = if (isFastMode) 4 else 6)
        val honeypotTracker = RedirectHoneypotTracker()
        val completedQueue = ConcurrentLinkedQueue<LiveChannelItem>()

        val streamChannel = Channel<LivePlaylistParser.RawLiveCandidate>(Channel.UNLIMITED)
        var wasCancelled = false

        try {
            emitProgress(
                ScanStage.LIVE_FETCHING,
                0,
                playlistUrls.size,
                "启动 $streamConcurrency 线程边拉边测与防试音净化流水线...",
                force = true
            )

            coroutineScope {
                val producerJob = launch(threadPoolManager.scrapeDispatcher) {
                    val fetchSem = Semaphore(12)
                    coroutineScope {
                        for (listUrl in playlistUrls) {
                            launch {
                                currentCoroutineContext().ensureActive()
                                fetchSem.withPermit {
                                    val bytes = fetchPlaylistWithFastFallback(listUrl, settings.httpsOnly)
                                    if (bytes != null && bytes.isNotEmpty()) {
                                        val parsed = withContext(threadPoolManager.cpuParseDispatcher) {
                                            val text = String(bytes, StandardCharsets.UTF_8)
                                            val rawList = LivePlaylistParser.parsePlaylist(text)
                                            rawCandidateCounter.addAndGet(rawList.size)
                                            val groupRank = LivePlaylistParser.STANDARD_GROUP_ORDER
                                                .withIndex()
                                                .associate { it.value to it.index }
                                            rawList.sortedBy { groupRank[it.groupName] ?: 99 }
                                        }
                                        if (parsed.isNotEmpty()) {
                                            listsOkCounter.incrementAndGet()
                                            for (cand in parsed) {
                                                if (enqueuedCounter.get() >= maxCandidatesCap) break
                                                if (settings.skipUnreachableIpv6 &&
                                                    !deviceHasIpv6 &&
                                                    NetworkCapabilityDetector.isLiteralIpv6Url(cand.url)
                                                ) {
                                                    skippedSmartCounter.incrementAndGet()
                                                    continue
                                                }
                                                val v = UrlSecurityValidator.validateAndPrepareUrl(cand.url, settings.httpsOnly)
                                                if (v is UrlSecurityValidator.ValidationResult.Valid && seenUrls.add(v.normalizedKey)) {
                                                    val idx = enqueuedCounter.incrementAndGet()
                                                    if (idx <= maxCandidatesCap) {
                                                        streamChannel.trySend(cand)
                                                    } else {
                                                        enqueuedCounter.decrementAndGet()
                                                        break
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    streamChannel.close()
                }

                repeat(streamConcurrency) {
                    launch(threadPoolManager.probeIoDispatcher) {
                        for (cand in streamChannel) {
                            currentCoroutineContext().ensureActive()

                            if (isFastMode) {
                                val existingOk = okCountPerCanonical[cand.canonicalKey]?.get() ?: 0
                                if (existingOk >= FAST_MODE_PER_CHANNEL_OK_QUOTA) {
                                    skippedSmartCounter.incrementAndGet()
                                    val done = finishedCounter.incrementAndGet()
                                    emitProgress(
                                        ScanStage.LIVE_PROBING,
                                        done,
                                        enqueuedCounter.get(),
                                        "优选跳过已满额同台源: ${cand.displayName}"
                                    )
                                    continue
                                }
                            }

                            val hostKey = extractHostPortKey(cand.url)
                            if (circuitBreaker.isTripped(hostKey)) {
                                skippedSmartCounter.incrementAndGet()
                                completedQueue.add(
                                    LiveChannelItem(
                                        id = "live-${itemIdSeq.getAndIncrement()}",
                                        name = cand.displayName,
                                        canonicalKey = cand.canonicalKey,
                                        url = cand.url,
                                        groupName = cand.groupName,
                                        ok = false,
                                        logoUrl = cand.logoUrl,
                                        userAgent = cand.userAgent,
                                        note = "同源节点无响应(熔断)"
                                    )
                                )
                                val done = finishedCounter.incrementAndGet()
                                emitProgress(ScanStage.LIVE_PROBING, done, enqueuedCounter.get(), "${cand.displayName} (熔断快跳)")
                                continue
                            }

                            val rawInspection = probeSingleLiveStream(
                                channelName = cand.displayName,
                                streamUrl = cand.url,
                                httpsOnly = settings.httpsOnly,
                                fastMode = isFastMode,
                                customUserAgent = cand.userAgent
                            )

                            val isHoneypot = rawInspection.ok && honeypotTracker.recordRedirect(
                                originalUrl = cand.url,
                                finalUrl = rawInspection.finalUrl,
                                canonicalChannelKey = cand.canonicalKey
                            )

                            val inspection = if (isHoneypot) {
                                rawInspection.copy(ok = false, note = "防盗链同源302假流拦截")
                            } else {
                                rawInspection
                            }

                            val networkDead = !inspection.ok &&
                                (inspection.ttfbMs == 0L || inspection.note.contains("超时") || inspection.note.startsWith("HTTP 5"))
                            if (inspection.ok || networkDead) {
                                circuitBreaker.record(hostKey, inspection.ok)
                            }
                            if (inspection.ok) {
                                okCountPerCanonical
                                    .computeIfAbsent(cand.canonicalKey) { AtomicInteger(0) }
                                    .incrementAndGet()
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
                                logoUrl = cand.logoUrl,
                                userAgent = cand.userAgent,
                                note = inspection.note
                            )
                            completedQueue.add(item)

                            val done = finishedCounter.incrementAndGet()
                            emitProgress(
                                ScanStage.LIVE_PROBING,
                                done,
                                enqueuedCounter.get(),
                                "${cand.displayName} · ${if (inspection.ok) "${inspection.quality} ${inspection.ttfbMs}ms" else inspection.note}"
                            )

                            if (onIncrementalSnapshot != null && inspection.ok) {
                                val now = System.currentTimeMillis()
                                val prevSnap = lastSnapshotEmitMs.get()
                                if (now - prevSnap >= 750L && lastSnapshotEmitMs.compareAndSet(prevSnap, now)) {
                                    val interim = buildSnapshotFromItems(
                                        items = scrubHoneypotItems(completedQueue.toList(), honeypotTracker),
                                        startMs = startMs,
                                        rawCandidateTotal = rawCandidateCounter.get(),
                                        listsOk = listsOkCounter.get(),
                                        listsTotal = playlistUrls.size,
                                        incomplete = (enqueuedCounter.get() - done).coerceAtLeast(0),
                                        skippedSmart = skippedSmartCounter.get()
                                    )
                                    onIncrementalSnapshot(interim)
                                }
                            }
                        }
                    }
                }

                producerJob.join()
            }
        } catch (_: CancellationException) {
            wasCancelled = true
            streamChannel.close()
            httpClient.cancelAllCalls()
        }

        return withContext(NonCancellable + threadPoolManager.cpuParseDispatcher) {
            val allProbed = scrubHoneypotItems(completedQueue.toList(), honeypotTracker)
            val incomplete = if (wasCancelled) {
                (enqueuedCounter.get() - finishedCounter.get()).coerceAtLeast(1)
            } else {
                0
            }

            val finalSnapshot = buildSnapshotFromItems(
                items = allProbed,
                startMs = startMs,
                rawCandidateTotal = rawCandidateCounter.get(),
                listsOk = listsOkCounter.get(),
                listsTotal = playlistUrls.size,
                incomplete = incomplete,
                skippedSmart = skippedSmartCounter.get()
            )

            emitProgress(
                stage = if (wasCancelled) ScanStage.CANCELLED else ScanStage.COMPLETED,
                cur = allProbed.size,
                total = allProbed.size.coerceAtLeast(1),
                info = "",
                force = true
            )

            finalSnapshot
        }
    }

    private fun scrubHoneypotItems(
        items: List<LiveChannelItem>,
        tracker: RedirectHoneypotTracker
    ): List<LiveChannelItem> {
        return items.map { item ->
            if (item.ok && tracker.isHoneypotItemUrl(item.url)) {
                item.copy(ok = false, note = "防盗链同源302假流拦截")
            } else {
                item
            }
        }
    }

    private fun buildSnapshotFromItems(
        items: List<LiveChannelItem>,
        startMs: Long,
        rawCandidateTotal: Int,
        listsOk: Int,
        listsTotal: Int,
        incomplete: Int,
        skippedSmart: Int
    ): LiveScanSnapshot {
        val groupedMap = items.groupBy { it.groupName }
        val orderedGroups = ArrayList<LiveChannelGroup>()

        for (groupName in LivePlaylistParser.STANDARD_GROUP_ORDER) {
            val rawList = groupedMap[groupName] ?: continue
            if (rawList.isEmpty()) continue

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

        return LiveScanSnapshot(
            timestamp = System.currentTimeMillis(),
            durationMs = System.currentTimeMillis() - startMs,
            rawCandidateCount = rawCandidateTotal,
            probedCount = items.size,
            availableCount = totalAvailable,
            cctvAvailableCount = cctvOk,
            listsOk = listsOk,
            listsTotal = listsTotal,
            incompleteCount = incomplete,
            skippedSmartCount = skippedSmart,
            groups = orderedGroups
        )
    }

    private suspend fun fetchPlaylistWithFastFallback(url: String, httpsOnly: Boolean): ByteArray? {
        val isRawGh = url.startsWith("https://raw.githubusercontent.com/", ignoreCase = true)
        val specialHeaders = when {
            url.contains("ottiptv.cc", ignoreCase = true) -> mapOf("User-Agent" to "okHttp/Mod-1.5.0.0")
            url.contains("193.123.86.190", ignoreCase = true) -> mapOf("User-Agent" to "bingcha/1.1 (mianfeifenxiang)")
            else -> emptyMap()
        }
        val firstResp = httpClient.fetch(
            rawUrl = url,
            connectTimeoutMs = if (isRawGh) 2500L else 3800L,
            readTimeoutMs = 4500L,
            httpsOnly = httpsOnly,
            headers = specialHeaders
        )
        if (firstResp.ok && firstResp.bodyBytes.isNotEmpty()) {
            return firstResp.bodyBytes
        }
        if (isRawGh) {
            val mirrorUrl = "https://ghfast.top/$url"
            val mirrorResp = httpClient.fetch(
                rawUrl = mirrorUrl,
                connectTimeoutMs = 3000L,
                readTimeoutMs = 4500L,
                httpsOnly = httpsOnly
            )
            if (mirrorResp.ok && mirrorResp.bodyBytes.isNotEmpty()) {
                return mirrorResp.bodyBytes
            }
        }
        return null
    }

    /**
     * 精准检测单条直播流（内置防盗链声道试音样片指纹拦截 + 专属 UA 透传）
     */
    suspend fun probeSingleLiveStream(
        channelName: String,
        streamUrl: String,
        httpsOnly: Boolean,
        fastMode: Boolean = true,
        customUserAgent: String = ""
    ): StreamInspection {
        if (LivePlaylistParser.isAntiLeechPlaceholderUrl(streamUrl)) {
            return StreamInspection(ok = false, note = "防盗链测试样片拦截")
        }

        val sampleBytes = if (fastMode) 20 * 1024 else 48 * 1024
        val connTimeout = if (fastMode) 2100L else 3000L
        val rdTimeout = if (fastMode) 2200L else 3200L

        val resp = httpClient.probeStreamPrefix(
            rawUrl = streamUrl,
            maxBytes = sampleBytes,
            connectTimeoutMs = connTimeout,
            readTimeoutMs = rdTimeout,
            httpsOnly = httpsOnly,
            customUserAgent = customUserAgent
        )
        val resolvedUrl = resp.finalUrl.ifBlank { streamUrl }
        if (LivePlaylistParser.isAntiLeechPlaceholderUrl(resolvedUrl)) {
            return StreamInspection(
                ok = false,
                ttfbMs = resp.ttfbMs,
                finalUrl = resolvedUrl,
                note = "防盗链试音样片拦截"
            )
        }
        if (!resp.ok || resp.prefixBytes.isEmpty()) {
            return StreamInspection(
                ok = false,
                ttfbMs = resp.ttfbMs,
                finalUrl = resolvedUrl,
                note = resp.error.ifBlank { "不可用" }
            )
        }

        return inspectStreamBytesAndFollowUp(
            channelName = channelName,
            baseUrl = resolvedUrl,
            contentType = resp.contentType,
            bytes = resp.prefixBytes,
            ttfbMs = resp.ttfbMs,
            transferMs = resp.transferMs,
            isHttps = resp.isHttps,
            httpsOnly = httpsOnly,
            fastMode = fastMode,
            customUserAgent = customUserAgent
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
        httpsOnly: Boolean,
        fastMode: Boolean = true,
        customUserAgent: String = ""
    ): StreamInspection {
        if (LivePlaylistParser.isAntiLeechPlaceholderUrl(baseUrl)) {
            return StreamInspection(ok = false, ttfbMs = ttfbMs, finalUrl = baseUrl, note = "防盗链试音样片拦截")
        }

        if (isMpegTsPacket(bytes) || isFlvHeader(bytes) || isMp4BoxHeader(bytes)) {
            val measuredKbps = estimateThroughputKbps(bytes.size, transferMs)
            val quality = inferQualityFromHint(channelName, baseUrl, height = 0, bitrateKbps = measuredKbps)
            return StreamInspection(
                ok = true,
                quality = quality,
                bitrateKbps = measuredKbps,
                ttfbMs = ttfbMs,
                isHttps = isHttps,
                finalUrl = baseUrl
            )
        }

        val headText = String(bytes, 0, minOf(bytes.size, 16384), StandardCharsets.UTF_8).trimStart()

        if (headText.startsWith("<!DOCTYPE", ignoreCase = true) ||
            headText.startsWith("<html", ignoreCase = true)
        ) {
            return StreamInspection(ok = false, ttfbMs = ttfbMs, finalUrl = baseUrl, note = "返回网页(非视频流)")
        }

        if (headText.contains("#EXTM3U", ignoreCase = true) || headText.contains("#EXTINF", ignoreCase = true)) {
            if (headText.contains("#EXT-X-STREAM-INF", ignoreCase = true)) {
                val maxBw = BANDWIDTH_REGEX.findAll(headText)
                    .mapNotNull { it.groupValues[1].toLongOrNull() }
                    .maxOrNull() ?: 0L
                val maxHeight = RESOLUTION_REGEX.findAll(headText)
                    .mapNotNull { it.groupValues[2].toIntOrNull() }
                    .maxOrNull() ?: 0

                val subPlaylistUrl = resolveFirstNonCommentUri(baseUrl, headText)
                if (subPlaylistUrl != null) {
                    if (LivePlaylistParser.isAntiLeechPlaceholderUrl(subPlaylistUrl)) {
                        return StreamInspection(ok = false, ttfbMs = ttfbMs, finalUrl = subPlaylistUrl, note = "防盗链试音样片拦截")
                    }
                    val subResp = httpClient.probeStreamPrefix(
                        rawUrl = subPlaylistUrl,
                        maxBytes = 12 * 1024,
                        connectTimeoutMs = if (fastMode) 1800L else 2500L,
                        readTimeoutMs = if (fastMode) 1800L else 2500L,
                        httpsOnly = httpsOnly,
                        customUserAgent = customUserAgent
                    )
                    if (!subResp.ok) {
                        return StreamInspection(ok = false, ttfbMs = ttfbMs, finalUrl = baseUrl, note = "子流不可达(${subResp.error})")
                    }
                    if (LivePlaylistParser.isAntiLeechPlaceholderUrl(subResp.finalUrl)) {
                        return StreamInspection(ok = false, ttfbMs = ttfbMs, finalUrl = subResp.finalUrl, note = "防盗链试音样片拦截")
                    }
                }

                val kbps = if (maxBw > 0) (maxBw / 1000L).toInt() else 2800
                val quality = inferQualityFromHint(channelName, baseUrl, maxHeight, kbps)
                return StreamInspection(
                    ok = true,
                    quality = quality,
                    bitrateKbps = kbps,
                    ttfbMs = ttfbMs,
                    isHttps = isHttps,
                    finalUrl = baseUrl
                )
            }

            if (headText.contains("#EXTINF", ignoreCase = true)) {
                val firstSegUrl = resolveFirstNonCommentUri(baseUrl, headText)
                if (firstSegUrl != null) {
                    if (LivePlaylistParser.isAntiLeechPlaceholderUrl(firstSegUrl)) {
                        return StreamInspection(ok = false, ttfbMs = ttfbMs, finalUrl = firstSegUrl, note = "防盗链试音样片拦截")
                    }
                    val segBytesCap = if (fastMode) 12 * 1024 else 40 * 1024
                    val segResp = httpClient.probeStreamPrefix(
                        rawUrl = firstSegUrl,
                        maxBytes = segBytesCap,
                        connectTimeoutMs = if (fastMode) 1800L else 2600L,
                        readTimeoutMs = if (fastMode) 1900L else 2800L,
                        httpsOnly = httpsOnly,
                        useRangeHeader = fastMode,
                        customUserAgent = customUserAgent
                    )
                    if (!segResp.ok || segResp.prefixBytes.isEmpty()) {
                        return StreamInspection(ok = false, ttfbMs = ttfbMs, finalUrl = baseUrl, note = "切片失效(${segResp.error})")
                    }
                    if (LivePlaylistParser.isAntiLeechPlaceholderUrl(segResp.finalUrl)) {
                        return StreamInspection(ok = false, ttfbMs = ttfbMs, finalUrl = segResp.finalUrl, note = "防盗链试音样片拦截")
                    }
                    val kbps = estimateThroughputKbps(segResp.prefixBytes.size, segResp.transferMs)
                    val quality = inferQualityFromHint(channelName, baseUrl, 0, kbps)
                    return StreamInspection(
                        ok = true,
                        quality = quality,
                        bitrateKbps = kbps,
                        ttfbMs = ttfbMs,
                        isHttps = isHttps,
                        finalUrl = baseUrl
                    )
                }
                return StreamInspection(
                    ok = true,
                    quality = inferQualityFromHint(channelName, baseUrl, 0, 2200),
                    bitrateKbps = 2200,
                    ttfbMs = ttfbMs,
                    isHttps = isHttps,
                    finalUrl = baseUrl
                )
            }
        }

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
                isHttps = isHttps,
                finalUrl = baseUrl
            )
        }

        return StreamInspection(ok = false, ttfbMs = ttfbMs, finalUrl = baseUrl, note = "非有效音视频流")
    }
}
