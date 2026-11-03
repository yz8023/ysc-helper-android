package com.ysc.helper.model

import com.ysc.helper.security.UrlSecurityValidator
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.URI
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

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

/**
 * Biecuile（别催了 / langhuan）播放器影视源导入参数模型（文件后缀 .bcl）
 */
@Serializable
data class BiecuileSourceEntry(
    val id: String,
    val type: String = "tvbox",
    val name: String,
    val url: String,
    val username: String = "",
    val password: String = "",
    val token: String = "",
    val userId: String = "",
    val latencyMs: Int = 0,
    val movieCount: Int = 0,
    val showCount: Int = 0,
    val checkedAt: Long = 0L,
    val homeSite: String = "",
    val icon: String = ""
)

@Serializable
data class BiecuileExportConfig(
    val app: String = "langhuan",
    val version: Int = 1,
    val sources: List<BiecuileSourceEntry>,
    val exportedAt: String
)

/**
 * Biecuile (.bcl) 导出构建器：
 * 严格对齐 {"app":"langhuan","version":1,"sources":[...],"exportedAt":"yyyy-MM-dd'T'HH:mm:ss.SSSSSS"} 结构，
 * 自动注入实测延迟 latencyMs、站点规模 movieCount、16位微秒级唯一 id、checkedAt 毫秒戳与主机名回退名称。
 */
object BiecuileExporter {
    private val exportedAtFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSS", Locale.US)

    @OptIn(ExperimentalSerializationApi::class)
    private val bclJson = Json {
        prettyPrint = true
        prettyPrintIndent = " "
        encodeDefaults = true
    }

    fun resolveDisplayName(rawName: String, cleanedUrl: String): String {
        val trimmed = rawName.trim()
        if (trimmed.isNotEmpty() &&
            !trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return trimmed
        }
        val host = runCatching { URI(cleanedUrl).host }.getOrNull()?.trim().orEmpty()
        return host.ifEmpty { cleanedUrl }
    }

    fun buildConfig(
        roots: List<RepoNode>,
        fallbackExported: ExportedUrlsConfig? = null,
        nowEpochMs: Long = System.currentTimeMillis(),
        nanoOffset: Int = ((System.nanoTime() / 1_000L) % 1_000L).let { if (it < 0) (-it).toInt() else it.toInt() }
    ): BiecuileExportConfig {
        data class Candidate(
            val sortLatency: Long,
            val actualLatencyMs: Int,
            val siteCount: Int,
            val name: String,
            val url: String
        )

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
                            sortLatency = node.totalMs ?: Long.MAX_VALUE,
                            actualLatencyMs = (node.totalMs ?: 0L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
                            siteCount = node.siteCount.coerceAtLeast(0),
                            name = resolveDisplayName(node.name, cleaned),
                            url = cleaned
                        )
                    )
                }
            }
        }

        roots.forEach(::collectLeaves)

        if (candidates.isEmpty() && fallbackExported != null) {
            fallbackExported.urls.forEachIndexed { idx, entry ->
                val cleaned = UrlSecurityValidator.cleanSourceUrl(entry.url)
                val norm = UrlSecurityValidator.normalizeUrl(cleaned)
                if (norm.isNotBlank() && seenNorm.add(norm)) {
                    candidates.add(
                        Candidate(
                            sortLatency = idx.toLong(),
                            actualLatencyMs = 0,
                            siteCount = 0,
                            name = resolveDisplayName(entry.name, cleaned),
                            url = cleaned
                        )
                    )
                }
            }
        }

        candidates.sortBy { it.sortLatency }

        val baseMicros = nowEpochMs * 1_000L + nanoOffset.coerceIn(0, 999)
        val localDt = LocalDateTime.ofInstant(
            Instant.ofEpochMilli(nowEpochMs).plusNanos(nanoOffset.coerceIn(0, 999) * 1_000L),
            ZoneId.systemDefault()
        )
        val exportedAtStr = localDt.format(exportedAtFormatter)

        val sourceEntries = candidates.mapIndexed { index, item ->
            BiecuileSourceEntry(
                id = (baseMicros + index).toString(),
                type = "tvbox",
                name = item.name,
                url = item.url,
                username = "",
                password = "",
                token = "",
                userId = "",
                latencyMs = item.actualLatencyMs,
                movieCount = item.siteCount,
                showCount = 0,
                checkedAt = nowEpochMs,
                homeSite = "",
                icon = ""
            )
        }

        return BiecuileExportConfig(
            app = "langhuan",
            version = 1,
            sources = sourceEntries,
            exportedAt = exportedAtStr
        )
    }

    fun formatBclJson(
        roots: List<RepoNode>,
        fallbackExported: ExportedUrlsConfig? = null,
        nowEpochMs: Long = System.currentTimeMillis()
    ): String? {
        val cfg = buildConfig(roots = roots, fallbackExported = fallbackExported, nowEpochMs = nowEpochMs)
        if (cfg.sources.isEmpty()) return null
        return bclJson.encodeToString(cfg)
    }
}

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
    val note: String = "",
    val userAgent: String = "",
    val referer: String = "",
    val cencKeyHex: String = ""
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

