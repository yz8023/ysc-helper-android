package com.ysc.helper.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ysc.helper.model.ComicSourceOrigin
import com.ysc.helper.model.ReadHubSubTab
import com.ysc.helper.model.WatchListenSubTab
import com.ysc.helper.ui.components.AudioPlayerBar
import com.ysc.helper.ui.components.ComicReaderOverlay
import com.ysc.helper.ui.components.LivePlayerDialog
import com.ysc.helper.ui.components.NovelReaderOverlay
import com.ysc.helper.ui.components.ShortDramaPlayerOverlay
import com.ysc.helper.ui.components.TvBoxDirectGuideDialog
import com.ysc.helper.ui.theme.StatusOkGreen
import com.ysc.helper.viewmodel.AppTab
import com.ysc.helper.viewmodel.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onRequestCreateDocument: () -> Unit,
    onRequestCreateBclDocument: () -> Unit,
    onRequestCreateLocalPackZip: () -> Unit,
    onRequestCreateM3uDocument: () -> Unit,
    onRequestCreateDramaJsonDocument: () -> Unit,
    onRequestCreateDramaBclDocument: () -> Unit,
    onRequestCreateDirectSingleJsonDocument: () -> Unit,
    onRequestCreateYiciyuanComicDocument: () -> Unit,
    onRequestCreateLegadoComicDocument: () -> Unit,
    onRequestCreateNovelLegadoDocument: () -> Unit,
    onRequestCreateMusicSourcesDocument: () -> Unit,
    onRequestCreateAudiobookSourcesDocument: () -> Unit,
    onRequestCreateOfflineNovelTxtDocument: (defaultFileName: String) -> Unit,
    onRequestCreateOfflineMusicDocument: (defaultFileName: String) -> Unit,
    onRequestOpenLocalLrcFile: () -> Unit,
    onRequestCreateFavoritesBackupDocument: () -> Unit,
    onRequestCreateScanBackupDocument: () -> Unit,
    onRequestOpenScanBackupFile: (mergeMode: Boolean) -> Unit,
    onCopyToClipboard: (label: String, text: String) -> Unit
) {
    val activeTab by viewModel.activeTab.collectAsState()
    val sourceHubSubTab by viewModel.sourceHubSubTab.collectAsState()
    val watchListenSubTab by viewModel.watchListenSubTab.collectAsState()
    val readHubSubTab by viewModel.readHubSubTab.collectAsState()
    val meSubTab by viewModel.meSubTab.collectAsState()

    val isRunning by viewModel.isRunning.collectAsState()
    val progress by viewModel.progress.collectAsState()
    val batchInputText by viewModel.batchInputText.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val customSeeds by viewModel.customSeeds.collectAsState()
    val lanShareState by viewModel.lanShareState.collectAsState()
    val statistics by viewModel.statistics.collectAsState()
    val filteredTree by viewModel.filteredTree.collectAsState()
    val filterState by viewModel.filterState.collectAsState()
    val expandedNodeIds by viewModel.expandedNodeIds.collectAsState()
    val localPackProgress by viewModel.localPackProgress.collectAsState()

    val isLiveRunning by viewModel.isLiveRunning.collectAsState()
    val liveProgress by viewModel.liveProgress.collectAsState()
    val liveSnapshot by viewModel.liveSnapshot.collectAsState()
    val expandedLiveGroups by viewModel.expandedLiveGroups.collectAsState()
    val selectedLiveUrls by viewModel.selectedLiveUrls.collectAsState()
    val bestActiveGroups by viewModel.bestActiveGroups.collectAsState()
    val liveKeyword by viewModel.liveKeyword.collectAsState()
    val liveOnlyAvailable by viewModel.liveOnlyAvailable.collectAsState()
    val playingLiveItem by viewModel.playingLiveItem.collectAsState()

    val isComicRunning by viewModel.isComicRunning.collectAsState()
    val comicProgress by viewModel.comicProgress.collectAsState()
    val comicSnapshot by viewModel.comicSnapshot.collectAsState()
    val comicKeyword by viewModel.comicKeyword.collectAsState()
    val comicOriginFilter by viewModel.comicOriginFilter.collectAsState()
    val comicOnlyAvailable by viewModel.comicOnlyAvailable.collectAsState()

    val isNovelSourceRunning by viewModel.isNovelSourceRunning.collectAsState()
    val novelSourceProgress by viewModel.novelSourceProgress.collectAsState()
    val novelScanSnapshot by viewModel.novelScanSnapshot.collectAsState()
    val novelSourceKeyword by viewModel.novelSourceKeyword.collectAsState()
    val novelSourceOnlyAvailable by viewModel.novelSourceOnlyAvailable.collectAsState()

    val isMusicSourceRunning by viewModel.isMusicSourceRunning.collectAsState()
    val musicSourceProgress by viewModel.musicSourceProgress.collectAsState()
    val musicSourceSnapshot by viewModel.musicSourceSnapshot.collectAsState()

    val isAudiobookSourceRunning by viewModel.isAudiobookSourceRunning.collectAsState()
    val audiobookSourceProgress by viewModel.audiobookSourceProgress.collectAsState()
    val audiobookSourceSnapshot by viewModel.audiobookSourceSnapshot.collectAsState()

    val isDanmuProbing by viewModel.isDanmuProbing.collectAsState()
    val danmuSources by viewModel.danmuSources.collectAsState()

    val dramaHubState by viewModel.dramaHubState.collectAsState()
    val dramaPlayerSession by viewModel.dramaPlayerSession.collectAsState()

    val audiobookProvider by viewModel.audiobookProvider.collectAsState()
    val audiobookCategory by viewModel.audiobookCategory.collectAsState()
    val audiobookKeyword by viewModel.audiobookKeyword.collectAsState()
    val audiobookItems by viewModel.audiobookItems.collectAsState()
    val loadingAudiobooks by viewModel.loadingAudiobooks.collectAsState()
    val selectedAudioAlbum by viewModel.selectedAudioAlbum.collectAsState()
    val audioAlbumTracks by viewModel.audioAlbumTracks.collectAsState()
    val loadingAlbumTracks by viewModel.loadingAlbumTracks.collectAsState()

    val musicProvider by viewModel.musicProvider.collectAsState()
    val musicCategory by viewModel.musicCategory.collectAsState()
    val musicKeyword by viewModel.musicKeyword.collectAsState()
    val musicItems by viewModel.musicItems.collectAsState()
    val offlineMusicRecords by viewModel.offlineMusicRecords.collectAsState()
    val downloadingMusicIds by viewModel.downloadingMusicIds.collectAsState()
    val loadingMusic by viewModel.loadingMusic.collectAsState()
    val audioPlaybackSession by viewModel.audioPlaybackSession.collectAsState()

    val comicBooks by viewModel.comicBooks.collectAsState()
    val comicSourceOptions by viewModel.comicSourceOptions.collectAsState()
    val comicCategoryOptions by viewModel.comicCategoryOptions.collectAsState()
    val selectedComicMultiSourceIds by viewModel.selectedComicMultiSourceIds.collectAsState()
    val comicMultiSearchStatus by viewModel.comicMultiSearchStatus.collectAsState()
    val comicReaderCategory by viewModel.comicReaderCategory.collectAsState()
    val comicReaderProvider by viewModel.comicReaderProvider.collectAsState()
    val comicReaderKeyword by viewModel.comicReaderKeyword.collectAsState()
    val loadingComicCatalog by viewModel.loadingComicCatalog.collectAsState()
    val selectedComicForToc by viewModel.selectedComicForToc.collectAsState()
    val comicChapters by viewModel.comicChapters.collectAsState()
    val loadingComicToc by viewModel.loadingComicToc.collectAsState()
    val comicReaderSession by viewModel.comicReaderSession.collectAsState()

    val novelBooks by viewModel.novelBooks.collectAsState()
    val novelSourceOptions by viewModel.novelSourceOptions.collectAsState()
    val novelCategoryOptions by viewModel.novelCategoryOptions.collectAsState()
    val selectedNovelMultiSourceIds by viewModel.selectedNovelMultiSourceIds.collectAsState()
    val novelMultiSearchStatus by viewModel.novelMultiSearchStatus.collectAsState()
    val novelCategory by viewModel.novelCategory.collectAsState()
    val novelProviderFilter by viewModel.novelProviderFilter.collectAsState()
    val novelSearchKeyword by viewModel.novelSearchKeyword.collectAsState()
    val loadingNovelCatalog by viewModel.loadingNovelCatalog.collectAsState()
    val selectedNovelForToc by viewModel.selectedNovelForToc.collectAsState()
    val novelChapters by viewModel.novelChapters.collectAsState()
    val loadingNovelToc by viewModel.loadingNovelToc.collectAsState()
    val novelReaderSession by viewModel.novelReaderSession.collectAsState()
    val novelDownloadProgress by viewModel.novelDownloadProgress.collectAsState()
    val offlineNovels by viewModel.offlineNovels.collectAsState()
    val adInspectionReport by viewModel.adInspectionReport.collectAsState()
    val inspectingNovelAds by viewModel.inspectingNovelAds.collectAsState()

    val globalFavorites by viewModel.globalFavorites.collectAsState()
    val globalFavoritesStats by viewModel.globalFavoritesStats.collectAsState()
    val favoritesCategoryFilter by viewModel.favoritesCategoryFilter.collectAsState()
    val favoritesKeyword by viewModel.favoritesKeyword.collectAsState()
    val historyList by viewModel.historyList.collectAsState()
    val runtimeLogs by viewModel.runtimeLogs.collectAsState()

    val favoriteIdSet = remember(globalFavorites) { globalFavorites.mapTo(HashSet()) { it.id } }
    val offlineMusicIdSet = remember(offlineMusicRecords) { offlineMusicRecords.mapTo(HashSet()) { it.track.id } }

    var showTvBoxDirectGuide by remember { mutableStateOf(false) }
    val openTvBoxDirectGuide = {
        val state = viewModel.ensureDirectServerRunning()
        if (state != null && state.loopbackAllInOneMultiUrl.isNotBlank()) {
            onCopyToClipboard("ysc_direct_duo", state.loopbackAllInOneMultiUrl)
        }
        showTvBoxDirectGuide = true
    }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(viewModel) {
        viewModel.snackbarEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = "影视仓接口助手 V5.3.0",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 18.sp
                            )
                            Text(
                                text = "全栈源中心 · 漫短剧&音乐下载歌词 · 按源专属分类看漫读小说 · 广告检测",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f)
                            )
                        }
                    },
                    actions = {
                        FilledTonalButton(
                            onClick = openTvBoxDirectGuide,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = StatusOkGreen.copy(alpha = 0.16f),
                                contentColor = StatusOkGreen
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.padding(end = 6.dp)
                        ) {
                            Icon(Icons.Default.LiveTv, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("影视仓直连", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )
            },
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // V5.1 升级版常驻迷你音频条 + 可展开全屏同步 LRC 歌词黑胶舞台
                    audioPlaybackSession?.let { audioSession ->
                        val curTrack = audioSession.currentTrack
                        val curOfflineRec = remember(offlineMusicRecords, curTrack.id) {
                            offlineMusicRecords.firstOrNull { it.track.id == curTrack.id }
                        }
                        AudioPlayerBar(
                            session = audioSession,
                            isFavorite = curTrack.id in favoriteIdSet,
                            isDownloadedOffline = curTrack.id in offlineMusicIdSet,
                            downloadingTrack = curTrack.id in downloadingMusicIds || audioSession.downloadingTrack,
                            fetchImageBytes = viewModel::fetchComicImageBytes,
                            onToggleFavorite = { viewModel.toggleAudioFavorite(curTrack) },
                            onPrevTrack = { viewModel.stepAudioTrack(-1) },
                            onNextTrack = { viewModel.stepAudioTrack(1) },
                            onSelectQueueIndex = viewModel::selectAudioQueueIndex,
                            onCyclePlayMode = viewModel::cycleAudioPlayMode,
                            onSetShowFullPlayer = viewModel::setAudioExpandedPlayer,
                            onDownloadCurrentTrack = { viewModel.downloadMusicTrack(curTrack) },
                            onExportOfflineMusicFile = {
                                if (curOfflineRec != null) {
                                    viewModel.prepareExportOfflineMusic(curOfflineRec)?.let { defName ->
                                        onRequestCreateOfflineMusicDocument(defName)
                                    }
                                }
                            },
                            onApplyCustomLrcText = viewModel::applyCustomLrcText,
                            onRequestPickLocalLrcFile = onRequestOpenLocalLrcFile,
                            onClose = viewModel::closeAudioPlayer
                        )
                    }

                    // V5.1 4 栏宽敞「源用分离」底栏
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        NavigationBarItem(
                            selected = activeTab == AppTab.SOURCE_HUB,
                            onClick = { viewModel.selectTab(AppTab.SOURCE_HUB) },
                            icon = { Icon(Icons.Default.Radar, contentDescription = null) },
                            label = { Text("源中心", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold) }
                        )
                        NavigationBarItem(
                            selected = activeTab == AppTab.WATCH_LISTEN,
                            onClick = { viewModel.selectTab(AppTab.WATCH_LISTEN) },
                            icon = { Icon(Icons.Default.SmartDisplay, contentDescription = null) },
                            label = { Text("视听厅", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold) }
                        )
                        NavigationBarItem(
                            selected = activeTab == AppTab.READ_HUB,
                            onClick = { viewModel.selectTab(AppTab.READ_HUB) },
                            icon = { Icon(Icons.Default.AutoStories, contentDescription = null) },
                            label = { Text("书漫阁", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold) }
                        )
                        NavigationBarItem(
                            selected = activeTab == AppTab.FAVORITES_ME,
                            onClick = { viewModel.selectTab(AppTab.FAVORITES_ME) },
                            icon = {
                                BadgedBox(
                                    badge = {
                                        if (globalFavoritesStats.totalCount > 0) {
                                            Badge { Text(globalFavoritesStats.totalCount.toString()) }
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.Bookmarks, contentDescription = null)
                                }
                            },
                            label = { Text("收藏与我的", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold) }
                        )
                    }
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (activeTab) {
                    AppTab.SOURCE_HUB -> SourceHubScreen(
                        activeSubTab = sourceHubSubTab,
                        onSelectSubTab = viewModel::selectSourceHubSubTab,
                        onOpenScanHistory = viewModel::openScanHistory,
                        isVodRunning = isRunning,
                        vodProgress = progress,
                        batchInputText = batchInputText,
                        customSeeds = customSeeds,
                        vodStatistics = statistics,
                        filteredTree = filteredTree,
                        filterState = filterState,
                        expandedNodeIds = expandedNodeIds,
                        localPackProgress = localPackProgress,
                        onBatchInputChange = viewModel::updateBatchInputText,
                        onStartVodFullScan = viewModel::startFullScan,
                        onStartVodGivenScan = viewModel::startGivenInputScan,
                        onCancelVodScan = viewModel::cancelScan,
                        onAddCustomSeed = viewModel::addCustomSeedLine,
                        onRemoveCustomSeed = viewModel::removeCustomSeedLine,
                        onVodKeywordChange = viewModel::updateKeyword,
                        onVodKindFilterChange = viewModel::updateKindFilter,
                        onVodAvailFilterChange = viewModel::updateAvailabilityFilter,
                        onVodSpeedFilterChange = viewModel::updateSpeedFilter,
                        onToggleNodeExpand = viewModel::toggleNodeExpanded,
                        onExpandOrCollapseAll = viewModel::expandOrCollapseAll,
                        onExportVodJson = onRequestCreateDocument,
                        onCopyVodJson = {
                            viewModel.getExportConfigJsonOrNull()?.let { onCopyToClipboard("ysc_config", it) }
                        },
                        onExportVodBcl = onRequestCreateBclDocument,
                        onCopyVodBcl = {
                            viewModel.getExportBclOrNull()?.let { onCopyToClipboard("ysc_bcl", it) }
                        },
                        onExportLocalPackZip = onRequestCreateLocalPackZip,
                        isLiveRunning = isLiveRunning,
                        liveProgress = liveProgress,
                        settings = settings,
                        liveSnapshot = liveSnapshot,
                        expandedLiveGroups = expandedLiveGroups,
                        selectedLiveUrls = selectedLiveUrls,
                        bestActiveGroups = bestActiveGroups,
                        liveKeyword = liveKeyword,
                        liveOnlyAvailable = liveOnlyAvailable,
                        onStartLiveScan = viewModel::startLiveScan,
                        onCancelLiveScan = viewModel::cancelLiveScan,
                        onUpdateSettings = viewModel::updateProbeSettings,
                        onLiveKeywordChange = viewModel::updateLiveKeyword,
                        onToggleLiveOnlyAvailable = viewModel::toggleLiveOnlyAvailable,
                        onToggleLiveGroupExpand = viewModel::toggleLiveGroupExpanded,
                        onExpandOrCollapseAllLive = viewModel::expandOrCollapseAllLiveGroups,
                        onToggleLiveChannelSelected = viewModel::toggleLiveChannelSelected,
                        onToggleLiveGroupSelectAll = viewModel::toggleLiveGroupSelectAll,
                        onToggleLiveGroupSelectBest = viewModel::toggleLiveGroupSelectBest,
                        onSelectBestAllLiveGroups = viewModel::selectBestAllLiveGroups,
                        onClearLiveSelection = viewModel::clearLiveSelection,
                        onExportM3uFile = onRequestCreateM3uDocument,
                        onCopyM3uText = {
                            viewModel.getExportM3uOrNull()?.let { onCopyToClipboard("ysc_live_m3u", it) }
                        },
                        onCopyTxtText = {
                            viewModel.getExportTvBoxTxtOrNull()?.let { onCopyToClipboard("ysc_live_txt", it) }
                        },
                        onPlayLiveChannel = viewModel::playLiveChannel,
                        isComicRunning = isComicRunning,
                        comicProgress = comicProgress,
                        comicSnapshot = comicSnapshot,
                        comicKeyword = comicKeyword,
                        comicOriginFilter = comicOriginFilter,
                        comicOnlyAvailable = comicOnlyAvailable,
                        onStartComicScan = viewModel::startComicScan,
                        onCancelComicScan = viewModel::cancelComicScan,
                        onComicKeywordChange = viewModel::updateComicKeyword,
                        onComicOriginFilterChange = viewModel::updateComicOriginFilter,
                        onToggleComicOnlyAvailable = viewModel::toggleComicOnlyAvailable,
                        onCopyYiciyuanJson = {
                            viewModel.getExportComicJsonOrNull(ComicSourceOrigin.YICIYUAN)?.let {
                                onCopyToClipboard("ysc_comic_yiciyuan", it)
                            }
                        },
                        onExportYiciyuanFile = onRequestCreateYiciyuanComicDocument,
                        onCopyLegadoComicJson = {
                            viewModel.getExportComicJsonOrNull(ComicSourceOrigin.LEGADO)?.let {
                                onCopyToClipboard("ysc_comic_legado", it)
                            }
                        },
                        onExportLegadoComicFile = onRequestCreateLegadoComicDocument,
                        onJumpToComicReader = {
                            viewModel.selectTab(AppTab.READ_HUB)
                            viewModel.selectReadHubSubTab(ReadHubSubTab.COMIC_READER)
                        },
                        isNovelRunning = isNovelSourceRunning,
                        novelProgress = novelSourceProgress,
                        novelSnapshot = novelScanSnapshot,
                        novelKeyword = novelSourceKeyword,
                        novelOnlyAvailable = novelSourceOnlyAvailable,
                        onStartNovelScan = viewModel::startNovelSourceScan,
                        onCancelNovelScan = viewModel::cancelNovelSourceScan,
                        onNovelKeywordChange = viewModel::updateNovelSourceKeyword,
                        onToggleNovelOnlyAvailable = viewModel::toggleNovelSourceOnlyAvailable,
                        onCopyNovelLegadoJson = {
                            viewModel.getExportNovelLegadoJsonOrNull()?.let { onCopyToClipboard("ysc_novel_legado", it) }
                        },
                        onExportNovelLegadoFile = onRequestCreateNovelLegadoDocument,
                        onJumpToNovelReader = {
                            viewModel.selectTab(AppTab.READ_HUB)
                            viewModel.selectReadHubSubTab(ReadHubSubTab.NOVEL_READER)
                        },
                        isMusicRunning = isMusicSourceRunning,
                        musicProgress = musicSourceProgress,
                        musicSnapshot = musicSourceSnapshot,
                        onStartMusicScan = viewModel::startMusicSourceScan,
                        onCancelMusicScan = viewModel::cancelMusicSourceScan,
                        onCopyMusicJson = {
                            viewModel.getExportMusicSourcesJsonOrNull()?.let { onCopyToClipboard("ysc_music_sources", it) }
                        },
                        onExportMusicFile = onRequestCreateMusicSourcesDocument,
                        isAudiobookRunning = isAudiobookSourceRunning,
                        audiobookProgress = audiobookSourceProgress,
                        audiobookSnapshot = audiobookSourceSnapshot,
                        onStartAudiobookScan = viewModel::startAudiobookSourceScan,
                        onCancelAudiobookScan = viewModel::cancelAudiobookSourceScan,
                        onCopyAudiobookJson = {
                            viewModel.getExportAudiobookSourcesJsonOrNull()?.let { onCopyToClipboard("ysc_audiobook_sources", it) }
                        },
                        onExportAudiobookFile = onRequestCreateAudiobookSourcesDocument,
                        onJumpToWatchListenAudio = { isMusic ->
                            viewModel.selectTab(AppTab.WATCH_LISTEN)
                            viewModel.selectWatchListenSubTab(if (isMusic) WatchListenSubTab.MUSIC else WatchListenSubTab.AUDIOBOOK)
                        },
                        isDanmuProbing = isDanmuProbing,
                        danmuSources = danmuSources,
                        onStartDanmuProbe = viewModel::startDanmuProbe,
                        onCopyAllDanmuJson = { onCopyToClipboard("ysc_danmu_all", viewModel.getExportDanmuJson()) },
                        onExportScanBackup = onRequestCreateScanBackupDocument,
                        onImportScanBackupMerge = { onRequestOpenScanBackupFile(true) },
                        onCopyText = { txt -> onCopyToClipboard("ysc_copy", txt) }
                    )

                    AppTab.WATCH_LISTEN -> WatchListenScreen(
                        activeSubTab = watchListenSubTab,
                        onSelectSubTab = viewModel::selectWatchListenSubTab,
                        favoriteIds = favoriteIdSet,
                        dramaState = dramaHubState,
                        onRefreshDramaProbes = viewModel::refreshDramaHubAndProbes,
                        onSelectDramaCategory = viewModel::selectDramaCategory,
                        onSelectDramaProvider = viewModel::selectDramaProviderFilter,
                        onDramaKeywordChange = viewModel::updateDramaKeyword,
                        onSubmitDramaSearch = viewModel::submitDramaSearch,
                        onOpenDrama = viewModel::openDramaEpisodes,
                        onResumeDrama = viewModel::resumeDramaFromRecord,
                        onToggleDramaFavorite = viewModel::toggleDramaFavorite,
                        onClearDramaHistory = viewModel::clearDramaWatchHistory,
                        onCloseDramaEpisodes = viewModel::closeDramaEpisodes,
                        onPlayDramaEpisode = viewModel::playDramaEpisode,
                        onOpenTvBoxDirectGuide = openTvBoxDirectGuide,
                        onCopyDramaTvBoxJson = {
                            viewModel.getExportDramaJsonOrNull()?.let { onCopyToClipboard("ysc_duanju_json", it) }
                        },
                        onExportDramaTvBoxFile = onRequestCreateDramaJsonDocument,
                        onCopyDramaBclJson = {
                            viewModel.getExportDramaBclOrNull()?.let { onCopyToClipboard("ysc_duanju_bcl", it) }
                        },
                        onExportDramaBclFile = onRequestCreateDramaBclDocument,
                        audiobookProvider = audiobookProvider,
                        audiobookCategory = audiobookCategory,
                        audiobookKeyword = audiobookKeyword,
                        audiobookItems = audiobookItems,
                        loadingAudiobooks = loadingAudiobooks,
                        selectedAlbum = selectedAudioAlbum,
                        albumTracks = audioAlbumTracks,
                        loadingAlbumTracks = loadingAlbumTracks,
                        onSelectAudiobookProvider = viewModel::selectAudiobookProvider,
                        onSelectAudiobookCategory = viewModel::loadAudiobookCategory,
                        onAudiobookKeywordChange = viewModel::updateAudiobookKeyword,
                        onSubmitAudiobookSearch = viewModel::submitAudiobookSearch,
                        onOpenAudioItemOrAlbum = viewModel::openAudioItemOrAlbum,
                        onCloseAlbumSheet = viewModel::closeAudioAlbumSheet,
                        onPlayAlbumTrack = { track, q -> viewModel.playAudioTrack(track, q, preserveExpanded = false) },
                        musicProvider = musicProvider,
                        musicCategory = musicCategory,
                        musicKeyword = musicKeyword,
                        musicItems = musicItems,
                        offlineMusicList = offlineMusicRecords,
                        downloadingMusicIds = downloadingMusicIds,
                        loadingMusic = loadingMusic,
                        onSelectMusicProvider = viewModel::selectMusicProvider,
                        onSelectMusicCategory = viewModel::loadMusicCategory,
                        onMusicKeywordChange = viewModel::updateMusicKeyword,
                        onSubmitMusicSearch = viewModel::submitMusicSearch,
                        onPlayMusicTrack = { track, q, expandLyrics ->
                            viewModel.playAudioTrack(track, q, preserveExpanded = true)
                            if (expandLyrics) viewModel.setAudioExpandedPlayer(true)
                        },
                        onDownloadMusicTrack = viewModel::downloadMusicTrack,
                        onPlayOfflineMusic = { rec, all -> viewModel.playOfflineMusicRecord(rec, all) },
                        onExportOfflineMusic = { rec ->
                            viewModel.prepareExportOfflineMusic(rec)?.let { defName ->
                                onRequestCreateOfflineMusicDocument(defName)
                            }
                        },
                        onDeleteOfflineMusic = viewModel::deleteOfflineMusicRecord,
                        onToggleAudioFavorite = viewModel::toggleAudioFavorite
                    )

                    AppTab.READ_HUB -> ReadHubScreen(
                        activeSubTab = readHubSubTab,
                        onSelectSubTab = viewModel::selectReadHubSubTab,
                        favoriteIds = favoriteIdSet,
                        comicBooks = comicBooks,
                        comicSourceOptions = comicSourceOptions,
                        comicCategoryOptions = comicCategoryOptions,
                        selectedComicMultiSourceIds = selectedComicMultiSourceIds,
                        comicMultiSearchStatus = comicMultiSearchStatus,
                        comicCategory = comicReaderCategory,
                        comicProvider = comicReaderProvider,
                        comicKeyword = comicReaderKeyword,
                        loadingComics = loadingComicCatalog,
                        selectedComicForToc = selectedComicForToc,
                        comicChapters = comicChapters,
                        loadingComicToc = loadingComicToc,
                        fetchImageBytes = viewModel::fetchComicImageBytes,
                        onSelectComicCategory = viewModel::selectComicReaderCategory,
                        onSelectComicProvider = viewModel::selectComicReaderProvider,
                        onApplyComicMultiSources = viewModel::applyComicMultiSources,
                        onComicKeywordChange = viewModel::updateComicReaderKeyword,
                        onSubmitComicSearch = viewModel::submitComicReaderSearch,
                        onOpenComicToc = viewModel::openComicToc,
                        onCloseComicToc = viewModel::closeComicToc,
                        onOpenComicChapterReader = { comic, ch, all -> viewModel.openComicChapterReader(comic, ch, all) },
                        onToggleComicFavorite = viewModel::toggleComicBookFavorite,
                        novelBooks = novelBooks,
                        novelSourceOptions = novelSourceOptions,
                        novelCategoryOptions = novelCategoryOptions,
                        selectedNovelMultiSourceIds = selectedNovelMultiSourceIds,
                        novelMultiSearchStatus = novelMultiSearchStatus,
                        novelCategory = novelCategory,
                        novelProvider = novelProviderFilter,
                        novelKeyword = novelSearchKeyword,
                        loadingNovels = loadingNovelCatalog,
                        selectedNovelForToc = selectedNovelForToc,
                        novelChapters = novelChapters,
                        loadingNovelToc = loadingNovelToc,
                        novelDownloadProgress = novelDownloadProgress,
                        offlineNovels = offlineNovels,
                        adInspectionReport = adInspectionReport,
                        inspectingNovelAds = inspectingNovelAds,
                        onSelectNovelCategory = viewModel::selectNovelCategory,
                        onSelectNovelProvider = viewModel::selectNovelProviderFilter,
                        onApplyNovelMultiSources = viewModel::applyNovelMultiSources,
                        onNovelKeywordChange = viewModel::updateNovelSearchKeyword,
                        onSubmitNovelSearch = viewModel::submitNovelSearch,
                        onOpenNovelReader = { b, chIdx -> viewModel.openNovelReader(b, chIdx) },
                        onOpenNovelToc = viewModel::openNovelToc,
                        onCloseNovelToc = viewModel::closeNovelToc,
                        onStartFullNovelDownload = viewModel::startFullNovelDownload,
                        onCancelFullNovelDownload = viewModel::cancelFullNovelDownload,
                        onExportOfflineNovelTxt = { bookId ->
                            viewModel.prepareExportOfflineNovelTxt(bookId)?.let { defName ->
                                onRequestCreateOfflineNovelTxtDocument(defName)
                            }
                        },
                        onInspectOfflineNovelAds = viewModel::inspectOfflineNovelAds,
                        onJumpToNovelAdOccurrence = viewModel::jumpToNovelAdOccurrence,
                        onStripOfflineNovelAds = viewModel::stripOfflineNovelAds,
                        onDismissAdInspectionReport = viewModel::dismissAdInspectionReport,
                        onDeleteOfflineNovel = viewModel::deleteOfflineNovel,
                        onToggleNovelFavorite = viewModel::toggleNovelFavorite
                    )

                    AppTab.FAVORITES_ME -> FavoritesAndMeScreen(
                        activeSubTab = meSubTab,
                        onSelectSubTab = viewModel::selectMeSubTab,
                        favorites = globalFavorites,
                        stats = globalFavoritesStats,
                        selectedCategory = favoritesCategoryFilter,
                        keyword = favoritesKeyword,
                        onSelectCategory = viewModel::selectFavoritesCategoryFilter,
                        onKeywordChange = viewModel::updateFavoritesKeyword,
                        onOpenFavoriteItem = viewModel::openGlobalFavoriteItem,
                        onRemoveFavoriteItem = viewModel::removeGlobalFavoriteItem,
                        onClearAllFavorites = viewModel::clearAllGlobalFavorites,
                        onExportFavoritesBackup = onRequestCreateFavoritesBackupDocument,
                        offlineNovels = offlineNovels,
                        offlineMusicList = offlineMusicRecords,
                        adInspectionReport = adInspectionReport,
                        inspectingNovelAds = inspectingNovelAds,
                        onReadOfflineNovel = { b -> viewModel.openNovelReader(b, null) },
                        onInspectOfflineNovelAds = viewModel::inspectOfflineNovelAds,
                        onJumpToNovelAdOccurrence = viewModel::jumpToNovelAdOccurrence,
                        onStripOfflineNovelAds = viewModel::stripOfflineNovelAds,
                        onDismissAdInspectionReport = viewModel::dismissAdInspectionReport,
                        onExportOfflineNovelTxt = { bookId ->
                            viewModel.prepareExportOfflineNovelTxt(bookId)?.let { defName ->
                                onRequestCreateOfflineNovelTxtDocument(defName)
                            }
                        },
                        onDeleteOfflineNovel = viewModel::deleteOfflineNovel,
                        onPlayOfflineMusic = { rec, all -> viewModel.playOfflineMusicRecord(rec, all) },
                        onExportOfflineMusic = { rec ->
                            viewModel.prepareExportOfflineMusic(rec)?.let { defName ->
                                onRequestCreateOfflineMusicDocument(defName)
                            }
                        },
                        onDeleteOfflineMusic = viewModel::deleteOfflineMusicRecord,
                        historyItems = historyList,
                        loadSnapshotItems = viewModel::inspectHistoryDetailItems,
                        onRestoreHistory = viewModel::restoreHistory,
                        onDeleteHistory = viewModel::deleteHistory,
                        onClearAllHistory = viewModel::clearAllHistory,
                        onExportScanBackup = onRequestCreateScanBackupDocument,
                        onImportScanBackupMerge = { onRequestOpenScanBackupFile(true) },
                        onImportScanBackupReplace = { onRequestOpenScanBackupFile(false) },
                        settings = settings,
                        telemetry = telemetry,
                        lanShareState = lanShareState,
                        runtimeLogs = runtimeLogs,
                        onUpdateSettings = viewModel::updateProbeSettings,
                        onToggleLanShare = viewModel::toggleLanShareServer,
                        onClearLogs = viewModel::clearRuntimeLogs,
                        onCopyUrl = { url -> onCopyToClipboard("ysc_gateway_url", url) }
                    )
                }
            }
        }

        // 1. 影视仓一键直通车弹窗
        if (showTvBoxDirectGuide) {
            TvBoxDirectGuideDialog(
                lanShareState = lanShareState,
                onCopyUrl = { url -> onCopyToClipboard("ysc_direct_url", url) },
                onExportStandaloneDirectJson = {
                    showTvBoxDirectGuide = false
                    onRequestCreateDirectSingleJsonDocument()
                },
                onExportFullLocalPackZip = if (statistics.exportableUniqueCount > 0) {
                    {
                        showTvBoxDirectGuide = false
                        onRequestCreateLocalPackZip()
                    }
                } else null,
                onDismiss = { showTvBoxDirectGuide = false }
            )
        }

        // 2. 直播流播放器
        playingLiveItem?.let { currentPlay ->
            val backups = remember(currentPlay, liveSnapshot) {
                viewModel.getSameChannelBackups(currentPlay)
            }
            LivePlayerDialog(
                currentItem = currentPlay,
                sameChannelBackups = backups,
                allGroups = liveSnapshot?.groups.orEmpty(),
                isSelectedForExport = currentPlay.url in selectedLiveUrls,
                onSwitchStream = viewModel::playLiveChannel,
                onPrevChannel = { viewModel.stepLivePlayerChannel(-1) },
                onNextChannel = { viewModel.stepLivePlayerChannel(1) },
                onToggleSelectForExport = {
                    viewModel.toggleLiveChannelSelected(currentPlay.groupName, currentPlay.url)
                },
                onCopyUrl = { url -> onCopyToClipboard("ysc_stream_url", url) },
                onDismiss = viewModel::closeLivePlayer
            )
        }

        // 3. 漫短剧与爱看机器人全屏追剧播放器
        dramaPlayerSession?.let { session ->
            val isDramaFav = session.drama.id in favoriteIdSet
            ShortDramaPlayerOverlay(
                session = session,
                isFavorite = isDramaFav,
                onToggleFavorite = { viewModel.toggleDramaFavorite(session.drama) },
                onSelectEpisode = viewModel::switchDramaPlayerEpisode,
                onSaveProgress = { epIdx, epTitle, posMs ->
                    viewModel.saveDramaWatchProgress(session.drama, epIdx, epTitle, posMs)
                },
                onDismiss = viewModel::closeDramaPlayer
            )
        }

        // 4. V5.1 内置全屏连续预加载条漫阅读器（含亮度调节 + 提前预加载下一话 + 到底无缝续接）
        comicReaderSession?.let { cSession ->
            ComicReaderOverlay(
                session = cSession,
                isFavorite = cSession.comic.id in favoriteIdSet,
                fetchImageBytes = viewModel::fetchComicImageBytes,
                onToggleFavorite = { viewModel.toggleComicBookFavorite(cSession.comic) },
                onPrevChapter = { viewModel.switchComicReaderChapter(-1) },
                onNextChapter = { viewModel.switchComicReaderChapter(1) },
                onPreloadAndAppendNextChapter = viewModel::preloadAndAppendNextComicChapter,
                onChapterViewportChanged = viewModel::onComicViewportChapterChanged,
                onSelectChapter = { ch -> viewModel.openComicChapterReader(cSession.comic, ch, cSession.chapters) },
                onDismiss = viewModel::closeComicReader
            )
        }

        // 5. V5.1 内置全屏沉浸小说阅读器（左右/自动翻页 + 自动下一章 + 精准偏移记忆 + 滑条目录跳转 + 亮度调节）
        novelReaderSession?.let { nSession ->
            val downloadingThis = novelDownloadProgress.running && novelDownloadProgress.bookId == nSession.book.id
            val dlText = if (downloadingThis) {
                "缓存中 ${novelDownloadProgress.completedChapters}/${novelDownloadProgress.totalChapters}"
            } else ""
            NovelReaderOverlay(
                session = nSession,
                isFavorite = nSession.book.id in favoriteIdSet,
                isDownloadingBook = downloadingThis,
                downloadProgressText = dlText,
                onToggleFavorite = { viewModel.toggleNovelFavorite(nSession.book) },
                onDownloadBook = { viewModel.startFullNovelDownload(nSession.book) },
                onPrevChapter = { viewModel.switchNovelReaderChapter(nSession.currentChapter.index - 1, openAtLastPage = false) },
                onNextChapter = { viewModel.switchNovelReaderChapter(nSession.currentChapter.index + 1, openAtLastPage = false) },
                onPrevChapterAtEnd = { viewModel.switchNovelReaderChapter(nSession.currentChapter.index - 1, openAtLastPage = true) },
                onAppendNextChapterStream = viewModel::appendNextNovelChapterToStream,
                onSyncStreamChapter = viewModel::syncVisibleNovelStreamChapter,
                onPreloadNextChapter = viewModel::preloadNextNovelChapter,
                onSaveExactProgress = viewModel::saveNovelExactProgress,
                onSelectChapterIndex = { idx -> viewModel.switchNovelReaderChapter(idx, openAtLastPage = false) },
                onSwitchBookSource = viewModel::switchCurrentNovelBookSource,
                onDismiss = viewModel::closeNovelReader
            )
        }
    }
}
