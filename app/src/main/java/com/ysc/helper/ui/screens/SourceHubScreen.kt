package com.ysc.helper.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ysc.helper.model.AudioSourceItem
import com.ysc.helper.model.AudioSourceSnapshot
import com.ysc.helper.model.ComicScanSnapshot
import com.ysc.helper.model.ComicSourceOrigin
import com.ysc.helper.model.DanmuSourceItem
import com.ysc.helper.model.FilterState
import com.ysc.helper.model.LiveChannelGroup
import com.ysc.helper.model.LiveChannelItem
import com.ysc.helper.model.LiveScanSnapshot
import com.ysc.helper.model.LocalPackProgress
import com.ysc.helper.model.NovelScanSnapshot
import com.ysc.helper.model.ProbeSettings
import com.ysc.helper.model.RepoKind
import com.ysc.helper.model.ScanProgress
import com.ysc.helper.model.ScanStatistics
import com.ysc.helper.model.SeedLine
import com.ysc.helper.model.SourceHubSubTab
import com.ysc.helper.model.SpeedGrade
import com.ysc.helper.novel.NovelEngine
import com.ysc.helper.ui.theme.AccentPurple
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusBadRed
import com.ysc.helper.ui.theme.StatusOkGreen
import com.ysc.helper.viewmodel.FilteredTreeData
import java.util.Locale

/**
 * V5.1 Tab 1：「源中心」
 * - 列表上滑自动收拢顶部全部抓取/导出面板，最大化源列表可视区域；下滑或点提示条立即恢复显示（Requirement 5）
 * - 小说源保留全部成人书源并独立划分至「🔞 成人书源专组」分组（Requirement 2）
 * - 顶部直连全类型「🕒扫描历史」（覆盖影视/直播/漫画/小说/音乐/听书/弹幕全部 7 类扫描结果，Requirement 3）
 */