@Serializable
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
    private val effectiveHost: String
        get() = ipAddress.ifBlank { "127.0.0.1" }

    /** 同手机影视仓/TVBox 一键直连地址（走 127.0.0.1 回环，移动流量下无需 Wi-Fi 亦可使用） */
    val loopbackAllInOneMultiUrl: String get() = "http://127.0.0.1:$port/ysc_duo.json"
    val loopbackDirectSingleUrl: String get() = "http://127.0.0.1:$port/ysc_direct.json"

    /** 局域网电视/盒子订阅地址（同一路由器 Wi-Fi / 有线网使用） */
    val lanAllInOneMultiUrl: String get() = "http://$effectiveHost:$port/ysc_duo.json"
    val lanDirectSingleUrl: String get() = "http://$effectiveHost:$port/ysc_direct.json"

    val vodUrl: String get() = "http://$effectiveHost:$port/vod.json"
    val vodBclUrl: String get() = "http://$effectiveHost:$port/vod.bcl"
    val localPackZipUrl: String get() = "http://$effectiveHost:$port/localpack.zip"
    val liveM3uUrl: String get() = "http://$effectiveHost:$port/live.m3u"
    val liveTxtUrl: String get() = "http://$effectiveHost:$port/live.txt"
    val duanjuJsonUrl: String get() = "http://$effectiveHost:$port/duanju.json"
    val duanjuBclUrl: String get() = "http://$effectiveHost:$port/duanju.bcl"
    val comicYiciyuanUrl: String get() = "http://$effectiveHost:$port/comic_yiciyuan.json"
    val comicLegadoUrl: String get() = "http://$effectiveHost:$port/comic_legado.json"
    val novelLegadoUrl: String get() = "http://$effectiveHost:$port/novel_legado.json"
    val musicLxUrl: String get() = "http://$effectiveHost:$port/music_lx.json"
    val tingshuUrl: String get() = "http://$effectiveHost:$port/tingshu.json"
    val danmuUrl: String get() = "http://$effectiveHost:$port/danmu.json"
    val tingshuJsonUrl: String get() = tingshuUrl
    val danmuJsonUrl: String get() = danmuUrl
}

data class FilterState(
    val keyword: String = "",
    val kind: RepoKind? = null,
    val availableOnly: Boolean? = null,
    val speedGrade: SpeedGrade? = null
)

/* ==================== V4.0 新增：离线本地包 / 漫画源 / 短剧漫剧源 领域模型 ==================== */

data class LocalPackProgress(
    val running: Boolean = false,
    val stageText: String = "",
    val completed: Int = 0,
    val total: Int = 0,
    val lastSummary: String = ""
)

@Serializable
enum class ComicSourceOrigin(val label: String) {
    YICIYUAN("异次元图源"),
    LEGADO("开源阅读漫画")
}

@Serializable
data class ComicSourceItem(
    val id: String,
    val name: String,
    val group: String = "漫画",
    val url: String,
    val normalizedUrl: String,
    val origin: ComicSourceOrigin = ComicSourceOrigin.YICIYUAN,
    val available: Boolean = false,
    val latencyMs: Long = 0L,
    val httpUserAgent: String = "",
    val searchUrlRule: String = "",
    val rawJsonText: String = "",
    val errorNote: String = ""
)

@Serializable
data class ComicScanSnapshot(
    val timestamp: Long = 0L,
    val durationMs: Long = 0L,
    val totalDiscovered: Int = 0,
    val availableCount: Int = 0,
    val filteredAdultCount: Int = 0,
    val items: List<ComicSourceItem> = emptyList()
)

@Serializable
data class DramaProviderHealth(
    val providerId: String,
    val name: String,
    val tag: String,
    val available: Boolean = false,
    val latencyMs: Long = 0L,
    val sampleCount: Int = 0,
    val note: String = ""
)

@Serializable
data class DramaItem(
    val id: String,
    val providerId: String,
    val providerName: String,
    val sourceId: String,
    val title: String,
    val coverUrl: String = "",
    val category: String = "短剧",
    val episodeCount: Int = 0,
    val remark: String = "",
    val intro: String = ""
)

