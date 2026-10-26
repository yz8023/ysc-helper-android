package com.ysc.helper.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ysc.helper.YscApplication
import com.ysc.helper.data.local.ScanHistoryEntity
import com.ysc.helper.model.ExportedUrlsConfig
import com.ysc.helper.model.FilterState
import com.ysc.helper.model.ProbeSettings
import com.ysc.helper.model.RepoKind
import com.ysc.helper.model.RepoNode
import com.ysc.helper.model.ScanProgress
import com.ysc.helper.model.ScanStage
import com.ysc.helper.model.ScanStatistics
import com.ysc.helper.model.SeedLine
import com.ysc.helper.model.SpeedGrade
import com.ysc.helper.model.ThreadPoolTelemetry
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
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

enum class AppTab(val title: String) {
    TASK("任务"),
    RESULT("结果"),
    HISTORY("历史")
}

data class FilteredTreeData(
    val visibleRoots: List<RepoNode> = emptyList(),
    val matchedNodeCount: Int = 0,
    val autoExpandedIds: Set<String> = emptySet()
)

@OptIn(FlowPreview::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val yscApp = application as YscApplication
    private val repository = yscApp.repository
    private val probeEngine = yscApp.probeEngine
    private val threadPoolManager = yscApp.threadPoolManager
    private val httpClient = yscApp.probeHttpClient

    private val _activeTab = MutableStateFlow(AppTab.TASK)
    val activeTab: StateFlow<AppTab> = _activeTab.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _progress = MutableStateFlow(ScanProgress())
    val progress: StateFlow<ScanProgress> = _progress.asStateFlow()

    private val _telemetry = MutableStateFlow(ThreadPoolTelemetry())
    val telemetry: StateFlow<ThreadPoolTelemetry> = _telemetry.asStateFlow()

    private val _roots = MutableStateFlow<List<RepoNode>>(emptyList())
    val roots: StateFlow<List<RepoNode>> = _roots.asStateFlow()

    private val _exportedConfig = MutableStateFlow<ExportedUrlsConfig?>(null)
    val exportedConfig: StateFlow<ExportedUrlsConfig?> = _exportedConfig.asStateFlow()

    private val _statistics = MutableStateFlow(ScanStatistics())
    val statistics: StateFlow<ScanStatistics> = _statistics.asStateFlow()

    private val _filterState = MutableStateFlow(FilterState())
    val filterState: StateFlow<FilterState> = _filterState.asStateFlow()

    private val _expandedNodeIds = MutableStateFlow<Set<String>>(emptySet())
    val expandedNodeIds: StateFlow<Set<String>> = _expandedNodeIds.asStateFlow()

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

    /**
     * 带 180ms 输入防抖（Debounce）与后台 CPU 线程计算的树形过滤器：
     * 彻底修复原版 index.html L653-662 父多仓被隐藏后内部匹配子仓全部消失、计数与显示不一致的严重缺陷！
     */
    val filteredTree: StateFlow<FilteredTreeData> = combine(
        _roots,
        _filterState.debounce { f -> if (f.keyword.isEmpty()) 0L else 180L }
    ) { roots, filter ->
        computeFilteredTree(roots, filter)
    }
        .flowOn(threadPoolManager.cpuParseDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = FilteredTreeData()
        )

    private var activeScanJob: Job? = null
    private var telemetryJob: Job? = null

    init {
        // 启动时仅异步恢复一次最近快照（修复原版 DOMContentLoaded + readyState 双重渲染 Bug）
        viewModelScope.launch {
            val restored = repository.loadLatestSnapshot()
            if (restored != null) {
                val (_, snap) = restored
                _roots.value = snap.roots
                _exportedConfig.value = snap.exportedConfig
                _statistics.value = snap.statistics
            }
            refreshTelemetryOnce()
        }
    }

    fun selectTab(tab: AppTab) {
        _activeTab.value = tab
    }

    fun updateKeyword(keyword: String) {
        _filterState.value = _filterState.value.copy(keyword = keyword)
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
        val allMultiIds = HashSet<String>()
        fun collect(node: RepoNode) {
            if (node.kind.isMulti && node.children.isNotEmpty()) {
                allMultiIds.add(node.id)
                node.children.forEach(::collect)
            }
        }
        _roots.value.forEach(::collect)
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
                startScan(onlyCustomSeeds = true)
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
     * 启动原生多线程搜寻 + 深度展开 + 并发测速流水线
     */
    fun startScan(onlyCustomSeeds: Boolean = false) {
        if (_isRunning.value) {
            emitToast("多线程任务正在运行中...")
            return
        }

        val currentSettings = settings.value
        val seeds = customSeeds.value
        if (onlyCustomSeeds && seeds.isEmpty()) {
            emitToast("请先添加至少一条自定义接口地址")
            return
        }

        yscApp.currentHttpsOnlyPolicy = currentSettings.httpsOnly
        _isRunning.value = true
        _activeTab.value = AppTab.TASK
        startTelemetryTicker()

        activeScanJob = viewModelScope.launch {
            try {
                val output = probeEngine.executeFullScan(
                    customSeeds = seeds,
                    includeBuiltInSeeds = !onlyCustomSeeds,
                    scrapeAggregators = !onlyCustomSeeds,
                    settings = currentSettings,
                    onProgress = { prog ->
                        _progress.value = prog
                    }
                )

                _roots.value = output.roots
                _exportedConfig.value = output.exportedConfig
                _statistics.value = output.statistics

                repository.saveScanOutput(output)
                _activeTab.value = AppTab.RESULT
                emitToast(
                    "验证完成：共扫描 ${output.statistics.totalNodesScanned} 节点，" +
                        "导出 ${output.statistics.exportableUniqueCount} 条去重可用单仓"
                )
            } catch (_: CancellationException) {
                httpClient.cancelAllCalls()
                _progress.value = _progress.value.copy(stage = ScanStage.CANCELLED, currentUrl = "已停止所有工作线程与网络连接")
                emitToast("已取消当前检测任务")
            } catch (e: Exception) {
                _progress.value = _progress.value.copy(stage = ScanStage.FAILED, currentUrl = e.message ?: "未知异常")
                emitToast("执行出错：${e.message ?: e.javaClass.simpleName}")
            } finally {
                _isRunning.value = false
                stopTelemetryTicker()
                refreshTelemetryOnce()
            }
        }
    }

    /**
     * 一键即时取消任务（立即中断所有协程与底层正在握手的 OkHttp Socket）
     */
    fun cancelScan() {
        if (!_isRunning.value) return
        httpClient.cancelAllCalls()
        activeScanJob?.cancel()
    }

    fun restoreHistory(id: Long) {
        viewModelScope.launch {
            val pair = repository.loadSnapshotById(id)
            if (pair == null) {
                emitToast("历史快照文件不存在或已损坏")
                return@launch
            }
            val (_, snap) = pair
            _roots.value = snap.roots
            _exportedConfig.value = snap.exportedConfig
            _statistics.value = snap.statistics
            _activeTab.value = AppTab.RESULT
            emitToast("已恢复历史验证结果")
        }
    }

    fun deleteHistory(id: Long) {
        viewModelScope.launch {
            repository.deleteHistoryById(id)
            emitToast("已删除该历史归档")
        }
    }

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

    private fun startTelemetryTicker() {
        telemetryJob?.cancel()
        telemetryJob = viewModelScope.launch {
            while (isActive) {
                refreshTelemetryOnce()
                delay(150L)
            }
        }
    }

    private fun stopTelemetryTicker() {
        telemetryJob?.cancel()
        telemetryJob = null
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

    private fun computeFilteredTree(roots: List<RepoNode>, filter: FilterState): FilteredTreeData {
        val q = filter.keyword.trim().lowercase(Locale.ROOT)
        val hasAnyFilter = q.isNotEmpty() ||
            filter.kind != null ||
            filter.availableOnly != null ||
            filter.speedGrade != null

        if (!hasAnyFilter) {
            var allCount = 0
            fun countAll(n: RepoNode) {
                allCount++
                n.children.forEach(::countAll)
            }
            roots.forEach(::countAll)
            return FilteredTreeData(visibleRoots = roots, matchedNodeCount = allCount)
        }

        var matchedCount = 0
        val autoExpand = HashSet<String>()

        fun matchesSelf(node: RepoNode): Boolean {
            if (q.isNotEmpty()) {
                val hay = "${node.name} ${node.url}".lowercase(Locale.ROOT)
                if (!hay.contains(q)) return false
            }
            if (filter.kind != null && node.kind != filter.kind) return false
            if (filter.availableOnly != null && node.available != filter.availableOnly) return false
            if (filter.speedGrade != null && node.speedGrade != filter.speedGrade) return false
            return true
        }

        fun filterNode(node: RepoNode): RepoNode? {
            val filteredKids = node.children.mapNotNull(::filterNode)
            val selfOk = matchesSelf(node)
            if (selfOk) matchedCount++

            return when {
                filteredKids.isNotEmpty() -> {
                    autoExpand.add(node.id)
                    node.copy(children = filteredKids)
                }
                selfOk -> node.copy(children = emptyList())
                else -> null
            }
        }

        val visible = roots.mapNotNull(::filterNode)
        return FilteredTreeData(
            visibleRoots = visible,
            matchedNodeCount = matchedCount,
            autoExpandedIds = autoExpand
        )
    }
}