@Composable
fun SourceHubScreen(
    activeSubTab: SourceHubSubTab,
    onSelectSubTab: (SourceHubSubTab) -> Unit,
    onOpenScanHistory: () -> Unit,
    // 影视源（含迁入的全网扫描）
    isVodRunning: Boolean,
    vodProgress: ScanProgress,
    batchInputText: String,
    customSeeds: List<SeedLine>,
    vodStatistics: ScanStatistics,
    filteredTree: FilteredTreeData,
    filterState: FilterState,
    expandedNodeIds: Set<String>,
    localPackProgress: LocalPackProgress,
    onBatchInputChange: (String) -> Unit,
    onStartVodFullScan: () -> Unit,
    onStartVodGivenScan: () -> Unit,
    onCancelVodScan: () -> Unit,
    onAddCustomSeed: (String, String, Boolean) -> Unit,
    onRemoveCustomSeed: (String) -> Unit,
    onVodKeywordChange: (String) -> Unit,
    onVodKindFilterChange: (RepoKind?) -> Unit,
    onVodAvailFilterChange: (Boolean?) -> Unit,
    onVodSpeedFilterChange: (SpeedGrade?) -> Unit,
    onToggleNodeExpand: (String) -> Unit,
    onExpandOrCollapseAll: (Boolean) -> Unit,
    onExportVodJson: () -> Unit,
    onCopyVodJson: () -> Unit,
    onExportVodBcl: () -> Unit,
    onCopyVodBcl: () -> Unit,
    onExportLocalPackZip: () -> Unit,
    // 直播源
    isLiveRunning: Boolean,
    liveProgress: ScanProgress,
    settings: ProbeSettings,
    liveSnapshot: LiveScanSnapshot?,
    expandedLiveGroups: Set<String>,
    selectedLiveUrls: Set<String>,
    bestActiveGroups: Set<String>,
    liveKeyword: String,
    liveOnlyAvailable: Boolean,
    onStartLiveScan: () -> Unit,
    onCancelLiveScan: () -> Unit,
    onUpdateSettings: (ProbeSettings) -> Unit,
    onLiveKeywordChange: (String) -> Unit,
    onToggleLiveOnlyAvailable: () -> Unit,
    onToggleLiveGroupExpand: (String) -> Unit,
    onExpandOrCollapseAllLive: (Boolean) -> Unit,
    onToggleLiveChannelSelected: (String, String) -> Unit,
    onToggleLiveGroupSelectAll: (LiveChannelGroup, Boolean) -> Unit,
    onToggleLiveGroupSelectBest: (LiveChannelGroup) -> Unit,
    onSelectBestAllLiveGroups: () -> Unit,
    onClearLiveSelection: () -> Unit,
    onExportM3uFile: () -> Unit,
    onCopyM3uText: () -> Unit,
    onCopyTxtText: () -> Unit,
    onPlayLiveChannel: (LiveChannelItem) -> Unit,
    // 漫画源
    isComicRunning: Boolean,
    comicProgress: ScanProgress,
    comicSnapshot: ComicScanSnapshot?,
    comicKeyword: String,
    comicOriginFilter: ComicSourceOrigin?,
    comicOnlyAvailable: Boolean,
    onStartComicScan: () -> Unit,
    onCancelComicScan: () -> Unit,
    onComicKeywordChange: (String) -> Unit,
    onComicOriginFilterChange: (ComicSourceOrigin?) -> Unit,
    onToggleComicOnlyAvailable: () -> Unit,
    onCopyYiciyuanJson: () -> Unit,
    onExportYiciyuanFile: () -> Unit,
    onCopyLegadoComicJson: () -> Unit,
    onExportLegadoComicFile: () -> Unit,
    onJumpToComicReader: () -> Unit,
    // 小说源
    isNovelRunning: Boolean,
    novelProgress: ScanProgress,
    novelSnapshot: NovelScanSnapshot?,
    novelKeyword: String,
    novelOnlyAvailable: Boolean,
    onStartNovelScan: () -> Unit,
    onCancelNovelScan: () -> Unit,
    onNovelKeywordChange: (String) -> Unit,
    onToggleNovelOnlyAvailable: () -> Unit,
    onCopyNovelLegadoJson: () -> Unit,
    onExportNovelLegadoFile: () -> Unit,
    onJumpToNovelReader: () -> Unit,
    // 音乐源 & 听书源
    isMusicRunning: Boolean,
    musicProgress: ScanProgress,
    musicSnapshot: AudioSourceSnapshot?,
    onStartMusicScan: () -> Unit,
    onCancelMusicScan: () -> Unit,
    onCopyMusicJson: () -> Unit,
    onExportMusicFile: () -> Unit,
    isAudiobookRunning: Boolean,
    audiobookProgress: ScanProgress,
    audiobookSnapshot: AudioSourceSnapshot?,
    onStartAudiobookScan: () -> Unit,
    onCancelAudiobookScan: () -> Unit,
    onCopyAudiobookJson: () -> Unit,
    onExportAudiobookFile: () -> Unit,
    onJumpToWatchListenAudio: (Boolean) -> Unit,
    // 悟道者与弹幕源
    isDanmuProbing: Boolean,
    danmuSources: List<DanmuSourceItem>,
    onStartDanmuProbe: () -> Unit,
    onCopyAllDanmuJson: () -> Unit,
    onExportScanBackup: () -> Unit = {},
    onImportScanBackupMerge: () -> Unit = {},
    onCopyText: (String) -> Unit
) {
    var collapseUpper by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(activeSubTab) {
        collapseUpper = false
    }

    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -15f) {
                    collapseUpper = true
                } else if (available.y > 15f) {
                    collapseUpper = false
                }
                return Offset.Zero
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(nestedScrollConnection)
    ) {
        // 1. 顶部全分类独立统计矩阵 + 备份/还原/扫描历史直达入口
        SurfaceSourceSubBar(
            activeSubTab = activeSubTab,
            onSelectSubTab = onSelectSubTab,
            onOpenScanHistory = onOpenScanHistory,
            onExportScanBackup = onExportScanBackup,
            onImportScanBackupMerge = onImportScanBackupMerge,
            vodAvailable = vodStatistics.exportableUniqueCount,
            liveAvailable = liveSnapshot?.availableCount ?: 0,
            comicAvailable = comicSnapshot?.availableCount ?: 0,
            novelAvailable = novelSnapshot?.availableCount ?: 0,
            musicAvailable = musicSnapshot?.availableCount ?: 0,
            audiobookAvailable = audiobookSnapshot?.availableCount ?: 0,
            danmuAvailable = danmuSources.count { it.available }
        )

        // 当顶部功能卡片因上滑被自动收拢时，保留一条 26dp 极窄提示条，下滑列表或点此均可一键恢复显示
        AnimatedVisibility(visible = collapseUpper) {
            Surface(
                color = PrimaryBlue.copy(alpha = 0.12f),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { collapseUpper = false }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.UnfoldMore,
                        contentDescription = null,
                        tint = PrimaryBlue,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "已自动收拢顶部功能面板以放大源列表（下滑列表或点此恢复显示）",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = PrimaryBlue
                    )
                }
            }
        }

        // 2. 当前选中的源管理子模块
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (activeSubTab) {
                SourceHubSubTab.VOD -> VodSourceWithScanPanel(
                    collapseUpper = collapseUpper,
                    isRunning = isVodRunning,
                    progress = vodProgress,
                    batchInputText = batchInputText,
                    customSeeds = customSeeds,
                    statistics = vodStatistics,
                    filteredTree = filteredTree,
                    filterState = filterState,
                    expandedNodeIds = expandedNodeIds,
                    localPackProgress = localPackProgress,
                    onBatchInputChange = onBatchInputChange,
                    onStartFullScan = onStartVodFullScan,
                    onStartGivenScan = onStartVodGivenScan,
                    onCancelScan = onCancelVodScan,
                    onAddCustomSeed = onAddCustomSeed,
                    onRemoveCustomSeed = onRemoveCustomSeed,
                    onKeywordChange = onVodKeywordChange,
                    onKindFilterChange = onVodKindFilterChange,
                    onAvailFilterChange = onVodAvailFilterChange,
                    onSpeedFilterChange = onVodSpeedFilterChange,
                    onToggleNodeExpand = onToggleNodeExpand,
                    onExpandOrCollapseAll = onExpandOrCollapseAll,
                    onExportSaveFile = onExportVodJson,
                    onCopyConfigJson = onCopyVodJson,
                    onExportSaveBclFile = onExportVodBcl,
                    onCopyBclConfig = onCopyVodBcl,
                    onExportLocalPackZip = onExportLocalPackZip,
                    onCopyText = onCopyText
                )

                SourceHubSubTab.LIVE -> LiveScreen(
                    isLiveRunning = isLiveRunning,
                    isVodRunning = false,
                    liveProgress = liveProgress,
                    settings = settings,
                    snapshot = liveSnapshot,
                    expandedGroups = expandedLiveGroups,
                    selectedUrls = selectedLiveUrls,
                    bestActiveGroups = bestActiveGroups,
                    keyword = liveKeyword,
                    onlyAvailable = liveOnlyAvailable,
                    onStartLiveScan = onStartLiveScan,
                    onCancelLiveScan = onCancelLiveScan,
                    onUpdateSettings = onUpdateSettings,
                    onKeywordChange = onLiveKeywordChange,
                    onToggleOnlyAvailable = onToggleLiveOnlyAvailable,
                    onToggleGroupExpand = onToggleLiveGroupExpand,
                    onExpandOrCollapseAll = onExpandOrCollapseAllLive,
                    onToggleChannelSelected = onToggleLiveChannelSelected,
                    onToggleGroupSelectAll = onToggleLiveGroupSelectAll,
                    onToggleGroupSelectBest = onToggleLiveGroupSelectBest,
                    onSelectBestAllGroups = onSelectBestAllLiveGroups,
                    onClearSelection = onClearLiveSelection,
                    onExportM3uFile = onExportM3uFile,
                    onCopyM3uText = onCopyM3uText,
                    onCopyTxtText = onCopyTxtText,
                    onPlayChannel = onPlayLiveChannel,
                    onCopyStreamUrl = onCopyText
                )

                SourceHubSubTab.COMIC -> Column(modifier = Modifier.fillMaxSize()) {
                    AnimatedVisibility(visible = !collapseUpper) {
                        ShortcutBanner(
                            title = "🎨 已自动同步至「书漫阁」多图源搜索！",
                            subtitle = "点此进入「书漫阁」，可直接全图源并发搜漫或勾选指定图源连续阅读",
                            buttonLabel = "去看漫画",
                            onClick = onJumpToComicReader
                        )
                    }
                    ComicScreen(
                        isRunning = isComicRunning,
                        isOtherBusy = false,
                        progress = comicProgress,
                        snapshot = comicSnapshot,
                        keyword = comicKeyword,
                        originFilter = comicOriginFilter,
                        onlyAvailable = comicOnlyAvailable,
                        onStartScan = onStartComicScan,
                        onCancelScan = onCancelComicScan,
                        onKeywordChange = onComicKeywordChange,
                        onOriginFilterChange = onComicOriginFilterChange,
                        onToggleOnlyAvailable = onToggleComicOnlyAvailable,
                        onCopyYiciyuanJson = onCopyYiciyuanJson,
                        onExportYiciyuanFile = onExportYiciyuanFile,
                        onCopyLegadoJson = onCopyLegadoComicJson,
                        onExportLegadoFile = onExportLegadoComicFile,
                        onCopyText = onCopyText,
                        collapseUpperControls = collapseUpper
                    )
                }

                SourceHubSubTab.NOVEL -> NovelSourceSubScreen(
                    collapseUpper = collapseUpper,
                    isRunning = isNovelRunning,
                    progress = novelProgress,
                    snapshot = novelSnapshot,
                    keyword = novelKeyword,
                    onlyAvailable = novelOnlyAvailable,
                    onStartScan = onStartNovelScan,
                    onCancelScan = onCancelNovelScan,
                    onKeywordChange = onNovelKeywordChange,
                    onToggleOnlyAvailable = onToggleNovelOnlyAvailable,
                    onCopyLegadoJson = onCopyNovelLegadoJson,
                    onExportLegadoFile = onExportNovelLegadoFile,
                    onJumpToNovelReader = onJumpToNovelReader,
                    onCopyText = onCopyText
                )

                SourceHubSubTab.AUDIO_MUSIC -> AudioMusicSourceSubScreen(
                    collapseUpper = collapseUpper,
                    isMusicRunning = isMusicRunning,
                    musicProgress = musicProgress,
                    musicSnapshot = musicSnapshot,
                    onStartMusicScan = onStartMusicScan,
                    onCancelMusicScan = onCancelMusicScan,
                    onCopyMusicJson = onCopyMusicJson,
                    onExportMusicFile = onExportMusicFile,
                    isAudiobookRunning = isAudiobookRunning,
                    audiobookProgress = audiobookProgress,
                    audiobookSnapshot = audiobookSnapshot,
                    onStartAudiobookScan = onStartAudiobookScan,
                    onCancelAudiobookScan = onCancelAudiobookScan,
                    onCopyAudiobookJson = onCopyAudiobookJson,
                    onExportAudiobookFile = onExportAudiobookFile,
                    onJumpToWatchListenAudio = onJumpToWatchListenAudio,
                    onCopyText = onCopyText
                )

                SourceHubSubTab.WUDAOZHE_DANMU -> WudaozheAndDanmuSubScreen(
                    collapseUpper = collapseUpper,
                    isProbing = isDanmuProbing,
                    danmuSources = danmuSources,
                    onStartProbe = onStartDanmuProbe,
                    onCopyAllDanmuJson = onCopyAllDanmuJson,
                    onCopyText = onCopyText
                )
            }
        }
    }
}

