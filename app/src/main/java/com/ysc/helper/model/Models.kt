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
         * 修复原版 index.html L336-342 的逻辑矛盾：
         * 只要节点 available == true，即使高延迟也分级为 SLOW（慢），绝不出现「可用 + 不可用」双重冲突徽章。
         */
        fun fromLatency(available: Boolean, totalMs: Long?): SpeedGrade {
            if (!available || totalMs == null) return UNAVAILABLE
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
enum class PayloadFormat(val label: String) {
    PLAIN_JSON("标准JSON"),
    JSON_RELAXED("带注释JSON"),
    BASE64_JSON("Base64编码"),
    IMAGE_STEGO("图片隐写(**)"),
    AES_HEX("AES加密($#)"),
    UNRECOGNIZED("未知格式")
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
    val payloadFormat: PayloadFormat = PayloadFormat.UNRECOGNIZED,
    val securityFlags: Set<SecurityFlag> = emptySet(),
    val isSharedRef: Boolean = false,
    val depth: Int = 0,
    val error: String = "",
    val children: List<RepoNode> = emptyList()
) {
    val availableChildCount: Int
        get() = children.count { it.available }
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
        /**
         * 单次深度优先遍历完成全部指标聚合（消除原版 stats() 重复遍历 4 次数组的冗余开销）
         */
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

enum class ScanStage(val title: String) {
    IDLE("就绪"),
    SCRAPING("多线程搜集聚合页线路"),
    PROBING("多线程深度解析与并发测速"),
    EXPORTING("去重清洗与生成配置"),
    COMPLETED("验证完成"),
    CANCELLED("已取消"),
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
    val maxConcurrency: Int = 16,
    val speedSamples: Int = 1,
    val connectTimeoutMs: Long = 4500L,
    val readTimeoutMs: Long = 5500L,
    val maxDepth: Int = 3,
    val maxChildrenPerMulti: Int = 100,
    val httpsOnly: Boolean = false
)

data class FilterState(
    val keyword: String = "",
    val kind: RepoKind? = null,
    val availableOnly: Boolean? = null,
    val speedGrade: SpeedGrade? = null
)