@Serializable
data class DramaEpisode(
    val index: Int,
    val title: String,
    val playTokenOrUrl: String,
    val referer: String = "",
    val userAgent: String = "",
    val cencKeyHex: String = ""
)

@Serializable
data class DramaExportRepoItem(
    val name: String,
    val url: String,
    val available: Boolean = false,
    val latencyMs: Long = 0L,
    val siteCount: Int = 0,
    val note: String = ""
)

@Serializable
data class DramaWatchRecord(
    val drama: DramaItem,
    val lastEpisodeIndex: Int,
    val lastEpisodeTitle: String,
    val lastPositionMs: Long = 0L,
    val updatedAtMs: Long = 0L
)

data class DramaPlaybackSession(
    val drama: DramaItem,
    val episodes: List<DramaEpisode>,
    val currentEpisode: DramaEpisode,
    val resolvedStreamUrl: String,
    val referer: String = "",
    val userAgent: String = "",
    val resumePositionMs: Long = 0L,
    val switchingEpisode: Boolean = false
)

data class DramaHubState(
    val probing: Boolean = false,
    val loadingCatalog: Boolean = false,
    val loadingDetail: Boolean = false,
    val resolvingPlay: Boolean = false,
    val selectedCategory: String = "漫剧",
    val selectedProviderFilter: String = "all",
    val searchKeyword: String = "",
    val providers: List<DramaProviderHealth> = emptyList(),
    val exportRepos: List<DramaExportRepoItem> = emptyList(),
    val dramas: List<DramaItem> = emptyList(),
    val favorites: List<DramaItem> = emptyList(),
    val watchHistory: List<DramaWatchRecord> = emptyList(),
    val selectedDrama: DramaItem? = null,
    val episodes: List<DramaEpisode> = emptyList(),
    val statusNote: String = ""
)

/* ==================== V5.0 新增：内置漫画阅读器 / 小说源与整本下载 / 听书与音乐 / 弹幕 / 全局统一收藏 ==================== */

enum class SourceHubSubTab(val title: String) {
    VOD("影视源"),
    LIVE("直播源"),
    COMIC("漫画源"),
    NOVEL("小说源"),
    AUDIO_MUSIC("音乐/听书源"),
    WUDAOZHE_DANMU("悟道者/弹幕")
}

enum class WatchListenSubTab(val title: String) {
    DRAMA_VOD("漫短剧与影视"),
    AUDIOBOOK("在线听书"),
    MUSIC("在线音乐")
}

enum class ReadHubSubTab(val title: String) {
    COMIC_READER("看漫画"),
    NOVEL_READER("读小说·整本下载")
}

enum class MeSubTab(val title: String) {
    GLOBAL_FAVORITES("整体收藏"),
    OFFLINE_SHELF("离线书架"),
    SCAN_HISTORY("扫描历史"),
    SETTINGS_LOGS("并发与日志")
}

/* ---------- 1. 内置漫画阅读器模型 ---------- */

@Serializable
data class ComicBookItem(
    val id: String,
    val providerId: String,
    val providerName: String,
    val sourceComicId: String,
    val title: String,
    val author: String = "",
    val coverUrl: String = "",
    val coverReferer: String = "",
    val tags: String = "",
    val intro: String = "",
    val detailUrl: String = ""
)

@Serializable
data class ComicChapterItem(
    val index: Int,
    val chapterId: String,
    val title: String,
    val chapterUrl: String = ""
)

data class ComicPageSet(
    val imageUrls: List<String>,
    val referer: String = "",
    val userAgent: String = ""
)

data class ComicLoadedChapterBlock(
    val chapter: ComicChapterItem,
    val pageSet: ComicPageSet
)

data class ComicReaderSession(
    val comic: ComicBookItem,
    val chapters: List<ComicChapterItem>,
    val currentChapter: ComicChapterItem,
    val pageSet: ComicPageSet = ComicPageSet(emptyList()),
    val loadedBlocks: List<ComicLoadedChapterBlock> = emptyList(),
    val preloadingNext: Boolean = false,
    val loading: Boolean = false,
    val error: String = ""
)

/* ---------- 2. 小说源抓取 + 小说搜读 + 多线程整本下载 + 广告检测模型 ---------- */

@Serializable
data class NovelSourceItem(
    val id: String,
    val name: String,
    val group: String = "小说",
    val url: String,
    val normalizedUrl: String,
    val available: Boolean = false,
    val latencyMs: Long = 0L,
    val isAdultGroup: Boolean = false,
    val searchUrlRule: String = "",
    val rawJsonText: String = "",
    val errorNote: String = ""
)

