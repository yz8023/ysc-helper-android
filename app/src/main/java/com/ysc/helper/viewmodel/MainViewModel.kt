package com.ysc.helper.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ysc.helper.YscApplication
import com.ysc.helper.data.local.ScanHistoryEntity
import com.ysc.helper.duanju.ShortDramaEngine
import com.ysc.helper.live.LivePlaylistParser
import com.ysc.helper.model.BiecuileExporter
import com.ysc.helper.model.ComicScanSnapshot
import com.ysc.helper.model.ComicSourceItem
import com.ysc.helper.model.ComicSourceOrigin
import com.ysc.helper.model.DramaEpisode
import com.ysc.helper.model.DramaHubState
import com.ysc.helper.model.DramaItem
import com.ysc.helper.model.DramaPlaybackSession
import com.ysc.helper.model.ExportedUrlEntry
import com.ysc.helper.model.ExportedUrlsConfig
import com.ysc.helper.model.FilterState
import com.ysc.helper.model.LanShareState
import com.ysc.helper.model.LiveChannelGroup
import com.ysc.helper.model.LiveChannelItem
import com.ysc.helper.model.LiveScanSnapshot
import com.ysc.helper.model.LocalPackProgress
import com.ysc.helper.model.ProbeSettings
import com.ysc.helper.model.RepoKind
import com.ysc.helper.model.RepoNode
import com.ysc.helper.model.RepoTreeSorter
import com.ysc.helper.model.ScanProgress
import com.ysc.helper.model.ScanStage
import com.ysc.helper.model.ScanStatistics
import com.ysc.helper.model.SeedLine
import com.ysc.helper.model.SpeedGrade
import com.ysc.helper.model.ThreadPoolTelemetry
import com.ysc.helper.network.LocalLanShareServer
import com.ysc.helper.network.NetworkCapabilityDetector
import com.ysc.helper.parser.TvBoxPayloadParser
import com.ysc.helper.security.UrlSecurityValidator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

enum class AppTab(val title: String) {
    TASK("任务"),
    VOD_RESULT("影视源"),
    LIVE("直播源"),
    DRAMA("漫短剧"),
    COMIC("漫画源"),
    HISTORY("历史")
}

data class FilteredTreeData(
    val visibleRoots: List<RepoNode> = emptyList(),
    val matchedNodeCount: Int = 0,
    val keywordMatchedMultiIds: Set<String> = emptySet(),
    val expandableMultiIds: Set<String> = emptySet()
)

/**
 * 影视源多仓树纯函数筛选与扁平化引擎：
 * - 统一管理筛选条件（仅看可用、单线路、多仓、极速、关键词）；
 * - 严格以用户控制的 expandedIds 作为唯一展开状态数据源，彻底杜绝筛选态锁死导致无法收起/展开的问题；
 * - 当多仓节点自身命中（如筛选「多仓」或搜索多仓名）时，完整保留其符合可用性/测速条件的子线路，确保随时可展开查看。
 */
object VodTreeFilter {

    fun computeFilteredTree(roots: List<RepoNode>, filter: FilterState): FilteredTreeData {
        val q = filter.keyword.trim().lowercase(Locale.ROOT)
        val hasAnyFilter = q.isNotEmpty() ||
            filter.kind != null ||
            filter.availableOnly != null ||
            filter.speedGrade != null

        fun collectExpandableIds(nodes: List<RepoNode>, out: MutableSet<String>) {
            for (n in nodes) {
                if (n.kind.isMulti && n.children.isNotEmpty()) {
                    out.add(n.id)
                    collectExpandableIds(n.children, out)
                }
            }
        }

        if (!hasAnyFilter) {
            var allCount = 0
            fun countAll(n: RepoNode) {
                allCount++
                n.children.forEach(::countAll)
            }
            roots.forEach(::countAll)
            val expIds = LinkedHashSet<String>()
            collectExpandableIds(roots, expIds)
            return FilteredTreeData(
                visibleRoots = roots,
                matchedNodeCount = allCount,
                keywordMatchedMultiIds = emptySet(),
                expandableMultiIds = expIds
            )
        }

        var matchedCount = 0
        val keywordExpand = LinkedHashSet<String>()

        fun matchesKind(node: RepoNode): Boolean {
            val fk = filter.kind ?: return true
            return if (fk.isMulti) node.kind.isMulti else node.kind == fk
        }

        fun matchesChildAux(child: RepoNode): Boolean {
            if (filter.availableOnly != null && child.available != filter.availableOnly) return false
            if (filter.speedGrade != null && !child.kind.isMulti && child.speedGrade != filter.speedGrade) return false
            return true
        }

        fun filterPreservedSubtree(node: RepoNode): RepoNode? {
            if (!matchesChildAux(node)) return null
            if (!node.kind.isMulti || node.children.isEmpty()) return node
            val kids = node.children.mapNotNull(::filterPreservedSubtree)
            return node.copy(children = kids)
        }

        fun matchesSelf(node: RepoNode): Boolean {
            if (q.isNotEmpty()) {
                val hay = "${node.name} ${node.url} ${node.note}".lowercase(Locale.ROOT)
                if (!hay.contains(q)) return false
            }
            if (!matchesKind(node)) return false
            if (filter.availableOnly != null && node.available != filter.availableOnly) return false
            if (filter.speedGrade != null) {
                if (node.kind.isMulti || node.speedGrade != filter.speedGrade) return false
            }
            return true
        }

        fun filterNode(node: RepoNode): RepoNode? {
            val filteredKids = node.children.mapNotNull(::filterNode)
            val selfOk = matchesSelf(node)
            if (selfOk) matchedCount++

            return when {
                filteredKids.isNotEmpty() -> {
                    if (q.isNotEmpty()) {
                        keywordExpand.add(node.id)
                    }
                    node.copy(children = filteredKids)
                }
                selfOk && node.kind.isMulti && node.children.isNotEmpty() -> {
                    // 多仓自身命中（例如切换「多仓」标签或搜索多仓名称）：保留符合可用性/测速的子仓以供手动展开和收起
                    val subKids = node.children.mapNotNull(::filterPreservedSubtree)
                    node.copy(children = subKids)
                }
                selfOk -> node.copy(children = emptyList())
                else -> null
            }
        }

        val visible = roots.mapNotNull(::filterNode)
        val expIds = LinkedHashSet<String>()
        collectExpandableIds(visible, expIds)
        return FilteredTreeData(
            visibleRoots = visible,
            matchedNodeCount = matchedCount,
            keywordMatchedMultiIds = keywordExpand,
            expandableMultiIds = expIds
        )
    }

    fun flattenVisibleNodes(visibleRoots: List<RepoNode>, expandedIds: Set<String>): List<RepoNode> {
        val out = ArrayList<RepoNode>(visibleRoots.size * 3)
        fun walk(node: RepoNode) {
            out.add(node)
            if (node.kind.isMulti && node.children.isNotEmpty() && node.id in expandedIds) {
                node.children.forEach(::walk)
            }
        }
        visibleRoots.forEach(::walk)
        return out
    }
}