@Composable
private fun SurfaceSourceSubBar(
    activeSubTab: SourceHubSubTab,
    onSelectSubTab: (SourceHubSubTab) -> Unit,
    onOpenScanHistory: () -> Unit,
    onExportScanBackup: () -> Unit,
    onImportScanBackupMerge: () -> Unit,
    vodAvailable: Int,
    liveAvailable: Int,
    comicAvailable: Int,
    novelAvailable: Int,
    musicAvailable: Int,
    audiobookAvailable: Int,
    danmuAvailable: Int
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SourceHubSubTab.entries.forEach { tab ->
                val countBadge = when (tab) {
                    SourceHubSubTab.VOD -> vodAvailable
                    SourceHubSubTab.LIVE -> liveAvailable
                    SourceHubSubTab.COMIC -> comicAvailable
                    SourceHubSubTab.NOVEL -> novelAvailable
                    SourceHubSubTab.AUDIO_MUSIC -> musicAvailable + audiobookAvailable
                    SourceHubSubTab.WUDAOZHE_DANMU -> danmuAvailable
                }
                val label = if (countBadge > 0) "${tab.title}($countBadge)" else tab.title
                FilterChip(
                    selected = activeSubTab == tab,
                    onClick = { onSelectSubTab(tab) },
                    label = {
                        Text(
                            text = label,
                            fontSize = 11.5.sp,
                            fontWeight = if (activeSubTab == tab) FontWeight.ExtraBold else FontWeight.Medium
                        )
                    }
                )
            }
        }
        Spacer(modifier = Modifier.width(4.dp))
        OutlinedButton(
            onClick = onExportScanBackup,
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
            modifier = Modifier.height(30.dp)
        ) {
            Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(13.dp))
            Spacer(modifier = Modifier.width(2.dp))
            Text("备份", fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.width(4.dp))
        OutlinedButton(
            onClick = onImportScanBackupMerge,
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
            modifier = Modifier.height(30.dp)
        ) {
            Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(13.dp))
            Spacer(modifier = Modifier.width(2.dp))
            Text("还原", fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.width(4.dp))
        OutlinedButton(
            onClick = onOpenScanHistory,
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
            modifier = Modifier.height(30.dp)
        ) {
            Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(13.dp))
            Spacer(modifier = Modifier.width(2.dp))
            Text("历史", fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * 迁入「影视源」顶部的全网扫描与批量粘贴控制台（支持上滑自动收拢，下滑恢复显示）
 */
@Composable
private fun VodSourceWithScanPanel(
    collapseUpper: Boolean,
    isRunning: Boolean,
    progress: ScanProgress,
    batchInputText: String,
    customSeeds: List<SeedLine>,
    statistics: ScanStatistics,
    filteredTree: FilteredTreeData,
    filterState: FilterState,
    expandedNodeIds: Set<String>,
    localPackProgress: LocalPackProgress,
    onBatchInputChange: (String) -> Unit,
    onStartFullScan: () -> Unit,
    onStartGivenScan: () -> Unit,
    onCancelScan: () -> Unit,
    onAddCustomSeed: (String, String, Boolean) -> Unit,
    onRemoveCustomSeed: (String) -> Unit,
    onKeywordChange: (String) -> Unit,
    onKindFilterChange: (RepoKind?) -> Unit,
    onAvailFilterChange: (Boolean?) -> Unit,
    onSpeedFilterChange: (SpeedGrade?) -> Unit,
    onToggleNodeExpand: (String) -> Unit,
    onExpandOrCollapseAll: (Boolean) -> Unit,
    onExportSaveFile: () -> Unit,
    onCopyConfigJson: () -> Unit,
    onExportSaveBclFile: () -> Unit,
    onCopyBclConfig: () -> Unit,
    onExportLocalPackZip: () -> Unit,
    onCopyText: (String) -> Unit
) {
    var expandInputBox by rememberSaveable { mutableStateOf(false) }
    var newSeedName by remember { mutableStateOf("") }
    var newSeedUrl by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(visible = !collapseUpper) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
                )
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "🚀 影视源独立抓取与全网扫描（内置 48+ 主仓 & 悟道者矩阵）",
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.5.sp
                            )
                            Text(
                                text = if (isRunning) progress.currentUrl.ifBlank { "多线程并发探测中..." }
                                else "独立统计：总扫描 ${statistics.totalNodesScanned} 节点 · 有效单仓 ${statistics.exportableUniqueCount} 条 · 多仓 ${statistics.availableMultis} 组",
                                fontSize = 10.5.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(
                            onClick = { expandInputBox = !expandInputBox },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(if (expandInputBox) "收起输入" else "批量输入", fontSize = 11.sp)
                            Icon(
                                imageVector = if (expandInputBox) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    if (isRunning) {
                        Spacer(modifier = Modifier.height(6.dp))
                        val frac = if (progress.total > 0) (progress.completed.toFloat() / progress.total).coerceIn(0f, 1f) else 0f
                        LinearProgressIndicator(
                            progress = { frac },
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp))
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!isRunning) {
                            Button(
                                onClick = onStartFullScan,
                                modifier = Modifier.weight(1.2f),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Icon(Icons.Default.Radar, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("全网扫描影视源", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = onStartGivenScan,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("仅验证输入", fontSize = 12.sp)
                            }
                        } else {
                            Button(
                                onClick = onCancelScan,
                                colors = ButtonDefaults.buttonColors(containerColor = StatusBadRed),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("停止扫描（保留已测速可用仓）", fontSize = 12.sp, color = Color.White)
                            }
                        }
                    }

                    AnimatedVisibility(visible = expandInputBox) {
                        Column(modifier = Modifier.padding(top = 8.dp)) {
                            OutlinedTextField(
                                value = batchInputText,
                                onValueChange = onBatchInputChange,
                                label = { Text("批量粘贴待验证接口（一行一个 URL 或 名称,URL）", fontSize = 11.sp) },
                                minLines = 3,
                                maxLines = 5,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = newSeedName,
                                    onValueChange = { newSeedName = it },
                                    placeholder = { Text("线路名", fontSize = 11.sp) },
                                    singleLine = true,
                                    modifier = Modifier.weight(0.35f)
                                )
                                OutlinedTextField(
                                    value = newSeedUrl,
                                    onValueChange = { newSeedUrl = it },
                                    placeholder = { Text("https://...", fontSize = 11.sp) },
                                    singleLine = true,
                                    modifier = Modifier.weight(0.65f)
                                )
                                IconButton(
                                    onClick = {
                                        if (newSeedUrl.isNotBlank()) {
                                            onAddCustomSeed(newSeedName.ifBlank { "自定义源" }, newSeedUrl, false)
                                            newSeedName = ""
                                            newSeedUrl = ""
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "添加")
                                }
                            }
                            if (customSeeds.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    customSeeds.forEach { s ->
                                        FilterChip(
                                            selected = true,
                                            onClick = { onRemoveCustomSeed(s.url) },
                                            label = { Text("${s.name} ✕", fontSize = 10.5.sp) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 下方多仓树列表（当 collapseUpper == true 时，ResultScreen 内部上方卡片同步收拢，释放 85%+ 屏幕高度！）
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            ResultScreen(
                statistics = statistics,
                filteredTree = filteredTree,
                filterState = filterState,
                expandedNodeIds = expandedNodeIds,
                localPackProgress = localPackProgress,
                onKeywordChange = onKeywordChange,
                onKindFilterChange = onKindFilterChange,
                onAvailFilterChange = onAvailFilterChange,
                onSpeedFilterChange = onSpeedFilterChange,
                onToggleNodeExpand = onToggleNodeExpand,
                onExpandOrCollapseAll = onExpandOrCollapseAll,
                onExportSaveFile = onExportSaveFile,
                onCopyConfigJson = onCopyConfigJson,
                onExportSaveBclFile = onExportSaveBclFile,
                onCopyBclConfig = onCopyBclConfig,
                onExportLocalPackZip = onExportLocalPackZip,
                onCopyClanUri = { onCopyText("clan://localhost/TVBox/duo.json") },
                onCopySingleUrl = onCopyText,
                collapseUpperControls = collapseUpper
            )
        }
    }
}

@Composable
private fun ShortcutBanner(
    title: String,
    subtitle: String,
    buttonLabel: String,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = StatusOkGreen.copy(alpha = 0.12f)),
        border = BorderStroke(1.dp, StatusOkGreen.copy(alpha = 0.35f)),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Bold, fontSize = 12.5.sp, color = StatusOkGreen)
                Text(subtitle, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f))
            }
            Button(
                onClick = onClick,
                colors = ButtonDefaults.buttonColors(containerColor = StatusOkGreen),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(buttonLabel, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }
}

/**
 * 源中心子页 4：小说源独立抓取（保留成人书源并专门归入「🔞 成人书源专组」，上滑自动收拢面板）
 */
@Composable
private fun NovelSourceSubScreen(
    collapseUpper: Boolean,
    isRunning: Boolean,
    progress: ScanProgress,
    snapshot: NovelScanSnapshot?,
    keyword: String,
    onlyAvailable: Boolean,
    onStartScan: () -> Unit,
    onCancelScan: () -> Unit,
    onKeywordChange: (String) -> Unit,
    onToggleOnlyAvailable: () -> Unit,
    onCopyLegadoJson: () -> Unit,
    onExportLegadoFile: () -> Unit,
    onJumpToNovelReader: () -> Unit,
    onCopyText: (String) -> Unit
) {
    var selectedGroupFilter by rememberSaveable { mutableStateOf("ALL") }

    val allItems = snapshot?.items.orEmpty()
    val adultCount = remember(allItems) {
        allItems.count { it.isAdultGroup || it.group.contains("成人") || it.group == NovelEngine.ADULT_GROUP_LABEL }
    }
    val normalCount = allItems.size - adultCount

    val dynamicGroups = remember(allItems) {
        allItems.map { it.group.trim() }
            .filter { it.isNotBlank() && it != NovelEngine.ADULT_GROUP_LABEL }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(8)
            .map { it.key }
    }

    val visibleItems = remember(allItems, keyword, onlyAvailable, selectedGroupFilter) {
        val q = keyword.trim().lowercase(Locale.ROOT)
        allItems.filter { item ->
            val isAdult = item.isAdultGroup || item.group.contains("成人") || item.group == NovelEngine.ADULT_GROUP_LABEL
            val groupMatch = when (selectedGroupFilter) {
                "ALL" -> true
                "NORMAL" -> !isAdult
                "ADULT" -> isAdult
                else -> item.group.trim() == selectedGroupFilter
            }
            groupMatch &&
                (!onlyAvailable || item.available) &&
                (q.isEmpty() || "${item.name} ${item.group} ${item.url}".lowercase(Locale.ROOT).contains(q))
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        AnimatedVisibility(visible = !collapseUpper) {
            Column(modifier = Modifier.fillMaxWidth()) {
                ShortcutBanner(
                    title = "📖 已自动同步至「书漫阁」全书源/自选书源搜索！",
                    subtitle = "点击前往「书漫阁」，可一次性搜全部书源或勾选指定书源，支持整本下载与查广告",
                    buttonLabel = "去搜书阅读",
                    onClick = onJumpToNovelReader
                )

                Card(
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("📚 小说书源独立抓取（保留全部书源 · 成人源独立分组）", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                val statLine = if (snapshot != null) {
                                    "发现 ${snapshot.totalDiscovered} 条 · 可用 ${snapshot.availableCount}/${snapshot.items.size} · 常规 $normalCount 条 · 🔞成人专组 $adultCount 条"
                                } else {
                                    "尚未扫描，点击右侧按钮开始并发检测可用小说书源（自动同步至书漫阁）"
                                }
                                Text(statLine, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                            }
                            if (!isRunning) {
                                Button(onClick = onStartScan, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                                    Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("抓取小说源", fontSize = 12.sp)
                                }
                            } else {
                                Button(
                                    onClick = onCancelScan,
                                    colors = ButtonDefaults.buttonColors(containerColor = StatusBadRed),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text("停止", fontSize = 12.sp, color = Color.White)
                                }
                            }
                        }

                        if (isRunning) {
                            Spacer(modifier = Modifier.height(6.dp))
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(4.dp))
                            Text(progress.currentUrl, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilterChip(
                                selected = onlyAvailable,
                                onClick = onToggleOnlyAvailable,
                                label = { Text("仅看可用", fontSize = 11.sp) }
                            )
                            OutlinedButton(
                                onClick = onCopyLegadoJson,
                                enabled = (snapshot?.availableCount ?: 0) > 0,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(13.dp))
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("复制阅读书源", fontSize = 11.sp)
                            }
                            Button(
                                onClick = onExportLegadoFile,
                                enabled = (snapshot?.availableCount ?: 0) > 0,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(13.dp))
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("导出.json", fontSize = 11.sp)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = keyword,
                    onValueChange = onKeywordChange,
                    placeholder = { Text("筛选小说书源名称 / 分组 / 域名...", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // 下排独立分类分组条（含专门分出来的「🔞 成人书源专组」，绝不与源混排）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = selectedGroupFilter == "ALL",
                onClick = { selectedGroupFilter = "ALL" },
                label = { Text("全部分组(${allItems.size})", fontSize = 11.sp) }
            )
            FilterChip(
                selected = selectedGroupFilter == "NORMAL",
                onClick = { selectedGroupFilter = "NORMAL" },
                label = { Text("✅常规书源($normalCount)", fontSize = 11.sp) }
            )
            FilterChip(
                selected = selectedGroupFilter == "ADULT",
                onClick = { selectedGroupFilter = "ADULT" },
                label = {
                    Text(
                        text = "🔞成人书源专组($adultCount)",
                        fontSize = 11.sp,
                        color = if (selectedGroupFilter == "ADULT") Color.Unspecified else StatusBadRed
                    )
                }
            )
            dynamicGroups.forEach { grp ->
                FilterChip(
                    selected = selectedGroupFilter == grp,
                    onClick = { selectedGroupFilter = grp },
                    label = { Text(grp, fontSize = 11.sp) }
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            items(visibleItems, key = { it.id }) { item ->
                val isAdult = item.isAdultGroup || item.group.contains("成人") || item.group == NovelEngine.ADULT_GROUP_LABEL
                Card(shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = item.name,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                if (isAdult) {
                                    Box(
                                        modifier = Modifier
                                            .background(StatusBadRed.copy(alpha = 0.14f), RoundedCornerShape(4.dp))
                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                    ) {
                                        Text("🔞成人专组", fontSize = 9.5.sp, color = StatusBadRed, fontWeight = FontWeight.Bold)
                                    }
                                    Spacer(modifier = Modifier.width(4.dp))
                                }
                                val c = if (item.available) StatusOkGreen else StatusBadRed
                                Text(
                                    text = if (item.available) "${item.latencyMs}ms" else "不可达",
                                    fontSize = 10.5.sp,
                                    color = c,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = "${item.group} · ${item.url}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = { onCopyText(item.rawJsonText) }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "复制单条书源", modifier = Modifier.size(17.dp))
                        }
                    }
                }
            }
        }
    }
}

/**
 * 源中心子页 5：音乐源（洛雪LX .js）与听书源（有声书源）双独立抓取（上滑自动收拢顶部卡片）
 */
@Composable
private fun AudioMusicSourceSubScreen(
    collapseUpper: Boolean,
    isMusicRunning: Boolean,
    musicProgress: ScanProgress,
    musicSnapshot: AudioSourceSnapshot?,
    onStartMusicScan: () -> Unit,
    onCancelMusicScan: () -> Unit,
    onCopyMusicJson: () -> Unit,
    onExportMusicFile: () -> Unit,
    isAudiobookRunning: Boolean,
    audiobookProgress: ScanProgress,
    audiobookSnapshot: AudioSourceSnapshot?,
    onStartAudiobookScan: () -> Unit,
    onCancelAudiobookScan: () -> Unit,
    onCopyAudiobookJson: () -> Unit,
    onExportAudiobookFile: () -> Unit,
    onJumpToWatchListenAudio: (isMusic: Boolean) -> Unit,
    onCopyText: (String) -> Unit
) {
    var viewingMusicList by rememberSaveable { mutableStateOf(true) }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        AnimatedVisibility(visible = !collapseUpper) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // 音乐源独立卡片
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { viewingMusicList = true },
                        border = if (viewingMusicList) BorderStroke(1.5.dp, PrimaryBlue) else null,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.MusicNote, contentDescription = null, tint = PrimaryBlue, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("音乐源独立统计", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (musicSnapshot != null) "可用 ${musicSnapshot.availableCount} / 共 ${musicSnapshot.totalCount} 路"
                                else "内置 ≥19 路洛雪/悟道者音源",
                                fontSize = 11.sp,
                                color = StatusOkGreen,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Button(
                                    onClick = if (isMusicRunning) onCancelMusicScan else onStartMusicScan,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(if (isMusicRunning) "停止" else "独立抓取", fontSize = 11.sp)
                                }
                                OutlinedButton(
                                    onClick = { onJumpToWatchListenAudio(true) },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                                ) {
                                    Text("去听歌", fontSize = 11.sp)
                                }
                            }
                            if (isMusicRunning) {
                                Spacer(modifier = Modifier.height(4.dp))
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(3.dp))
                                Text(musicProgress.currentUrl, fontSize = 9.5.sp, maxLines = 1)
                            }
                        }
                    }

                    // 听书源独立卡片
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { viewingMusicList = false },
                        border = if (!viewingMusicList) BorderStroke(1.5.dp, AccentPurple) else null,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Headphones, contentDescription = null, tint = AccentPurple, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("听书源独立统计", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (audiobookSnapshot != null) "可用 ${audiobookSnapshot.availableCount} / 共 ${audiobookSnapshot.totalCount} 路"
                                else "内置 ≥49 路有声/听书源",
                                fontSize = 11.sp,
                                color = AccentPurple,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Button(
                                    onClick = if (isAudiobookRunning) onCancelAudiobookScan else onStartAudiobookScan,
                                    colors = ButtonDefaults.buttonColors(containerColor = AccentPurple),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(if (isAudiobookRunning) "停止" else "独立抓取", fontSize = 11.sp, color = Color.White)
                                }
                                OutlinedButton(
                                    onClick = { onJumpToWatchListenAudio(false) },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                                ) {
                                    Text("去听书", fontSize = 11.sp)
                                }
                            }
                            if (isAudiobookRunning) {
                                Spacer(modifier = Modifier.height(4.dp))
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(3.dp))
                                Text(audiobookProgress.currentUrl, fontSize = 9.5.sp, maxLines = 1)
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
            }
        }

        val activeItems: List<AudioSourceItem> = if (viewingMusicList) {
            musicSnapshot?.items.orEmpty()
        } else {
            audiobookSnapshot?.items.orEmpty()
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = viewingMusicList,
                    onClick = { viewingMusicList = true },
                    label = { Text("🎵音乐源(${musicSnapshot?.items?.size ?: 0})", fontSize = 11.sp) }
                )
                FilterChip(
                    selected = !viewingMusicList,
                    onClick = { viewingMusicList = false },
                    label = { Text("🎧听书源(${audiobookSnapshot?.items?.size ?: 0})", fontSize = 11.sp) }
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = if (viewingMusicList) onCopyMusicJson else onCopyAudiobookJson,
                    enabled = activeItems.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text("复制JSON", fontSize = 11.sp)
                }
                Button(
                    onClick = if (viewingMusicList) onExportMusicFile else onExportAudiobookFile,
                    enabled = activeItems.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text("导出", fontSize = 11.sp)
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            items(activeItems, key = { it.id }) { src ->
                Card(shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(src.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (src.available) "${src.latencyMs}ms" else "不可达",
                                    fontSize = 10.5.sp,
                                    color = if (src.available) StatusOkGreen else StatusBadRed,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = "${src.note} · ${src.url}",
                                fontSize = 10.5.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = { onCopyText(src.url) }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "复制音源地址", modifier = Modifier.size(17.dp))
                        }
                    }
                }
            }
        }
    }
}