@Serializable
data class NovelScanSnapshot(
    val timestamp: Long = 0L,
    val durationMs: Long = 0L,
    val totalDiscovered: Int = 0,
    val availableCount: Int = 0,
    val filteredAdultCount: Int = 0,
    val adultGroupCount: Int = 0,
    val items: List<NovelSourceItem> = emptyList()
)

data class ReadableSourceOption(
    val providerId: String,
    val name: String,
    val group: String = "",
    val isBuiltIn: Boolean = false,
    val isAdult: Boolean = false,
    val latencyMs: Long = 0L
)

/**
 * V5.1.1 按源动态解析的专属分类项（上排选源，下排展示该源自身定义的分类/榜单或搜索回退分组）
 */
data class SourceCategoryOption(
    val id: String,
    val label: String,
    val urlTemplate: String = "",
    val isSearchFallback: Boolean = false,
    val isAccent: Boolean = false
)

@Serializable
data class NovelBookItem(
    val id: String,
    val providerId: String,
    val providerName: String,
    val sourceBookId: String,
    val title: String,
    val author: String = "",
    val coverUrl: String = "",
    val category: String = "小说",
    val wordCountText: String = "",
    val intro: String = "",
    val latestChapter: String = "",
    val isAdult: Boolean = false
)

@Serializable
data class NovelChapterItem(
    val index: Int,
    val chapterId: String,
    val title: String,
    val chapterUrl: String = ""
)

@Serializable
data class OfflineNovelRecord(
    val book: NovelBookItem,
    val fileName: String,
    val chapterCount: Int,
    val totalChars: Long,
    val savedAtMs: Long
)

data class NovelDownloadProgress(
    val running: Boolean = false,
    val bookId: String = "",
    val bookTitle: String = "",
    val completedChapters: Int = 0,
    val totalChapters: Int = 0,
    val statusText: String = "",
    val error: String = ""
) {
    val fraction: Float
        get() = if (totalChapters > 0) (completedChapters.toFloat() / totalChapters.toFloat()).coerceIn(0f, 1f) else 0f
}

@Serializable
data class NovelExactProgress(
    val chapterIndex: Int = 0,
    val chapterTitle: String = "",
    val charOffset: Int = 0,
    val pageIndex: Int = 0,
    val scrollItemIndex: Int = 0,
    val scrollItemOffset: Int = 0,
    val updatedAtMs: Long = 0L
)

data class NovelLoadedChapterBlock(
    val chapter: NovelChapterItem,
    val contentText: String,
    val fromOfflineCache: Boolean = false
)

data class NovelReaderSession(
    val book: NovelBookItem,
    val chapters: List<NovelChapterItem>,
    val currentChapter: NovelChapterItem,
    val contentText: String = "",
    val loadedBlocks: List<NovelLoadedChapterBlock> = emptyList(),
    val preloadedNextChapter: NovelLoadedChapterBlock? = null,
    val preloadedPrevChapter: NovelLoadedChapterBlock? = null,
    val initialCharOffset: Int = 0,
    val initialPageIndex: Int = 0,
    val initialScrollIndex: Int = 0,
    val initialScrollOffset: Int = 0,
    val highlightSnippet: String = "",
    val preloadingNext: Boolean = false,
    val loading: Boolean = false,
    val error: String = "",
    val fromOfflineCache: Boolean = false
)

enum class NovelAdCategory(val label: String) {
    ADULT_GAMBLING_SPAM("🚨 疑似涉黄/黑产网址"),
    EXTERNAL_URL_CONTACT("🔗 站外引流网址/群号"),
    PIRATE_SITE_WATERMARK("📢 盗版站水印/求票广告"),
    CROSS_CHAPTER_REPEAT("🔁 跨章节高频植入广告")
}

enum class NovelAdSeverity(val label: String, val rank: Int) {
    HIGH("高危", 3),
    MEDIUM("中危", 2),
    LOW("低危", 1)
}

data class NovelAdOccurrence(
    val chapterIndex: Int,
    val chapterTitle: String,
    val paragraphIndex: Int,
    val charOffsetInChapter: Int,
    val matchedText: String,
    val contextSnippet: String
)

data class MergedNovelAdGroup(
    val groupId: String,
    val category: NovelAdCategory,
    val severity: NovelAdSeverity,
    val normalizedSignature: String,
    val sampleText: String,
    val occurrenceCount: Int,
    val occurrences: List<NovelAdOccurrence>
)

