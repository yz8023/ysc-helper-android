package com.ysc.helper.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ysc.helper.YscApplication
import com.ysc.helper.audio.AudioMediaEngine
import com.ysc.helper.audio.AudioSeedProvider
import com.ysc.helper.audio.MusicLyricsEngine
import com.ysc.helper.comic.ComicReaderEngine
import com.ysc.helper.data.local.ScanHistoryEntity
import com.ysc.helper.duanju.ShortDramaEngine
import com.ysc.helper.live.LivePlaylistParser
import com.ysc.helper.model.AudioPlayableItem
import com.ysc.helper.model.AudioPlaybackSession
import com.ysc.helper.model.AudioSourceKind
import com.ysc.helper.model.AudioSourceSnapshot
import com.ysc.helper.model.BiecuileExporter
import com.ysc.helper.model.ComicBookItem
import com.ysc.helper.model.ComicChapterItem
import com.ysc.helper.model.ComicLoadedChapterBlock
import com.ysc.helper.model.ComicReaderSession
import com.ysc.helper.model.ComicScanSnapshot
import com.ysc.helper.model.ComicSourceOrigin
import com.ysc.helper.model.DanmuSourceItem
import com.ysc.helper.model.DramaEpisode
import com.ysc.helper.model.DramaHubState
import com.ysc.helper.model.DramaItem
import com.ysc.helper.model.DramaPlaybackSession
import com.ysc.helper.model.ExportedUrlEntry
import com.ysc.helper.model.ExportedUrlsConfig
import com.ysc.helper.model.FavoriteCategory
import com.ysc.helper.model.FilterState
import com.ysc.helper.model.GlobalFavoriteItem
import com.ysc.helper.model.GlobalFavoritesStatistics
import com.ysc.helper.model.LanShareState
import com.ysc.helper.model.LiveChannelGroup
import com.ysc.helper.model.LiveChannelItem
import com.ysc.helper.model.LiveScanSnapshot
import com.ysc.helper.model.LocalPackProgress
import com.ysc.helper.model.MeSubTab
import com.ysc.helper.model.MusicPlayMode
import com.ysc.helper.model.NovelAdInspectionReport
import com.ysc.helper.model.NovelAdOccurrence
import com.ysc.helper.model.NovelBookItem
import com.ysc.helper.model.NovelChapterItem
import com.ysc.helper.model.NovelDownloadProgress
import com.ysc.helper.model.NovelExactProgress
import com.ysc.helper.model.NovelLoadedChapterBlock
import com.ysc.helper.model.NovelReaderSession
import com.ysc.helper.model.NovelScanSnapshot
import com.ysc.helper.model.OfflineMusicRecord
import com.ysc.helper.model.OfflineNovelRecord
import com.ysc.helper.model.ProbeSettings
import com.ysc.helper.model.ReadHubSubTab
import com.ysc.helper.model.ReadableSourceOption
import com.ysc.helper.model.SourceCategoryOption
import com.ysc.helper.novel.NovelEngine
import com.ysc.helper.model.RepoKind
import com.ysc.helper.model.RepoNode
import com.ysc.helper.model.RepoTreeSorter
import com.ysc.helper.model.RuntimeLogEntry
import com.ysc.helper.model.ScanProgress
import com.ysc.helper.model.ScanStage
import com.ysc.helper.model.ScanStatistics
import com.ysc.helper.model.SeedLine
import com.ysc.helper.model.SourceHubSubTab
import com.ysc.helper.model.SpeedGrade
import com.ysc.helper.model.ThreadPoolTelemetry
import com.ysc.helper.model.WatchListenSubTab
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
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * V5.0 全能媒体工作站 4 栏「源用分离」主导航
 */
enum class AppTab(val title: String) {
    SOURCE_HUB("源中心"),
    WATCH_LISTEN("视听厅"),
    READ_HUB("书漫阁"),
    FAVORITES_ME("收藏与我的")
}

