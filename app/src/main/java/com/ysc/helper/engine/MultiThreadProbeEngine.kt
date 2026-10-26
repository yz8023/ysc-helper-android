package com.ysc.helper.engine

import com.ysc.helper.model.ExportedUrlEntry
import com.ysc.helper.model.ExportedUrlsConfig
import com.ysc.helper.model.PayloadFormat
import com.ysc.helper.model.ProbeSettings
import com.ysc.helper.model.RepoKind
import com.ysc.helper.model.RepoNode
import com.ysc.helper.model.ScanProgress
import com.ysc.helper.model.ScanStage
import com.ysc.helper.model.ScanStatistics
import com.ysc.helper.model.SecurityFlag
import com.ysc.helper.model.SeedLine
import com.ysc.helper.model.SpeedGrade
import com.ysc.helper.network.ProbeHttpClient
import com.ysc.helper.parser.TvBoxPayloadParser
import com.ysc.helper.security.UrlSecurityValidator
import kotlinx.coroutines.CompletableDeferred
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
 * 生产级多线程探测、递归展开与测速引擎：
 *
 * 解决原版 index.html 的核心工程痛点：
 * 1. 全局有界并发控制（Semaphore）：网络令牌仅在 HTTP 下载期间持有，HTTP 返回后立即释放令牌再递归等待子仓，
 *    既彻底消除了 5 * 4^3 = 320 的嵌套并发失控，又在数学上 100% 免疫父子线程死锁！
 * 2. Single-Flight 去重共享（ConcurrentHashMap<String, CompletableDeferred>）：
 *    多个多仓并发引用同一条子仓时，全网仅发起一次真实请求，所有引用方共享真实测速与可用性结果，
 *    不再误报「fail: 重复线路（已分析）」。
 * 3. 单趟智能复用 + 可选多采样中位数测速：
 *    当采样数 samples == 1 时直接复用首轮流式抓取测得的精确 TTFB 与下载速率，消除 100% 重复网络请求！
 *    当 samples > 1 时执行真实 HTTP 200 校验采样并计算中位数耗时。
 * 4. 环路检测（ancestors 路径集合）：自动识别并阻断 A -> B -> A 循环嵌套多仓。
 */
class MultiThreadProbeEngine(
    private val threadPoolManager: ThreadPoolManager,
    private val httpClient: ProbeHttpClient
) {

    data class PipelineOutput(
        val roots: List<RepoNode>,
        val exportedConfig: ExportedUrlsConfig,
        val statistics: ScanStatistics,
        val durationMs: Long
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

        // ==================== 阶段 1：多线程搜集聚合页与合并种子 ====================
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

        val topLevelSeeds = mergedSeeds.values.toList()

        // ==================== 阶段 2：全局有界并发递归探测 + Single-Flight 测速 ====================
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
                // 关键设计：仅在真实网络 I/O 期间持有信号量令牌，绝不在递归展开子仓时占用令牌！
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
                        // 切换到 CPU 专用线程池解析 JSON / 注释 / Base64 / 图片隐写 / AES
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
                            // 若用户配置了多次测速采样（samples > 1），追加轻量真实采样求取中位数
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
                                subEntries = parsed.subEntries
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

            // 环路保护：拦截 A -> B -> A 循环引用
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

            // 单仓线路：直接返回真实测速结果（即使是复用缓存也保留真实可用状态！）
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
                    depth = depth
                )
            }

            // 多仓线路：检查深度上限及多仓重复展开控制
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
                    payloadFormat = res.format,
                    securityFlags = res.securityFlags,
                    depth = depth,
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
                    isSharedRef = true,
                    depth = depth,
                    error = "该多仓已在其他分支展开"
                )
            }

            val validChildrenSeeds = res.subEntries
                .filter { UrlSecurityValidator.validateAndPrepareUrl(it.url, settings.httpsOnly) is UrlSecurityValidator.ValidationResult.Valid }
                .take(settings.maxChildrenPerMulti)

            totalPlanned.addAndGet(validChildrenSeeds.size)
            val nextAncestors = ancestors + normKey

            val childNodes = supervisorScope {
                validChildrenSeeds.map { childSeed ->
                    async(threadPoolManager.probeIoDispatcher) {
                        probeNodeRecursive(childSeed, depth + 1, nextAncestors)
                    }
                }.awaitAll()
            }

            // 修复原版空壳多仓误判可用的 Bug：多仓仅在至少含 1 条可用子线路时才标记为可用
            val anyChildAvailable = childNodes.any { it.available }
            val done = completedNodes.incrementAndGet()
            emitThrottled(ScanStage.PROBING, done, totalPlanned.get(), seed.url)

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
                payloadFormat = res.format,
                securityFlags = res.securityFlags,
                isSharedRef = fromCache,
                depth = depth,
                error = if (anyChildAvailable) "" else "多仓内无可用子线路",
                children = childNodes
            )
        }

        val rootNodes = supervisorScope {
            topLevelSeeds.map { seed ->
                async(threadPoolManager.probeIoDispatcher) {
                    probeNodeRecursive(seed, depth = 0, ancestors = emptySet())
                }
            }.awaitAll()
        }

        // ==================== 阶段 3：CPU 池去重清洗并构建导出配置 ====================
        emitThrottled(ScanStage.EXPORTING, completedNodes.get(), totalPlanned.get(), "正在生成排序后的多仓配置...", force = true)
        val (exportedConfig, statistics) = withContext(threadPoolManager.cpuParseDispatcher) {
            val cfg = buildExportedConfig(rootNodes)
            val stats = ScanStatistics.compute(rootNodes, exportedCount = cfg.urls.size)
            cfg to stats
        }

        val totalDuration = System.currentTimeMillis() - startMs
        emitThrottled(ScanStage.COMPLETED, totalPlanned.get(), totalPlanned.get(), "", force = true)

        return PipelineOutput(
            roots = rootNodes,
            exportedConfig = exportedConfig,
            statistics = statistics,
            durationMs = totalDuration
        )
    }

    /**
     * 收集所有可用的单仓叶子节点，清洗 GitHub 代理前缀并按真实响应延迟升序排列导出
     */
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