data class NovelAdInspectionReport(
    val book: NovelBookItem,
    val scannedChapterCount: Int,
    val totalOccurrenceCount: Int,
    val mergedGroups: List<MergedNovelAdGroup>,
    val adultHitCount: Int,
    val urlHitCount: Int,
    val watermarkHitCount: Int,
    val repeatHitCount: Int,
    val inspectedAtMs: Long = System.currentTimeMillis()
)

/* ---------- 3. 音乐源 / 听书源 / 悟道者弹幕库 / 在线音乐播放下载与LRC歌词模型 ---------- */

@Serializable
enum class AudioSourceKind(val label: String) {
    MUSIC("音乐源"),
    AUDIOBOOK("听书源")
}

@Serializable
data class AudioSourceItem(
    val id: String,
    val name: String,
    val kind: AudioSourceKind,
    val formatTag: String,
    val url: String,
    val normalizedUrl: String,
    val available: Boolean = false,
    val latencyMs: Long = 0L,
    val rawContent: String = "",
    val note: String = ""
)

@Serializable
data class AudioSourceSnapshot(
    val timestamp: Long = 0L,
    val durationMs: Long = 0L,
    val totalCount: Int = 0,
    val availableCount: Int = 0,
    val items: List<AudioSourceItem> = emptyList()
)

@Serializable
data class DanmuSourceItem(
    val id: String,
    val name: String,
    val url: String,
    val available: Boolean = false,
    val latencyMs: Long = 0L,
    val note: String = ""
)

@Serializable
data class AudioPlayableItem(
    val id: String,
    val kind: AudioSourceKind,
    val providerId: String,
    val providerName: String,
    val sourceId: String,
    val albumId: String = "",
    val title: String,
    val artistOrAuthor: String = "",
    val coverUrl: String = "",
    val streamUrl: String = "",
    val durationSec: Int = 0,
    val remark: String = ""
)

@Serializable
data class LyricLine(
    val timeMs: Long,
    val text: String,
    val translationText: String = ""
)

@Serializable
data class LyricsPayload(
    val trackId: String,
    val sourceLabel: String = "",
    val synced: Boolean = true,
    val lines: List<LyricLine> = emptyList(),
    val rawLrc: String = ""
)

enum class MusicPlayMode(val label: String) {
    SEQUENCE("列表循环"),
    REPEAT_ONE("单曲循环"),
    SHUFFLE("随机播放")
}

@Serializable
data class OfflineMusicRecord(
    val track: AudioPlayableItem,
    val audioFileName: String,
    val lrcFileName: String = "",
    val sizeBytes: Long = 0L,
    val savedAtMs: Long = System.currentTimeMillis()
)

data class MusicDownloadProgress(
    val running: Boolean = false,
    val trackId: String = "",
    val trackTitle: String = "",
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val statusText: String = "",
    val error: String = ""
) {
    val fraction: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

data class AudioPlaybackSession(
    val queue: List<AudioPlayableItem>,
    val currentTrack: AudioPlayableItem,
    val resolvedStreamUrl: String = "",
    val lyrics: LyricsPayload? = null,
    val loadingLyrics: Boolean = false,
    val expandedPlayer: Boolean = false,
    val playMode: MusicPlayMode = MusicPlayMode.SEQUENCE,
    val isLocalOfflineFile: Boolean = false,
    val downloadingTrack: Boolean = false,
    val resolving: Boolean = false,
    val error: String = ""
)

/* ---------- 4. 全局统一收藏夹与全维度统计模型 ---------- */

@Serializable
enum class FavoriteCategory(val label: String) {
    DRAMA_VOD("影视短剧"),
    COMIC("漫画"),
    NOVEL("小说"),
    AUDIOBOOK("听书"),
    MUSIC("音乐")
}

@Serializable
data class GlobalFavoriteItem(
    val id: String,
    val category: FavoriteCategory,
    val providerId: String,
    val providerName: String,
    val sourceId: String,
    val title: String,
    val subtitle: String = "",
    val coverUrl: String = "",
    val coverReferer: String = "",
    val extraTag: String = "",
    val directStreamUrl: String = "",
    val lastProgressIndex: Int = 0,
    val lastProgressTitle: String = "",
    val addedAtMs: Long = System.currentTimeMillis()
)

data class GlobalFavoritesStatistics(
    val totalCount: Int = 0,
    val dramaVodCount: Int = 0,
    val comicCount: Int = 0,
    val novelCount: Int = 0,
    val audiobookCount: Int = 0,
    val musicCount: Int = 0
)

data class RuntimeLogEntry(
    val id: Long,
    val timestampMs: Long,
    val tag: String,
    val message: String,
    val isError: Boolean = false
)

