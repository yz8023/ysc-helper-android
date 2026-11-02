package com.ysc.helper.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.ysc.helper.model.ComicSourceOrigin
import com.ysc.helper.ui.components.LivePlayerDialog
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
    onRequestCreateYiciyuanComicDocument: () -> Unit,
    onRequestCreateLegadoComicDocument: () -> Unit,
    onCopyToClipboard: (label: String, text: String) -> Unit
) {
    val activeTab by viewModel.activeTab.collectAsState()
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

    val dramaHubState by viewModel.dramaHubState.collectAsState()
    val historyList by viewModel.historyList.collectAsState()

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
                                text = "影视仓接口助手 V4.0",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 18.sp
                            )
                            Text(
                                text = "全能原生版 · 离线本地包ZIP · 防试音直播 · 漫短剧直播 · 双格式漫画",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = { viewModel.selectTab(AppTab.HISTORY) }) {
                            Icon(
                                imageVector = Icons.Default.History,
                                contentDescription = "历史归档",
                                tint = if (activeTab == AppTab.HISTORY) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
                                }
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )
            },
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    NavigationBarItem(
                        selected = activeTab == AppTab.TASK,
                        onClick = { viewModel.selectTab(AppTab.TASK) },
                        icon = { Icon(Icons.Default.Radar, contentDescription = null) },
                        label = { Text("任务", fontSize = 11.sp) }
                    )
                    NavigationBarItem(
                        selected = activeTab == AppTab.VOD_RESULT,
                        onClick = { viewModel.selectTab(AppTab.VOD_RESULT) },
                        icon = { Icon(Icons.Default.VideoLibrary, contentDescription = null) },
                        label = { Text("影视源", fontSize = 11.sp) }
                    )
                    NavigationBarItem(
                        selected = activeTab == AppTab.LIVE,
                        onClick = { viewModel.selectTab(AppTab.LIVE) },
                        icon = { Icon(Icons.Default.LiveTv, contentDescription = null) },
                        label = { Text("直播源", fontSize = 11.sp) }
                    )
                    NavigationBarItem(
                        selected = activeTab == AppTab.DRAMA,
                        onClick = { viewModel.selectTab(AppTab.DRAMA) },
                        icon = { Icon(Icons.Default.SmartDisplay, contentDescription = null) },
                        label = { Text("漫短剧", fontSize = 11.sp) }
                    )
                    NavigationBarItem(
                        selected = activeTab == AppTab.COMIC,
                        onClick = { viewModel.selectTab(AppTab.COMIC) },
                        icon = { Icon(Icons.Default.AutoStories, contentDescription = null) },
                        label = { Text("漫画源", fontSize = 11.sp) }
                    )
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (activeTab) {
                    AppTab.TASK -> TaskScreen(
                        isRunning = isRunning,
                        isLiveRunning = isLiveRunning || isComicRunning,
                        progress = progress,
                        batchInputText = batchInputText,
                        telemetry = telemetry,
                        settings = settings,
                        customSeeds = customSeeds,
                        lanShareState = lanShareState,
                        onBatchInputChange = viewModel::updateBatchInputText,
                        onStartFullScan = viewModel::startFullScan,
                        onStartGivenInputScan = viewModel::startGivenInputScan,
                        onCancelScan = viewModel::cancelScan,
                        onUpdateSettings = viewModel::updateProbeSettings,
                        onAddCustomSeed = viewModel::addCustomSeedLine,
                        onRemoveCustomSeed = viewModel::removeCustomSeedLine,
                        onToggleLanShare = viewModel::toggleLanShareServer,
                        onCopyUrl = { url -> onCopyToClipboard("ysc_lan_url", url) }
                    )

                    AppTab.VOD_RESULT -> ResultScreen(
                        statistics = statistics,
                        filteredTree = filteredTree,
                        filterState = filterState,
                        expandedNodeIds = expandedNodeIds,
                        localPackProgress = localPackProgress,
                        onKeywordChange = viewModel::updateKeyword,
                        onKindFilterChange = viewModel::updateKindFilter,
                        onAvailFilterChange = viewModel::updateAvailabilityFilter,
                        onSpeedFilterChange = viewModel::updateSpeedFilter,
                        onToggleNodeExpand = viewModel::toggleNodeExpanded,
                        onExpandOrCollapseAll = viewModel::expandOrCollapseAll,
                        onExportSaveFile = onRequestCreateDocument,
                        onCopyConfigJson = {
                            viewModel.getExportConfigJsonOrNull()?.let { json ->
                                onCopyToClipboard("ysc_config", json)
                            }
                        },
                        onExportSaveBclFile = onRequestCreateBclDocument,
                        onCopyBclConfig = {
                            viewModel.getExportBclOrNull()?.let { bcl ->
                                onCopyToClipboard("ysc_bcl_config", bcl)
                            }
                        },
                        onExportLocalPackZip = onRequestCreateLocalPackZip,
                        onCopyClanUri = {
                            onCopyToClipboard("ysc_clan_duo", "clan://localhost/TVBox/duo.json")
                        },
                        onCopySingleUrl = { url ->
                            onCopyToClipboard("ysc_url", url)
                        }
                    )

                    AppTab.LIVE -> LiveScreen(
                        isLiveRunning = isLiveRunning,
                        isVodRunning = isRunning || isComicRunning,
                        liveProgress = liveProgress,
                        settings = settings,
                        snapshot = liveSnapshot,
                        expandedGroups = expandedLiveGroups,
                        selectedUrls = selectedLiveUrls,
                        bestActiveGroups = bestActiveGroups,
                        keyword = liveKeyword,
                        onlyAvailable = liveOnlyAvailable,
                        onStartLiveScan = viewModel::startLiveScan,
                        onCancelLiveScan = viewModel::cancelLiveScan,
                        onUpdateSettings = viewModel::updateProbeSettings,
                        onKeywordChange = viewModel::updateLiveKeyword,
                        onToggleOnlyAvailable = viewModel::toggleLiveOnlyAvailable,
                        onToggleGroupExpand = viewModel::toggleLiveGroupExpanded,
                        onExpandOrCollapseAll = viewModel::expandOrCollapseAllLiveGroups,
                        onToggleChannelSelected = viewModel::toggleLiveChannelSelected,
                        onToggleGroupSelectAll = viewModel::toggleLiveGroupSelectAll,
                        onToggleGroupSelectBest = viewModel::toggleLiveGroupSelectBest,
                        onSelectBestAllGroups = viewModel::selectBestAllLiveGroups,
                        onClearSelection = viewModel::clearLiveSelection,
                        onExportM3uFile = onRequestCreateM3uDocument,
                        onCopyM3uText = {
                            viewModel.getExportM3uOrNull()?.let { m3u ->
                                onCopyToClipboard("ysc_live_m3u", m3u)
                            }
                        },
                        onCopyTxtText = {
                            viewModel.getExportTvBoxTxtOrNull()?.let { txt ->
                                onCopyToClipboard("ysc_live_txt", txt)
                            }
                        },
                        onPlayChannel = viewModel::playLiveChannel,
                        onCopyStreamUrl = { url ->
                            onCopyToClipboard("ysc_stream_url", url)
                        }
                    )

                    AppTab.DRAMA -> ShortDramaScreen(
                        state = dramaHubState,
                        onRefreshProbes = viewModel::refreshDramaHubAndProbes,
                        onSelectCategory = viewModel::selectDramaCategory,
                        onSelectProvider = viewModel::selectDramaProviderFilter,
                        onKeywordChange = viewModel::updateDramaKeyword,
                        onSubmitSearch = viewModel::submitDramaSearch,
                        onOpenDrama = viewModel::openDramaEpisodes,
                        onCloseEpisodes = viewModel::closeDramaEpisodes,
                        onPlayEpisode = viewModel::playDramaEpisode,
                        onCopyTvBoxJson = {
                            viewModel.getExportDramaJsonOrNull()?.let { txt ->
                                onCopyToClipboard("ysc_duanju_json", txt)
                            }
                        },
                        onExportTvBoxFile = onRequestCreateDramaJsonDocument,
                        onCopyBclJson = {
                            viewModel.getExportDramaBclOrNull()?.let { txt ->
                                onCopyToClipboard("ysc_duanju_bcl", txt)
                            }
                        },
                        onExportBclFile = onRequestCreateDramaBclDocument
                    )

                    AppTab.COMIC -> ComicScreen(
                        isRunning = isComicRunning,
                        isOtherBusy = isRunning || isLiveRunning,
                        progress = comicProgress,
                        snapshot = comicSnapshot,
                        keyword = comicKeyword,
                        originFilter = comicOriginFilter,
                        onlyAvailable = comicOnlyAvailable,
                        onStartScan = viewModel::startComicScan,
                        onCancelScan = viewModel::cancelComicScan,
                        onKeywordChange = viewModel::updateComicKeyword,
                        onOriginFilterChange = viewModel::updateComicOriginFilter,
                        onToggleOnlyAvailable = viewModel::toggleComicOnlyAvailable,
                        onCopyYiciyuanJson = {
                            viewModel.getExportComicJsonOrNull(ComicSourceOrigin.YICIYUAN)?.let { txt ->
                                onCopyToClipboard("ysc_comic_yiciyuan", txt)
                            }
                        },
                        onExportYiciyuanFile = onRequestCreateYiciyuanComicDocument,
                        onCopyLegadoJson = {
                            viewModel.getExportComicJsonOrNull(ComicSourceOrigin.LEGADO)?.let { txt ->
                                onCopyToClipboard("ysc_comic_legado", txt)
                            }
                        },
                        onExportLegadoFile = onRequestCreateLegadoComicDocument,
                        onCopyText = { txt -> onCopyToClipboard("ysc_comic_single", txt) }
                    )

                    AppTab.HISTORY -> HistoryScreen(
                        historyItems = historyList,
                        onRestore = viewModel::restoreHistory,
                        onDelete = viewModel::deleteHistory,
                        onClearAll = viewModel::clearAllHistory
                    )
                }
            }
        }

        // V4.0 影院级全窗口原生直播/漫短剧连播引擎（顶层全屏挂载：支持无重建真全屏沉浸、OSD手势调光调音、自定义UA/Referer与分集自动连播）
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
    }
}
