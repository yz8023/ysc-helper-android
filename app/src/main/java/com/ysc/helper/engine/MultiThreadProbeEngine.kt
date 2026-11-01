package com.ysc.helper.engine

import com.ysc.helper.model.ExportedUrlEntry
import com.ysc.helper.model.ExportedUrlsConfig
import com.ysc.helper.model.PayloadFormat
import com.ysc.helper.model.ProbeSettings
import com.ysc.helper.model.RepoKind
import com.ysc.helper.model.RepoNode
import com.ysc.helper.model.RepoTreeSorter
import com.ysc.helper.model.ScanProgress
import com.ysc.helper.model.ScanStage
import com.ysc.helper.model.ScanStatistics
import com.ysc.helper.model.SecurityFlag
import com.ysc.helper.model.SeedLine
import com.ysc.helper.model.SpeedGrade
import com.ysc.helper.network.ProbeHttpClient
import com.ysc.helper.parser.TvBoxPayloadParser
import com.ysc.helper.security.UrlSecurityValidator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

/**
 * V3.0 生产级多线程探测、递归展开与测速引擎：
 *
 * 新增 V3.0 特性：
 * 1. 中途停止保留已完成结果（Graceful Partial Retention）：点击「停止本次扫描」时，已完成测速的顶层与子仓节点全部保留、排序并生成可用导出配置；
 * 2. 速度优先递归排序（RepoTreeSorter.orderTree）：所有层级均按「可用在前、延迟升序」排列；
 * 3. 协议解码标注（note）与子仓总数标注（declaredChildCount）；
 * 4. 顺带提取单仓内嵌的直播源（lives）订阅链接供直播源模块联动抓取。
 */
