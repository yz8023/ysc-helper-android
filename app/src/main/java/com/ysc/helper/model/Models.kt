package com.ysc.helper.model

import kotlinx.serialization.Serializable

@Serializable
enum class RepoKind(val label: String) {
    SINGLE("单线路"),
    MULTI_STOREHOUSE("多仓(storeHouse)"),
    MULTI_URLS("多仓(urls)"),
    UNKNOWN("未知");

    val isMulti: Boolean
        get() = this == MULTI_STOREHOUSE || this == MULTI_URLS
}

@Serializable
enum class SpeedGrade(val label: String) {
    FAST("快"),
    MEDIUM("中"),
    SLOW("慢"),
    UNAVAILABLE("不可用");

    companion object {
        /**
         * 对齐 V3.0 speedOf() 规范：可用线路的速度只会是 快/中/慢，绝不出现「可用 + 不可用」冲突徽章。
         */
        fun fromLatency(available: Boolean, totalMs: Long?): SpeedGrade {
            if (!available) return UNAVAILABLE
            if (totalMs == null) return SLOW
            return when {
                totalMs < 500L -> FAST
                totalMs < 2000L -> MEDIUM
                else -> SLOW
            }
        }
    }
}

@Serializable
enum class SecurityFlag(val label: String) {
    HTTPS_SAFE("HTTPS加密"),
    CLEARTEXT_HTTP("HTTP明文风险"),
    CLEARTEXT_SPIDER_JAR("明文JAR插件风险")
}

@Serializable
enum class PayloadFormat(val label: String, val badgeNote: String) {
    PLAIN_JSON("标准JSON", ""),
    JSON_RELAXED("带注释JSON", "注释清洗"),
    BASE64_JSON("Base64编码", "Base64解码"),
    IMAGE_STEGO("图片隐写(**)", "图片隐写解码"),
    AES_HEX("AES加密($#)", "AES解密"),
    UNRECOGNIZED("未知格式", "")
}

@Serializable
data class SeedLine(
    val name: String,
    val url: String,
    val isCustom: Boolean = false
)

@Serializable
data class RepoNode(
    val id: String,
    val name: String,
    val url: String,
    val normalizedUrl: String,
    val kind: RepoKind = RepoKind.UNKNOWN,
    val available: Boolean = false,
    val speedGrade: SpeedGrade = SpeedGrade.UNAVAILABLE,
    val ttfbMs: Long? = null,
    val totalMs: Long? = null,
    val sizeKb: Double? = null,
    val speedKbps: Double? = null,
    val siteCount: Int = 0,
    val declaredChildCount: Int = 0,
    val payloadFormat: PayloadFormat = PayloadFormat.UNRECOGNIZED,
    val securityFlags: Set<SecurityFlag> = emptySet(),
    val isSharedRef: Boolean = false,
    val depth: Int = 0,
    val note: String = "",
    val error: String = "",
    val children: List<RepoNode> = emptyList()
) {
    val availableChildCount: Int
        get() = children.count { it.available }
}

/**
 * V3.0 速度优先递归树排序（对应原版 V3.0 cmpSpeed + orderTree）：
 * 可用节点排在前面，同可用性下按响应总耗时 totalMs 升序排列，对所有多仓子树递归生效。
 */
object RepoTreeSorter {
    private val comparator = Comparator<RepoNode> { a, b ->
        if (a.available != b.available) {
            if (a.available) -1 else 1
        } else {
            val ta = a.totalMs ?: Long.MAX_VALUE
            val tb = b.totalMs ?: Long.MAX_VALUE
            ta.compareTo(tb)
        }
    }

    fun orderTree(nodes: List<RepoNode>): List<RepoNode> {
        return nodes
            .map { node ->
                if (node.children.isNotEmpty()) {
                    node.copy(children = orderTree(node.children))
                } else {
                    node
                }
            }
            .sortedWith(comparator)
    }
}

@Serializable
data class ExportedUrlEntry(
    val name: String,
    val url: String
)

@Serializable
data class ExportedUrlsConfig(
    val urls: List<ExportedUrlEntry>
)

@Serializable
data class ScanStatistics(
    val topLevelTotal: Int = 0,
    val totalNodesScanned: Int = 0,
    val availableTotal: Int = 0,
    val availableSingles: Int = 0,
    val availableMultis: Int = 0,
    val exportableUniqueCount: Int = 0,
    val avgLatencyMs: Long? = null,
    val cleartextHttpCount: Int = 0
) {
    companion object {
        fun compute(roots: List<RepoNode>, exportedCount: Int): ScanStatistics {
            var totalNodes = 0
            var availTotal = 0
            var availSingles = 0
            var availMultis = 0
            var latencySum = 0L
            var latencyCount = 0
            var httpRiskCount = 0

            fun dfs(node: RepoNode) {
                totalNodes++
                if (node.available) {
                    availTotal++
                    if (node.kind == RepoKind.SINGLE) availSingles++
                    if (node.kind.isMulti) availMultis++
                    node.totalMs?.let {
                        latencySum += it
                        latencyCount++
                    }
                    if (SecurityFlag.CLEARTEXT_HTTP in node.securityFlags) {
                        httpRiskCount++
                    }
                }
                node.children.forEach(::dfs)
            }
            roots.forEach(::dfs)

            return ScanStatistics(
                topLevelTotal = roots.size,
                totalNodesScanned = totalNodes,
                availableTotal = availTotal,
                availableSingles = availSingles,
                availableMultis = availMultis,
                exportableUniqueCount = exportedCount,
                avgLatencyMs = if (latencyCount > 0) latencySum / latencyCount else null,
                cleartextHttpCount = httpRiskCount
            )
        }
    }
}