@OptIn(FlowPreview::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val yscApp = application as YscApplication
    private val repository = yscApp.repository
    private val probeEngine = yscApp.probeEngine
    private val liveProbeEngine = yscApp.liveProbeEngine
    private val localPackager = yscApp.localPackager
    private val comicEngine = yscApp.comicEngine
    private val shortDramaEngine = yscApp.shortDramaEngine
    private val dramaLibraryStore = yscApp.dramaLibraryStore
    private val threadPoolManager = yscApp.threadPoolManager
    private val httpClient = yscApp.probeHttpClient

    private val _activeTab = MutableStateFlow(AppTab.TASK)
    val activeTab: StateFlow<AppTab> = _activeTab.asStateFlow()

    // ==================== 影视源（VOD）任务与状态 ====================
    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _progress = MutableStateFlow(ScanProgress())
    val progress: StateFlow<ScanProgress> = _progress.asStateFlow()

    private val _batchInputText = MutableStateFlow("")
    val batchInputText: StateFlow<String> = _batchInputText.asStateFlow()

    private val _telemetry = MutableStateFlow(ThreadPoolTelemetry())
    val telemetry: StateFlow<ThreadPoolTelemetry> = _telemetry.asStateFlow()

    private val _roots = MutableStateFlow<List<RepoNode>>(emptyList())
    val roots: StateFlow<List<RepoNode>> = _roots.asStateFlow()

    private val _exportedConfig = MutableStateFlow<ExportedUrlsConfig?>(null)
    val exportedConfig: StateFlow<ExportedUrlsConfig?> = _exportedConfig.asStateFlow()

    private val _statistics = MutableStateFlow(ScanStatistics())
    val statistics: StateFlow<ScanStatistics> = _statistics.asStateFlow()

    private val _filterState = MutableStateFlow(FilterState(availableOnly = true))
    val filterState: StateFlow<FilterState> = _filterState.asStateFlow()

    private val _expandedNodeIds = MutableStateFlow<Set<String>>(emptySet())
    val expandedNodeIds: StateFlow<Set<String>> = _expandedNodeIds.asStateFlow()

    // ==================== 直播源（IPTV V3.0）任务与状态 ====================
    private val _isLiveRunning = MutableStateFlow(false)
    val isLiveRunning: StateFlow<Boolean> = _isLiveRunning.asStateFlow()

    private val _liveProgress = MutableStateFlow(ScanProgress())
    val liveProgress: StateFlow<ScanProgress> = _liveProgress.asStateFlow()

    private val _liveSnapshot = MutableStateFlow<LiveScanSnapshot?>(null)
    val liveSnapshot: StateFlow<LiveScanSnapshot?> = _liveSnapshot.asStateFlow()

    private val _expandedLiveGroups = MutableStateFlow<Set<String>>(emptySet())
    val expandedLiveGroups: StateFlow<Set<String>> = _expandedLiveGroups.asStateFlow()

    private val _selectedLiveUrls = MutableStateFlow<Set<String>>(emptySet())
    val selectedLiveUrls: StateFlow<Set<String>> = _selectedLiveUrls.asStateFlow()

    private val _bestActiveGroups = MutableStateFlow<Set<String>>(emptySet())
    val bestActiveGroups: StateFlow<Set<String>> = _bestActiveGroups.asStateFlow()

    private val _liveKeyword = MutableStateFlow("")
    val liveKeyword: StateFlow<String> = _liveKeyword.asStateFlow()

    private val _liveOnlyAvailable = MutableStateFlow(false)
    val liveOnlyAvailable: StateFlow<Boolean> = _liveOnlyAvailable.asStateFlow()

    private val _playingLiveItem = MutableStateFlow<LiveChannelItem?>(null)
    val playingLiveItem: StateFlow<LiveChannelItem?> = _playingLiveItem.asStateFlow()

    // ==================== V4.0 新增：离线本地包 / 漫画源 / 漫短剧源 状态 ====================
    private val _localPackProgress = MutableStateFlow(LocalPackProgress())
    val localPackProgress: StateFlow<LocalPackProgress> = _localPackProgress.asStateFlow()

    @Volatile
    private var cachedLocalPackZipBytes: ByteArray? = null

    private val _isComicRunning = MutableStateFlow(false)
    val isComicRunning: StateFlow<Boolean> = _isComicRunning.asStateFlow()

    private val _comicProgress = MutableStateFlow(ScanProgress())
    val comicProgress: StateFlow<ScanProgress> = _comicProgress.asStateFlow()

    private val _comicSnapshot = MutableStateFlow<ComicScanSnapshot?>(null)
    val comicSnapshot: StateFlow<ComicScanSnapshot?> = _comicSnapshot.asStateFlow()

    private val _comicKeyword = MutableStateFlow("")
    val comicKeyword: StateFlow<String> = _comicKeyword.asStateFlow()

    private val _comicOriginFilter = MutableStateFlow<ComicSourceOrigin?>(null)
    val comicOriginFilter: StateFlow<ComicSourceOrigin?> = _comicOriginFilter.asStateFlow()

    private val _comicOnlyAvailable = MutableStateFlow(true)
    val comicOnlyAvailable: StateFlow<Boolean> = _comicOnlyAvailable.asStateFlow()

    private val _dramaHubState = MutableStateFlow(
        DramaHubState(
            favorites = dramaLibraryStore.getFavorites(),
            watchHistory = dramaLibraryStore.getHistory()
        )
    )
    val dramaHubState: StateFlow<DramaHubState> = _dramaHubState.asStateFlow()

    private val _dramaPlayerSession = MutableStateFlow<DramaPlaybackSession?>(null)
    val dramaPlayerSession: StateFlow<DramaPlaybackSession?> = _dramaPlayerSession.asStateFlow()

    /** 预解析缓存下一集直链，实现单剧连播切换 0 延迟 */
    private val prewarmedDramaStreams = java.util.concurrent.ConcurrentHashMap<String, DramaEpisode>()
    private var dramaSwitchJob: Job? = null

    private var activeComicJob: Job? = null
    private var dramaInitialized = false

    private val _lanShareState = MutableStateFlow(LanShareState())
    val lanShareState: StateFlow<LanShareState> = _lanShareState.asStateFlow()

    private var lanShareServer: LocalLanShareServer? = null

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarEvents = _snackbarEvents.asSharedFlow()

    val settings: StateFlow<ProbeSettings> = repository.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ProbeSettings()
    )

    val customSeeds: StateFlow<List<SeedLine>> = repository.customSeedsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val historyList: StateFlow<List<ScanHistoryEntity>> = repository.historyFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val filteredTree: StateFlow<FilteredTreeData> = combine(
        _roots,
        _filterState.debounce { f -> if (f.keyword.isEmpty()) 0L else 120L }
    ) { roots, filter ->
        VodTreeFilter.computeFilteredTree(roots, filter)
    }
        .flowOn(threadPoolManager.cpuParseDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = FilteredTreeData()
        )

    private var activeScanJob: Job? = null
    private var activeLiveJob: Job? = null
    private var telemetryJob: Job? = null

    init {
        viewModelScope.launch {
            _batchInputText.value = repository.batchInputTextFlow.first()

            val restoredVod = repository.loadLatestSnapshot()
            if (restoredVod != null) {
                val (_, snap) = restoredVod
                _roots.value = RepoTreeSorter.orderTree(snap.roots)
                _exportedConfig.value = snap.exportedConfig
                _statistics.value = snap.statistics
            }

            val restoredLive = repository.loadLatestLiveSnapshot()
            if (restoredLive != null) {
                val (_, liveSnap) = restoredLive
                _liveSnapshot.value = liveSnap
                _expandedLiveGroups.value = liveSnap.groups.take(2).mapTo(LinkedHashSet()) { it.name }
            }

            refreshTelemetryOnce()
        }
    }

    fun selectTab(tab: AppTab) {
        _activeTab.value = tab
        if (tab == AppTab.DRAMA && !dramaInitialized) {
            dramaInitialized = true
            refreshDramaHubAndProbes()
        }
    }

    fun updateBatchInputText(text: String) {
        _batchInputText.value = text
        viewModelScope.launch {
            repository.saveBatchInputText(text)
        }
    }

    // ==================== 影视源筛选与树交互 ====================
    fun updateKeyword(keyword: String) {
        val nextFilter = _filterState.value.copy(keyword = keyword)
        _filterState.value = nextFilter
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) {
            _expandedNodeIds.value = emptySet()
        } else {
            // 仅在输入搜索词瞬间一次性展开命中子节点的父级多仓；后续用户可自由点击卡片或「全部收起/展开」
            viewModelScope.launch(threadPoolManager.cpuParseDispatcher) {
                val computed = VodTreeFilter.computeFilteredTree(_roots.value, nextFilter)
                _expandedNodeIds.value = computed.keywordMatchedMultiIds
            }
        }
    }

    fun updateKindFilter(kind: RepoKind?) {
        _filterState.value = _filterState.value.copy(kind = kind)
    }

    fun updateAvailabilityFilter(availableOnly: Boolean?) {
        _filterState.value = _filterState.value.copy(availableOnly = availableOnly)
    }

    fun updateSpeedFilter(speedGrade: SpeedGrade?) {
        _filterState.value = _filterState.value.copy(speedGrade = speedGrade)
    }

    fun toggleNodeExpanded(nodeId: String) {
        val cur = _expandedNodeIds.value
        _expandedNodeIds.value = if (nodeId in cur) cur - nodeId else cur + nodeId
    }

    fun expandOrCollapseAll(expand: Boolean) {
        if (!expand) {
            _expandedNodeIds.value = emptySet()
            return
        }
        val allMultiIds = LinkedHashSet<String>()
        fun collect(node: RepoNode) {
            if (node.kind.isMulti) {
                if (node.children.isNotEmpty()) {
                    allMultiIds.add(node.id)
                }
                node.children.forEach(::collect)
            }
        }
        _roots.value.forEach(::collect)
        filteredTree.value.visibleRoots.forEach(::collect)
        _expandedNodeIds.value = allMultiIds
    }

    fun updateProbeSettings(newSettings: ProbeSettings) {
        yscApp.currentHttpsOnlyPolicy = newSettings.httpsOnly
        threadPoolManager.updateConcurrency(newSettings.maxConcurrency)
        viewModelScope.launch {
            repository.updateSettings(newSettings)
            refreshTelemetryOnce()
        }
    }

    fun addCustomSeedLine(name: String, rawUrl: String, probeImmediately: Boolean) {
        val check = UrlSecurityValidator.validateAndPrepareUrl(rawUrl, httpsOnly = settings.value.httpsOnly)
        if (check is UrlSecurityValidator.ValidationResult.Invalid) {
            emitToast("地址校验未通过：${check.reason}")
            return
        }
        val seed = SeedLine(name = name.trim(), url = rawUrl.trim(), isCustom = true)
        viewModelScope.launch {
            repository.addCustomSeed(seed)
            emitToast("已添加自定义线路")
            if (probeImmediately) {
                runVodPipeline(
                    seeds = listOf(seed) + customSeeds.value,
                    includeBuiltIn = false,
                    scrapeWeb = false
                )
            }
        }
    }

    fun removeCustomSeedLine(url: String) {
        viewModelScope.launch {
            repository.removeCustomSeed(url)
            emitToast("已移除自定义线路")
        }
    }

    /**
     * V3.0 全网扫描验证（合并内置种子 + 聚合网页爬取 + 批量粘贴框地址 + 自定义源）
     */
    fun startFullScan() {
        val batchSeeds = TvBoxPayloadParser.parseBatchInputLines(_batchInputText.value)
        runVodPipeline(
            seeds = batchSeeds + customSeeds.value,
            includeBuiltIn = true,
            scrapeWeb = true
        )
    }

    /**
     * V3.0「⚡ 仅验证输入」（对应原版 startGivenScan / scanGiven）：
     * 仅对多行粘贴框及自定义列表中的地址进行快速多线程验证与递归多仓展开，不抓全网页面。
     */
    fun startGivenInputScan() {
        val batchSeeds = TvBoxPayloadParser.parseBatchInputLines(_batchInputText.value)
        val combined = batchSeeds + customSeeds.value
        if (combined.isEmpty()) {
            emitToast("请先粘贴至少一条接口地址（一行一个）")
            return
        }
        runVodPipeline(
            seeds = combined,
            includeBuiltIn = false,
            scrapeWeb = false
        )
    }

    private fun runVodPipeline(
        seeds: List<SeedLine>,
        includeBuiltIn: Boolean,
        scrapeWeb: Boolean
    ) {
        if (_isRunning.value || _isLiveRunning.value) {
            emitToast("当前已有检测任务正在运行")
            return
        }

        val currentSettings = settings.value
        yscApp.currentHttpsOnlyPolicy = currentSettings.httpsOnly
        _isRunning.value = true
        _activeTab.value = AppTab.TASK
        startTelemetryTicker()

        activeScanJob = viewModelScope.launch {
            try {
                val output = probeEngine.executeFullScan(
                    customSeeds = seeds,
                    includeBuiltInSeeds = includeBuiltIn,
                    scrapeAggregators = scrapeWeb,
                    settings = currentSettings,
                    onProgress = { prog ->
                        _progress.value = prog
                    }
                )

                if (output.roots.isNotEmpty()) {
                    _roots.value = output.roots
                    _exportedConfig.value = output.exportedConfig
                    _statistics.value = output.statistics
                    // V3.0 特性：每次扫描完成后自动默认切回「可用」筛选，默认折叠多仓（支持点击或全部展开/收起）
                    _expandedNodeIds.value = emptySet()
                    _filterState.value = FilterState(availableOnly = true)
                    repository.saveScanOutput(output)
                    _activeTab.value = AppTab.VOD_RESULT
                }

                if (output.cancelled) {
                    emitToast(
                        if (output.roots.isNotEmpty()) {
                            "已停止，保留已完成结果（可用 ${output.statistics.availableTotal} 条）"
                        } else {
                            "已停止本次扫描"
                        }
                    )
                } else {
                    emitToast(
                        "验证完成：扫描 ${output.statistics.totalNodesScanned} 节点，" +
                            "导出 ${output.statistics.exportableUniqueCount} 条极速可用源"
                    )
                }
            } catch (_: CancellationException) {
                httpClient.cancelAllCalls()
                _progress.value = _progress.value.copy(stage = ScanStage.CANCELLED, currentUrl = "已停止")
                emitToast("已停止本次扫描")
            } catch (e: Exception) {
                _progress.value = _progress.value.copy(stage = ScanStage.FAILED, currentUrl = e.message ?: "异常")
                emitToast("执行出错：${e.message ?: e.javaClass.simpleName}")
            } finally {
                _isRunning.value = false
                stopTelemetryTickerIfIdle()
                refreshTelemetryOnce()
            }
        }
    }

    fun cancelScan() {
        if (!_isRunning.value) return
        httpClient.cancelAllCalls()
        activeScanJob?.cancel()
    }

    // ==================== V3.0 直播源（IPTV）抓取、优选与导出 ====================
    fun startLiveScan() {
        if (_isLiveRunning.value || _isRunning.value) {
            emitToast("当前已有检测任务正在运行")
            return
        }

        val currentSettings = settings.value
        yscApp.currentHttpsOnlyPolicy = currentSettings.httpsOnly
        _isLiveRunning.value = true
        startTelemetryTicker()

        activeLiveJob = viewModelScope.launch {
            try {
                // 合并用户输入框中的 m3u/txt 链接 + 影视仓扫描发现的 lives 链接
                val batchUrls = TvBoxPayloadParser.parseBatchInputLines(_batchInputText.value)
                    .map { it.url }
                    .filter { u ->
                        val low = u.lowercase(Locale.ROOT)
                        low.contains(".m3u") || low.contains(".txt") || low.contains("live") || low.contains("iptv")
                    }
                val discovered = repository.discoveredLiveUrlsFlow.first()
                val extraPlaylists = (batchUrls + discovered).distinct()

                val snapshot = liveProbeEngine.executeLiveScan(
                    extraPlaylistUrls = extraPlaylists,
                    settings = currentSettings,
                    onProgress = { prog ->
                        _liveProgress.value = prog
                    },
                    onIncrementalSnapshot = { interim ->
                        _liveSnapshot.value = interim
                        if (_expandedLiveGroups.value.isEmpty() && interim.groups.isNotEmpty()) {
                            _expandedLiveGroups.value = interim.groups.take(2).mapTo(LinkedHashSet()) { it.name }
                        }
                    }
                )

                if (snapshot.groups.isNotEmpty() || snapshot.probedCount > 0) {
                    _liveSnapshot.value = snapshot
                    if (_expandedLiveGroups.value.isEmpty()) {
                        _expandedLiveGroups.value = snapshot.groups.take(2).mapTo(LinkedHashSet()) { it.name }
                    }
                    _selectedLiveUrls.value = emptySet()
                    _bestActiveGroups.value = emptySet()
                    repository.saveLiveSnapshot(snapshot, cancelled = snapshot.incompleteCount > 0)
                }

                if (snapshot.incompleteCount > 0) {
                    emitToast("已停止抓取，已保留 ${snapshot.availableCount} 个可用直播频道")
                } else {
                    emitToast("极速完成 (${snapshot.durationMs / 1000}s)：可用 ${snapshot.availableCount} 路（央视 ${snapshot.cctvAvailableCount} 路）")
                }
            } catch (_: CancellationException) {
                httpClient.cancelAllCalls()
                _liveProgress.value = _liveProgress.value.copy(stage = ScanStage.CANCELLED, currentUrl = "已停止抓取")
                emitToast("已停止直播源抓取")
            } catch (e: Exception) {
                _liveProgress.value = _liveProgress.value.copy(stage = ScanStage.FAILED, currentUrl = e.message ?: "异常")
                emitToast("直播源抓取出错：${e.message ?: e.javaClass.simpleName}")
            } finally {
                _isLiveRunning.value = false
                stopTelemetryTickerIfIdle()
                refreshTelemetryOnce()
            }
        }
    }

    fun cancelLiveScan() {
        if (!_isLiveRunning.value) return
        httpClient.cancelAllCalls()
        activeLiveJob?.cancel()
    }

    fun updateLiveKeyword(q: String) {
        _liveKeyword.value = q
    }

    fun toggleLiveOnlyAvailable() {
        _liveOnlyAvailable.value = !_liveOnlyAvailable.value
    }

    fun toggleLiveGroupExpanded(groupName: String) {
        val cur = _expandedLiveGroups.value
        _expandedLiveGroups.value = if (groupName in cur) cur - groupName else cur + groupName
    }

    fun expandOrCollapseAllLiveGroups(expand: Boolean) {
        val snap = _liveSnapshot.value ?: return
        _expandedLiveGroups.value = if (expand) {
            snap.groups.mapTo(LinkedHashSet()) { it.name }
        } else {
            emptySet()
        }
    }

    fun toggleLiveChannelSelected(groupName: String, url: String) {
        val cur = _selectedLiveUrls.value
        _selectedLiveUrls.value = if (url in cur) cur - url else cur + url
        // V3.0 交互细节：手动勾选/取消单条频道时，清除该分组「选择最优」高亮态
        if (groupName in _bestActiveGroups.value) {
            _bestActiveGroups.value = _bestActiveGroups.value - groupName
        }
    }

    fun toggleLiveGroupSelectAll(group: LiveChannelGroup, selectAll: Boolean) {
        val groupUrls = group.items.filter { it.url.isNotBlank() }.mapTo(HashSet()) { it.url }
        val cur = _selectedLiveUrls.value
        _selectedLiveUrls.value = if (selectAll) {
            // 全选时优先全选所有可用源（若该组无可用源则全选全部）
            val okUrls = group.items.filter { it.ok && it.url.isNotBlank() }.mapTo(LinkedHashSet()) { it.url }
            cur + (if (okUrls.isNotEmpty()) okUrls else groupUrls)
        } else {
            cur - groupUrls
        }
        if (group.name in _bestActiveGroups.value) {
            _bestActiveGroups.value = _bestActiveGroups.value - group.name
        }
    }

    /**
     * V3.0 标志性功能：「选择最优」(toggleBest)
     * 同一标准频道名称（如 CCTV-1）仅勾选 1 条码率最高、延迟最低的可用源；再次点击则取消该组勾选。
     */
    fun toggleLiveGroupSelectBest(group: LiveChannelGroup) {
        val groupUrls = group.items.mapTo(HashSet()) { it.url }
        val wasBestActive = group.name in _bestActiveGroups.value

        if (wasBestActive) {
            _selectedLiveUrls.value = _selectedLiveUrls.value - groupUrls
            _bestActiveGroups.value = _bestActiveGroups.value - group.name
            return
        }

        val optimalUrls = LivePlaylistParser.selectOptimalUrlsForGroup(group)
        if (optimalUrls.isEmpty()) {
            emitToast("「${group.name}」暂无可用频道可供优选")
            return
        }
        _selectedLiveUrls.value = (_selectedLiveUrls.value - groupUrls) + optimalUrls
        _bestActiveGroups.value = _bestActiveGroups.value + group.name
        emitToast("已为「${group.name}」智能精选 ${optimalUrls.size} 个最优不重名频道")
    }

    fun selectBestAllLiveGroups() {
        val snap = _liveSnapshot.value ?: return
        val newSelected = LinkedHashSet<String>()
        val newBestGroups = LinkedHashSet<String>()
        for (g in snap.groups) {
            val opt = LivePlaylistParser.selectOptimalUrlsForGroup(g)
            if (opt.isNotEmpty()) {
                newSelected.addAll(opt)
                newBestGroups.add(g.name)
            }
        }
        _selectedLiveUrls.value = newSelected
        _bestActiveGroups.value = newBestGroups
        emitToast("全部分组优选完成：共精选 ${newSelected.size} 个高清低延迟频道")
    }

    fun clearLiveSelection() {
        _selectedLiveUrls.value = emptySet()
        _bestActiveGroups.value = emptySet()
    }

    fun getExportM3uOrNull(): String? {
        val snap = _liveSnapshot.value ?: return null
        val sel = _selectedLiveUrls.value
        if (sel.isEmpty()) return null
        return LivePlaylistParser.buildM3uPlaylist(snap.groups, sel)
    }

    fun getExportTvBoxTxtOrNull(): String? {
        val snap = _liveSnapshot.value ?: return null
        val sel = _selectedLiveUrls.value
        if (sel.isEmpty()) return null
        return LivePlaylistParser.buildTvBoxTxtPlaylist(snap.groups, sel)
    }

    fun writeExportM3uToUri(targetUri: Uri) {
        val m3u = getExportM3uOrNull()
        if (m3u == null) {
            emitToast("请先勾选要导出的直播频道")
            return
        }
        val count = _selectedLiveUrls.value.size
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                getApplication<Application>().contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                    out.write(m3u.toByteArray(Charsets.UTF_8))
                    out.flush()
                } ?: error("无法打开 M3U 输出流")
            }.onSuccess {
                withContext(Dispatchers.Main) {
                    emitToast("M3U 导出成功（共 $count 条直播源）")
                }
            }.onFailure { err ->
                withContext(Dispatchers.Main) {
                    emitToast("导出失败：${err.message}")
                }
            }
        }
    }

    // ==================== V3.0 双类型统一历史归档管理 ====================
    fun restoreHistory(entity: ScanHistoryEntity) {
        viewModelScope.launch {
            if (entity.recordType == ScanHistoryEntity.TYPE_LIVE) {
                val pair = repository.loadLiveSnapshotById(entity.id)
                if (pair == null) {
                    emitToast("直播源快照文件不存在或已损坏")
                    return@launch
                }
                val (_, liveSnap) = pair
                _liveSnapshot.value = liveSnap
                _expandedLiveGroups.value = liveSnap.groups.take(2).mapTo(LinkedHashSet()) { it.name }
                _selectedLiveUrls.value = emptySet()
                _bestActiveGroups.value = emptySet()
                _activeTab.value = AppTab.LIVE
                emitToast("已恢复直播源检测记录")
            } else {
                val pair = repository.loadSnapshotById(entity.id)
                if (pair == null) {
                    emitToast("影视源快照文件不存在或已损坏")
                    return@launch
                }
                val (_, snap) = pair
                _roots.value = RepoTreeSorter.orderTree(snap.roots)
                _exportedConfig.value = snap.exportedConfig
                _statistics.value = snap.statistics
                _expandedNodeIds.value = emptySet()
                _filterState.value = FilterState(availableOnly = true)
                _activeTab.value = AppTab.VOD_RESULT
                emitToast("已恢复影视源验证记录")
            }
        }
    }

    fun deleteHistory(id: Long) {
        viewModelScope.launch {
            repository.deleteHistoryById(id)
            emitToast("已删除该条历史记录")
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            repository.clearAllHistory()
            emitToast("已清空全部历史记录")
        }
    }

    // ==================== 影视源 JSON 导出 ====================
    fun writeExportConfigToUri(targetUri: Uri) {
        val cfg = _exportedConfig.value
        if (cfg == null || cfg.urls.isEmpty()) {
            emitToast("暂无可导出的可用单仓配置")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val jsonText = repository.formatExportConfigJson(cfg)
                getApplication<Application>().contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                    out.write(jsonText.toByteArray(Charsets.UTF_8))
                    out.flush()
                } ?: error("无法打开目标文件输出流")
            }.onSuccess {
                withContext(Dispatchers.Main) {
                    emitToast("配置已成功保存 (${cfg.urls.size} 条可用源)")
                }
            }.onFailure { err ->
                withContext(Dispatchers.Main) {
                    emitToast("保存失败：${err.message}")
                }
            }
        }
    }

    fun getExportConfigJsonOrNull(): String? {
        val cfg = _exportedConfig.value ?: return null
        if (cfg.urls.isEmpty()) return null
        return repository.formatExportConfigJson(cfg)
    }

    // ==================== V3.3 新增：Biecuile (.bcl / langhuan) 影视源参数导出与复制 ====================
    fun getExportBclOrNull(): String? {
        return BiecuileExporter.formatBclJson(
            roots = _roots.value,
            fallbackExported = _exportedConfig.value
        )
    }

    fun writeExportBclToUri(targetUri: Uri) {
        val bclConfig = BiecuileExporter.buildConfig(
            roots = _roots.value,
            fallbackExported = _exportedConfig.value
        )
        if (bclConfig.sources.isEmpty()) {
            emitToast("暂无可导出的可用单仓配置")
            return
        }
        val bclText = BiecuileExporter.formatBclJson(
            roots = _roots.value,
            fallbackExported = _exportedConfig.value
        ) ?: return
        val count = bclConfig.sources.size

        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                getApplication<Application>().contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                    out.write(bclText.toByteArray(Charsets.UTF_8))
                    out.flush()
                } ?: error("无法打开 .bcl 目标文件输出流")
            }.onSuccess {
                withContext(Dispatchers.Main) {
                    emitToast("BCL 导出成功（共 $count 条可用源，后缀 .bcl）")
                }
            }.onFailure { err ->
                withContext(Dispatchers.Main) {
                    emitToast("BCL 导出失败：${err.message}")
                }
            }
        }
    }

    // ==================== V3.1 内置直播源即点即播与同台秒切 ====================
    fun playLiveChannel(item: LiveChannelItem) {
        _playingLiveItem.value = item
    }

    fun closeLivePlayer() {
        _playingLiveItem.value = null
    }

    fun getSameChannelBackups(item: LiveChannelItem): List<LiveChannelItem> {
        val snap = _liveSnapshot.value ?: return listOf(item)
        val key = item.canonicalKey.ifBlank { item.name }
        val matches = snap.groups
            .asSequence()
            .flatMap { it.items.asSequence() }
            .filter { it.ok && (it.canonicalKey.ifBlank { it.name }) == key }
            .toList()
        return if (matches.isEmpty()) listOf(item) else matches
    }

    fun stepLivePlayerChannel(delta: Int) {
        val cur = _playingLiveItem.value ?: return
        // V4.0 短剧/漫剧分集连播支持：按「上一集/下一集」或单集播完自动无缝切集
        if (cur.id.startsWith("drama-ep:")) {
            val hub = _dramaHubState.value
            val drama = hub.selectedDrama ?: return
            val eps = hub.episodes
            if (eps.isEmpty()) return
            val curEpIndex = cur.id.substringAfterLast(':').toIntOrNull() ?: 1
            val pos = eps.indexOfFirst { it.index == curEpIndex }.coerceAtLeast(0)
            val nextPos = (pos + delta).coerceIn(0, eps.lastIndex)
            if (nextPos != pos) {
                playDramaEpisode(drama, eps[nextPos])
            }
            return
        }

        val snap = _liveSnapshot.value ?: return
        // 按每个标准频道取首条可用源组成换台序列，确保按「上一台/下一台」不会停留在同台重复源上
        val uniqueChannels = LinkedHashMap<String, LiveChannelItem>()
        for (grp in snap.groups) {
            for (ch in grp.items) {
                if (ch.ok) {
                    uniqueChannels.putIfAbsent(ch.canonicalKey.ifBlank { ch.name }, ch)
                }
            }
        }
        val list = uniqueChannels.values.toList()
        if (list.isEmpty()) return
        val curKey = cur.canonicalKey.ifBlank { cur.name }
        val idx = list.indexOfFirst { (it.canonicalKey.ifBlank { it.name }) == curKey }.coerceAtLeast(0)
        val nextIdx = (idx + delta + list.size) % list.size
        _playingLiveItem.value = list[nextIdx]
    }

    // ==================== V4.0 全量离线本地包 (.zip) 导出 ====================
    fun writeLocalPackZipToUri(targetUri: Uri) {
        if (_localPackProgress.value.running) {
            emitToast("离线本地包正在构建中，请稍候")
            return
        }
        val rootsSnap = _roots.value
        val exportedSnap = _exportedConfig.value
        if (rootsSnap.isEmpty() && (exportedSnap == null || exportedSnap.urls.isEmpty())) {
            emitToast("请先扫描验证出可用影视源后再打包离线包")
            return
        }

        _localPackProgress.value = LocalPackProgress(running = true, stageText = "准备构建离线本地包...", completed = 0, total = 5)
        startTelemetryTicker()

        viewModelScope.launch {
            try {
                val liveGroups = _liveSnapshot.value?.groups.orEmpty()
                val chosenLiveUrls = _selectedLiveUrls.value.ifEmpty {
                    liveGroups.flatMapTo(LinkedHashSet()) { LivePlaylistParser.selectOptimalUrlsForGroup(it) }
                }

                val report = localPackager.buildFullLocalPackToBytes(
                    roots = rootsSnap,
                    fallbackExported = exportedSnap,
                    liveGroups = liveGroups,
                    selectedLiveUrls = chosenLiveUrls,
                    httpsOnly = settings.value.httpsOnly,
                    onProgress = { stage, cur, tot ->
                        _localPackProgress.value = LocalPackProgress(
                            running = true,
                            stageText = stage,
                            completed = cur,
                            total = tot
                        )
                    }
                )

                cachedLocalPackZipBytes = report.zipBytes

                withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                        out.write(report.zipBytes)
                        out.flush()
                    } ?: error("无法打开目标 ZIP 文件输出流")
                }

                val summary = "已打包 ${report.repoCount} 单仓 + ${report.jarCount} 个JAR插件 + ${report.liveChannelCount} 直播台 (${report.zipBytes.size / 1024}KB)"
                _localPackProgress.value = LocalPackProgress(
                    running = false,
                    lastSummary = summary
                )
                emitToast("离线包导出成功！解压至根目录填 clan://localhost/TVBox/duo.json 即可")
            } catch (e: Exception) {
                _localPackProgress.value = LocalPackProgress(running = false)
                emitToast("离线包构建失败：${e.message ?: e.javaClass.simpleName}")
            } finally {
                stopTelemetryTickerIfIdle()
                refreshTelemetryOnce()
            }
        }
    }

    // ==================== V4.0 双格式漫画图源（异次元 + 开源阅读）抓取与导出 ====================
    fun startComicScan() {
        if (_isComicRunning.value || _isRunning.value || _isLiveRunning.value) {
            emitToast("当前已有扫描任务正在运行")
            return
        }
        val currentSettings = settings.value
        yscApp.currentHttpsOnlyPolicy = currentSettings.httpsOnly
        _isComicRunning.value = true
        startTelemetryTicker()

        activeComicJob = viewModelScope.launch {
            try {
                val extraUrls = TvBoxPayloadParser.parseBatchInputLines(_batchInputText.value)
                    .map { it.url }
                    .filter { u ->
                        val low = u.lowercase(Locale.ROOT)
                        low.contains("comic") || low.contains("legado") || low.contains("booksource") || low.endsWith(".txt") || low.endsWith(".json")
                    }

                val snap = comicEngine.executeComicScan(
                    extraFeedUrls = extraUrls,
                    settings = currentSettings,
                    onProgress = { prog -> _comicProgress.value = prog }
                )
                _comicSnapshot.value = snap
                val yiciOk = snap.items.count { it.available && it.origin == ComicSourceOrigin.YICIYUAN }
                val legOk = snap.items.count { it.available && it.origin == ComicSourceOrigin.LEGADO }
                emitToast("漫画源测速完成：异次元可用 $yiciOk 条 · 开源阅读可用 $legOk 条（已自动净化 ${snap.filteredAdultCount} 条不良源）")
            } catch (_: CancellationException) {
                httpClient.cancelAllCalls()
                _comicProgress.value = _comicProgress.value.copy(stage = ScanStage.CANCELLED, currentUrl = "已停止")
                emitToast("已停止漫画源扫描")
            } catch (e: Exception) {
                _comicProgress.value = _comicProgress.value.copy(stage = ScanStage.FAILED, currentUrl = e.message ?: "异常")
                emitToast("漫画源扫描出错：${e.message ?: e.javaClass.simpleName}")
            } finally {
                _isComicRunning.value = false
                stopTelemetryTickerIfIdle()
                refreshTelemetryOnce()
            }
        }
    }

    fun cancelComicScan() {
        if (!_isComicRunning.value) return
        httpClient.cancelAllCalls()
        activeComicJob?.cancel()
    }

    fun updateComicKeyword(q: String) {
        _comicKeyword.value = q
    }

    fun updateComicOriginFilter(origin: ComicSourceOrigin?) {
        _comicOriginFilter.value = origin
    }

    fun toggleComicOnlyAvailable() {
        _comicOnlyAvailable.value = !_comicOnlyAvailable.value
    }

    fun getExportComicJsonOrNull(origin: ComicSourceOrigin): String? {
        val snap = _comicSnapshot.value ?: return null
        val okItems = snap.items.filter { it.available && it.origin == origin }
        if (okItems.isEmpty()) {
            emitToast("暂无可用的「${origin.label}」，请先点击抓取验证")
            return null
        }
        return comicEngine.buildExportJson(okItems, origin)
    }

    fun writeExportComicJsonToUri(targetUri: Uri, origin: ComicSourceOrigin) {
        val jsonText = getExportComicJsonOrNull(origin) ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                getApplication<Application>().contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                    out.write(jsonText.toByteArray(Charsets.UTF_8))
                    out.flush()
                } ?: error("无法打开漫画源导出流")
            }.onSuccess {
                withContext(Dispatchers.Main) {
                    emitToast("${origin.label} JSON 导出成功")
                }
            }.onFailure { err ->
                withContext(Dispatchers.Main) {
                    emitToast("漫画源导出失败：${err.message}")
                }
            }
        }
    }

    // ==================== V4.0 绿色短剧 / 漫剧 聚合搜看与双格式导出 ====================
    fun refreshDramaHubAndProbes() {
        val cur = _dramaHubState.value
        if (cur.probing) return
        _dramaHubState.value = cur.copy(
            probing = true,
            loadingCatalog = true,
            statusNote = "正在多线程并发体检绿色漫剧/短剧直连源与TVBox接口仓..."
        )
        viewModelScope.launch {
            try {
                val (providers, exportRepos) = shortDramaEngine.probeProvidersAndExportRepos(
                    httpsOnly = settings.value.httpsOnly
                )
                val dramas = if (cur.searchKeyword.isNotBlank()) {
                    shortDramaEngine.searchDramas(cur.searchKeyword, cur.selectedProviderFilter)
                } else {
                    shortDramaEngine.browseDramas(cur.selectedCategory, cur.selectedProviderFilter)
                }
                val okProvCnt = providers.count { it.available }
                val okRepoCnt = exportRepos.count { it.available }
                _dramaHubState.value = _dramaHubState.value.copy(
                    probing = false,
                    loadingCatalog = false,
                    providers = providers,
                    exportRepos = exportRepos,
                    dramas = dramas,
                    statusNote = "直连源在线 $okProvCnt/${providers.size} · 可导出短剧仓 $okRepoCnt 条 · 当前展示 ${dramas.size} 部"
                )
            } catch (e: Exception) {
                _dramaHubState.value = _dramaHubState.value.copy(
                    probing = false,
                    loadingCatalog = false,
                    statusNote = "加载异常：${e.message ?: e.javaClass.simpleName}"
                )
            }
        }
    }

    fun selectDramaCategory(category: String) {
        val cur = _dramaHubState.value
        if (category == ShortDramaEngine.CATEGORY_FAVORITES) {
            val favs = dramaLibraryStore.getFavorites()
            _dramaHubState.value = cur.copy(
                selectedCategory = category,
                searchKeyword = "",
                loadingCatalog = false,
                favorites = favs,
                dramas = favs,
                statusNote = "收藏夹共 ${favs.size} 部漫剧/短剧"
            )
            return
        }
        if (category == ShortDramaEngine.CATEGORY_HISTORY) {
            val hist = dramaLibraryStore.getHistory()
            _dramaHubState.value = cur.copy(
                selectedCategory = category,
                searchKeyword = "",
                loadingCatalog = false,
                watchHistory = hist,
                dramas = hist.map { it.drama },
                statusNote = "观看历史共 ${hist.size} 部（点击卡片直接续播上次集数）"
            )
            return
        }
        _dramaHubState.value = cur.copy(
            selectedCategory = category,
            searchKeyword = "",
            loadingCatalog = true,
            statusNote = "正在加载「$category」剧单..."
        )
        viewModelScope.launch {
            val list = runCatching {
                shortDramaEngine.browseDramas(category, _dramaHubState.value.selectedProviderFilter)
            }.getOrDefault(emptyList())
            _dramaHubState.value = _dramaHubState.value.copy(
                loadingCatalog = false,
                dramas = list,
                statusNote = "「$category」共加载 ${list.size} 部剧集"
            )
        }
    }

    fun selectDramaProviderFilter(providerId: String) {
        val cur = _dramaHubState.value
        _dramaHubState.value = cur.copy(
            selectedProviderFilter = providerId,
            loadingCatalog = true
        )
        viewModelScope.launch {
            val kw = _dramaHubState.value.searchKeyword
            val list = runCatching {
                if (kw.isNotBlank()) {
                    shortDramaEngine.searchDramas(kw, providerId)
                } else {
                    shortDramaEngine.browseDramas(_dramaHubState.value.selectedCategory, providerId)
                }
            }.getOrDefault(emptyList())
            _dramaHubState.value = _dramaHubState.value.copy(
                loadingCatalog = false,
                dramas = list,
                statusNote = "筛选完成：共 ${list.size} 部剧集"
            )
        }
    }

    fun updateDramaKeyword(keyword: String) {
        _dramaHubState.value = _dramaHubState.value.copy(searchKeyword = keyword)
    }

    fun submitDramaSearch() {
        val cur = _dramaHubState.value
        val kw = cur.searchKeyword.trim()
        if (kw.isEmpty()) {
            selectDramaCategory(cur.selectedCategory)
            return
        }
        _dramaHubState.value = cur.copy(
            loadingCatalog = true,
            statusNote = "正在多源并发搜索「$kw」..."
        )
        viewModelScope.launch {
            val list = runCatching {
                shortDramaEngine.searchDramas(kw, _dramaHubState.value.selectedProviderFilter)
            }.getOrDefault(emptyList())
            _dramaHubState.value = _dramaHubState.value.copy(
                loadingCatalog = false,
                dramas = list,
                statusNote = "搜索「$kw」共命中 ${list.size} 部漫剧/短剧"
            )
        }
    }

    fun openDramaEpisodes(drama: DramaItem) {
        _dramaHubState.value = _dramaHubState.value.copy(
            selectedDrama = drama,
            episodes = emptyList(),
            loadingDetail = true
        )
        viewModelScope.launch {
            val eps = runCatching { shortDramaEngine.loadEpisodes(drama) }.getOrDefault(emptyList())
            _dramaHubState.value = _dramaHubState.value.copy(
                loadingDetail = false,
                episodes = eps
            )
            if (eps.isEmpty()) {
                emitToast("该剧集暂未返回可用分集列表")
            }
        }
    }

    fun closeDramaEpisodes() {
        _dramaHubState.value = _dramaHubState.value.copy(
            selectedDrama = null,
            episodes = emptyList(),
            loadingDetail = false
        )
    }

    fun toggleDramaFavorite(drama: DramaItem) {
        val nowFav = dramaLibraryStore.toggleFavorite(drama)
        val favList = dramaLibraryStore.getFavorites()
        val cur = _dramaHubState.value
        _dramaHubState.value = cur.copy(
            favorites = favList,
            dramas = if (cur.selectedCategory == ShortDramaEngine.CATEGORY_FAVORITES && cur.searchKeyword.isBlank()) {
                favList
            } else {
                cur.dramas
            }
        )
        emitToast(if (nowFav) "⭐ 已加入收藏：《${drama.title}》" else "已移出收藏：《${drama.title}》")
    }

    fun saveDramaWatchProgress(drama: DramaItem, episodeIndex: Int, episodeTitle: String, positionMs: Long) {
        val hist = dramaLibraryStore.recordWatchProgress(
            drama = drama,
            episodeIndex = episodeIndex,
            episodeTitle = episodeTitle,
            positionMs = positionMs
        )
        _dramaHubState.value = _dramaHubState.value.copy(watchHistory = hist)
    }

    fun clearDramaWatchHistory() {
        val cleared = dramaLibraryStore.clearWatchHistory()
        val cur = _dramaHubState.value
        _dramaHubState.value = cur.copy(
            watchHistory = cleared,
            dramas = if (cur.selectedCategory == ShortDramaEngine.CATEGORY_HISTORY && cur.searchKeyword.isBlank()) {
                emptyList()
            } else {
                cur.dramas
            }
        )
        emitToast("已清空漫剧/短剧观看历史")
    }

    /**
     * 一键续播（若存在观看历史则直接从上次集数与毫秒进度恢复连播，否则打开选集弹窗）
     */
    fun resumeDramaFromRecord(drama: DramaItem) {
        val record = dramaLibraryStore.getWatchRecord(drama.id)
        if (record == null) {
            openDramaEpisodes(drama)
            return
        }
        if (_dramaHubState.value.resolvingPlay) return
        _dramaHubState.value = _dramaHubState.value.copy(resolvingPlay = true)
        viewModelScope.launch {
            try {
                val eps = shortDramaEngine.loadEpisodes(drama)
                if (eps.isEmpty()) {
                    emitToast("该剧集暂未返回可用分集列表")
                    return@launch
                }
                val targetEp = eps.firstOrNull { it.index == record.lastEpisodeIndex } ?: eps.first()
                startOrSwitchDramaSession(
                    drama = drama,
                    episodes = eps,
                    episode = targetEp,
                    resumePosMs = if (targetEp.index == record.lastEpisodeIndex) record.lastPositionMs else 0L
                )
            } catch (e: Exception) {
                emitToast(e.message ?: "续播解析失败")
            } finally {
                _dramaHubState.value = _dramaHubState.value.copy(resolvingPlay = false)
            }
        }
    }

    fun playDramaEpisode(drama: DramaItem, episode: DramaEpisode, resumePositionMs: Long = 0L) {
        if (_dramaHubState.value.resolvingPlay) return
        _dramaHubState.value = _dramaHubState.value.copy(resolvingPlay = true)
        dramaSwitchJob?.cancel()
        dramaSwitchJob = viewModelScope.launch {
            try {
                val existingEps = _dramaHubState.value.let { hub ->
                    if (hub.selectedDrama?.id == drama.id && hub.episodes.isNotEmpty()) hub.episodes else null
                } ?: _dramaPlayerSession.value?.let { sess ->
                    if (sess.drama.id == drama.id && sess.episodes.isNotEmpty()) sess.episodes else null
                } ?: shortDramaEngine.loadEpisodes(drama)

                val fullEps = if (existingEps.isNotEmpty()) existingEps else listOf(episode)
                startOrSwitchDramaSession(
                    drama = drama,
                    episodes = fullEps,
                    episode = episode,
                    resumePosMs = resumePositionMs
                )
                // 进入专属竖屏沉浸播放器后自动收起选集弹窗，剧单由 DramaPlaybackSession 独立持有，确保无限连播不中断
                _dramaHubState.value = _dramaHubState.value.copy(
                    selectedDrama = null,
                    loadingDetail = false
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                emitToast(e.message ?: "解析播放地址失败")
            } finally {
                _dramaHubState.value = _dramaHubState.value.copy(resolvingPlay = false)
            }
        }
    }

    fun switchDramaPlayerEpisode(episode: DramaEpisode) {
        val currentSession = _dramaPlayerSession.value ?: return
        _dramaPlayerSession.value = currentSession.copy(switchingEpisode = true)
        dramaSwitchJob?.cancel()
        dramaSwitchJob = viewModelScope.launch {
            try {
                startOrSwitchDramaSession(
                    drama = currentSession.drama,
                    episodes = currentSession.episodes,
                    episode = episode,
                    resumePosMs = 0L
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _dramaPlayerSession.value = _dramaPlayerSession.value?.copy(switchingEpisode = false)
                emitToast(e.message ?: "切换分集失败")
            }
        }
    }

    fun closeDramaPlayer() {
        dramaSwitchJob?.cancel()
        _dramaPlayerSession.value = null
    }

    private suspend fun startOrSwitchDramaSession(
        drama: DramaItem,
        episodes: List<DramaEpisode>,
        episode: DramaEpisode,
        resumePosMs: Long
    ) {
        val cacheKey = "${drama.id}|${episode.index}"
        val resolved = prewarmedDramaStreams[cacheKey]
            ?: shortDramaEngine.resolvePlayableEpisode(drama, episode).also {
                prewarmedDramaStreams[cacheKey] = it
            }

        val hist = dramaLibraryStore.recordWatchProgress(
            drama = drama,
            episodeIndex = resolved.index,
            episodeTitle = resolved.title,
            positionMs = resumePosMs
        )
        _dramaHubState.value = _dramaHubState.value.copy(watchHistory = hist)

        // 关闭直播播放器以避免双解码器冲突
        _playingLiveItem.value = null
        _dramaPlayerSession.value = DramaPlaybackSession(
            drama = drama,
            episodes = episodes,
            currentEpisode = resolved,
            resolvedStreamUrl = resolved.playTokenOrUrl,
            referer = resolved.referer,
            userAgent = resolved.userAgent,
            resumePositionMs = resumePosMs,
            switchingEpisode = false
        )

        // 后台异步预解析下一集视频流，实现单集播完自动切入下一集 0 等待
        val curIdx = episodes.indexOfFirst { it.index == episode.index }
        if (curIdx >= 0 && curIdx + 1 < episodes.size) {
            val nextEp = episodes[curIdx + 1]
            val nextKey = "${drama.id}|${nextEp.index}"
            if (!prewarmedDramaStreams.containsKey(nextKey)) {
                viewModelScope.launch(threadPoolManager.probeIoDispatcher) {
                    runCatching {
                        val nextResolved = shortDramaEngine.resolvePlayableEpisode(drama, nextEp)
                        if (prewarmedDramaStreams.size > 200) prewarmedDramaStreams.clear()
                        prewarmedDramaStreams[nextKey] = nextResolved
                    }
                }
            }
        }
    }

    fun getExportDramaJsonOrNull(): String? {
        val ok = _dramaHubState.value.exportRepos.filter { it.available }
        val gwUrl = if (_lanShareState.value.running) _lanShareState.value.lanDirectSingleUrl else ""
        if (ok.isEmpty() && gwUrl.isBlank()) {
            // 即便尚未完成外网多仓扫描，也允许直接导出免插件原生直连单仓 JSON
            return shortDramaEngine.buildStandaloneTvBoxSingleRepoJson()
        }
        return shortDramaEngine.buildTvBoxExportJson(ok, gwUrl)
    }

    /**
     * 生成免插件、免后台、永久独立可用的「影视仓原生漫剧/短剧直连单仓 JSON」
     */
    fun getStandaloneTvBoxDirectSingleJson(): String {
        val liveUrl = if (_lanShareState.value.running) _lanShareState.value.lanDirectSingleUrl.substringBeforeLast('/') + "/live.txt" else ""
        return shortDramaEngine.buildStandaloneTvBoxSingleRepoJson(liveTxtUrl = liveUrl)
    }

    fun writeStandaloneTvBoxDirectSingleToUri(targetUri: Uri) {
        val text = getStandaloneTvBoxDirectSingleJson()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                getApplication<Application>().contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                    out.write(text.toByteArray(Charsets.UTF_8))
                    out.flush()
                } ?: error("无法打开文件输出流")
            }.onSuccess {
                withContext(Dispatchers.Main) {
                    emitToast("免插件直连单仓导出成功！影视仓填入 clan:// 本地路径或网络地址即可永久直看")
                }
            }.onFailure { err ->
                withContext(Dispatchers.Main) { emitToast("导出失败：${err.message}") }
            }
        }
    }

    fun getExportDramaBclOrNull(): String? {
        val ok = _dramaHubState.value.exportRepos.filter { it.available }
        if (ok.isEmpty()) {
            emitToast("请先等待短剧接口仓测速完成")
            return null
        }
        return shortDramaEngine.buildBiecuileExportJson(ok)
    }

    fun writeExportDramaJsonToUri(targetUri: Uri) {
        val text = getExportDramaJsonOrNull() ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                getApplication<Application>().contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                    out.write(text.toByteArray(Charsets.UTF_8))
                    out.flush()
                } ?: error("无法打开文件输出流")
            }.onSuccess {
                withContext(Dispatchers.Main) { emitToast("短剧/漫剧 TVBox 配置导出成功") }
            }.onFailure { err ->
                withContext(Dispatchers.Main) { emitToast("导出失败：${err.message}") }
            }
        }
    }

    fun writeExportDramaBclToUri(targetUri: Uri) {
        val text = getExportDramaBclOrNull() ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                getApplication<Application>().contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                    out.write(text.toByteArray(Charsets.UTF_8))
                    out.flush()
                } ?: error("无法打开 .bcl 文件输出流")
            }.onSuccess {
                withContext(Dispatchers.Main) { emitToast("短剧/漫剧 BCL 配置导出成功") }
            }.onFailure { err ->
                withContext(Dispatchers.Main) { emitToast("BCL 导出失败：${err.message}") }
            }
        }
    }

    // ==================== V4.1 本机(127.0.0.1) + 局域网(LAN) 一键直连影视仓网关服务 ====================

    private fun buildAllInOneYscMultiJson(baseOrigin: String): String {
        val cleanBase = baseOrigin.trimEnd('/')
        val entries = ArrayList<ExportedUrlEntry>()
        // 1. 置顶助手实时直通单仓（包含全果系短剧网关 + 4大AI漫剧直连站 + 防试音直播）
        entries.add(
            ExportedUrlEntry(
                name = "🚀 助手直通车｜漫剧+果系短剧+防试音直播",
                url = "$cleanBase/ysc_direct.json"
            )
        )
        // 2. 合并已测速可用的影视源单仓
        val seen = HashSet<String>()
        _exportedConfig.value?.urls?.forEach { u ->
            if (seen.add(u.url)) {
                entries.add(u)
            }
        }
        // 3. 合并已测速可用的短剧/漫剧单仓
        _dramaHubState.value.exportRepos.filter { it.available }.forEach { r ->
            if (seen.add(r.url)) {
                entries.add(ExportedUrlEntry(name = "🎬 ${r.name}", url = r.url))
            }
        }
        // 4. 若用户尚未执行全网扫描，自动附带精选高速主仓兜底，确保刚装好点「一键导入影视仓」就能立即看大片+漫短剧
        if (entries.size <= 1) {
            listOf(
                "🌟 饭太硬主线" to "http://www.饭太硬.net/tv",
                "🌟 肥猫主线" to "http://肥猫.com",
                "🌟 王二小放牛娃" to "https://9280.kstore.vip/newwex.json",
                "🌟 潇洒影视专线" to "https://cnb.cool/fish2018/xs/-/git/raw/main/api.json"
            ).forEach { (n, u) ->
                if (seen.add(u)) entries.add(ExportedUrlEntry(name = n, url = u))
            }
        }
        return repository.formatExportConfigJson(ExportedUrlsConfig(urls = entries))
    }

    /**
     * 确保本机/局域网直连网关处于开启状态并返回最新状态（同手机移动流量下无需 Wi-Fi 亦可通过 127.0.0.1 直连影视仓）
     */
    fun ensureDirectServerRunning(): LanShareState? {
        val existing = lanShareServer
        if (existing != null && existing.isRunning()) {
            val latestIp = NetworkCapabilityDetector.findLocalLanIpv4().orEmpty()
            if (latestIp != _lanShareState.value.ipAddress) {
                _lanShareState.value = _lanShareState.value.copy(ipAddress = latestIp)
            }
            return _lanShareState.value
        }
        return startDirectServerInternal(silentToast = true)
    }

    fun toggleLanShareServer() {
        val existing = lanShareServer
        if (existing != null && existing.isRunning()) {
            existing.stop()
            lanShareServer = null
            _lanShareState.value = LanShareState(running = false)
            emitToast("已关闭影视仓直连与局域网订阅服务")
            return
        }
        startDirectServerInternal(silentToast = false)
    }

    private fun startDirectServerInternal(silentToast: Boolean): LanShareState? {
        val ip = NetworkCapabilityDetector.findLocalLanIpv4().orEmpty()

        val server = LocalLanShareServer(
            vodJsonProvider = {
                getExportConfigJsonOrNull() ?: buildAllInOneYscMultiJson("http://${ip.ifBlank { "127.0.0.1" }}:9898")
            },
            vodBclProvider = {
                getExportBclOrNull() ?: """{"app":"langhuan","version":1,"sources":[],"exportedAt":""}"""
            },
            localPackZipProvider = {
                cachedLocalPackZipBytes
            },
            liveM3uProvider = {
                getExportM3uOrNull() ?: run {
                    val snap = _liveSnapshot.value ?: return@run "#EXTM3U\n"
                    val autoBest = snap.groups.flatMapTo(LinkedHashSet()) {
                        LivePlaylistParser.selectOptimalUrlsForGroup(it)
                    }
                    LivePlaylistParser.buildM3uPlaylist(snap.groups, autoBest)
                }
            },
            liveTxtProvider = {
                getExportTvBoxTxtOrNull() ?: run {
                    val snap = _liveSnapshot.value ?: return@run ""
                    val autoBest = snap.groups.flatMapTo(LinkedHashSet()) {
                        LivePlaylistParser.selectOptimalUrlsForGroup(it)
                    }
                    LivePlaylistParser.buildTvBoxTxtPlaylist(snap.groups, autoBest)
                }
            },
            duanjuJsonProvider = { baseOrigin ->
                val ok = _dramaHubState.value.exportRepos.filter { it.available }
                shortDramaEngine.buildTvBoxExportJson(ok, "$baseOrigin/ysc_direct.json")
            },
            duanjuBclProvider = {
                val ok = _dramaHubState.value.exportRepos.filter { it.available }
                shortDramaEngine.buildBiecuileExportJson(ok)
            },
            yscAllInOneMultiProvider = { baseOrigin ->
                buildAllInOneYscMultiJson(baseOrigin)
            },
            yscDirectSingleProvider = { baseOrigin ->
                shortDramaEngine.buildGatewayTvBoxSingleRepoJson(baseOrigin)
            },
            cmsGatewayHandler = { providerId, query, baseOrigin ->
                shortDramaEngine.serveMacCmsGatewayJson(providerId, query, baseOrigin)
            },
            playRedirectResolver = { providerId, sourceId, epIndex ->
                shortDramaEngine.resolveGatewayRedirectUrl(providerId, sourceId, epIndex)
            },
            comicYiciyuanProvider = {
                val items = _comicSnapshot.value?.items?.filter { it.available && it.origin == ComicSourceOrigin.YICIYUAN }.orEmpty()
                comicEngine.buildExportJson(items, ComicSourceOrigin.YICIYUAN)
            },
            comicLegadoProvider = {
                val items = _comicSnapshot.value?.items?.filter { it.available && it.origin == ComicSourceOrigin.LEGADO }.orEmpty()
                comicEngine.buildExportJson(items, ComicSourceOrigin.LEGADO)
            },
            onRequestServed = { count ->
                _lanShareState.value = _lanShareState.value.copy(requestCount = count)
            }
        )

        return server.start(preferredPort = 9898).fold(
            onSuccess = { port ->
                lanShareServer = server
                val newState = LanShareState(
                    running = true,
                    ipAddress = ip,
                    port = port,
                    requestCount = 0
                )
                _lanShareState.value = newState
                if (!silentToast) {
                    val msg = if (ip.isNotBlank()) {
                        "直连服务已开启：本机 127.0.0.1:$port / 电视 $ip:$port"
                    } else {
                        "本机直连已开启：http://127.0.0.1:$port/ysc_duo.json"
                    }
                    emitToast(msg)
                }
                newState
            },
            onFailure = { err ->
                _lanShareState.value = LanShareState(running = false, error = err.message.orEmpty())
                emitToast("启动直连服务失败：${err.message}")
                null
            }
        )
    }

    override fun onCleared() {
        super.onCleared()
        lanShareServer?.stop()
        lanShareServer = null
    }

    private fun startTelemetryTicker() {
        telemetryJob?.cancel()
        telemetryJob = viewModelScope.launch {
            while (isActive) {
                refreshTelemetryOnce()
                delay(150L)
            }
        }
    }

    private fun stopTelemetryTickerIfIdle() {
        if (!_isRunning.value && !_isLiveRunning.value && !_isComicRunning.value && !_localPackProgress.value.running) {
            telemetryJob?.cancel()
            telemetryJob = null
        }
    }

    private fun refreshTelemetryOnce() {
        _telemetry.value = threadPoolManager.snapshotTelemetry(
            inFlightHttpCalls = httpClient.inFlightCallCount(),
            singleFlightCacheHits = probeEngine.currentSingleFlightHits()
        )
    }

    private fun emitToast(msg: String) {
        _snackbarEvents.tryEmit(msg)
    }
}