/**
 * 源中心子页 6：悟道者 (x.wudaozhe.net) 全栈接口矩阵 + 12 路弹幕库独立并发测速
 */
@Composable
private fun WudaozheAndDanmuSubScreen(
    collapseUpper: Boolean,
    isProbing: Boolean,
    danmuSources: List<DanmuSourceItem>,
    onStartProbe: () -> Unit,
    onCopyAllDanmuJson: () -> Unit,
    onCopyText: (String) -> Unit
) {
    val onlineCount = danmuSources.count { it.available }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 20.dp)
    ) {
        if (!collapseUpper) {
            item(key = "wudaozhe_overview") {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f))
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("🌐 悟道者 (x.wudaozhe.net) & 真果鉴 0.2.171 深度集成总览", fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "• 影视多仓：已融合悟道者防失联总仓(0.12yue.de5.net/0/666)、x4pro、王二小、太阳等 9 路核心接口\n" +
                                "• 真果鉴绿色引擎：已逆向移植 libduanju_core.so 的「爱看机器人」(ikanbotToken动态签名) + 全果系短剧\n" +
                                "• 直播矩阵：已融合悟道者海量直播聚合 + Guovin + 虎牙/斗鱼/B站一起看 7 大直播列表\n" +
                                "• 书漫音弹幕：已全量接入悟道者书源库、漫画源(250424)、洛雪音源(21路)及下方 12 路云弹幕节点",
                            fontSize = 11.sp,
                            lineHeight = 16.5.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)
                        )
                    }
                }
            }
        }

        item(key = "danmu_probe_bar") {
            Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("💬 悟道者 12 路云弹幕 API 独立测速", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text(
                            text = if (onlineCount > 0) "独立统计：在线弹幕节点 $onlineCount / ${danmuSources.size} 路（点右侧复制填入影视仓弹幕栏）"
                            else "共 ${danmuSources.size} 路云弹幕接口，点击右侧按钮立即并发测速",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = onCopyAllDanmuJson,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            Text("复制全部", fontSize = 11.sp)
                        }
                        Button(
                            onClick = onStartProbe,
                            enabled = !isProbing,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(if (isProbing) "测速中..." else "并发测速", fontSize = 11.5.sp)
                        }
                    }
                }
            }
        }

        items(danmuSources, key = { it.id }) { dm ->
            Card(shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onCopyText(dm.url) }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(dm.name, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Spacer(modifier = Modifier.width(8.dp))
                            if (dm.latencyMs > 0L) {
                                Text(
                                    text = if (dm.available) "${dm.latencyMs}ms 在线" else "超时",
                                    fontSize = 10.5.sp,
                                    color = if (dm.available) StatusOkGreen else StatusBadRed,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        Text(
                            text = dm.url,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = { onCopyText(dm.url) }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "复制弹幕接口", modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
    }
}