/* ==================== V3.0 新增：直播源（IPTV）领域模型 ==================== */

@Serializable
enum class LiveProbeMode(val label: String, val desc: String) {
    FAST_TURBO("极速并发", "边拉边测流水线 + 同源宕机熔断 + 同台3路优选限额"),
    DEEP_FULL("深度全量", "全量候选逐一深度采样实测吞吐码率")
}

@Serializable
data class LiveChannelItem(
    val id: String,
    val name: String,
    val canonicalKey: String,
    val url: String,
    val groupName: String,
    val ok: Boolean = false,
    val quality: String = "",
    val bitrateKbps: Int = 0,
    val ttfbMs: Long = 0L,
    val isHttps: Boolean = false,
    val logoUrl: String = "",
    val note: String = ""
)

@Serializable
data class LiveChannelGroup(
    val name: String,
    val okCount: Int,
    val items: List<LiveChannelItem>
)

@Serializable
data class LiveScanSnapshot(
    val timestamp: Long = 0L,
    val durationMs: Long = 0L,
    val rawCandidateCount: Int = 0,
    val probedCount: Int = 0,
    val availableCount: Int = 0,
    val cctvAvailableCount: Int = 0,
    val listsOk: Int = 0,
    val listsTotal: Int = 0,
    val incompleteCount: Int = 0,
    val skippedSmartCount: Int = 0,
    val groups: List<LiveChannelGroup> = emptyList()
)

@Serializable
enum class HistoryRecordType {
    REPO_SCAN,
    LIVE_SCAN
}

enum class ScanStage(val title: String) {
    IDLE("就绪"),
    SCRAPING("多线程搜集聚合页线路"),
    PROBING("多线程深度解析与并发测速"),
    LIVE_FETCHING("并发拉取直播源订阅列表"),
    LIVE_PROBING("多线程实测频道流可用性与码率"),
    EXPORTING("去重排序与生成配置"),
    COMPLETED("验证完成"),
    CANCELLED("已停止（已保留完成结果）"),
    FAILED("执行失败")
}

data class ScanProgress(
    val stage: ScanStage = ScanStage.IDLE,
    val completed: Int = 0,
    val total: Int = 0,
    val currentUrl: String = "",
    val elapsedMs: Long = 0L
) {
    val fraction: Float
        get() = if (total > 0) (completed.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f

    val percent: Int
        get() = (fraction * 100f).toInt()
}

data class ThreadPoolTelemetry(
    val configuredConcurrency: Int = 16,
    val activeScrapeThreads: Int = 0,
    val activeProbeIoThreads: Int = 0,
    val probePoolSize: Int = 0,
    val activeCpuParseThreads: Int = 0,
    val cpuPoolSize: Int = 0,
    val inFlightHttpCalls: Int = 0,
    val queuedTasks: Int = 0,
    val completedTasks: Long = 0L,
    val singleFlightCacheHits: Int = 0
)

data class ProbeSettings(
    val maxConcurrency: Int = 24,
    val speedSamples: Int = 1,
    val connectTimeoutMs: Long = 4500L,
    val readTimeoutMs: Long = 5500L,
    val maxDepth: Int = 3,
    val maxChildrenPerMulti: Int = 100,
    val httpsOnly: Boolean = false,
    val liveProbeMode: LiveProbeMode = LiveProbeMode.FAST_TURBO,
    val skipUnreachableIpv6: Boolean = true
)

data class LanShareState(
    val running: Boolean = false,
    val ipAddress: String = "",
    val port: Int = 9898,
    val requestCount: Int = 0,
    val error: String = ""
) {
    val vodUrl: String get() = if (ipAddress.isNotBlank()) "http://$ipAddress:$port/vod.json" else ""
    val liveM3uUrl: String get() = if (ipAddress.isNotBlank()) "http://$ipAddress:$port/live.m3u" else ""
    val liveTxtUrl: String get() = if (ipAddress.isNotBlank()) "http://$ipAddress:$port/live.txt" else ""
}

data class FilterState(
    val keyword: String = "",
    val kind: RepoKind? = null,
    val availableOnly: Boolean? = null,
    val speedGrade: SpeedGrade? = null
)