data class FilteredTreeData(
    val visibleRoots: List<RepoNode> = emptyList(),
    val matchedNodeCount: Int = 0,
    val keywordMatchedMultiIds: Set<String> = emptySet(),
    val expandableMultiIds: Set<String> = emptySet()
)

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
    private val comicReaderEngine = yscApp.comicReaderEngine
    private val novelEngine = yscApp.novelEngine
    private val audioMediaEngine = yscApp.audioMediaEngine
    private val shortDramaEngine = yscApp.shortDramaEngine
    private val dramaLibraryStore = yscApp.dramaLibraryStore
    private val unifiedFavoritesStore = yscApp.unifiedFavoritesStore
    private val threadPoolManager = yscApp.threadPoolManager
    private val httpClient = yscApp.probeHttpClient

    private val prettyJson = Json { prettyPrint = true; encodeDefaults = true }
    private val logSeq = AtomicLong(1L)

    // ==================== 4 栏主导航与二级分段状态 ====================
    private val _activeTab = MutableStateFlow(AppTab.SOURCE_HUB)
    val activeTab: StateFlow<AppTab> = _activeTab.asStateFlow()

    private val _sourceHubSubTab = MutableStateFlow(SourceHubSubTab.VOD)
    val sourceHubSubTab: StateFlow<SourceHubSubTab> = _sourceHubSubTab.asStateFlow()

    private val _watchListenSubTab = MutableStateFlow(WatchListenSubTab.DRAMA_VOD)
    val watchListenSubTab: StateFlow<WatchListenSubTab> = _watchListenSubTab.asStateFlow()

    private val _readHubSubTab = MutableStateFlow(ReadHubSubTab.COMIC_READER)
    val readHubSubTab: StateFlow<ReadHubSubTab> = _readHubSubTab.asStateFlow()

    private val _meSubTab = MutableStateFlow(MeSubTab.GLOBAL_FAVORITES)
    val meSubTab: StateFlow<MeSubTab> = _meSubTab.asStateFlow()

    // ==================== 1A. 源中心：影视源（含迁入的全网扫描控制台） ====================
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

    private val _localPackProgress = MutableStateFlow(LocalPackProgress())
    val localPackProgress: StateFlow<LocalPackProgress> = _localPackProgress.asStateFlow()

    @Volatile
    private var cachedLocalPackZipBytes: ByteArray? = null

    // ==================== 1B. 源中心：直播源 ====================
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

    // ==================== 1C. 源中心：漫画源 ====================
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

    // ==================== 1D. 源中心：小说源（独立抓取 + 独立统计） ====================
    private val _isNovelSourceRunning = MutableStateFlow(false)
    val isNovelSourceRunning: StateFlow<Boolean> = _isNovelSourceRunning.asStateFlow()

    private val _novelSourceProgress = MutableStateFlow(ScanProgress())
    val novelSourceProgress: StateFlow<ScanProgress> = _novelSourceProgress.asStateFlow()

    private val _novelScanSnapshot = MutableStateFlow<NovelScanSnapshot?>(null)
    val novelScanSnapshot: StateFlow<NovelScanSnapshot?> = _novelScanSnapshot.asStateFlow()

    private val _novelSourceKeyword = MutableStateFlow("")
    val novelSourceKeyword: StateFlow<String> = _novelSourceKeyword.asStateFlow()

    private val _novelSourceOnlyAvailable = MutableStateFlow(true)
    val novelSourceOnlyAvailable: StateFlow<Boolean> = _novelSourceOnlyAvailable.asStateFlow()

    // ==================== 1E. 源中心：音乐源 & 听书源（双独立抓取 + 双独立统计） ====================
    private val _isMusicSourceRunning = MutableStateFlow(false)
    val isMusicSourceRunning: StateFlow<Boolean> = _isMusicSourceRunning.asStateFlow()

    private val _musicSourceProgress = MutableStateFlow(ScanProgress())
    val musicSourceProgress: StateFlow<ScanProgress> = _musicSourceProgress.asStateFlow()

    private val _musicSourceSnapshot = MutableStateFlow<AudioSourceSnapshot?>(null)
    val musicSourceSnapshot: StateFlow<AudioSourceSnapshot?> = _musicSourceSnapshot.asStateFlow()

    private val _isAudiobookSourceRunning = MutableStateFlow(false)
    val isAudiobookSourceRunning: StateFlow<Boolean> = _isAudiobookSourceRunning.asStateFlow()

    private val _audiobookSourceProgress = MutableStateFlow(ScanProgress())
    val audiobookSourceProgress: StateFlow<ScanProgress> = _audiobookSourceProgress.asStateFlow()

    private val _audiobookSourceSnapshot = MutableStateFlow<AudioSourceSnapshot?>(null)
    val audiobookSourceSnapshot: StateFlow<AudioSourceSnapshot?> = _audiobookSourceSnapshot.asStateFlow()

    // ==================== 1F. 源中心：悟道者 12 路弹幕库独立测速 ====================
    private val _isDanmuProbing = MutableStateFlow(false)
    val isDanmuProbing: StateFlow<Boolean> = _isDanmuProbing.asStateFlow()

    private val _danmuSources = MutableStateFlow<List<DanmuSourceItem>>(AudioSeedProvider.DEFAULT_WUDAOZHE_DANMU_APIS)
    val danmuSources: StateFlow<List<DanmuSourceItem>> = _danmuSources.asStateFlow()

    // ==================== 2A. 视听厅：10 引擎漫短剧 + 爱看机器人 ====================
    private val _dramaHubState = MutableStateFlow(
        DramaHubState(
            favorites = dramaLibraryStore.getFavorites(),
            watchHistory = dramaLibraryStore.getHistory()
        )
    )
    val dramaHubState: StateFlow<DramaHubState> = _dramaHubState.asStateFlow()

    private val _dramaPlayerSession = MutableStateFlow<DramaPlaybackSession?>(null)
    val dramaPlayerSession: StateFlow<DramaPlaybackSession?> = _dramaPlayerSession.asStateFlow()

    private val prewarmedDramaStreams = ConcurrentHashMap<String, DramaEpisode>()
    private var dramaSwitchJob: Job? = null
    private var dramaInitialized = false

    // ==================== 2B. 视听厅：在线听书 & 在线音乐试听/下载/LRC歌词 ====================
    private val _audiobookProvider = MutableStateFlow(AudioMediaEngine.PROVIDER_ALL)
    val audiobookProvider: StateFlow<String> = _audiobookProvider.asStateFlow()

    private val _audiobookCategory = MutableStateFlow(AudioMediaEngine.AUDIOBOOK_CATEGORIES.first().first)
    val audiobookCategory: StateFlow<String> = _audiobookCategory.asStateFlow()

    private val _audiobookKeyword = MutableStateFlow("")
    val audiobookKeyword: StateFlow<String> = _audiobookKeyword.asStateFlow()

    private val _audiobookItems = MutableStateFlow<List<AudioPlayableItem>>(emptyList())
    val audiobookItems: StateFlow<List<AudioPlayableItem>> = _audiobookItems.asStateFlow()

    private val _loadingAudiobooks = MutableStateFlow(false)
    val loadingAudiobooks: StateFlow<Boolean> = _loadingAudiobooks.asStateFlow()

    private val _selectedAudioAlbum = MutableStateFlow<AudioPlayableItem?>(null)
    val selectedAudioAlbum: StateFlow<AudioPlayableItem?> = _selectedAudioAlbum.asStateFlow()

    private val _audioAlbumTracks = MutableStateFlow<List<AudioPlayableItem>>(emptyList())
    val audioAlbumTracks: StateFlow<List<AudioPlayableItem>> = _audioAlbumTracks.asStateFlow()

    private val _loadingAlbumTracks = MutableStateFlow(false)
    val loadingAlbumTracks: StateFlow<Boolean> = _loadingAlbumTracks.asStateFlow()

    private val _musicProvider = MutableStateFlow(AudioMediaEngine.PROVIDER_ALL)
    val musicProvider: StateFlow<String> = _musicProvider.asStateFlow()

    private val _musicCategory = MutableStateFlow(AudioMediaEngine.MUSIC_CATEGORIES.first())
    val musicCategory: StateFlow<String> = _musicCategory.asStateFlow()

    private val _musicKeyword = MutableStateFlow("")
    val musicKeyword: StateFlow<String> = _musicKeyword.asStateFlow()

    private val _musicItems = MutableStateFlow<List<AudioPlayableItem>>(emptyList())
    val musicItems: StateFlow<List<AudioPlayableItem>> = _musicItems.asStateFlow()

    private val _loadingMusic = MutableStateFlow(false)
    val loadingMusic: StateFlow<Boolean> = _loadingMusic.asStateFlow()

    private val _offlineMusicRecords = MutableStateFlow<List<OfflineMusicRecord>>(audioMediaEngine.getOfflineMusicRecords())
    val offlineMusicRecords: StateFlow<List<OfflineMusicRecord>> = _offlineMusicRecords.asStateFlow()

    private val _downloadingMusicIds = MutableStateFlow<Set<String>>(emptySet())
    val downloadingMusicIds: StateFlow<Set<String>> = _downloadingMusicIds.asStateFlow()

    private val _audioPlaybackSession = MutableStateFlow<AudioPlaybackSession?>(null)
    val audioPlaybackSession: StateFlow<AudioPlaybackSession?> = _audioPlaybackSession.asStateFlow()

    @Volatile
    private var pendingMusicExportTrackId: String? = null
    private var audiobookInitialized = false
    private var musicInitialized = false

    // ==================== 3A. 书漫阁：内置+扫描漫画源搜索、目录与连续条漫阅读器 ====================
    private val _comicBooks = MutableStateFlow<List<ComicBookItem>>(emptyList())
    val comicBooks: StateFlow<List<ComicBookItem>> = _comicBooks.asStateFlow()

    private val _comicSourceOptions = MutableStateFlow<List<ReadableSourceOption>>(comicReaderEngine.getAvailableSourceOptions())
    val comicSourceOptions: StateFlow<List<ReadableSourceOption>> = _comicSourceOptions.asStateFlow()

    private val _comicCategoryOptions = MutableStateFlow<List<SourceCategoryOption>>(
        comicReaderEngine.getCategoriesForProvider(ComicReaderEngine.PROVIDER_ALL)
    )
    val comicCategoryOptions: StateFlow<List<SourceCategoryOption>> = _comicCategoryOptions.asStateFlow()

    private val _selectedComicMultiSourceIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedComicMultiSourceIds: StateFlow<Set<String>> = _selectedComicMultiSourceIds.asStateFlow()

    private val _comicMultiSearchStatus = MutableStateFlow("")
    val comicMultiSearchStatus: StateFlow<String> = _comicMultiSearchStatus.asStateFlow()

    private val _comicReaderCategory = MutableStateFlow(ComicReaderEngine.CAT_HOT)
    val comicReaderCategory: StateFlow<String> = _comicReaderCategory.asStateFlow()

    private val _comicReaderProvider = MutableStateFlow(ComicReaderEngine.PROVIDER_ALL)
    val comicReaderProvider: StateFlow<String> = _comicReaderProvider.asStateFlow()

    private val _comicReaderKeyword = MutableStateFlow("")
    val comicReaderKeyword: StateFlow<String> = _comicReaderKeyword.asStateFlow()

    private val _loadingComicCatalog = MutableStateFlow(false)
    val loadingComicCatalog: StateFlow<Boolean> = _loadingComicCatalog.asStateFlow()

    private val _selectedComicForToc = MutableStateFlow<ComicBookItem?>(null)
    val selectedComicForToc: StateFlow<ComicBookItem?> = _selectedComicForToc.asStateFlow()

    private val _comicChapters = MutableStateFlow<List<ComicChapterItem>>(emptyList())
    val comicChapters: StateFlow<List<ComicChapterItem>> = _comicChapters.asStateFlow()

    private val _loadingComicToc = MutableStateFlow(false)
    val loadingComicToc: StateFlow<Boolean> = _loadingComicToc.asStateFlow()

    private val _comicReaderSession = MutableStateFlow<ComicReaderSession?>(null)
    val comicReaderSession: StateFlow<ComicReaderSession?> = _comicReaderSession.asStateFlow()

    private var comicReaderInitialized = false
    private var activeComicSearchJob: Job? = null

    // ==================== 3B. 书漫阁：内置+扫描小说源搜书、阅读器、整本下载与广告检测 ====================
    private val _novelBooks = MutableStateFlow<List<NovelBookItem>>(emptyList())
    val novelBooks: StateFlow<List<NovelBookItem>> = _novelBooks.asStateFlow()

    private val _novelSourceOptions = MutableStateFlow<List<ReadableSourceOption>>(novelEngine.getAvailableSourceOptions())
    val novelSourceOptions: StateFlow<List<ReadableSourceOption>> = _novelSourceOptions.asStateFlow()

    private val _novelCategoryOptions = MutableStateFlow<List<SourceCategoryOption>>(
        novelEngine.getCategoriesForProvider(NovelEngine.PROVIDER_ALL)
    )
    val novelCategoryOptions: StateFlow<List<SourceCategoryOption>> = _novelCategoryOptions.asStateFlow()

    private val _selectedNovelMultiSourceIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedNovelMultiSourceIds: StateFlow<Set<String>> = _selectedNovelMultiSourceIds.asStateFlow()

    private val _novelMultiSearchStatus = MutableStateFlow("")
    val novelMultiSearchStatus: StateFlow<String> = _novelMultiSearchStatus.asStateFlow()

    private val _novelCategory = MutableStateFlow("玄幻修仙")
    val novelCategory: StateFlow<String> = _novelCategory.asStateFlow()

    private val _novelProviderFilter = MutableStateFlow(NovelEngine.PROVIDER_ALL)
    val novelProviderFilter: StateFlow<String> = _novelProviderFilter.asStateFlow()

    private val _novelSearchKeyword = MutableStateFlow("")
    val novelSearchKeyword: StateFlow<String> = _novelSearchKeyword.asStateFlow()

    private val _loadingNovelCatalog = MutableStateFlow(false)
    val loadingNovelCatalog: StateFlow<Boolean> = _loadingNovelCatalog.asStateFlow()

    private val _selectedNovelForToc = MutableStateFlow<NovelBookItem?>(null)
    val selectedNovelForToc: StateFlow<NovelBookItem?> = _selectedNovelForToc.asStateFlow()

    private val _novelChapters = MutableStateFlow<List<NovelChapterItem>>(emptyList())
    val novelChapters: StateFlow<List<NovelChapterItem>> = _novelChapters.asStateFlow()

    private val _loadingNovelToc = MutableStateFlow(false)
    val loadingNovelToc: StateFlow<Boolean> = _loadingNovelToc.asStateFlow()

    private val _novelReaderSession = MutableStateFlow<NovelReaderSession?>(null)
    val novelReaderSession: StateFlow<NovelReaderSession?> = _novelReaderSession.asStateFlow()

    private val _novelDownloadProgress = MutableStateFlow(NovelDownloadProgress())
    val novelDownloadProgress: StateFlow<NovelDownloadProgress> = _novelDownloadProgress.asStateFlow()

    private val _offlineNovels = MutableStateFlow<List<OfflineNovelRecord>>(novelEngine.getOfflineNovels())
    val offlineNovels: StateFlow<List<OfflineNovelRecord>> = _offlineNovels.asStateFlow()

    private val _adInspectionReport = MutableStateFlow<NovelAdInspectionReport?>(null)
    val adInspectionReport: StateFlow<NovelAdInspectionReport?> = _adInspectionReport.asStateFlow()

    private val _inspectingNovelAds = MutableStateFlow(false)
    val inspectingNovelAds: StateFlow<Boolean> = _inspectingNovelAds.asStateFlow()

    @Volatile
    private var pendingTxtExportBookId: String? = null
    private var novelInitialized = false
    private var activeNovelDownloadJob: Job? = null
    private var activeNovelSearchJob: Job? = null

    // ==================== 4. 收藏与我的：整体收藏统计 + 运行日志 ====================
    private val _globalFavorites = MutableStateFlow<List<GlobalFavoriteItem>>(unifiedFavoritesStore.getAllFavorites())
    val globalFavorites: StateFlow<List<GlobalFavoriteItem>> = _globalFavorites.asStateFlow()

    private val _globalFavoritesStats = MutableStateFlow(unifiedFavoritesStore.computeStatistics())
    val globalFavoritesStats: StateFlow<GlobalFavoritesStatistics> = _globalFavoritesStats.asStateFlow()

    private val _favoritesCategoryFilter = MutableStateFlow<FavoriteCategory?>(null)
    val favoritesCategoryFilter: StateFlow<FavoriteCategory?> = _favoritesCategoryFilter.asStateFlow()

    private val _favoritesKeyword = MutableStateFlow("")
    val favoritesKeyword: StateFlow<String> = _favoritesKeyword.asStateFlow()

    private val _runtimeLogs = MutableStateFlow<List<RuntimeLogEntry>>(emptyList())
    val runtimeLogs: StateFlow<List<RuntimeLogEntry>> = _runtimeLogs.asStateFlow()

    // ==================== 网关与基础持久化流 ====================
    private val _lanShareState = MutableStateFlow(LanShareState())
    val lanShareState: StateFlow<LanShareState> = _lanShareState.asStateFlow()

    private var lanShareServer: LocalLanShareServer? = null

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 12)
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
    private var activeComicJob: Job? = null
    private var activeNovelSourceJob: Job? = null
    private var activeMusicSourceJob: Job? = null
    private var activeAudiobookSourceJob: Job? = null
    private var telemetryJob: Job? = null

    @Volatile
    private var pendingScanRestoreMergeMode: Boolean = true

    init {
        appendLog("系统", "影视仓接口助手 V5.3.0 全能媒体工作站已启动")
        viewModelScope.launch {
            reloadAllLatestSnapshotsIntoMemory(silent = false)
            _offlineMusicRecords.value = audioMediaEngine.getOfflineMusicRecords()
            refreshGlobalFavoritesState()
            refreshTelemetryOnce()
        }
    }

    /**
     * 将 Room + GZIP 本地最新全 7 类扫描快照与输入状态同步加载至内存及书漫阁引擎（冷启动 & 备份还原后共用）
     */
    private suspend fun reloadAllLatestSnapshotsIntoMemory(silent: Boolean) {
        _batchInputText.value = repository.batchInputTextFlow.first()

        val restoredVod = repository.loadLatestSnapshot()
        if (restoredVod != null) {
            val (_, snap) = restoredVod
            _roots.value = RepoTreeSorter.orderTree(snap.roots)
            _exportedConfig.value = snap.exportedConfig
            _statistics.value = snap.statistics
            if (!silent) appendLog("影视源", "自动恢复上次影视源快照（可用 ${snap.statistics.exportableUniqueCount} 仓）")
        } else if (silent) {
            _roots.value = emptyList()
            _exportedConfig.value = ExportedUrlsConfig(emptyList())
            _statistics.value = ScanStatistics()
        }

        val restoredLive = repository.loadLatestLiveSnapshot()
        if (restoredLive != null) {
            val (_, liveSnap) = restoredLive
            _liveSnapshot.value = liveSnap
            _expandedLiveGroups.value = liveSnap.groups.take(2).mapTo(LinkedHashSet()) { it.name }
            if (!silent) appendLog("直播源", "自动恢复上次直播源快照（可用 ${liveSnap.availableCount} 台）")
        } else if (silent) {
            _liveSnapshot.value = null
            _expandedLiveGroups.value = emptySet()
        }

        val restoredComic = repository.loadLatestComicSnapshot()
        if (restoredComic != null) {
            _comicSnapshot.value = restoredComic
            comicReaderEngine.registerScannedSources(restoredComic.items)
            _comicSourceOptions.value = comicReaderEngine.getAvailableSourceOptions()
            _comicCategoryOptions.value = comicReaderEngine.getCategoriesForProvider(_comicReaderProvider.value)
            if (!silent) appendLog("漫画源", "自动恢复上次漫画源快照并挂载至书漫阁（可用 ${restoredComic.availableCount} 源）")
        } else if (silent) {
            _comicSnapshot.value = null
            comicReaderEngine.registerScannedSources(emptyList())
            _comicSourceOptions.value = comicReaderEngine.getAvailableSourceOptions()
            _comicCategoryOptions.value = comicReaderEngine.getCategoriesForProvider(_comicReaderProvider.value)
        }

        val restoredNovel = repository.loadLatestNovelSnapshot()
        if (restoredNovel != null) {
            _novelScanSnapshot.value = restoredNovel
            novelEngine.registerScannedSources(restoredNovel.items)
            _novelSourceOptions.value = novelEngine.getAvailableSourceOptions()
            _novelCategoryOptions.value = novelEngine.getCategoriesForProvider(_novelProviderFilter.value)
            if (!silent) appendLog("小说源", "自动恢复上次小说源快照并挂载至书漫阁（可用 ${restoredNovel.availableCount} 源，含🔞成人专组）")
        } else if (silent) {
            _novelScanSnapshot.value = null
            novelEngine.registerScannedSources(emptyList())
            _novelSourceOptions.value = novelEngine.getAvailableSourceOptions()
            _novelCategoryOptions.value = novelEngine.getCategoriesForProvider(_novelProviderFilter.value)
        }

        val restoredMusic = repository.loadLatestAudioSnapshot(AudioSourceKind.MUSIC)
        _musicSourceSnapshot.value = restoredMusic

        val restoredAudiobook = repository.loadLatestAudioSnapshot(AudioSourceKind.AUDIOBOOK)
        _audiobookSourceSnapshot.value = restoredAudiobook

        val restoredDanmu = repository.loadLatestDanmuSnapshot()
        _danmuSources.value = restoredDanmu.orEmpty()
    }

    fun openScanHistory() {
        _activeTab.value = AppTab.FAVORITES_ME
        _meSubTab.value = MeSubTab.SCAN_HISTORY
    }

    // ==================== 导航切换与按需懒加载 ====================
    fun selectTab(tab: AppTab) {
        _activeTab.value = tab
        when (tab) {
            AppTab.WATCH_LISTEN -> ensureWatchListenLoaded(_watchListenSubTab.value)
            AppTab.READ_HUB -> ensureReadHubLoaded(_readHubSubTab.value)
            AppTab.FAVORITES_ME -> {
                refreshGlobalFavoritesState()
                _offlineNovels.value = novelEngine.getOfflineNovels()
                _offlineMusicRecords.value = audioMediaEngine.getOfflineMusicRecords()
            }
            AppTab.SOURCE_HUB -> Unit
        }
    }

    fun selectSourceHubSubTab(subTab: SourceHubSubTab) {
        _sourceHubSubTab.value = subTab
    }

    fun selectWatchListenSubTab(subTab: WatchListenSubTab) {
        _watchListenSubTab.value = subTab
        ensureWatchListenLoaded(subTab)
    }

    fun selectReadHubSubTab(subTab: ReadHubSubTab) {
        _readHubSubTab.value = subTab
        ensureReadHubLoaded(subTab)
    }

    fun selectMeSubTab(subTab: MeSubTab) {
        _meSubTab.value = subTab
        if (subTab == MeSubTab.OFFLINE_SHELF) {
            _offlineNovels.value = novelEngine.getOfflineNovels()
            _offlineMusicRecords.value = audioMediaEngine.getOfflineMusicRecords()
        }
    }

    private fun ensureWatchListenLoaded(subTab: WatchListenSubTab) {
        when (subTab) {
            WatchListenSubTab.DRAMA_VOD -> {
                if (!dramaInitialized) {
                    dramaInitialized = true
                    refreshDramaHubAndProbes()
                }
            }
            WatchListenSubTab.AUDIOBOOK -> {
                if (!audiobookInitialized) {
                    audiobookInitialized = true
                    loadAudiobookCategory(_audiobookCategory.value)
                }
            }
            WatchListenSubTab.MUSIC -> {
                if (!musicInitialized) {
                    musicInitialized = true
                    loadMusicCategory(_musicCategory.value)
                }
            }
        }
    }

    private fun ensureReadHubLoaded(subTab: ReadHubSubTab) {
        when (subTab) {
            ReadHubSubTab.COMIC_READER -> {
                if (!comicReaderInitialized) {
                    comicReaderInitialized = true
                    selectComicReaderCategory(_comicReaderCategory.value)
                }
            }
            ReadHubSubTab.NOVEL_READER -> {
                if (!novelInitialized) {
                    novelInitialized = true
                    selectNovelCategory(_novelCategory.value)
                }
            }
        }
    }

    // ==================== 影视源（含迁入的全网扫描控制台） ====================
    fun updateBatchInputText(text: String) {
        _batchInputText.value = text
        viewModelScope.launch { repository.saveBatchInputText(text) }
    }

    fun updateKeyword(keyword: String) {
        val nextFilter = _filterState.value.copy(keyword = keyword)
        _filterState.value = nextFilter
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) {
            _expandedNodeIds.value = emptySet()
        } else {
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
                if (node.children.isNotEmpty()) allMultiIds.add(node.id)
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
        appendLog("并发设置", "线程上限更新为 ${newSettings.maxConcurrency}，仅HTTPS=${newSettings.httpsOnly}")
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
            emitToast("已添加自定义影视线路")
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

    fun startFullScan() {
        val batchSeeds = TvBoxPayloadParser.parseBatchInputLines(_batchInputText.value)
        runVodPipeline(
            seeds = batchSeeds + customSeeds.value,
            includeBuiltIn = true,
            scrapeWeb = true
        )
    }

    fun startGivenInputScan() {
        val batchSeeds = TvBoxPayloadParser.parseBatchInputLines(_batchInputText.value)
        val combined = batchSeeds + customSeeds.value
        if (combined.isEmpty()) {
            emitToast("请先在输入框粘贴至少一条接口地址（一行一个）")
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
        if (_isRunning.value) {
            emitToast("影视源扫描正在进行中")
            return
        }

        val currentSettings = settings.value
        yscApp.currentHttpsOnlyPolicy = currentSettings.httpsOnly
        _isRunning.value = true
        _activeTab.value = AppTab.SOURCE_HUB
        _sourceHubSubTab.value = SourceHubSubTab.VOD
        startTelemetryTicker()
        appendLog("影视源", if (includeBuiltIn) "启动全网影视源并发扫描（含悟道者多仓矩阵）" else "启动自定义输入线路验证")

        activeScanJob = viewModelScope.launch {
            try {
                val output = probeEngine.executeFullScan(
                    customSeeds = seeds,
                    includeBuiltInSeeds = includeBuiltIn,
                    scrapeAggregators = scrapeWeb,
                    settings = currentSettings,
                    onProgress = { prog -> _progress.value = prog }
                )

                if (output.roots.isNotEmpty()) {
                    _roots.value = output.roots
                    _exportedConfig.value = output.exportedConfig
                    _statistics.value = output.statistics
                    _expandedNodeIds.value = emptySet()
                    _filterState.value = FilterState(availableOnly = true)
                    repository.saveScanOutput(output)
                }

                val summary = "扫描 ${output.statistics.totalNodesScanned} 节点，导出 ${output.statistics.exportableUniqueCount} 条极速单仓"
                appendLog("影视源", if (output.cancelled) "扫描手动停止：$summary" else "扫描完成：$summary")
                emitToast(if (output.cancelled) "已停止，保留已完成结果" else "影视源验证完成：$summary")
            } catch (_: CancellationException) {
                httpClient.cancelAllCalls()
                _progress.value = _progress.value.copy(stage = ScanStage.CANCELLED, currentUrl = "已停止")
                emitToast("已停止影视源扫描")
            } catch (e: Exception) {
                _progress.value = _progress.value.copy(stage = ScanStage.FAILED, currentUrl = e.message ?: "异常")
                appendLog("影视源", "扫描异常：${e.message}", isError = true)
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

    // ==================== 直播源独立抓取与导出 ====================
    fun startLiveScan() {
        if (_isLiveRunning.value) {
            emitToast("直播源抓取正在进行中")
            return
        }
        val currentSettings = settings.value
        yscApp.currentHttpsOnlyPolicy = currentSettings.httpsOnly
        _isLiveRunning.value = true
        startTelemetryTicker()
        appendLog("直播源", "启动直播源与防试音并发检测（含悟道者海量直播接口）")

        activeLiveJob = viewModelScope.launch {
            try {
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
                    onProgress = { prog -> _liveProgress.value = prog },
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
                appendLog("直播源", "检测完成：可用 ${snapshot.availableCount} 路（央视 ${snapshot.cctvAvailableCount} 路）")
                emitToast("直播源检测完成：可用 ${snapshot.availableCount} 路（央视 ${snapshot.cctvAvailableCount} 路）")
            } catch (_: CancellationException) {
                _liveProgress.value = _liveProgress.value.copy(stage = ScanStage.CANCELLED, currentUrl = "已停止")
                emitToast("已停止直播源抓取")
            } catch (e: Exception) {
                _liveProgress.value = _liveProgress.value.copy(stage = ScanStage.FAILED, currentUrl = e.message ?: "异常")
                appendLog("直播源", "异常：${e.message}", isError = true)
                emitToast("直播源抓取出错：${e.message}")
            } finally {
                _isLiveRunning.value = false
                stopTelemetryTickerIfIdle()
                refreshTelemetryOnce()
            }
        }
    }

    fun cancelLiveScan() {
        if (!_isLiveRunning.value) return
        activeLiveJob?.cancel()
    }

    fun updateLiveKeyword(q: String) { _liveKeyword.value = q }
    fun toggleLiveOnlyAvailable() { _liveOnlyAvailable.value = !_liveOnlyAvailable.value }
    fun toggleLiveGroupExpanded(groupName: String) {
        val cur = _expandedLiveGroups.value
        _expandedLiveGroups.value = if (groupName in cur) cur - groupName else cur + groupName
    }

    fun expandOrCollapseAllLiveGroups(expand: Boolean) {
        val snap = _liveSnapshot.value ?: return
        _expandedLiveGroups.value = if (expand) snap.groups.mapTo(LinkedHashSet()) { it.name } else emptySet()
    }

    fun toggleLiveChannelSelected(groupName: String, url: String) {
        val cur = _selectedLiveUrls.value
        _selectedLiveUrls.value = if (url in cur) cur - url else cur + url
        if (groupName in _bestActiveGroups.value) {
            _bestActiveGroups.value = _bestActiveGroups.value - groupName
        }
    }

    fun toggleLiveGroupSelectAll(group: LiveChannelGroup, selectAll: Boolean) {
        val groupUrls = group.items.filter { it.url.isNotBlank() }.mapTo(HashSet()) { it.url }
        val cur = _selectedLiveUrls.value
        _selectedLiveUrls.value = if (selectAll) {
            val okUrls = group.items.filter { it.ok && it.url.isNotBlank() }.mapTo(LinkedHashSet()) { it.url }
            cur + (if (okUrls.isNotEmpty()) okUrls else groupUrls)
        } else {
            cur - groupUrls
        }
        if (group.name in _bestActiveGroups.value) {
            _bestActiveGroups.value = _bestActiveGroups.value - group.name
        }
    }

    fun toggleLiveGroupSelectBest(group: LiveChannelGroup) {
        val groupUrls = group.items.mapTo(HashSet()) { it.url }
        if (group.name in _bestActiveGroups.value) {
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
        emitToast("已为「${group.name}」精选 ${optimalUrls.size} 个最优频道")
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
        writeStringToUri(targetUri, m3u, "M3U 导出成功（共 ${_selectedLiveUrls.value.size} 条直播源）")
    }

    // ==================== 漫画源独立抓取与导出 ====================
    fun startComicScan() {
        if (_isComicRunning.value) {
            emitToast("漫画源扫描正在运行中")
            return
        }
        val currentSettings = settings.value
        yscApp.currentHttpsOnlyPolicy = currentSettings.httpsOnly
        _isComicRunning.value = true
        startTelemetryTicker()
        appendLog("漫画源", "启动异次元 + 开源阅读漫画源独立并发抓取")

        activeComicJob = viewModelScope.launch {
            try {
                val extraUrls = TvBoxPayloadParser.parseBatchInputLines(_batchInputText.value)
                    .map { it.url }
                    .filter { u ->
                        val low = u.lowercase(Locale.ROOT)
                        low.contains("comic") || low.contains("legado") || low.endsWith(".json")
                    }
                val snap = comicEngine.executeComicScan(
                    extraFeedUrls = extraUrls,
                    settings = currentSettings,
                    onProgress = { prog -> _comicProgress.value = prog }
                )
                _comicSnapshot.value = snap
                comicReaderEngine.registerScannedSources(snap.items)
                _comicSourceOptions.value = comicReaderEngine.getAvailableSourceOptions()
                _comicCategoryOptions.value = comicReaderEngine.getCategoriesForProvider(_comicReaderProvider.value)
                runCatching { repository.saveComicSnapshot(snap, cancelled = false) }
                val yiciOk = snap.items.count { it.available && it.origin == ComicSourceOrigin.YICIYUAN }
                val legOk = snap.items.count { it.available && it.origin == ComicSourceOrigin.LEGADO }
                appendLog("漫画源", "检测完成并归档历史：异次元可用 $yiciOk 条，开源阅读可用 $legOk 条，已同步至书漫阁")
                emitToast("漫画源完成：异次元 $yiciOk · 开源阅读 $legOk 条（已自动同步至书漫阁与扫描历史）")
            } catch (_: CancellationException) {
                _comicProgress.value = _comicProgress.value.copy(stage = ScanStage.CANCELLED, currentUrl = "已停止")
                emitToast("已停止漫画源扫描")
            } catch (e: Exception) {
                appendLog("漫画源", "异常：${e.message}", isError = true)
                emitToast("漫画源扫描出错：${e.message}")
            } finally {
                _isComicRunning.value = false
                stopTelemetryTickerIfIdle()
                refreshTelemetryOnce()
            }
        }
    }

    fun cancelComicScan() { activeComicJob?.cancel() }
    fun updateComicKeyword(q: String) { _comicKeyword.value = q }
    fun updateComicOriginFilter(origin: ComicSourceOrigin?) { _comicOriginFilter.value = origin }
    fun toggleComicOnlyAvailable() { _comicOnlyAvailable.value = !_comicOnlyAvailable.value }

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
        writeStringToUri(targetUri, jsonText, "${origin.label} JSON 导出成功")
    }

    // ==================== V5.0 小说源独立抓取与导出 ====================
    fun startNovelSourceScan() {
        if (_isNovelSourceRunning.value) {
            emitToast("小说源检测正在运行中")
            return
        }
        val currentSettings = settings.value
        yscApp.currentHttpsOnlyPolicy = currentSettings.httpsOnly
        _isNovelSourceRunning.value = true
        startTelemetryTicker()
        appendLog("小说源", "启动悟道者 + 开源阅读小说书源独立并发抓取")

        activeNovelSourceJob = viewModelScope.launch {
            try {
                val snap = novelEngine.executeNovelSourceScan(
                    extraFeedUrls = emptyList(),
                    settings = currentSettings,
                    onProgress = { prog -> _novelSourceProgress.value = prog }
                )
                _novelScanSnapshot.value = snap
                novelEngine.registerScannedSources(snap.items)
                _novelSourceOptions.value = novelEngine.getAvailableSourceOptions()
                _novelCategoryOptions.value = novelEngine.getCategoriesForProvider(_novelProviderFilter.value)
                runCatching { repository.saveNovelSnapshot(snap, cancelled = false) }
                val adultCnt = snap.items.count { it.available && it.isAdultGroup }
                appendLog("小说源", "检测完成并归档历史：可用书源 ${snap.availableCount}/${snap.items.size} 条（含🔞成人专组 $adultCnt 条），已同步至书漫阁")
                emitToast("小说源检测完成：可用 ${snap.availableCount} 条（含🔞成人专组 $adultCnt 条，已同步书漫阁与历史）")
            } catch (_: CancellationException) {
                emitToast("已停止小说源扫描")
            } catch (e: Exception) {
                appendLog("小说源", "异常：${e.message}", isError = true)
                emitToast("小说源扫描出错：${e.message}")
            } finally {
                _isNovelSourceRunning.value = false
                stopTelemetryTickerIfIdle()
                refreshTelemetryOnce()
            }
        }
    }

    fun cancelNovelSourceScan() { activeNovelSourceJob?.cancel() }
    fun updateNovelSourceKeyword(q: String) { _novelSourceKeyword.value = q }
    fun toggleNovelSourceOnlyAvailable() { _novelSourceOnlyAvailable.value = !_novelSourceOnlyAvailable.value }

    fun getExportNovelLegadoJsonOrNull(): String? {
        val snap = _novelScanSnapshot.value
        if (snap == null || snap.items.isEmpty()) {
            emitToast("请先点击「抓取小说源」完成测速后再导出")
            return null
        }
        return novelEngine.buildExportLegadoJson(snap.items)
    }

    fun writeExportNovelLegadoJsonToUri(targetUri: Uri) {
        val text = getExportNovelLegadoJsonOrNull() ?: return
        writeStringToUri(targetUri, text, "开源阅读小说书源 (.json) 导出成功")
    }

    // ==================== V5.0 音乐源 & 听书源 双独立抓取与导出 ====================
    fun startMusicSourceScan() {
        if (_isMusicSourceRunning.value) {
            emitToast("音乐源检测正在运行中")
            return
        }
        val currentSettings = settings.value
        yscApp.currentHttpsOnlyPolicy = currentSettings.httpsOnly
        _isMusicSourceRunning.value = true
        startTelemetryTicker()
        appendLog("音乐源", "启动悟道者与洛雪 LX Music 音源独立测速")

        activeMusicSourceJob = viewModelScope.launch {
            try {
                val snap = audioMediaEngine.executeMusicSourceScan(
                    settings = currentSettings,
                    onProgress = { prog -> _musicSourceProgress.value = prog }
                )
                _musicSourceSnapshot.value = snap
                runCatching { repository.saveAudioSnapshot(AudioSourceKind.MUSIC, snap, cancelled = false) }
                appendLog("音乐源", "检测完成并归档历史：可用洛雪音源 ${snap.availableCount}/${snap.totalCount} 路")
                emitToast("音乐源检测完成：可用 ${snap.availableCount}/${snap.totalCount} 路（已归档扫描历史）")
            } catch (_: CancellationException) {
                emitToast("已停止音乐源检测")
            } catch (e: Exception) {
                appendLog("音乐源", "异常：${e.message}", isError = true)
                emitToast("音乐源检测异常：${e.message}")
            } finally {
                _isMusicSourceRunning.value = false
                stopTelemetryTickerIfIdle()
                refreshTelemetryOnce()
            }
        }
    }

    fun cancelMusicSourceScan() { activeMusicSourceJob?.cancel() }

    fun getExportMusicSourcesJsonOrNull(): String? {
        val snap = _musicSourceSnapshot.value
        if (snap == null || snap.items.isEmpty()) {
            emitToast("请先点击「抓取音乐源」")
            return null
        }
        return audioMediaEngine.buildMusicExportJson(snap.items)
    }

    fun writeExportMusicSourcesToUri(targetUri: Uri) {
        val text = getExportMusicSourcesJsonOrNull() ?: return
        writeStringToUri(targetUri, text, "音乐源索引 (.json) 导出成功")
    }

    fun startAudiobookSourceScan() {
        if (_isAudiobookSourceRunning.value) {
            emitToast("听书源检测正在运行中")
            return
        }
        val currentSettings = settings.value
        yscApp.currentHttpsOnlyPolicy = currentSettings.httpsOnly
        _isAudiobookSourceRunning.value = true
        startTelemetryTicker()
        appendLog("听书源", "启动悟道者有声书源与我的听书订阅源独立测速")

        activeAudiobookSourceJob = viewModelScope.launch {
            try {
                val snap = audioMediaEngine.executeAudiobookSourceScan(
                    settings = currentSettings,
                    onProgress = { prog -> _audiobookSourceProgress.value = prog }
                )
                _audiobookSourceSnapshot.value = snap
                runCatching { repository.saveAudioSnapshot(AudioSourceKind.AUDIOBOOK, snap, cancelled = false) }
                appendLog("听书源", "检测完成并归档历史：可用听书源 ${snap.availableCount}/${snap.totalCount} 路")
                emitToast("听书源检测完成：可用 ${snap.availableCount}/${snap.totalCount} 路（已归档扫描历史）")
            } catch (_: CancellationException) {
                emitToast("已停止听书源检测")
            } catch (e: Exception) {
                appendLog("听书源", "异常：${e.message}", isError = true)
                emitToast("听书源检测异常：${e.message}")
            } finally {
                _isAudiobookSourceRunning.value = false
                stopTelemetryTickerIfIdle()
                refreshTelemetryOnce()
            }
        }
    }

    fun cancelAudiobookSourceScan() { activeAudiobookSourceJob?.cancel() }

    fun getExportAudiobookSourcesJsonOrNull(): String? {
        val snap = _audiobookSourceSnapshot.value
        if (snap == null || snap.items.isEmpty()) {
            emitToast("请先点击「抓取听书源」")
            return null
        }
        return audioMediaEngine.buildAudiobookExportJson(snap.items)
    }

    fun writeExportAudiobookSourcesToUri(targetUri: Uri) {
        val text = getExportAudiobookSourcesJsonOrNull() ?: return
        writeStringToUri(targetUri, text, "听书源 (.json) 导出成功")
    }

    // ==================== V5.0 悟道者 12 路弹幕库测速与导出 ====================
    fun startDanmuProbe() {
        if (_isDanmuProbing.value) return
        _isDanmuProbing.value = true
        appendLog("弹幕库", "开始并发检测悟道者 12 路弹幕 API 节点")
        viewModelScope.launch {
            val t0 = System.currentTimeMillis()
            try {
                val list = audioMediaEngine.probeDanmuSources(httpsOnly = settings.value.httpsOnly)
                _danmuSources.value = list
                runCatching { repository.saveDanmuSnapshot(list, System.currentTimeMillis() - t0) }
                val okCnt = list.count { it.available }
                appendLog("弹幕库", "悟道者弹幕测速完成并归档历史：在线 $okCnt/${list.size} 路")
                emitToast("弹幕库测速完成：在线 $okCnt/${list.size} 路（已归档至扫描历史）")
            } catch (e: Exception) {
                emitToast("弹幕测速异常：${e.message}")
            } finally {
                _isDanmuProbing.value = false
            }
        }
    }

    fun getExportDanmuJson(): String {
        return prettyJson.encodeToString(_danmuSources.value)
    }

    // ==================== V5.1 书漫阁：内置+已扫描漫画源搜索、目录、提前预加载与连续条漫阅读器 ====================
    fun selectComicReaderCategory(cat: String) {
        _comicReaderCategory.value = cat
        _comicReaderKeyword.value = ""
        _comicMultiSearchStatus.value = ""
        _loadingComicCatalog.value = true
        activeComicSearchJob?.cancel()
        activeComicSearchJob = viewModelScope.launch {
            val list = runCatching {
                comicReaderEngine.browseComics(
                    category = cat,
                    providerFilter = _comicReaderProvider.value,
                    selectedProviderIds = _selectedComicMultiSourceIds.value
                )
            }.getOrDefault(emptyList())
            _comicBooks.value = list
            _loadingComicCatalog.value = false
        }
    }

    fun selectComicReaderProvider(provider: String) {
        _comicReaderProvider.value = provider
        val nextCats = comicReaderEngine.getCategoriesForProvider(provider)
        _comicCategoryOptions.value = nextCats
        if (_comicReaderKeyword.value.isNotBlank()) {
            submitComicReaderSearch()
        } else {
            val curCat = _comicReaderCategory.value
            val validCat = if (nextCats.any { it.id == curCat }) curCat else nextCats.firstOrNull()?.id ?: ComicReaderEngine.CAT_HOT
            selectComicReaderCategory(validCat)
        }
    }

    fun applyComicMultiSources(selectedIds: Set<String>, searchAll: Boolean) {
        _selectedComicMultiSourceIds.value = selectedIds
        val nextProvider = if (searchAll) {
            ComicReaderEngine.PROVIDER_ALL
        } else {
            ComicReaderEngine.PROVIDER_CUSTOM_MULTI
        }
        _comicReaderProvider.value = nextProvider
        val nextCats = comicReaderEngine.getCategoriesForProvider(nextProvider)
        _comicCategoryOptions.value = nextCats
        if (_comicReaderKeyword.value.isNotBlank()) {
            submitComicReaderSearch()
        } else {
            val curCat = _comicReaderCategory.value
            val validCat = if (nextCats.any { it.id == curCat }) curCat else nextCats.firstOrNull()?.id ?: ComicReaderEngine.CAT_HOT
            selectComicReaderCategory(validCat)
        }
    }

    fun updateComicReaderKeyword(kw: String) { _comicReaderKeyword.value = kw }

    fun submitComicReaderSearch() {
        val kw = _comicReaderKeyword.value.trim()
        if (kw.isEmpty()) {
            selectComicReaderCategory(_comicReaderCategory.value)
            return
        }
        activeComicSearchJob?.cancel()
        _loadingComicCatalog.value = true
        _comicBooks.value = emptyList()
        val provider = _comicReaderProvider.value
        val selectedSet = _selectedComicMultiSourceIds.value
        _comicMultiSearchStatus.value = when (provider) {
            ComicReaderEngine.PROVIDER_ALL -> "正在并发检索全部漫画图源「$kw」..."
            ComicReaderEngine.PROVIDER_CUSTOM_MULTI -> "正在并发检索自选 ${selectedSet.size} 个图源「$kw」..."
            else -> "正在检索「$kw」..."
        }
        activeComicSearchJob = viewModelScope.launch {
            val list = runCatching {
                comicReaderEngine.searchComics(
                    keyword = kw,
                    providerFilter = provider,
                    selectedProviderIds = selectedSet,
                    onPartialResults = { partial ->
                        _comicBooks.value = partial
                        _comicMultiSearchStatus.value = "正在多图源流式汇总「$kw」· 已实时命中 ${partial.size} 部..."
                    }
                )
            }.getOrDefault(emptyList())
            _comicBooks.value = list
            _loadingComicCatalog.value = false
            _comicMultiSearchStatus.value = "漫画搜索「$kw」完成 · 共命中 ${list.size} 部"
            emitToast("漫画搜索「$kw」命中 ${list.size} 部")
        }
    }

    fun openComicToc(comic: ComicBookItem) {
        _selectedComicForToc.value = comic
        _comicChapters.value = emptyList()
        _loadingComicToc.value = true
        viewModelScope.launch {
            val chs = runCatching { comicReaderEngine.loadChapters(comic) }.getOrDefault(emptyList())
            _comicChapters.value = chs
            _loadingComicToc.value = false
            if (chs.isEmpty()) emitToast("暂未获取到该漫画章节列表，可切换其他源搜索同名漫画")
        }
    }

    fun closeComicToc() {
        _selectedComicForToc.value = null
        _comicChapters.value = emptyList()
        _loadingComicToc.value = false
    }

    fun openComicChapterReader(comic: ComicBookItem, chapter: ComicChapterItem, allChapters: List<ComicChapterItem>? = null) {
        val chList = allChapters ?: _comicChapters.value.ifEmpty { listOf(chapter) }
        _selectedComicForToc.value = null
        _comicReaderSession.value = ComicReaderSession(
            comic = comic,
            chapters = chList,
            currentChapter = chapter,
            loading = true
        )
        viewModelScope.launch {
            val pageSet = runCatching { comicReaderEngine.loadChapterPages(comic, chapter) }
                .getOrDefault(com.ysc.helper.model.ComicPageSet(emptyList()))
            // 拿到章节图列表第 0 毫秒立即启动 6 路并发首屏 8 页预热，无需等 LazyColumn 渲染才逐张发起请求！
            if (pageSet.imageUrls.isNotEmpty()) {
                comicReaderEngine.warmImageRange(
                    urls = pageSet.imageUrls,
                    startIndex = 0,
                    count = 8,
                    referer = pageSet.referer,
                    userAgent = pageSet.userAgent
                )
            }
            unifiedFavoritesStore.saveProgress(comic.id, chapter.index, chapter.title)
            refreshGlobalFavoritesState()
            val blocks = if (pageSet.imageUrls.isNotEmpty()) {
                listOf(ComicLoadedChapterBlock(chapter, pageSet))
            } else emptyList()
            _comicReaderSession.value = _comicReaderSession.value?.copy(
                pageSet = pageSet,
                loadedBlocks = blocks,
                loading = false,
                error = if (pageSet.imageUrls.isEmpty()) "该话暂未解析到有效图床图片，可尝试上/下一话" else ""
            )
            // 打开当前话后立即在后台静默预热下一话首屏，保证短话也能提前准备就绪
            val curPos = chList.indexOfFirst { it.chapterId == chapter.chapterId }
            val nextCh = chList.getOrNull(curPos + 1)
            if (nextCh != null && pageSet.imageUrls.isNotEmpty()) {
                launch(threadPoolManager.probeIoDispatcher) {
                    runCatching { comicReaderEngine.preloadChapterAndWarmImages(comic, nextCh, warmImageCount = 6) }
                }
            }
        }
    }

    /**
     * 漫画滑到当前已加载末尾前 ≤5 张图时自动调用：提前拉取下一话并无缝续接到连续流底部！
     */
    fun preloadAndAppendNextComicChapter() {
        val sess = _comicReaderSession.value ?: return
        if (sess.preloadingNext || sess.loading || sess.chapters.isEmpty()) return
        val lastLoadedChapter = sess.loadedBlocks.lastOrNull()?.chapter ?: sess.currentChapter
        val lastPos = sess.chapters.indexOfFirst { it.chapterId == lastLoadedChapter.chapterId }
        if (lastPos < 0 || lastPos + 1 >= sess.chapters.size) return
        val nextChapter = sess.chapters[lastPos + 1]
        if (sess.loadedBlocks.any { it.chapter.chapterId == nextChapter.chapterId }) return

        _comicReaderSession.value = sess.copy(preloadingNext = true)
        viewModelScope.launch {
            val nextPages = runCatching {
                comicReaderEngine.preloadChapterAndWarmImages(sess.comic, nextChapter, warmImageCount = 4)
            }.getOrDefault(com.ysc.helper.model.ComicPageSet(emptyList()))
            val latest = _comicReaderSession.value ?: return@launch
            if (latest.comic.id != sess.comic.id) return@launch
            if (nextPages.imageUrls.isNotEmpty() && latest.loadedBlocks.none { it.chapter.chapterId == nextChapter.chapterId }) {
                val baseBlocks = latest.loadedBlocks.ifEmpty {
                    listOf(ComicLoadedChapterBlock(latest.currentChapter, latest.pageSet))
                }
                _comicReaderSession.value = latest.copy(
                    loadedBlocks = baseBlocks + ComicLoadedChapterBlock(nextChapter, nextPages),
                    preloadingNext = false
                )
            } else {
                _comicReaderSession.value = latest.copy(preloadingNext = false)
            }
        }
    }

    fun onComicViewportChapterChanged(chapter: ComicChapterItem) {
        val sess = _comicReaderSession.value ?: return
        if (sess.currentChapter.chapterId == chapter.chapterId) return
        _comicReaderSession.value = sess.copy(currentChapter = chapter)
        unifiedFavoritesStore.saveProgress(sess.comic.id, chapter.index, chapter.title)
        refreshGlobalFavoritesState()
    }

    fun switchComicReaderChapter(delta: Int) {
        val sess = _comicReaderSession.value ?: return
        val curPos = sess.chapters.indexOfFirst { it.chapterId == sess.currentChapter.chapterId }.coerceAtLeast(0)
        val nextPos = curPos + delta
        if (nextPos !in sess.chapters.indices) {
            emitToast(if (delta < 0) "已经是第一话" else "已经是最新一话")
            return
        }
        openComicChapterReader(sess.comic, sess.chapters[nextPos], sess.chapters)
    }

    fun closeComicReader() { _comicReaderSession.value = null }

    suspend fun fetchComicImageBytes(url: String, referer: String, userAgent: String): ByteArray? {
        return comicReaderEngine.fetchComicImageBytes(url, referer, userAgent)
    }

    fun toggleComicBookFavorite(comic: ComicBookItem) {
        val prog = unifiedFavoritesStore.getProgress(comic.id)
        val nowFav = unifiedFavoritesStore.toggleFavorite(
            GlobalFavoriteItem(
                id = comic.id,
                category = FavoriteCategory.COMIC,
                providerId = comic.providerId,
                providerName = comic.providerName,
                sourceId = comic.sourceComicId,
                title = comic.title,
                subtitle = comic.author.ifBlank { comic.tags },
                coverUrl = comic.coverUrl,
                coverReferer = comic.coverReferer,
                extraTag = comic.tags,
                lastProgressIndex = prog?.first ?: 0,
                lastProgressTitle = prog?.second.orEmpty()
            )
        )
        refreshGlobalFavoritesState()
        emitToast(if (nowFav) "⭐ 已加入整体收藏：《${comic.title}》" else "已移出收藏：《${comic.title}》")
    }

    // ==================== V5.1 书漫阁：内置+扫描小说源搜书、精准断点记忆、整本下载与广告/涉黄检测 ====================
    fun selectNovelCategory(cat: String) {
        _novelCategory.value = cat
        _novelSearchKeyword.value = ""
        _novelMultiSearchStatus.value = ""
        if (cat == "__offline_novels__") {
            _offlineNovels.value = novelEngine.getOfflineNovels()
            _loadingNovelCatalog.value = false
            return
        }
        _loadingNovelCatalog.value = true
        activeNovelSearchJob?.cancel()
        activeNovelSearchJob = viewModelScope.launch {
            val mappedCat = if (cat == "__adult_novel_sources__") NovelEngine.ADULT_GROUP_LABEL else cat
            val list = runCatching {
                novelEngine.browseNovels(
                    category = mappedCat,
                    providerFilter = _novelProviderFilter.value,
                    selectedProviderIds = _selectedNovelMultiSourceIds.value
                )
            }.getOrDefault(emptyList())
            _novelBooks.value = list
            _loadingNovelCatalog.value = false
        }
    }

    fun selectNovelProviderFilter(provider: String) {
        _novelProviderFilter.value = provider
        val nextCats = novelEngine.getCategoriesForProvider(provider)
        _novelCategoryOptions.value = nextCats
        if (_novelSearchKeyword.value.isNotBlank()) {
            submitNovelSearch()
        } else {
            val curCat = _novelCategory.value
            val keepSpecial = curCat == "__offline_novels__"
            val validCat = when {
                keepSpecial -> curCat
                nextCats.any { it.id == curCat } -> curCat
                else -> nextCats.firstOrNull()?.id ?: "玄幻修仙"
            }
            selectNovelCategory(validCat)
        }
    }

    fun applyNovelMultiSources(selectedIds: Set<String>, searchAll: Boolean) {
        _selectedNovelMultiSourceIds.value = selectedIds
        val nextProvider = if (searchAll) {
            NovelEngine.PROVIDER_ALL
        } else {
            NovelEngine.PROVIDER_CUSTOM_MULTI
        }
        _novelProviderFilter.value = nextProvider
        val nextCats = novelEngine.getCategoriesForProvider(nextProvider)
        _novelCategoryOptions.value = nextCats
        if (_novelSearchKeyword.value.isNotBlank()) {
            submitNovelSearch()
        } else {
            val curCat = _novelCategory.value
            val validCat = if (nextCats.any { it.id == curCat } || curCat == "__offline_novels__") {
                curCat
            } else {
                nextCats.firstOrNull()?.id ?: "玄幻修仙"
            }
            selectNovelCategory(validCat)
        }
    }

    fun updateNovelSearchKeyword(kw: String) { _novelSearchKeyword.value = kw }

    fun submitNovelSearch() {
        val kw = _novelSearchKeyword.value.trim()
        if (kw.isEmpty()) {
            selectNovelCategory(_novelCategory.value)
            return
        }
        activeNovelSearchJob?.cancel()
        _loadingNovelCatalog.value = true
        _novelBooks.value = emptyList()
        val provider = _novelProviderFilter.value
        val selectedSet = _selectedNovelMultiSourceIds.value
        _novelMultiSearchStatus.value = when (provider) {
            NovelEngine.PROVIDER_ALL -> "正在并发检索全部可用书源「$kw」..."
            NovelEngine.PROVIDER_CUSTOM_MULTI -> "正在并发检索自选 ${selectedSet.size} 个书源「$kw」..."
            else -> "正在检索「$kw」..."
        }
        activeNovelSearchJob = viewModelScope.launch {
            val list = runCatching {
                novelEngine.searchNovels(
                    keyword = kw,
                    providerFilter = provider,
                    selectedProviderIds = selectedSet,
                    onPartialResults = { partial ->
                        _novelBooks.value = partial
                        _novelMultiSearchStatus.value = "正在多书源流式汇总「$kw」· 已实时命中 ${partial.size} 本..."
                    }
                )
            }.getOrDefault(emptyList())
            _novelBooks.value = list
            _loadingNovelCatalog.value = false
            _novelMultiSearchStatus.value = "搜书「$kw」完成 · 共命中 ${list.size} 本"
            emitToast("搜书「$kw」共命中 ${list.size} 本")
        }
    }

    fun openNovelToc(book: NovelBookItem) {
        _selectedNovelForToc.value = book
        _novelChapters.value = emptyList()
        _loadingNovelToc.value = true
        viewModelScope.launch {
            val chs = runCatching { novelEngine.loadChapters(book) }.getOrDefault(emptyList())
            _novelChapters.value = chs
            _loadingNovelToc.value = false
            if (chs.isEmpty()) emitToast("暂未获取到《${book.title}》目录")
        }
    }

    fun closeNovelToc() {
        _selectedNovelForToc.value = null
        _novelChapters.value = emptyList()
        _loadingNovelToc.value = false
    }

    fun openNovelReader(
        book: NovelBookItem,
        preferredChapterIndex: Int? = null,
        explicitCharOffset: Int? = null,
        highlightSnippet: String = ""
    ) {
        _selectedNovelForToc.value = null
        val exactSaved = unifiedFavoritesStore.getNovelExactProgress(book.id)
        val useExactSaved = explicitCharOffset == null &&
            (preferredChapterIndex == null || preferredChapterIndex == exactSaved?.chapterIndex)
        val targetIdx = preferredChapterIndex ?: exactSaved?.chapterIndex ?: 0
        val initChar = explicitCharOffset ?: (if (useExactSaved) exactSaved?.charOffset ?: 0 else 0)
        val initPage = if (useExactSaved) exactSaved?.pageIndex ?: 0 else 0
        val initScrollIdx = if (useExactSaved) exactSaved?.scrollItemIndex ?: 0 else 0
        val initScrollOff = if (useExactSaved) exactSaved?.scrollItemOffset ?: 0 else 0

        _novelReaderSession.value = NovelReaderSession(
            book = book,
            chapters = emptyList(),
            currentChapter = NovelChapterItem(index = targetIdx, chapterId = "", title = "正在加载章节..."),
            initialCharOffset = initChar,
            initialPageIndex = initPage,
            initialScrollIndex = initScrollIdx,
            initialScrollOffset = initScrollOff,
            highlightSnippet = highlightSnippet,
            loading = true
        )
        viewModelScope.launch {
            val chs = runCatching { novelEngine.loadChapters(book) }.getOrDefault(emptyList())
            if (chs.isEmpty()) {
                _novelReaderSession.value = _novelReaderSession.value?.copy(
                    loading = false,
                    error = "未能加载该书章节目录，可点击下方「搜索其他书源」一键换源"
                )
                return@launch
            }
            val targetCh = chs.getOrNull(targetIdx.coerceIn(0, chs.lastIndex)) ?: chs.first()
            loadNovelChapterIntoSession(
                book = book,
                chapters = chs,
                chapter = targetCh,
                initialCharOffset = initChar,
                initialPageIndex = initPage,
                initialScrollIndex = initScrollIdx,
                initialScrollOffset = initScrollOff,
                highlightSnippet = highlightSnippet
            )
        }
    }

    fun switchNovelReaderChapter(targetIndex: Int, openAtLastPage: Boolean = false) {
        val sess = _novelReaderSession.value ?: return
        if (targetIndex !in sess.chapters.indices) {
            emitToast(if (targetIndex < 0) "已经是第一章" else "已经是最后一章")
            return
        }
        val nextCh = sess.chapters[targetIndex]
        val initPageIdx = if (openAtLastPage) Int.MAX_VALUE else 0
        val outgoingBlock = if (sess.contentText.isNotBlank()) {
            NovelLoadedChapterBlock(sess.currentChapter, sess.contentText, sess.fromOfflineCache)
        } else null

        // 若后台已预缓存目标章（下一章或上一章），0ms 瞬时无缝切换，零等待！
        val hitPreloaded = listOfNotNull(
            sess.preloadedNextChapter,
            sess.preloadedPrevChapter
        ).firstOrNull { it.chapter.index == nextCh.index && it.contentText.isNotBlank() }
            ?: sess.loadedBlocks.firstOrNull { it.chapter.index == nextCh.index && it.contentText.isNotBlank() }

        if (hitPreloaded != null) {
            saveNovelExactProgress(nextCh.index, 0, if (openAtLastPage) 0 else 0, 0, 0)
            _novelReaderSession.value = sess.copy(
                currentChapter = nextCh,
                contentText = hitPreloaded.contentText,
                loadedBlocks = listOf(hitPreloaded),
                preloadedPrevChapter = if (targetIndex == sess.currentChapter.index + 1) outgoingBlock else sess.preloadedPrevChapter,
                preloadedNextChapter = if (targetIndex == sess.currentChapter.index - 1) outgoingBlock else null,
                initialCharOffset = 0,
                initialPageIndex = initPageIdx,
                initialScrollIndex = 0,
                initialScrollOffset = 0,
                highlightSnippet = "",
                loading = false,
                error = "",
                fromOfflineCache = hitPreloaded.fromOfflineCache
            )
            preloadAdjacentNovelChapters()
            return
        }

        _novelReaderSession.value = sess.copy(
            currentChapter = nextCh,
            initialCharOffset = 0,
            initialPageIndex = initPageIdx,
            initialScrollIndex = 0,
            initialScrollOffset = 0,
            highlightSnippet = "",
            loading = true,
            error = ""
        )
        viewModelScope.launch {
            loadNovelChapterIntoSession(
                book = sess.book,
                chapters = sess.chapters,
                chapter = nextCh,
                initialPageIndex = initPageIdx
            )
        }
    }

    fun preloadNextNovelChapter() {
        preloadAdjacentNovelChapters()
    }

    /**
     * 后台静默预缓存「下一章 + 上一章」，确保左右翻页与上下滚动到达章末时 0ms 无感自动进入下一章
     */
    private fun preloadAdjacentNovelChapters() {
        val sess = _novelReaderSession.value ?: return
        if (sess.preloadingNext || sess.loading || sess.chapters.isEmpty()) return
        val baseNextIdx = (sess.loadedBlocks.lastOrNull()?.chapter?.index ?: sess.currentChapter.index) + 1
        val prevIdx = sess.currentChapter.index - 1
        val needNext = sess.chapters.getOrNull(baseNextIdx)
            ?.takeIf { sess.preloadedNextChapter?.chapter?.index != baseNextIdx }
        val needPrev = sess.chapters.getOrNull(prevIdx)
            ?.takeIf { sess.preloadedPrevChapter?.chapter?.index != prevIdx }
        if (needNext == null && needPrev == null) return

        _novelReaderSession.value = sess.copy(preloadingNext = true)
        viewModelScope.launch(threadPoolManager.probeIoDispatcher) {
            val nextLoaded = needNext?.let { nCh ->
                val (txt, off) = runCatching { novelEngine.loadChapterContent(sess.book, nCh) }.getOrDefault("" to false)
                if (txt.isNotBlank()) NovelLoadedChapterBlock(nCh, txt, off) else null
            }
            val prevLoaded = needPrev?.let { pCh ->
                val (txt, off) = runCatching { novelEngine.loadChapterContent(sess.book, pCh) }.getOrDefault("" to false)
                if (txt.isNotBlank()) NovelLoadedChapterBlock(pCh, txt, off) else null
            }
            val latest = _novelReaderSession.value ?: return@launch
            if (latest.book.id == sess.book.id) {
                _novelReaderSession.value = latest.copy(
                    preloadedNextChapter = nextLoaded ?: latest.preloadedNextChapter,
                    preloadedPrevChapter = prevLoaded ?: latest.preloadedPrevChapter,
                    preloadingNext = false
                )
            }
        }
    }

    /**
     * 竖向滚动模式滑至当前流末尾前自动调用：无缝将下一章直接追加到连续阅读流底部，无需停顿或跳回顶部！
     */
    fun appendNextNovelChapterToStream() {
        val sess = _novelReaderSession.value ?: return
        if (sess.loading || sess.chapters.isEmpty()) return
        val lastChIdx = sess.loadedBlocks.lastOrNull()?.chapter?.index ?: sess.currentChapter.index
        val nextIdx = lastChIdx + 1
        val nextCh = sess.chapters.getOrNull(nextIdx) ?: return
        if (sess.loadedBlocks.any { it.chapter.index == nextIdx }) return

        val readyNext = sess.preloadedNextChapter?.takeIf { it.chapter.index == nextIdx && it.contentText.isNotBlank() }
        if (readyNext != null) {
            val baseBlocks = sess.loadedBlocks.ifEmpty {
                listOf(NovelLoadedChapterBlock(sess.currentChapter, sess.contentText, sess.fromOfflineCache))
            }
            val merged = (baseBlocks + readyNext).takeLast(12)
            _novelReaderSession.value = sess.copy(
                loadedBlocks = merged,
                preloadedNextChapter = null
            )
            preloadAdjacentNovelChapters()
            return
        }

        if (sess.preloadingNext) return
        _novelReaderSession.value = sess.copy(preloadingNext = true)
        viewModelScope.launch(threadPoolManager.probeIoDispatcher) {
            val (text, fromOffline) = runCatching { novelEngine.loadChapterContent(sess.book, nextCh) }
                .getOrDefault("" to false)
            val latest = _novelReaderSession.value ?: return@launch
            if (latest.book.id != sess.book.id) return@launch
            if (text.isNotBlank() && latest.loadedBlocks.none { it.chapter.index == nextIdx }) {
                val baseBlocks = latest.loadedBlocks.ifEmpty {
                    listOf(NovelLoadedChapterBlock(latest.currentChapter, latest.contentText, latest.fromOfflineCache))
                }
                val newBlock = NovelLoadedChapterBlock(nextCh, text, fromOffline)
                _novelReaderSession.value = latest.copy(
                    loadedBlocks = (baseBlocks + newBlock).takeLast(12),
                    preloadedNextChapter = null,
                    preloadingNext = false
                )
                preloadAdjacentNovelChapters()
            } else {
                _novelReaderSession.value = latest.copy(preloadingNext = false)
            }
        }
    }

    /**
     * 竖向连续滚动跨章时同步顶部可见章节标题与当前章指针
     */
    fun syncVisibleNovelStreamChapter(chapterIndex: Int) {
        val sess = _novelReaderSession.value ?: return
        if (sess.currentChapter.index == chapterIndex) return
        val ch = sess.chapters.getOrNull(chapterIndex) ?: return
        val blk = sess.loadedBlocks.firstOrNull { it.chapter.index == chapterIndex }
        _novelReaderSession.value = sess.copy(
            currentChapter = ch,
            contentText = blk?.contentText ?: sess.contentText,
            fromOfflineCache = blk?.fromOfflineCache ?: sess.fromOfflineCache
        )
    }

    fun saveNovelExactProgress(
        chapterIndex: Int,
        charOffset: Int,
        pageIndex: Int,
        scrollIndex: Int,
        scrollOffset: Int
    ) {
        val sess = _novelReaderSession.value ?: return
        val chTitle = sess.chapters.getOrNull(chapterIndex)?.title ?: sess.currentChapter.title
        unifiedFavoritesStore.saveNovelExactProgress(
            bookId = sess.book.id,
            exact = NovelExactProgress(
                chapterIndex = chapterIndex,
                chapterTitle = chTitle,
                charOffset = charOffset.coerceAtLeast(0),
                pageIndex = pageIndex.coerceAtLeast(0),
                scrollItemIndex = scrollIndex.coerceAtLeast(0),
                scrollItemOffset = scrollOffset.coerceAtLeast(0),
                updatedAtMs = System.currentTimeMillis()
            )
        )
        refreshGlobalFavoritesState()
    }

    fun switchCurrentNovelBookSource() {
        val sess = _novelReaderSession.value ?: return
        val bookTitle = sess.book.title
        _novelReaderSession.value = null
        _activeTab.value = AppTab.READ_HUB
        _readHubSubTab.value = ReadHubSubTab.NOVEL_READER
        _novelProviderFilter.value = NovelEngine.PROVIDER_ALL
        _novelSearchKeyword.value = bookTitle
        submitNovelSearch()
    }

    private suspend fun loadNovelChapterIntoSession(
        book: NovelBookItem,
        chapters: List<NovelChapterItem>,
        chapter: NovelChapterItem,
        initialCharOffset: Int = 0,
        initialPageIndex: Int = 0,
        initialScrollIndex: Int = 0,
        initialScrollOffset: Int = 0,
        highlightSnippet: String = ""
    ) {
        val (text, fromOffline) = runCatching { novelEngine.loadChapterContent(book, chapter) }
            .getOrDefault("" to false)
        unifiedFavoritesStore.saveNovelExactProgress(
            bookId = book.id,
            exact = NovelExactProgress(
                chapterIndex = chapter.index,
                chapterTitle = chapter.title,
                charOffset = initialCharOffset,
                pageIndex = initialPageIndex,
                scrollItemIndex = initialScrollIndex,
                scrollItemOffset = initialScrollOffset,
                updatedAtMs = System.currentTimeMillis()
            )
        )
        refreshGlobalFavoritesState()
        _novelReaderSession.value = NovelReaderSession(
            book = book,
            chapters = chapters,
            currentChapter = chapter,
            contentText = text,
            loadedBlocks = if (text.isNotBlank()) listOf(NovelLoadedChapterBlock(chapter, text, fromOffline)) else emptyList(),
            initialCharOffset = initialCharOffset,
            initialPageIndex = initialPageIndex,
            initialScrollIndex = initialScrollIndex,
            initialScrollOffset = initialScrollOffset,
            highlightSnippet = highlightSnippet,
            loading = false,
            error = if (text.isBlank()) "本章正文加载失败，可点击「搜索其他书源」一键换源" else "",
            fromOfflineCache = fromOffline
        )
        if (text.isNotBlank()) {
            preloadAdjacentNovelChapters()
        }
    }

    fun closeNovelReader() { _novelReaderSession.value = null }

    // ==================== V5.1 已下载小说广告 & 涉黄网址深度检测与净化 ====================
    fun inspectOfflineNovelAds(bookId: String) {
        if (_inspectingNovelAds.value) return
        _inspectingNovelAds.value = true
        viewModelScope.launch {
            val report = runCatching { novelEngine.inspectOfflineNovelAds(bookId) }.getOrNull()
            _inspectingNovelAds.value = false
            if (report == null) {
                emitToast("未找到该书离线缓存文件，请先点击「下载整本」")
            } else {
                _adInspectionReport.value = report
                appendLog(
                    "广告检测",
                    "《${report.book.title}》扫描 ${report.scannedChapterCount} 章：合并出 ${report.mergedGroups.size} 类疑似广告（共出现 ${report.totalOccurrenceCount} 次，涉黄/黑产命中 ${report.adultHitCount} 次）"
                )
            }
        }
    }

    fun dismissAdInspectionReport() {
        _adInspectionReport.value = null
    }

    fun jumpToNovelAdOccurrence(book: NovelBookItem, occ: NovelAdOccurrence) {
        _adInspectionReport.value = null
        openNovelReader(
            book = book,
            preferredChapterIndex = occ.chapterIndex,
            explicitCharOffset = occ.charOffsetInChapter,
            highlightSnippet = occ.matchedText.ifBlank { occ.contextSnippet }
        )
    }

    fun stripOfflineNovelAds(bookId: String, snippetsToRemove: Set<String>) {
        if (snippetsToRemove.isEmpty()) {
            emitToast("请先勾选要清理的广告条目")
            return
        }
        viewModelScope.launch {
            val updated = runCatching {
                novelEngine.stripAdsFromOfflineNovel(bookId, snippetsToRemove)
            }.getOrNull()
            if (updated != null) {
                _offlineNovels.value = novelEngine.getOfflineNovels()
                _adInspectionReport.value = novelEngine.inspectOfflineNovelAds(bookId)
                emitToast("✅ 已一键净化移除 ${snippetsToRemove.size} 类选中广告并更新本地全本 TXT！")
            } else {
                emitToast("净化离线小说时出错")
            }
        }
    }

    fun startFullNovelDownload(book: NovelBookItem) {
        if (_novelDownloadProgress.value.running) {
            emitToast("当前正在下载《${_novelDownloadProgress.value.bookTitle}》，请稍候")
            return
        }
        appendLog("整本下载", "启动多线程全本缓存：《${book.title}》(${book.providerName})")
        activeNovelDownloadJob = viewModelScope.launch {
            try {
                val rec = novelEngine.downloadFullNovelTxt(
                    book = book,
                    concurrency = 10,
                    onProgress = { prog -> _novelDownloadProgress.value = prog }
                )
                _offlineNovels.value = novelEngine.getOfflineNovels()
                val switchedNote = if (rec.book.providerId != book.providerId) {
                    "（原源无有效文字，已自动换源至「${rec.book.providerName}」）"
                } else ""
                appendLog("整本下载", "《${rec.book.title}》全本 ${rec.chapterCount} 章缓存完成 (${(rec.totalChars / 10000L).coerceAtLeast(1L)}万字)$switchedNote")
                emitToast("✅《${rec.book.title}》整本 ${rec.chapterCount} 章已离线缓存$switchedNote！")
            } catch (_: CancellationException) {
                _novelDownloadProgress.value = NovelDownloadProgress(running = false, statusText = "已取消整本下载")
                emitToast("已取消整本下载")
            } catch (e: Exception) {
                _novelDownloadProgress.value = NovelDownloadProgress(
                    running = false,
                    bookId = book.id,
                    bookTitle = book.title,
                    error = e.message.orEmpty()
                )
                appendLog("整本下载", "《${book.title}》下载失败：${e.message}", isError = true)
                emitToast("整本下载失败：${e.message}")
            }
        }
    }

    fun cancelFullNovelDownload() {
        activeNovelDownloadJob?.cancel()
    }

    fun prepareExportOfflineNovelTxt(bookId: String): String? {
        if (!novelEngine.isNovelDownloaded(bookId)) {
            emitToast("请先点击「下载整本」完成全书缓存后再导出 TXT")
            return null
        }
        pendingTxtExportBookId = bookId
        val rec = _offlineNovels.value.firstOrNull { it.book.id == bookId }
        val cleanTitle = rec?.book?.title?.replace(Regex("[\\\\/:*?\"<>|]"), "_") ?: "novel"
        return "《$cleanTitle》全本.txt"
    }

    fun writePendingOfflineNovelTxtToUri(targetUri: Uri) {
        val bid = pendingTxtExportBookId ?: return
        val bytes = novelEngine.readOfflineFullTxtBytes(bid)
        if (bytes == null || bytes.isEmpty()) {
            emitToast("离线 TXT 缓存文件不存在")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                getApplication<Application>().contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: error("无法写入目标文件")
            }.onSuccess {
                withContext(Dispatchers.Main) {
                    emitToast("全本 TXT 小说已成功保存到手机 (${bytes.size / 1024}KB)")
                }
            }.onFailure { err ->
                withContext(Dispatchers.Main) {
                    emitToast("TXT 导出失败：${err.message}")
                }
            }
        }
    }

    fun deleteOfflineNovel(bookId: String) {
        _offlineNovels.value = novelEngine.deleteOfflineNovel(bookId)
        emitToast("已删除本地离线小说缓存")
    }

    fun toggleNovelFavorite(book: NovelBookItem) {
        val prog = unifiedFavoritesStore.getProgress(book.id)
        val nowFav = unifiedFavoritesStore.toggleFavorite(
            GlobalFavoriteItem(
                id = book.id,
                category = FavoriteCategory.NOVEL,
                providerId = book.providerId,
                providerName = book.providerName,
                sourceId = book.sourceBookId,
                title = book.title,
                subtitle = listOf(book.author, book.wordCountText).filter { it.isNotBlank() }.joinToString(" · "),
                coverUrl = book.coverUrl,
                extraTag = book.category,
                lastProgressIndex = prog?.first ?: 0,
                lastProgressTitle = prog?.second.orEmpty()
            )
        )
        refreshGlobalFavoritesState()
        emitToast(if (nowFav) "⭐ 已加入整体收藏：《${book.title}》" else "已移出收藏：《${book.title}》")
    }

    // ==================== V5.1 视听厅：双层音源/分类、同步 LRC 歌词、音乐下载与本地导入导出 ====================
    fun selectAudiobookProvider(provider: String) {
        _audiobookProvider.value = provider
        if (_audiobookKeyword.value.isNotBlank()) submitAudiobookSearch()
        else loadAudiobookCategory(_audiobookCategory.value)
    }

    fun loadAudiobookCategory(catLabel: String) {
        _audiobookCategory.value = catLabel
        _audiobookKeyword.value = ""
        _loadingAudiobooks.value = true
        viewModelScope.launch {
            val list = runCatching {
                audioMediaEngine.browseListenCatalog(
                    mode = AudioSourceKind.AUDIOBOOK,
                    categoryLabel = catLabel,
                    providerFilter = _audiobookProvider.value
                )
            }.getOrDefault(emptyList())
            _audiobookItems.value = list
            _loadingAudiobooks.value = false
        }
    }

    fun updateAudiobookKeyword(kw: String) { _audiobookKeyword.value = kw }

    fun submitAudiobookSearch() {
        val kw = _audiobookKeyword.value.trim()
        if (kw.isEmpty()) {
            loadAudiobookCategory(_audiobookCategory.value)
            return
        }
        _loadingAudiobooks.value = true
        viewModelScope.launch {
            val list = runCatching {
                audioMediaEngine.searchListenItems(
                    mode = AudioSourceKind.AUDIOBOOK,
                    keyword = kw,
                    providerFilter = _audiobookProvider.value
                )
            }.getOrDefault(emptyList())
            _audiobookItems.value = list
            _loadingAudiobooks.value = false
            emitToast("听书搜索「$kw」命中 ${list.size} 项")
        }
    }

    fun openAudioItemOrAlbum(item: AudioPlayableItem, contextQueue: List<AudioPlayableItem>) {
        if (item.providerId == AudioMediaEngine.PROVIDER_BOOKAN && item.id.contains(":album:")) {
            _selectedAudioAlbum.value = item
            _audioAlbumTracks.value = emptyList()
            _loadingAlbumTracks.value = true
            viewModelScope.launch {
                val tracks = runCatching { audioMediaEngine.loadAudiobookAlbumTracks(item) }.getOrDefault(emptyList())
                _audioAlbumTracks.value = tracks
                _loadingAlbumTracks.value = false
                if (tracks.isEmpty()) emitToast("该专辑暂无可播放音频章节")
            }
        } else {
            playAudioTrack(item, contextQueue)
        }
    }

    fun closeAudioAlbumSheet() {
        _selectedAudioAlbum.value = null
        _audioAlbumTracks.value = emptyList()
        _loadingAlbumTracks.value = false
    }

    fun selectMusicProvider(provider: String) {
        _musicProvider.value = provider
        if (_musicCategory.value == "__offline_music__") {
            _offlineMusicRecords.value = audioMediaEngine.getOfflineMusicRecords()
            return
        }
        if (_musicKeyword.value.isNotBlank()) submitMusicSearch()
        else loadMusicCategory(_musicCategory.value)
    }

    fun loadMusicCategory(catLabel: String) {
        _musicCategory.value = catLabel
        _musicKeyword.value = ""
        if (catLabel == "__offline_music__") {
            _offlineMusicRecords.value = audioMediaEngine.getOfflineMusicRecords()
            _loadingMusic.value = false
            return
        }
        _loadingMusic.value = true
        viewModelScope.launch {
            val list = runCatching {
                audioMediaEngine.browseListenCatalog(
                    mode = AudioSourceKind.MUSIC,
                    categoryLabel = catLabel,
                    providerFilter = _musicProvider.value
                )
            }.getOrDefault(emptyList())
            _musicItems.value = list
            _loadingMusic.value = false
        }
    }

    fun updateMusicKeyword(kw: String) { _musicKeyword.value = kw }

    fun submitMusicSearch() {
        val kw = _musicKeyword.value.trim()
        if (kw.isEmpty()) {
            loadMusicCategory(_musicCategory.value)
            return
        }
        if (_musicCategory.value == "__offline_music__") {
            _musicCategory.value = AudioMediaEngine.MUSIC_CATEGORIES.first()
        }
        _loadingMusic.value = true
        viewModelScope.launch {
            val list = runCatching {
                audioMediaEngine.searchListenItems(
                    mode = AudioSourceKind.MUSIC,
                    keyword = kw,
                    providerFilter = _musicProvider.value
                )
            }.getOrDefault(emptyList())
            _musicItems.value = list
            _loadingMusic.value = false
            emitToast("音乐搜索「$kw」命中 ${list.size} 首")
        }
    }

    fun playAudioTrack(
        track: AudioPlayableItem,
        queue: List<AudioPlayableItem> = listOf(track),
        preserveExpanded: Boolean = true
    ) {
        _selectedAudioAlbum.value = null
        val prev = _audioPlaybackSession.value
        val safeQueue = queue.ifEmpty { listOf(track) }
        val localUri = audioMediaEngine.getOfflineMusicLocalUri(track.id)
        val initialStream = localUri ?: track.streamUrl
        val needResolve = initialStream.isBlank()
        val isMusic = track.kind == AudioSourceKind.MUSIC

        _audioPlaybackSession.value = AudioPlaybackSession(
            queue = safeQueue,
            currentTrack = track,
            resolvedStreamUrl = initialStream,
            resolving = needResolve,
            playMode = prev?.playMode ?: MusicPlayMode.SEQUENCE,
            expandedPlayer = if (preserveExpanded) (prev?.expandedPlayer ?: false) else false,
            loadingLyrics = isMusic,
            downloadingTrack = _downloadingMusicIds.value.contains(track.id)
        )

        if (needResolve) {
            viewModelScope.launch {
                val resolvedUrl = runCatching { audioMediaEngine.resolvePlayableStreamUrl(track) }.getOrNull()
                val cur = _audioPlaybackSession.value ?: return@launch
                if (cur.currentTrack.id != track.id) return@launch
                if (resolvedUrl.isNullOrBlank()) {
                    _audioPlaybackSession.value = cur.copy(
                        resolving = false,
                        error = "当前音频源受版权保护或暂不可播，请切换其他曲目"
                    )
                    emitToast("未能解析到直链音频流，请尝试同列表其他音源")
                } else {
                    _audioPlaybackSession.value = cur.copy(
                        resolvedStreamUrl = resolvedUrl,
                        resolving = false,
                        error = ""
                    )
                }
            }
        }

        if (isMusic) {
            viewModelScope.launch {
                val lrc = runCatching { audioMediaEngine.fetchTrackLyrics(track) }.getOrNull()
                val cur = _audioPlaybackSession.value ?: return@launch
                if (cur.currentTrack.id == track.id) {
                    _audioPlaybackSession.value = cur.copy(
                        lyrics = lrc,
                        loadingLyrics = false
                    )
                }
            }
        }
    }

    fun stepAudioTrack(delta: Int) {
        val sess = _audioPlaybackSession.value ?: return
        if (sess.queue.isEmpty()) return
        val curIdx = sess.queue.indexOfFirst { it.id == sess.currentTrack.id }.coerceAtLeast(0)
        val nextIdx = when (sess.playMode) {
            MusicPlayMode.SHUFFLE -> {
                if (sess.queue.size <= 1) 0
                else (sess.queue.indices - curIdx).random()
            }
            else -> (curIdx + delta + sess.queue.size) % sess.queue.size
        }
        playAudioTrack(sess.queue[nextIdx], sess.queue, preserveExpanded = true)
    }

    fun selectAudioQueueIndex(index: Int) {
        val sess = _audioPlaybackSession.value ?: return
        val target = sess.queue.getOrNull(index) ?: return
        playAudioTrack(target, sess.queue, preserveExpanded = true)
    }

    fun cycleAudioPlayMode() {
        val sess = _audioPlaybackSession.value ?: return
        val next = when (sess.playMode) {
            MusicPlayMode.SEQUENCE -> MusicPlayMode.REPEAT_ONE
            MusicPlayMode.REPEAT_ONE -> MusicPlayMode.SHUFFLE
            MusicPlayMode.SHUFFLE -> MusicPlayMode.SEQUENCE
        }
        _audioPlaybackSession.value = sess.copy(playMode = next)
    }

    fun setAudioExpandedPlayer(expanded: Boolean) {
        val sess = _audioPlaybackSession.value ?: return
        _audioPlaybackSession.value = sess.copy(expandedPlayer = expanded)
    }

    fun downloadMusicTrack(track: AudioPlayableItem) {
        if (_downloadingMusicIds.value.contains(track.id)) {
            emitToast("《${track.title}》正在后台下载中...")
            return
        }
        _downloadingMusicIds.value = _downloadingMusicIds.value + track.id
        _audioPlaybackSession.value?.let { cur ->
            if (cur.currentTrack.id == track.id) {
                _audioPlaybackSession.value = cur.copy(downloadingTrack = true)
            }
        }
        viewModelScope.launch {
            runCatching {
                audioMediaEngine.downloadMusicTrackWithLyrics(track) { _ -> }
            }.onSuccess { rec ->
                _offlineMusicRecords.value = audioMediaEngine.getOfflineMusicRecords()
                val hasLrc = rec.lrcFileName.isNotEmpty()
                val ext = rec.audioFileName.substringAfterLast('.', "mp3")
                val lrcNote = if (hasLrc) " + 同步 .lrc 歌词" else ""
                appendLog("音乐下载", "《${rec.track.title}》音频缓存完成 (${rec.sizeBytes / 1024}KB$lrcNote)")
                emitToast("✅ 已下载《${rec.track.title}》(${ext.uppercase()}$lrcNote)")
                // 若正在播放该曲且尚无歌词，重新加载刚保存的歌词
                val cur = _audioPlaybackSession.value
                if (cur != null && cur.currentTrack.id == track.id && cur.lyrics == null && hasLrc) {
                    val freshLrc = runCatching { audioMediaEngine.fetchTrackLyrics(track) }.getOrNull()
                    _audioPlaybackSession.value = _audioPlaybackSession.value?.copy(lyrics = freshLrc)
                }
            }.onFailure { err ->
                appendLog("音乐下载", "《${track.title}》下载失败：${err.message}", isError = true)
                emitToast("下载失败：${err.message}")
            }
            _downloadingMusicIds.value = _downloadingMusicIds.value - track.id
            _audioPlaybackSession.value?.let { cur ->
                if (cur.currentTrack.id == track.id) {
                    _audioPlaybackSession.value = cur.copy(downloadingTrack = false)
                }
            }
        }
    }

    fun playOfflineMusicRecord(
        record: OfflineMusicRecord,
        allRecords: List<OfflineMusicRecord> = _offlineMusicRecords.value
    ) {
        val queue = allRecords.map { rec ->
            val uri = audioMediaEngine.getOfflineMusicLocalUri(rec.track.id).orEmpty()
            rec.track.copy(streamUrl = uri.ifBlank { rec.track.streamUrl })
        }
        val target = queue.firstOrNull { it.id == record.track.id } ?: record.track
        playAudioTrack(target, queue, preserveExpanded = true)
    }

    fun prepareExportOfflineMusic(record: OfflineMusicRecord): String? {
        val pair = audioMediaEngine.readOfflineMusicBytes(record.track.id)
        if (pair == null || pair.first.isEmpty()) {
            emitToast("离线音频缓存不存在")
            return null
        }
        pendingMusicExportTrackId = record.track.id
        val safeTitle = record.track.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "music" }
        val safeArtist = record.track.artistOrAuthor.replace(Regex("[\\\\/:*?\"<>|]"), "_").takeIf { it.isNotBlank() }
        val base = if (safeArtist != null) "$safeArtist - $safeTitle" else safeTitle
        return "$base.${pair.second}"
    }

    fun writePendingOfflineMusicToUri(targetUri: Uri) {
        val tid = pendingMusicExportTrackId ?: return
        val pair = audioMediaEngine.readOfflineMusicBytes(tid)
        if (pair == null || pair.first.isEmpty()) {
            emitToast("本地音频缓存读取失败")
            return
        }
        val bytes = pair.first
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                getApplication<Application>().contentResolver.openOutputStream(targetUri, "w")?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: error("无法写入音频文件")
            }.onSuccess {
                withContext(Dispatchers.Main) {
                    emitToast("✅ 音频文件已成功保存到手机目录 (${bytes.size / 1024}KB)")
                }
            }.onFailure { err ->
                withContext(Dispatchers.Main) {
                    emitToast("保存音频失败：${err.message}")
                }
            }
        }
    }

    fun applyCustomLrcText(rawLrcText: String) {
        val sess = _audioPlaybackSession.value ?: return
        val parsed = MusicLyricsEngine.putCustomLrc(sess.currentTrack.id, rawLrcText, "手动导入 .lrc")
        if (parsed.lines.isEmpty() && parsed.rawLrc.isBlank()) {
            emitToast("未识别到有效歌词内容")
            return
        }
        _audioPlaybackSession.value = sess.copy(lyrics = parsed, loadingLyrics = false)
        emitToast("✅ 已加载自定义 LRC 歌词（共 ${parsed.lines.size} 行时间轴）")
    }

    fun importCustomLrcFromUri(sourceUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val bytes = getApplication<Application>().contentResolver.openInputStream(sourceUri)?.use {
                    it.readBytes()
                } ?: error("无法读取该 .lrc 文件")
                // 兼容 UTF-8 与 GBK 编码的本地 .lrc 文件
                val utf8 = String(bytes, Charsets.UTF_8)
                if (utf8.contains('\uFFFD')) String(bytes, java.nio.charset.Charset.forName("GBK")) else utf8
            }.onSuccess { lrcText ->
                withContext(Dispatchers.Main) {
                    applyCustomLrcText(lrcText)
                }
            }.onFailure { err ->
                withContext(Dispatchers.Main) {
                    emitToast("导入 .lrc 失败：${err.message}")
                }
            }
        }
    }

    fun deleteOfflineMusicRecord(record: OfflineMusicRecord) {
        _offlineMusicRecords.value = audioMediaEngine.deleteOfflineMusic(record.track.id)
        emitToast("已删除本地下载音乐：《${record.track.title}》")
    }

    fun closeAudioPlayer() {
        _audioPlaybackSession.value = null
    }

    fun toggleAudioFavorite(item: AudioPlayableItem) {
        val favCat = if (item.kind == AudioSourceKind.AUDIOBOOK) FavoriteCategory.AUDIOBOOK else FavoriteCategory.MUSIC
        val nowFav = unifiedFavoritesStore.toggleFavorite(
            GlobalFavoriteItem(
                id = item.id,
                category = favCat,
                providerId = item.providerId,
                providerName = item.providerName,
                sourceId = item.sourceId,
                title = item.title,
                subtitle = item.artistOrAuthor.ifBlank { item.remark },
                coverUrl = item.coverUrl,
                extraTag = item.remark,
                directStreamUrl = item.streamUrl
            )
        )
        refreshGlobalFavoritesState()
        emitToast(if (nowFav) "⭐ 已加入整体收藏：《${item.title}》" else "已移出收藏：《${item.title}》")
    }

    // ==================== 漫短剧与爱看机器人 VOD 控制（同步全局整体收藏） ====================
    fun refreshDramaHubAndProbes() {
        val cur = _dramaHubState.value
        if (cur.probing) return
        _dramaHubState.value = cur.copy(
            probing = true,
            loadingCatalog = true,
            statusNote = "正在多线程并发体检 10 大绿色漫剧/短剧/影视直连引擎..."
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
                appendLog("视听厅", "10大视频引擎体检完成：在线 $okProvCnt/${providers.size}，外网短剧仓 $okRepoCnt 条")
                _dramaHubState.value = _dramaHubState.value.copy(
                    probing = false,
                    loadingCatalog = false,
                    providers = providers,
                    exportRepos = exportRepos,
                    dramas = dramas,
                    statusNote = "直连引擎在线 $okProvCnt/${providers.size} · 可导出短剧仓 $okRepoCnt 条 · 展示 ${dramas.size} 部"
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
                statusNote = "影视/短剧收藏共 ${favs.size} 部（已同步至全局整体收藏）"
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
        _dramaHubState.value = cur.copy(selectedProviderFilter = providerId, loadingCatalog = true)
        viewModelScope.launch {
            val kw = _dramaHubState.value.searchKeyword
            val list = runCatching {
                if (kw.isNotBlank()) shortDramaEngine.searchDramas(kw, providerId)
                else shortDramaEngine.browseDramas(_dramaHubState.value.selectedCategory, providerId)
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
        _dramaHubState.value = cur.copy(loadingCatalog = true, statusNote = "正在 10 源并发搜索「$kw」...")
        viewModelScope.launch {
            val list = runCatching {
                shortDramaEngine.searchDramas(kw, _dramaHubState.value.selectedProviderFilter)
            }.getOrDefault(emptyList())
            _dramaHubState.value = _dramaHubState.value.copy(
                loadingCatalog = false,
                dramas = list,
                statusNote = "搜索「$kw」共命中 ${list.size} 部影视/漫短剧"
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
            _dramaHubState.value = _dramaHubState.value.copy(loadingDetail = false, episodes = eps)
            if (eps.isEmpty()) emitToast("该剧集暂未返回可用分集列表")
        }
    }

    fun closeDramaEpisodes() {
        _dramaHubState.value = _dramaHubState.value.copy(selectedDrama = null, episodes = emptyList(), loadingDetail = false)
    }

    fun toggleDramaFavorite(drama: DramaItem) {
        val nowFav = dramaLibraryStore.toggleFavorite(drama)
        if (nowFav) {
            unifiedFavoritesStore.upsertFavorite(
                GlobalFavoriteItem(
                    id = drama.id,
                    category = FavoriteCategory.DRAMA_VOD,
                    providerId = drama.providerId,
                    providerName = drama.providerName,
                    sourceId = drama.sourceId,
                    title = drama.title,
                    subtitle = drama.remark.ifBlank { drama.category },
                    coverUrl = drama.coverUrl,
                    extraTag = drama.category
                )
            )
        } else {
            unifiedFavoritesStore.removeFavorite(drama.id)
        }
        val favList = dramaLibraryStore.getFavorites()
        val cur = _dramaHubState.value
        _dramaHubState.value = cur.copy(
            favorites = favList,
            dramas = if (cur.selectedCategory == ShortDramaEngine.CATEGORY_FAVORITES && cur.searchKeyword.isBlank()) favList else cur.dramas
        )
        refreshGlobalFavoritesState()
        emitToast(if (nowFav) "⭐ 已加入整体收藏：《${drama.title}》" else "已移出收藏：《${drama.title}》")
    }

    fun saveDramaWatchProgress(drama: DramaItem, episodeIndex: Int, episodeTitle: String, positionMs: Long) {
        val hist = dramaLibraryStore.recordWatchProgress(drama, episodeIndex, episodeTitle, positionMs)
        _dramaHubState.value = _dramaHubState.value.copy(watchHistory = hist)
        unifiedFavoritesStore.saveProgress(drama.id, episodeIndex, episodeTitle)
        refreshGlobalFavoritesState()
    }

    fun clearDramaWatchHistory() {
        val cleared = dramaLibraryStore.clearWatchHistory()
        val cur = _dramaHubState.value
        _dramaHubState.value = cur.copy(
            watchHistory = cleared,
            dramas = if (cur.selectedCategory == ShortDramaEngine.CATEGORY_HISTORY && cur.searchKeyword.isBlank()) emptyList() else cur.dramas
        )
        emitToast("已清空观看历史")
    }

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
                startOrSwitchDramaSession(drama, fullEps, episode, resumePositionMs)
                _dramaHubState.value = _dramaHubState.value.copy(selectedDrama = null, loadingDetail = false)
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
                startOrSwitchDramaSession(currentSession.drama, currentSession.episodes, episode, 0L)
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

        val hist = dramaLibraryStore.recordWatchProgress(drama, resolved.index, resolved.title, resumePosMs)
        _dramaHubState.value = _dramaHubState.value.copy(watchHistory = hist)
        unifiedFavoritesStore.saveProgress(drama.id, resolved.index, resolved.title)

        // 暂停背景音频与直播流以避免多音轨冲突
        _playingLiveItem.value = null
        _audioPlaybackSession.value = null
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

    // ==================== V5.0 全局整体收藏中心与一键直达 ====================
    fun refreshGlobalFavoritesState() {
        _globalFavorites.value = unifiedFavoritesStore.getAllFavorites()
        _globalFavoritesStats.value = unifiedFavoritesStore.computeStatistics()
    }

    fun selectFavoritesCategoryFilter(category: FavoriteCategory?) {
        _favoritesCategoryFilter.value = category
    }

    fun updateFavoritesKeyword(kw: String) {
        _favoritesKeyword.value = kw
    }

    fun isItemGlobalFavorite(id: String): Boolean {
        return _globalFavorites.value.any { it.id == id }
    }

    fun removeGlobalFavoriteItem(item: GlobalFavoriteItem) {
        unifiedFavoritesStore.removeFavorite(item.id)
        if (item.category == FavoriteCategory.DRAMA_VOD) {
            // 同步移除短剧本地收藏状态
            if (dramaLibraryStore.isFavorite(item.id)) {
                dramaLibraryStore.toggleFavorite(
                    DramaItem(
                        id = item.id,
                        providerId = item.providerId,
                        providerName = item.providerName,
                        sourceId = item.sourceId,
                        title = item.title
                    )
                )
                _dramaHubState.value = _dramaHubState.value.copy(favorites = dramaLibraryStore.getFavorites())
            }
        }
        refreshGlobalFavoritesState()
        emitToast("已从整体收藏移除：《${item.title}》")
    }

    fun clearAllGlobalFavorites() {
        unifiedFavoritesStore.clearAll()
        refreshGlobalFavoritesState()
        emitToast("已清空全部整体收藏记录")
    }

    fun writeGlobalFavoritesBackupToUri(targetUri: Uri) {
        val text = unifiedFavoritesStore.exportBackupJson()
        writeStringToUri(targetUri, text, "整体收藏备份导出成功（共 ${_globalFavorites.value.size} 项）")
    }

    /**
     * 在「整体收藏」点击任意条目 -> 自动智能调起对应内置播放器/阅读器！
     */
    fun openGlobalFavoriteItem(item: GlobalFavoriteItem) {
        when (item.category) {
            FavoriteCategory.DRAMA_VOD -> {
                _activeTab.value = AppTab.WATCH_LISTEN
                _watchListenSubTab.value = WatchListenSubTab.DRAMA_VOD
                val drama = DramaItem(
                    id = item.id,
                    providerId = item.providerId,
                    providerName = item.providerName,
                    sourceId = item.sourceId,
                    title = item.title,
                    coverUrl = item.coverUrl,
                    category = item.extraTag,
                    remark = item.subtitle
                )
                resumeDramaFromRecord(drama)
            }
            FavoriteCategory.COMIC -> {
                _activeTab.value = AppTab.READ_HUB
                _readHubSubTab.value = ReadHubSubTab.COMIC_READER
                val comic = ComicBookItem(
                    id = item.id,
                    providerId = item.providerId,
                    providerName = item.providerName,
                    sourceComicId = item.sourceId,
                    title = item.title,
                    author = item.subtitle,
                    coverUrl = item.coverUrl,
                    coverReferer = item.coverReferer,
                    tags = item.extraTag,
                    detailUrl = if (item.sourceId.startsWith("http", ignoreCase = true)) item.sourceId else ""
                )
                openComicToc(comic)
            }
            FavoriteCategory.NOVEL -> {
                _activeTab.value = AppTab.READ_HUB
                _readHubSubTab.value = ReadHubSubTab.NOVEL_READER
                val book = NovelBookItem(
                    id = item.id,
                    providerId = item.providerId,
                    providerName = item.providerName,
                    sourceBookId = item.sourceId,
                    title = item.title,
                    author = item.subtitle,
                    coverUrl = item.coverUrl,
                    category = item.extraTag
                )
                openNovelReader(book, preferredChapterIndex = null)
            }
            FavoriteCategory.AUDIOBOOK -> {
                _activeTab.value = AppTab.WATCH_LISTEN
                _watchListenSubTab.value = WatchListenSubTab.AUDIOBOOK
                val audio = AudioPlayableItem(
                    id = item.id,
                    kind = AudioSourceKind.AUDIOBOOK,
                    providerId = item.providerId,
                    providerName = item.providerName,
                    sourceId = item.sourceId,
                    albumId = item.sourceId,
                    title = item.title,
                    artistOrAuthor = item.subtitle,
                    coverUrl = item.coverUrl,
                    streamUrl = item.directStreamUrl,
                    remark = item.extraTag
                )
                openAudioItemOrAlbum(audio, listOf(audio))
            }
            FavoriteCategory.MUSIC -> {
                _activeTab.value = AppTab.WATCH_LISTEN
                _watchListenSubTab.value = WatchListenSubTab.MUSIC
                val track = AudioPlayableItem(
                    id = item.id,
                    kind = AudioSourceKind.MUSIC,
                    providerId = item.providerId,
                    providerName = item.providerName,
                    sourceId = item.sourceId,
                    title = item.title,
                    artistOrAuthor = item.subtitle,
                    coverUrl = item.coverUrl,
                    streamUrl = item.directStreamUrl,
                    remark = item.extraTag
                )
                playAudioTrack(track, listOf(track))
            }
        }
    }

    // ==================== 7大品类全量扫描历史恢复与快照细项检视 ====================
    suspend fun inspectHistoryDetailItems(entity: ScanHistoryEntity): List<Triple<String, String, Boolean>> {
        return repository.inspectSnapshotItems(entity)
    }

    fun restoreHistory(entity: ScanHistoryEntity) {
        viewModelScope.launch {
            when (entity.recordType) {
                ScanHistoryEntity.TYPE_LIVE -> {
                    val pair = repository.loadLiveSnapshotById(entity.id) ?: run {
                        emitToast("直播源快照文件不存在")
                        return@launch
                    }
                    val (_, liveSnap) = pair
                    _liveSnapshot.value = liveSnap
                    _expandedLiveGroups.value = liveSnap.groups.take(2).mapTo(LinkedHashSet()) { it.name }
                    _selectedLiveUrls.value = emptySet()
                    _bestActiveGroups.value = emptySet()
                    _activeTab.value = AppTab.SOURCE_HUB
                    _sourceHubSubTab.value = SourceHubSubTab.LIVE
                    emitToast("已恢复直播源检测记录（可用 ${liveSnap.availableCount} 台）")
                }

                ScanHistoryEntity.TYPE_COMIC -> {
                    val snap = repository.loadComicSnapshotById(entity.id) ?: run {
                        emitToast("漫画源快照文件不存在")
                        return@launch
                    }
                    _comicSnapshot.value = snap
                    comicReaderEngine.registerScannedSources(snap.items)
                    _comicSourceOptions.value = comicReaderEngine.getAvailableSourceOptions()
                    _comicCategoryOptions.value = comicReaderEngine.getCategoriesForProvider(_comicReaderProvider.value)
                    _activeTab.value = AppTab.SOURCE_HUB
                    _sourceHubSubTab.value = SourceHubSubTab.COMIC
                    emitToast("已恢复漫画源快照（可用 ${snap.availableCount} 源，已同步至书漫阁）")
                }

                ScanHistoryEntity.TYPE_NOVEL -> {
                    val snap = repository.loadNovelSnapshotById(entity.id) ?: run {
                        emitToast("小说源快照文件不存在")
                        return@launch
                    }
                    _novelScanSnapshot.value = snap
                    novelEngine.registerScannedSources(snap.items)
                    _novelSourceOptions.value = novelEngine.getAvailableSourceOptions()
                    _novelCategoryOptions.value = novelEngine.getCategoriesForProvider(_novelProviderFilter.value)
                    _activeTab.value = AppTab.SOURCE_HUB
                    _sourceHubSubTab.value = SourceHubSubTab.NOVEL
                    emitToast("已恢复小说源快照（可用 ${snap.availableCount} 源，已同步至书漫阁）")
                }

                ScanHistoryEntity.TYPE_MUSIC -> {
                    val snap = repository.loadAudioSnapshotById(entity.id) ?: run {
                        emitToast("音乐源快照文件不存在")
                        return@launch
                    }
                    _musicSourceSnapshot.value = snap
                    _activeTab.value = AppTab.SOURCE_HUB
                    _sourceHubSubTab.value = SourceHubSubTab.AUDIO_MUSIC
                    emitToast("已恢复音乐源快照（可用 ${snap.availableCount} 路）")
                }

                ScanHistoryEntity.TYPE_AUDIOBOOK -> {
                    val snap = repository.loadAudioSnapshotById(entity.id) ?: run {
                        emitToast("听书源快照文件不存在")
                        return@launch
                    }
                    _audiobookSourceSnapshot.value = snap
                    _activeTab.value = AppTab.SOURCE_HUB
                    _sourceHubSubTab.value = SourceHubSubTab.AUDIO_MUSIC
                    emitToast("已恢复听书源快照（可用 ${snap.availableCount} 路）")
                }

                ScanHistoryEntity.TYPE_DANMU -> {
                    val list = repository.loadDanmuSnapshotById(entity.id) ?: run {
                        emitToast("弹幕库快照文件不存在")
                        return@launch
                    }
                    _danmuSources.value = list
                    _activeTab.value = AppTab.SOURCE_HUB
                    _sourceHubSubTab.value = SourceHubSubTab.WUDAOZHE_DANMU
                    emitToast("已恢复弹幕库快照（在线 ${list.count { it.available }}/${list.size} 路）")
                }

                else -> {
                    val pair = repository.loadSnapshotById(entity.id) ?: run {
                        emitToast("影视源快照文件不存在")
                        return@launch
                    }
                    val (_, snap) = pair
                    _roots.value = RepoTreeSorter.orderTree(snap.roots)
                    _exportedConfig.value = snap.exportedConfig
                    _statistics.value = snap.statistics
                    _expandedNodeIds.value = emptySet()
                    _filterState.value = FilterState(availableOnly = true)
                    _activeTab.value = AppTab.SOURCE_HUB
                    _sourceHubSubTab.value = SourceHubSubTab.VOD
                    emitToast("已恢复影视源验证记录（可用 ${snap.statistics.exportableUniqueCount} 仓）")
                }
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

    fun getExportConfigJsonOrNull(): String? {
        val cfg = _exportedConfig.value ?: return null
        if (cfg.urls.isEmpty()) return null
        return repository.formatExportConfigJson(cfg)
    }

    fun writeExportConfigToUri(targetUri: Uri) {
        val text = getExportConfigJsonOrNull()
        if (text == null) {
            emitToast("暂无可导出的可用单仓配置")
            return
        }
        writeStringToUri(targetUri, text, "影视源配置已保存 (${_exportedConfig.value?.urls?.size ?: 0} 条)")
    }

    fun getExportBclOrNull(): String? {
        return BiecuileExporter.formatBclJson(roots = _roots.value, fallbackExported = _exportedConfig.value)
    }

    fun writeExportBclToUri(targetUri: Uri) {
        val bclText = getExportBclOrNull()
        if (bclText == null) {
            emitToast("暂无可导出的可用单仓配置")
            return
        }
        writeStringToUri(targetUri, bclText, "Biecuile (.bcl) 导出成功")
    }

    fun playLiveChannel(item: LiveChannelItem) {
        _audioPlaybackSession.value = null
        _playingLiveItem.value = item
    }

    fun closeLivePlayer() { _playingLiveItem.value = null }

    fun getSameChannelBackups(item: LiveChannelItem): List<LiveChannelItem> {
        val snap = _liveSnapshot.value ?: return listOf(item)
        val key = item.canonicalKey.ifBlank { item.name }
        val matches = snap.groups.asSequence()
            .flatMap { it.items.asSequence() }
            .filter { it.ok && (it.canonicalKey.ifBlank { it.name }) == key }
            .toList()
        return if (matches.isEmpty()) listOf(item) else matches
    }

    fun stepLivePlayerChannel(delta: Int) {
        val cur = _playingLiveItem.value ?: return
        val snap = _liveSnapshot.value ?: return
        val uniqueChannels = LinkedHashMap<String, LiveChannelItem>()
        for (grp in snap.groups) {
            for (ch in grp.items) {
                if (ch.ok) uniqueChannels.putIfAbsent(ch.canonicalKey.ifBlank { ch.name }, ch)
            }
        }
        val list = uniqueChannels.values.toList()
        if (list.isEmpty()) return
        val curKey = cur.canonicalKey.ifBlank { cur.name }
        val idx = list.indexOfFirst { (it.canonicalKey.ifBlank { it.name }) == curKey }.coerceAtLeast(0)
        val nextIdx = (idx + delta + list.size) % list.size
        _playingLiveItem.value = list[nextIdx]
    }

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
        appendLog("离线包", "启动 TVBox 全量离线 ZIP 构建（JSON解密 + JAR插件 + 直播）")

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
                        _localPackProgress.value = LocalPackProgress(running = true, stageText = stage, completed = cur, total = tot)
                    }
                )
                cachedLocalPackZipBytes = report.zipBytes
                withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                        out.write(report.zipBytes)
                        out.flush()
                    } ?: error("无法打开 ZIP 文件输出流")
                }
                val summary = "已打包 ${report.repoCount} 单仓 + ${report.jarCount} JAR + ${report.liveChannelCount} 直播台 (${report.zipBytes.size / 1024}KB)"
                _localPackProgress.value = LocalPackProgress(running = false, lastSummary = summary)
                appendLog("离线包", summary)
                emitToast("离线包导出成功！解压至根目录填 clan://localhost/TVBox/duo.json 即可")
            } catch (e: Exception) {
                _localPackProgress.value = LocalPackProgress(running = false)
                appendLog("离线包", "失败：${e.message}", isError = true)
                emitToast("离线包构建失败：${e.message}")
            } finally {
                stopTelemetryTickerIfIdle()
                refreshTelemetryOnce()
            }
        }
    }

    fun getExportDramaJsonOrNull(): String? {
        val ok = _dramaHubState.value.exportRepos.filter { it.available }
        val gwUrl = if (_lanShareState.value.running) _lanShareState.value.lanDirectSingleUrl else ""
        if (ok.isEmpty() && gwUrl.isBlank()) {
            return shortDramaEngine.buildStandaloneTvBoxSingleRepoJson()
        }
        return shortDramaEngine.buildTvBoxExportJson(ok, gwUrl)
    }

    fun getStandaloneTvBoxDirectSingleJson(): String {
        val liveUrl = if (_lanShareState.value.running) _lanShareState.value.lanDirectSingleUrl.substringBeforeLast('/') + "/live.txt" else ""
        return shortDramaEngine.buildStandaloneTvBoxSingleRepoJson(liveTxtUrl = liveUrl)
    }

    fun writeStandaloneTvBoxDirectSingleToUri(targetUri: Uri) {
        writeStringToUri(targetUri, getStandaloneTvBoxDirectSingleJson(), "免插件漫短剧单仓导出成功！")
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
        writeStringToUri(targetUri, text, "短剧/漫剧 TVBox 配置导出成功")
    }

    fun writeExportDramaBclToUri(targetUri: Uri) {
        val text = getExportDramaBclOrNull() ?: return
        writeStringToUri(targetUri, text, "短剧/漫剧 BCL 配置导出成功")
    }

    // ==================== V5.0 本机(127.0.0.1) + 局域网(LAN) 全生态网关 ====================
    private fun buildAllInOneYscMultiJson(baseOrigin: String): String {
        val cleanBase = baseOrigin.trimEnd('/')
        val entries = ArrayList<ExportedUrlEntry>()
        entries.add(
            ExportedUrlEntry(
                name = "🚀 助手直通车｜漫剧+果系短剧+爱看机器人+防试音直播",
                url = "$cleanBase/ysc_direct.json"
            )
        )
        val seen = HashSet<String>()
        _exportedConfig.value?.urls?.forEach { u ->
            if (seen.add(u.url)) entries.add(u)
        }
        _dramaHubState.value.exportRepos.filter { it.available }.forEach { r ->
            if (seen.add(r.url)) entries.add(ExportedUrlEntry(name = "🎬 ${r.name}", url = r.url))
        }
        if (entries.size <= 1) {
            listOf(
                "🌟 悟道者聚合主线" to "https://0.12yue.de5.net/0/666",
                "🌟 饭太硬主线" to "http://www.饭太硬.net/tv",
                "🌟 肥猫主线" to "http://肥猫.com",
                "🌟 王二小放牛娃" to "https://9280.kstore.vip/newwex.json"
            ).forEach { (n, u) ->
                if (seen.add(u)) entries.add(ExportedUrlEntry(name = n, url = u))
            }
        }
        return repository.formatExportConfigJson(ExportedUrlsConfig(urls = entries))
    }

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
            appendLog("本地网关", "已关闭局域网与 127.0.0.1 订阅网关")
            emitToast("已关闭直连与局域网订阅服务")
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
            localPackZipProvider = { cachedLocalPackZipBytes },
            liveM3uProvider = {
                getExportM3uOrNull() ?: run {
                    val snap = _liveSnapshot.value ?: return@run "#EXTM3U\n"
                    val autoBest = snap.groups.flatMapTo(LinkedHashSet()) { LivePlaylistParser.selectOptimalUrlsForGroup(it) }
                    LivePlaylistParser.buildM3uPlaylist(snap.groups, autoBest)
                }
            },
            liveTxtProvider = {
                getExportTvBoxTxtOrNull() ?: run {
                    val snap = _liveSnapshot.value ?: return@run ""
                    val autoBest = snap.groups.flatMapTo(LinkedHashSet()) { LivePlaylistParser.selectOptimalUrlsForGroup(it) }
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
            yscAllInOneMultiProvider = { baseOrigin -> buildAllInOneYscMultiJson(baseOrigin) },
            yscDirectSingleProvider = { baseOrigin -> shortDramaEngine.buildGatewayTvBoxSingleRepoJson(baseOrigin) },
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
            novelLegadoProvider = {
                _novelScanSnapshot.value?.items?.let { novelEngine.buildExportLegadoJson(it) } ?: "[]"
            },
            musicLxProvider = {
                _musicSourceSnapshot.value?.items?.let { audioMediaEngine.buildMusicExportJson(it) } ?: "[]"
            },
            tingshuProvider = {
                _audiobookSourceSnapshot.value?.items?.let { audioMediaEngine.buildAudiobookExportJson(it) } ?: "[]"
            },
            danmuJsonProvider = {
                prettyJson.encodeToString(_danmuSources.value)
            },
            onRequestServed = { count ->
                _lanShareState.value = _lanShareState.value.copy(requestCount = count)
            }
        )

        return server.start(preferredPort = 9898).fold(
            onSuccess = { port ->
                lanShareServer = server
                val newState = LanShareState(running = true, ipAddress = ip, port = port, requestCount = 0)
                _lanShareState.value = newState
                appendLog("本地网关", "HTTP 订阅与 MacCMS 网关已就绪 -> 127.0.0.1:$port")
                if (!silentToast) {
                    emitToast(
                        if (ip.isNotBlank()) "直连服务已开启：本机 127.0.0.1:$port / 局域网 $ip:$port"
                        else "本机直连已开启：http://127.0.0.1:$port/ysc_duo.json"
                    )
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

    // ==================== V5.3 全量扫描数据备份与还原 ====================
    fun prepareScanRestoreMode(mergeMode: Boolean) {
        pendingScanRestoreMergeMode = mergeMode
    }

    fun writeScanDataBackupToUri(targetUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val bytes = repository.exportScanBackupBytes(unifiedFavoritesStore)
                getApplication<Application>().contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: error("无法写入目标备份文件")
                bytes.size
            }.onSuccess { sizeBytes ->
                val kb = "%.1f KB".format(sizeBytes / 1024.0)
                withContext(Dispatchers.Main) {
                    appendLog("数据备份", "已导出全量扫描数据备份（$kb，含全7类扫描历史、自定义源与收藏进度）")
                    emitToast("✅ 扫描数据备份成功（$kb）！可在任意设备一键还原")
                }
            }.onFailure { err ->
                withContext(Dispatchers.Main) {
                    appendLog("数据备份", "导出备份失败：${err.message}", isError = true)
                    emitToast("备份失败：${err.message}")
                }
            }
        }
    }

    fun importScanDataBackupFromUri(sourceUri: Uri) {
        val mergeMode = pendingScanRestoreMergeMode
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val rawBytes = getApplication<Application>().contentResolver.openInputStream(sourceUri)?.use { inp ->
                    inp.readBytes()
                } ?: error("无法读取所选备份文件")
                repository.importScanBackupBytes(
                    rawBytes = rawBytes,
                    favoritesStore = unifiedFavoritesStore,
                    mergeMode = mergeMode
                )
            }.onSuccess { summary ->
                withContext(Dispatchers.Main) {
                    reloadAllLatestSnapshotsIntoMemory(silent = true)
                    refreshGlobalFavoritesState()
                    val modeLabel = if (mergeMode) "智能合并" else "完整覆盖"
                    appendLog(
                        "数据还原",
                        "${modeLabel}还原完成：恢复快照 ${summary.restoredSnapshots} 份（当前共 ${summary.totalHistoryAfterRestore} 份）、自定义种子 ${summary.customSeedCount} 条、收藏 ${summary.favoritesCount} 项"
                    )
                    emitToast("✅ 扫描数据还原成功！已恢复并挂载全部最新源快照（共 ${summary.totalHistoryAfterRestore} 份记录）")
                }
            }.onFailure { err ->
                withContext(Dispatchers.Main) {
                    appendLog("数据还原", "导入还原失败：${err.message}", isError = true)
                    emitToast("还原失败：${err.message}")
                }
            }
        }
    }

    // ==================== 通用辅助方法 ====================
    private fun writeStringToUri(targetUri: Uri, content: String, successToast: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                getApplication<Application>().contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                    out.flush()
                } ?: error("无法打开文件输出流")
            }.onSuccess {
                withContext(Dispatchers.Main) { emitToast(successToast) }
            }.onFailure { err ->
                withContext(Dispatchers.Main) { emitToast("保存失败：${err.message}") }
            }
        }
    }

    fun clearRuntimeLogs() {
        _runtimeLogs.value = emptyList()
        emitToast("已清空运行日志")
    }

    private fun appendLog(tag: String, message: String, isError: Boolean = false) {
        val now = System.currentTimeMillis()
        val entry = RuntimeLogEntry(
            id = logSeq.getAndIncrement(),
            timestampMs = now,
            tag = tag,
            message = message,
            isError = isError
        )
        _runtimeLogs.value = (listOf(entry) + _runtimeLogs.value).take(120)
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
                delay(180L)
            }
        }
    }

    private fun stopTelemetryTickerIfIdle() {
        val anyBusy = _isRunning.value ||
            _isLiveRunning.value ||
            _isComicRunning.value ||
            _isNovelSourceRunning.value ||
            _isMusicSourceRunning.value ||
            _isAudiobookSourceRunning.value ||
            _localPackProgress.value.running
        if (!anyBusy) {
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

    companion object {
        fun formatTimestampShort(ms: Long): String {
            return SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(Date(ms))
        }
    }
}