class MultiThreadProbeEngine(
    private val threadPoolManager: ThreadPoolManager,
    private val httpClient: ProbeHttpClient
) {

    data class PipelineOutput(
        val roots: List<RepoNode>,
        val exportedConfig: ExportedUrlsConfig,
        val statistics: ScanStatistics,
        val discoveredLiveUrls: List<String>,
        val durationMs: Long,
        val cancelled: Boolean = false
    )

    private data class SingleFlightProbeResult(
        val ok: Boolean,
        val kind: RepoKind = RepoKind.UNKNOWN,
        val format: PayloadFormat = PayloadFormat.UNRECOGNIZED,
        val detectedName: String = "",
        val siteCount: Int = 0,
        val ttfbMs: Long? = null,
        val totalMs: Long? = null,
        val sizeKb: Double? = null,
        val speedKbps: Double? = null,
        val securityFlags: Set<SecurityFlag> = emptySet(),
        val subEntries: List<SeedLine> = emptyList(),
        val liveUrls: List<String> = emptyList(),
        val error: String = ""
    )

    private val nodeIdSeq = AtomicLong(1L)
    private val singleFlightHits = AtomicInteger(0)

    fun currentSingleFlightHits(): Int = singleFlightHits.get()

    suspend fun executeFullScan(
        customSeeds: List<SeedLine>,
        includeBuiltInSeeds: Boolean,
        scrapeAggregators: Boolean,
        settings: ProbeSettings,
        onProgress: (ScanProgress) -> Unit
    ): PipelineOutput {
        val startMs = System.currentTimeMillis()
        singleFlightHits.set(0)
        threadPoolManager.updateConcurrency(settings.maxConcurrency)

        val lastProgressEmitMs = AtomicLong(0L)
        fun emitThrottled(stage: ScanStage, completed: Int, total: Int, currentUrl: String, force: Boolean = false) {
            val now = System.currentTimeMillis()
            val prev = lastProgressEmitMs.get()
            if (force || now - prev >= 75L || completed >= total) {
                lastProgressEmitMs.set(now)
                onProgress(
                    ScanProgress(
                        stage = stage,
                        completed = completed,
                        total = total,
                        currentUrl = currentUrl,
                        elapsedMs = now - startMs
                    )
                )
            }
        }

        val mergedSeeds = LinkedHashMap<String, SeedLine>()
        fun addSeed(seed: SeedLine) {
            val valid = UrlSecurityValidator.validateAndPrepareUrl(seed.url, httpsOnly = settings.httpsOnly)
            if (valid is UrlSecurityValidator.ValidationResult.Valid) {
                mergedSeeds.putIfAbsent(valid.normalizedKey, seed)
            }
        }

        customSeeds.forEach(::addSeed)
        if (includeBuiltInSeeds) {
            SourceSeedProvider.DEFAULT_BASE_LINES.forEach(::addSeed)
        }

        val discoveredLivesSet = ConcurrentHashMap.newKeySet<String>()
        val partialCompletedRoots = ConcurrentHashMap<Int, RepoNode>()
        var wasCancelled = false

        try {
            // ==================== 阶段 1：多线程搜集聚合页 ====================
            if (scrapeAggregators) {
                val pages = SourceSeedProvider.DEFAULT_AGGREGATOR_PAGES
                val scrapeDone = AtomicInteger(0)
                val scrapeSemaphore = Semaphore(8)
                emitThrottled(ScanStage.SCRAPING, 0, pages.size, "启动聚合爬虫线程池...", force = true)

                val discoveredLists = supervisorScope {
                    pages.map { pageUrl ->
                        async(threadPoolManager.scrapeDispatcher) {
                            currentCoroutineContext().ensureActive()
                            val extracted = scrapeSemaphore.withPermit {
                                val resp = httpClient.fetch(
                                    rawUrl = pageUrl,
                                    connectTimeoutMs = 4000L,
                                    readTimeoutMs = 5000L,
                                    httpsOnly = settings.httpsOnly
                                )
                                if (resp.ok && resp.bodyBytes.isNotEmpty()) {
                                    withContext(threadPoolManager.cpuParseDispatcher) {
                                        val html = String(resp.bodyBytes, StandardCharsets.UTF_8)
                                        HtmlUrlExtractor.extractCandidateUrls(html)
                                    }
                                } else {
                                    emptyList()
                                }
                            }
                            val done = scrapeDone.incrementAndGet()
                            emitThrottled(ScanStage.SCRAPING, done, pages.size, pageUrl)
                            extracted
                        }
                    }.awaitAll()
                }

                discoveredLists.flatten().forEach { url ->
                    addSeed(SeedLine(name = "", url = url))
                }
            }

            // ==================== 阶段 2：全局有界并发递归探测 ====================
            val topLevelSeeds = mergedSeeds.values.toList()
            val globalHttpSemaphore = Semaphore(settings.maxConcurrency)
            val singleFlightMap = ConcurrentHashMap<String, CompletableDeferred<SingleFlightProbeResult>>()
            val expandedMultiUrls = ConcurrentHashMap.newKeySet<String>()

            val totalPlanned = AtomicInteger(topLevelSeeds.size)
            val completedNodes = AtomicInteger(0)

            emitThrottled(ScanStage.PROBING, 0, totalPlanned.get(), "分配多线程探测任务...", force = true)

            suspend fun fetchAndVerifyOnce(
                rawUrl: String,
                normalizedKey: String
            ): Pair<SingleFlightProbeResult, Boolean> {
                val newDeferred = CompletableDeferred<SingleFlightProbeResult>()
                val existing = singleFlightMap.putIfAbsent(normalizedKey, newDeferred)
                if (existing != null) {
                    singleFlightHits.incrementAndGet()
                    return existing.await() to true
                }

                try {
                    val probeResult = globalHttpSemaphore.withPermit {
                        currentCoroutineContext().ensureActive()
                        val first = httpClient.fetch(
                            rawUrl = rawUrl,
                            connectTimeoutMs = settings.connectTimeoutMs,
                            readTimeoutMs = settings.readTimeoutMs,
                            httpsOnly = settings.httpsOnly
                        )

                        if (!first.ok) {
                            SingleFlightProbeResult(
                                ok = false,
                                ttfbMs = first.ttfbMs,
                                totalMs = first.totalMs,
                                error = first.error.ifBlank { "请求失败" }
                            )
                        } else {
                            val parsed = withContext(threadPoolManager.cpuParseDispatcher) {
                                TvBoxPayloadParser.parsePayload(first.bodyBytes)
                            }

                            if (parsed == null) {
                                SingleFlightProbeResult(
                                    ok = false,
                                    ttfbMs = first.ttfbMs,
                                    totalMs = first.totalMs,
                                    sizeKb = first.sizeKb,
                                    error = "响应不是有效的影视仓配置(JSON/加密/隐写)"
                                )
                            } else if (parsed.kind == RepoKind.UNKNOWN) {
                                SingleFlightProbeResult(
                                    ok = false,
                                    kind = RepoKind.UNKNOWN,
                                    format = parsed.format,
                                    ttfbMs = first.ttfbMs,
                                    totalMs = first.totalMs,
                                    sizeKb = first.sizeKb,
                                    error = "配置结构不可识别(非单仓/多仓)"
                                )
                            } else {
                                parsed.liveUrls.forEach(discoveredLivesSet::add)

                                val ttfbSamples = mutableListOf<Long>()
                                val totalSamples = mutableListOf<Long>()
                                first.ttfbMs?.let(ttfbSamples::add)
                                first.totalMs?.let(totalSamples::add)

                                val extraSamples = (settings.speedSamples - 1).coerceIn(0, 4)
                                repeat(extraSamples) {
                                    currentCoroutineContext().ensureActive()
                                    val sampleResp = httpClient.fetch(
                                        rawUrl = rawUrl,
                                        connectTimeoutMs = settings.connectTimeoutMs,
                                        readTimeoutMs = settings.readTimeoutMs,
                                        httpsOnly = settings.httpsOnly
                                    )
                                    if (sampleResp.ok) {
                                        sampleResp.ttfbMs?.let(ttfbSamples::add)
                                        sampleResp.totalMs?.let(totalSamples::add)
                                    }
                                }

                                val medTtfb = medianLong(ttfbSamples)
                                val medTotal = medianLong(totalSamples)
                                val sizeKb = first.sizeKb ?: 0.0
                                val speedKbps = if (medTtfb != null && medTotal != null && sizeKb > 0.0) {
                                    sizeKb / max(medTotal - medTtfb, 1L).toDouble() * 1000.0
                                } else null

                                val flags = buildSet {
                                    if (first.isHttps) add(SecurityFlag.HTTPS_SAFE) else add(SecurityFlag.CLEARTEXT_HTTP)
                                    if (parsed.hasCleartextSpiderJar) add(SecurityFlag.CLEARTEXT_SPIDER_JAR)
                                }

                                SingleFlightProbeResult(
                                    ok = true,
                                    kind = parsed.kind,
                                    format = parsed.format,
                                    detectedName = parsed.name,
                                    siteCount = parsed.siteCount,
                                    ttfbMs = medTtfb,
                                    totalMs = medTotal,
                                    sizeKb = first.sizeKb,
                                    speedKbps = speedKbps,
                                    securityFlags = flags,
                                    subEntries = parsed.subEntries,
                                    liveUrls = parsed.liveUrls
                                )
                            }
                        }
                    }
                    newDeferred.complete(probeResult)
                    return probeResult to false
                } catch (t: Throwable) {
                    newDeferred.completeExceptionally(t)
                    throw t
                }
            }

            suspend fun probeNodeRecursive(
                seed: SeedLine,
                depth: Int,
                ancestors: Set<String>
            ): RepoNode {
                currentCoroutineContext().ensureActive()
                val nodeId = "node-${nodeIdSeq.getAndIncrement()}"
                val validation = UrlSecurityValidator.validateAndPrepareUrl(seed.url, httpsOnly = settings.httpsOnly)
                if (validation is UrlSecurityValidator.ValidationResult.Invalid) {
                    val done = completedNodes.incrementAndGet()
                    emitThrottled(ScanStage.PROBING, done, totalPlanned.get(), seed.url)
                    return RepoNode(
                        id = nodeId,
                        name = seed.name,
                        url = seed.url,
                        normalizedUrl = seed.url.trim(),
                        depth = depth,
                        available = false,
                        error = validation.reason
                    )
                }

                val valid = validation as UrlSecurityValidator.ValidationResult.Valid
                val normKey = valid.normalizedKey

                if (normKey in ancestors) {
                    val done = completedNodes.incrementAndGet()
                    emitThrottled(ScanStage.PROBING, done, totalPlanned.get(), seed.url)
                    return RepoNode(
                        id = nodeId,
                        name = seed.name,
                        url = seed.url,
                        normalizedUrl = normKey,
                        depth = depth,
                        available = false,
                        error = "检测到多仓循环引用，已自动断环"
                    )
                }

                val (res, fromCache) = fetchAndVerifyOnce(seed.url, normKey)
                val resolvedName = seed.name.ifBlank { res.detectedName }

                if (!res.ok) {
                    val done = completedNodes.incrementAndGet()
                    emitThrottled(ScanStage.PROBING, done, totalPlanned.get(), seed.url)
                    return RepoNode(
                        id = nodeId,
                        name = resolvedName,
                        url = seed.url,
                        normalizedUrl = normKey,
                        kind = res.kind,
                        available = false,
                        speedGrade = SpeedGrade.UNAVAILABLE,
                        ttfbMs = res.ttfbMs,
                        totalMs = res.totalMs,
                        sizeKb = res.sizeKb,
                        payloadFormat = res.format,
                        isSharedRef = fromCache,
                        depth = depth,
                        error = res.error
                    )
                }

                if (res.kind == RepoKind.SINGLE) {
                    val done = completedNodes.incrementAndGet()
                    emitThrottled(ScanStage.PROBING, done, totalPlanned.get(), seed.url)
                    return RepoNode(
                        id = nodeId,
                        name = resolvedName,
                        url = seed.url,
                        normalizedUrl = normKey,
                        kind = RepoKind.SINGLE,
                        available = true,
                        speedGrade = SpeedGrade.fromLatency(true, res.totalMs),
                        ttfbMs = res.ttfbMs,
                        totalMs = res.totalMs,
                        sizeKb = res.sizeKb,
                        speedKbps = res.speedKbps,
                        siteCount = res.siteCount,
                        payloadFormat = res.format,
                        securityFlags = res.securityFlags,
                        isSharedRef = fromCache,
                        depth = depth,
                        note = res.format.badgeNote
                    )
                }

                if (depth >= settings.maxDepth) {
                    val done = completedNodes.incrementAndGet()
                    emitThrottled(ScanStage.PROBING, done, totalPlanned.get(), seed.url)
                    return RepoNode(
                        id = nodeId,
                        name = resolvedName,
                        url = seed.url,
                        normalizedUrl = normKey,
                        kind = res.kind,
                        available = false,
                        ttfbMs = res.ttfbMs,
                        totalMs = res.totalMs,
                        declaredChildCount = res.subEntries.size,
                        payloadFormat = res.format,
                        securityFlags = res.securityFlags,
                        depth = depth,
                        note = res.format.badgeNote,
                        error = "超过最大嵌套深度(${settings.maxDepth})"
                    )
                }

                if (!expandedMultiUrls.add(normKey)) {
                    val done = completedNodes.incrementAndGet()
                    emitThrottled(ScanStage.PROBING, done, totalPlanned.get(), seed.url)
                    return RepoNode(
                        id = nodeId,
                        name = resolvedName,
                        url = seed.url,
                        normalizedUrl = normKey,
                        kind = res.kind,
                        available = false,
                        declaredChildCount = res.subEntries.size,
                        isSharedRef = true,
                        depth = depth,
                        error = "该多仓已在其他分支展开"
                    )
                }

                val allValidSeeds = res.subEntries
                    .filter { UrlSecurityValidator.validateAndPrepareUrl(it.url, settings.httpsOnly) is UrlSecurityValidator.ValidationResult.Valid }
                val truncated = allValidSeeds.size > settings.maxChildrenPerMulti
                val validChildrenSeeds = allValidSeeds.take(settings.maxChildrenPerMulti)

                totalPlanned.addAndGet(validChildrenSeeds.size)
                val nextAncestors = ancestors + normKey
                val completedChildrenMap = ConcurrentHashMap<Int, RepoNode>()

                try {
                    supervisorScope {
                        validChildrenSeeds.mapIndexed { idx, childSeed ->
                            async(threadPoolManager.probeIoDispatcher) {
                                val childNode = probeNodeRecursive(childSeed, depth + 1, nextAncestors)
                                completedChildrenMap[idx] = childNode
                                childNode
                            }
                        }.awaitAll()
                    }
                } catch (ce: CancellationException) {
                    // 子仓中途取消时，保留已完成测速的子仓并向上组装父多仓
                    val partialChildren = completedChildrenMap.entries.sortedBy { it.key }.map { it.value }
                    if (partialChildren.isNotEmpty()) {
                        val anyOk = partialChildren.any { it.available }
                        return RepoNode(
                            id = nodeId,
                            name = resolvedName,
                            url = seed.url,
                            normalizedUrl = normKey,
                            kind = res.kind,
                            available = anyOk,
                            speedGrade = SpeedGrade.fromLatency(anyOk, res.totalMs),
                            ttfbMs = res.ttfbMs,
                            totalMs = res.totalMs,
                            sizeKb = res.sizeKb,
                            speedKbps = res.speedKbps,
                            declaredChildCount = res.subEntries.size,
                            payloadFormat = res.format,
                            securityFlags = res.securityFlags,
                            depth = depth,
                            note = res.format.badgeNote,
                            error = "已中途停止（完成 ${partialChildren.size}/${validChildrenSeeds.size} 子仓）",
                            children = partialChildren
                        )
                    }
                    throw ce
                }

                val childNodes = completedChildrenMap.entries.sortedBy { it.key }.map { it.value }
                val anyChildAvailable = childNodes.any { it.available }
                val done = completedNodes.incrementAndGet()
                emitThrottled(ScanStage.PROBING, done, totalPlanned.get(), seed.url)

                val multiWarn = when {
                    !anyChildAvailable -> "多仓内无可用子线路"
                    truncated -> "子仓过多，已截取前 ${settings.maxChildrenPerMulti}/${allValidSeeds.size} 条验证"
                    else -> ""
                }

                return RepoNode(
                    id = nodeId,
                    name = resolvedName,
                    url = seed.url,
                    normalizedUrl = normKey,
                    kind = res.kind,
                    available = anyChildAvailable,
                    speedGrade = SpeedGrade.fromLatency(anyChildAvailable, res.totalMs),
                    ttfbMs = res.ttfbMs,
                    totalMs = res.totalMs,
                    sizeKb = res.sizeKb,
                    speedKbps = res.speedKbps,
                    declaredChildCount = res.subEntries.size,
                    payloadFormat = res.format,
                    securityFlags = res.securityFlags,
                    isSharedRef = fromCache,
                    depth = depth,
                    note = res.format.badgeNote,
                    error = multiWarn,
                    children = childNodes
                )
            }

            supervisorScope {
                topLevelSeeds.mapIndexed { idx, seed ->
                    async(threadPoolManager.probeIoDispatcher) {
                        val rootNode = probeNodeRecursive(seed, depth = 0, ancestors = emptySet())
                        partialCompletedRoots[idx] = rootNode
                        rootNode
                    }
                }.awaitAll()
            }
        } catch (_: CancellationException) {
            wasCancelled = true
            httpClient.cancelAllCalls()
        }

        // ==================== 阶段 3：NonCancellable 保护下保留已完成结果、排序并导出 ====================
        return withContext(NonCancellable + threadPoolManager.cpuParseDispatcher) {
            val rawRoots = partialCompletedRoots.entries.sortedBy { it.key }.map { it.value }
            val orderedRoots = RepoTreeSorter.orderTree(rawRoots)
            val cfg = buildExportedConfig(orderedRoots)
            val stats = ScanStatistics.compute(orderedRoots, exportedCount = cfg.urls.size)
            val totalDuration = System.currentTimeMillis() - startMs

            emitThrottled(
                stage = if (wasCancelled) ScanStage.CANCELLED else ScanStage.COMPLETED,
                completed = orderedRoots.size,
                total = orderedRoots.size.coerceAtLeast(1),
                currentUrl = "",
                force = true
            )

            PipelineOutput(
                roots = orderedRoots,
                exportedConfig = cfg,
                statistics = stats,
                discoveredLiveUrls = discoveredLivesSet.toList(),
                durationMs = totalDuration,
                cancelled = wasCancelled
            )
        }
    }

    fun buildExportedConfig(roots: List<RepoNode>): ExportedUrlsConfig {
        data class Candidate(val latencyMs: Long, val name: String, val cleanedUrl: String)

        val seenNorm = HashSet<String>()
        val candidates = ArrayList<Candidate>()

        fun collectLeaves(node: RepoNode) {
            if (node.kind.isMulti) {
                node.children.forEach(::collectLeaves)
            } else if (node.available && node.kind == RepoKind.SINGLE) {
                val cleaned = UrlSecurityValidator.cleanSourceUrl(node.url)
                val norm = UrlSecurityValidator.normalizeUrl(cleaned)
                if (norm.isNotBlank() && seenNorm.add(norm)) {
                    candidates.add(
                        Candidate(
                            latencyMs = node.totalMs ?: Long.MAX_VALUE,
                            name = node.name.ifBlank { cleaned },
                            cleanedUrl = cleaned
                        )
                    )
                }
            }
        }

        roots.forEach(::collectLeaves)
        candidates.sortBy { it.latencyMs }

        return ExportedUrlsConfig(
            urls = candidates.map { ExportedUrlEntry(name = it.name, url = it.cleanedUrl) }
        )
    }

    private fun medianLong(values: List<Long>): Long? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2L
    }
}
