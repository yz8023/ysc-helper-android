package com.ysc.helper.ui.screens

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
import androidx.compose.material.icons.filled.BookmarkAdded
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.OfflinePin
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Wifi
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ysc.helper.data.local.ScanHistoryEntity
import com.ysc.helper.model.FavoriteCategory
import com.ysc.helper.model.GlobalFavoriteItem
import com.ysc.helper.model.GlobalFavoritesStatistics
import com.ysc.helper.model.LanShareState
import com.ysc.helper.model.MeSubTab
import com.ysc.helper.model.NovelAdInspectionReport
import com.ysc.helper.model.NovelAdOccurrence
import com.ysc.helper.model.NovelBookItem
import com.ysc.helper.model.OfflineMusicRecord
import com.ysc.helper.model.OfflineNovelRecord
import com.ysc.helper.model.ProbeSettings
import com.ysc.helper.model.RuntimeLogEntry
import com.ysc.helper.model.ThreadPoolTelemetry
import com.ysc.helper.ui.components.NovelAdInspectionDialog
import com.ysc.helper.ui.components.ThreadPoolMonitorCard
import com.ysc.helper.ui.theme.AccentPurple
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusBadRed
import com.ysc.helper.ui.theme.StatusOkGreen
import com.ysc.helper.viewmodel.MainViewModel
import java.util.Locale

/**
 * V5.0 Tab 4：「收藏与我的」
 * - ⭐ 整体收藏：跨「影视短剧 / 漫画 / 小说 / 听书 / 音乐」5 大品类的全局收藏中心与「统计全部收藏」数据看板
 * - 📥 离线书架：整本下载的小说 TXT 管理（离线秒读 / 导出到手机 / 释放空间）
 * - 🕒 扫描历史：影视源与直播源历史快照一键回滚
 * - ⚙️ 并发与日志：多线程并发池调节、14 路由本机/局域网网关及实时运行日志
 */
@Composable
fun FavoritesAndMeScreen(
    activeSubTab: MeSubTab,
    onSelectSubTab: (MeSubTab) -> Unit,
    // 整体收藏与全量统计
    favorites: List<GlobalFavoriteItem>,
    stats: GlobalFavoritesStatistics,
    selectedCategory: FavoriteCategory?,
    keyword: String,
    onSelectCategory: (FavoriteCategory?) -> Unit,
    onKeywordChange: (String) -> Unit,
    onOpenFavoriteItem: (GlobalFavoriteItem) -> Unit,
    onRemoveFavoriteItem: (GlobalFavoriteItem) -> Unit,
    onClearAllFavorites: () -> Unit,
    onExportFavoritesBackup: () -> Unit,
    // 离线书架 + 离线音乐库 + 广告/涉黄网址检测
    offlineNovels: List<OfflineNovelRecord>,
    offlineMusicList: List<OfflineMusicRecord>,
    adInspectionReport: NovelAdInspectionReport?,
    inspectingNovelAds: Boolean,
    onReadOfflineNovel: (NovelBookItem) -> Unit,
    onInspectOfflineNovelAds: (String) -> Unit,
    onJumpToNovelAdOccurrence: (NovelBookItem, NovelAdOccurrence) -> Unit,
    onStripOfflineNovelAds: (String, Set<String>) -> Unit,
    onDismissAdInspectionReport: () -> Unit,
    onExportOfflineNovelTxt: (String) -> Unit,
    onDeleteOfflineNovel: (String) -> Unit,
    onPlayOfflineMusic: (OfflineMusicRecord, List<OfflineMusicRecord>) -> Unit,
    onExportOfflineMusic: (OfflineMusicRecord) -> Unit,
    onDeleteOfflineMusic: (OfflineMusicRecord) -> Unit,
    // 扫描历史（全 7 类完整快照）与备份还原
    historyItems: List<ScanHistoryEntity>,
    loadSnapshotItems: suspend (ScanHistoryEntity) -> List<Triple<String, String, Boolean>>,
    onRestoreHistory: (ScanHistoryEntity) -> Unit,
    onDeleteHistory: (Long) -> Unit,
    onClearAllHistory: () -> Unit,
    onExportScanBackup: () -> Unit = {},
    onImportScanBackupMerge: () -> Unit = {},
    onImportScanBackupReplace: () -> Unit = {},
    // 并发设置、网关与运行日志
    settings: ProbeSettings,
    telemetry: ThreadPoolTelemetry,
    lanShareState: LanShareState,
    runtimeLogs: List<RuntimeLogEntry>,
    onUpdateSettings: (ProbeSettings) -> Unit,
    onToggleLanShare: () -> Unit,
    onClearLogs: () -> Unit,
    onCopyUrl: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // 顶部 4 栏二级导航胶囊
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MeSubTab.entries.forEach { tab ->
                val icon = when (tab) {
                    MeSubTab.GLOBAL_FAVORITES -> Icons.Default.Star
                    MeSubTab.OFFLINE_SHELF -> Icons.Default.OfflinePin
                    MeSubTab.SCAN_HISTORY -> Icons.Default.History
                    MeSubTab.SETTINGS_LOGS -> Icons.Default.Settings
                }
                val label = when (tab) {
                    MeSubTab.GLOBAL_FAVORITES -> "${tab.title}(${stats.totalCount})"
                    MeSubTab.OFFLINE_SHELF -> "${tab.title}(${offlineNovels.size + offlineMusicList.size})"
                    MeSubTab.SCAN_HISTORY -> "${tab.title}(${historyItems.size})"
                    else -> tab.title
                }
                FilterChip(
                    selected = activeSubTab == tab,
                    onClick = { onSelectSubTab(tab) },
                    leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(15.dp)) },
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

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (activeSubTab) {
                MeSubTab.GLOBAL_FAVORITES -> UnifiedGlobalFavoritesPanel(
                    favorites = favorites,
                    stats = stats,
                    selectedCategory = selectedCategory,
                    keyword = keyword,
                    onSelectCategory = onSelectCategory,
                    onKeywordChange = onKeywordChange,
                    onOpenItem = onOpenFavoriteItem,
                    onRemoveItem = onRemoveFavoriteItem,
                    onClearAll = onClearAllFavorites,
                    onExportBackup = onExportFavoritesBackup
                )

                MeSubTab.OFFLINE_SHELF -> OfflineNovelShelfPanel(
                    records = offlineNovels,
                    offlineMusic = offlineMusicList,
                    inspectingAds = inspectingNovelAds,
                    onReadNovel = onReadOfflineNovel,
                    onInspectAds = onInspectOfflineNovelAds,
                    onExportTxt = onExportOfflineNovelTxt,
                    onDeleteNovel = onDeleteOfflineNovel,
                    onPlayOfflineMusic = { m -> onPlayOfflineMusic(m, offlineMusicList) },
                    onExportOfflineMusic = onExportOfflineMusic,
                    onDeleteOfflineMusic = onDeleteOfflineMusic
                )

                MeSubTab.SCAN_HISTORY -> HistoryScreen(
                    historyItems = historyItems,
                    loadSnapshotItems = loadSnapshotItems,
                    onCopyText = onCopyUrl,
                    onRestore = onRestoreHistory,
                    onDelete = onDeleteHistory,
                    onClearAll = onClearAllHistory,
                    onExportScanBackup = onExportScanBackup,
                    onImportScanBackupMerge = onImportScanBackupMerge,
                    onImportScanBackupReplace = onImportScanBackupReplace
                )

                MeSubTab.SETTINGS_LOGS -> SettingsGatewayAndLogsPanel(
                    settings = settings,
                    telemetry = telemetry,
                    lanShareState = lanShareState,
                    logs = runtimeLogs,
                    onUpdateSettings = onUpdateSettings,
                    onToggleLanShare = onToggleLanShare,
                    onClearLogs = onClearLogs,
                    onCopyUrl = onCopyUrl
                )
            }
        }
    }

    if (adInspectionReport != null) {
        NovelAdInspectionDialog(
            report = adInspectionReport,
            onJumpToOccurrence = { occ ->
                onJumpToNovelAdOccurrence(adInspectionReport.book, occ)
            },
            onStripSelectedAds = { snippets ->
                onStripOfflineNovelAds(adInspectionReport.book.id, snippets)
            },
            onDismiss = onDismissAdInspectionReport
        )
    }
}

@Composable
private fun UnifiedGlobalFavoritesPanel(
    favorites: List<GlobalFavoriteItem>,
    stats: GlobalFavoritesStatistics,
    selectedCategory: FavoriteCategory?,
    keyword: String,
    onSelectCategory: (FavoriteCategory?) -> Unit,
    onKeywordChange: (String) -> Unit,
    onOpenItem: (GlobalFavoriteItem) -> Unit,
    onRemoveItem: (GlobalFavoriteItem) -> Unit,
    onClearAll: () -> Unit,
    onExportBackup: () -> Unit
) {
    val visibleList = remember(favorites, selectedCategory, keyword) {
        val q = keyword.trim().lowercase(Locale.ROOT)
        favorites.filter { item ->
            (selectedCategory == null || item.category == selectedCategory) &&
                (q.isEmpty() || "${item.title} ${item.subtitle} ${item.providerName}".lowercase(Locale.ROOT).contains(q))
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        // 核心「统计全部收藏」数据总览看板
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.BookmarkAdded, contentDescription = null, tint = PrimaryBlue, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Column {
                            Text(
                                text = "全部收藏统计总览：共 ${stats.totalCount} 项",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 14.5.sp
                            )
                            Text(
                                text = "点击下方任意分类胶囊可独立过滤，点击收藏项直达播放/阅读",
                                fontSize = 10.5.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f)
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedButton(
                            onClick = onExportBackup,
                            enabled = stats.totalCount > 0,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(13.dp))
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("备份", fontSize = 11.sp)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // 5 大分类统计宫格（影视短剧 / 漫画 / 小说 / 听书 / 音乐）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatMiniTile("影视短剧", stats.dramaVodCount, stats.totalCount, PrimaryBlue, Modifier.weight(1f)) {
                        onSelectCategory(if (selectedCategory == FavoriteCategory.DRAMA_VOD) null else FavoriteCategory.DRAMA_VOD)
                    }
                    StatMiniTile("漫画", stats.comicCount, stats.totalCount, StatusOkGreen, Modifier.weight(1f)) {
                        onSelectCategory(if (selectedCategory == FavoriteCategory.COMIC) null else FavoriteCategory.COMIC)
                    }
                    StatMiniTile("小说", stats.novelCount, stats.totalCount, AccentPurple, Modifier.weight(1f)) {
                        onSelectCategory(if (selectedCategory == FavoriteCategory.NOVEL) null else FavoriteCategory.NOVEL)
                    }
                    StatMiniTile("听书", stats.audiobookCount, stats.totalCount, Color(0xFFF59E0B), Modifier.weight(1f)) {
                        onSelectCategory(if (selectedCategory == FavoriteCategory.AUDIOBOOK) null else FavoriteCategory.AUDIOBOOK)
                    }
                    StatMiniTile("音乐", stats.musicCount, stats.totalCount, Color(0xFFEC4899), Modifier.weight(1f)) {
                        onSelectCategory(if (selectedCategory == FavoriteCategory.MUSIC) null else FavoriteCategory.MUSIC)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // 分类筛选胶囊 + 搜索框
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = selectedCategory == null,
                onClick = { onSelectCategory(null) },
                label = { Text("全部(${stats.totalCount})", fontSize = 11.sp) }
            )
            FavoriteCategory.entries.forEach { cat ->
                val cnt = when (cat) {
                    FavoriteCategory.DRAMA_VOD -> stats.dramaVodCount
                    FavoriteCategory.COMIC -> stats.comicCount
                    FavoriteCategory.NOVEL -> stats.novelCount
                    FavoriteCategory.AUDIOBOOK -> stats.audiobookCount
                    FavoriteCategory.MUSIC -> stats.musicCount
                }
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { onSelectCategory(cat) },
                    label = { Text("${cat.label}($cnt)", fontSize = 11.sp) }
                )
            }
            if (stats.totalCount > 0) {
                TextButton(onClick = onClearAll, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(15.dp))
                    Text("清空", fontSize = 11.sp)
                }
            }
        }

        OutlinedTextField(
            value = keyword,
            onValueChange = onKeywordChange,
            placeholder = { Text("搜索收藏的名称 / 作者 / 来源...", fontSize = 12.sp) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(6.dp))

        if (visibleList.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "暂无对应收藏记录，在漫短剧、漫画、小说、听书或音乐点击 ⭐ 即可汇入此处统一管理",
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(7.dp),
                contentPadding = PaddingValues(bottom = 20.dp)
            ) {
                items(visibleList, key = { it.id }) { item ->
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenItem(item) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(PrimaryBlue.copy(alpha = 0.14f))
                                    .padding(horizontal = 7.dp, vertical = 4.dp)
                            ) {
                                Text(item.category.label, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = PrimaryBlue)
                            }
                            Spacer(modifier = Modifier.width(9.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.title, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val progressHint = if (item.lastProgressTitle.isNotBlank()) " · 进度:${item.lastProgressTitle}" else ""
                                Text(
                                    text = "${item.providerName} · ${item.subtitle.ifBlank { item.extraTag }}$progressHint",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(onClick = { onOpenItem(item) }) {
                                Icon(Icons.Default.PlayArrow, contentDescription = "打开", tint = StatusOkGreen)
                            }
                            IconButton(onClick = { onRemoveItem(item) }) {
                                Icon(Icons.Default.Delete, contentDescription = "移除", tint = StatusBadRed.copy(alpha = 0.8f), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatMiniTile(
    label: String,
    count: Int,
    total: Int,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val ratio = if (total > 0) (count.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(count.toString(), fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, color = accent)
        Text(label, fontSize = 10.sp, maxLines = 1)
        Spacer(modifier = Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { ratio },
            color = accent,
            modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp))
        )
    }
}

@Composable
private fun OfflineNovelShelfPanel(
    records: List<OfflineNovelRecord>,
    offlineMusic: List<OfflineMusicRecord>,
    inspectingAds: Boolean,
    onReadNovel: (NovelBookItem) -> Unit,
    onInspectAds: (String) -> Unit,
    onExportTxt: (String) -> Unit,
    onDeleteNovel: (String) -> Unit,
    onPlayOfflineMusic: (OfflineMusicRecord) -> Unit,
    onExportOfflineMusic: (OfflineMusicRecord) -> Unit,
    onDeleteOfflineMusic: (OfflineMusicRecord) -> Unit
) {
    if (records.isEmpty() && offlineMusic.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
                text = "暂无离线缓存内容\n• 前往「书漫阁 -> 读小说」可整本下载 TXT 并深度检测广告/涉黄网址\n• 前往「视听厅 -> 音乐」可下载 MP3/M4A 歌曲与同步 .lrc 歌词",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
            )
        }
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 8.dp)
    ) {
        if (records.isNotEmpty()) {
            item(key = "hdr_novels") {
                Text(
                    text = "📚 已下载整本小说 (${records.size})",
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 13.5.sp,
                    color = PrimaryBlue
                )
            }
            items(records, key = { "nov_${it.book.id}" }) { rec ->
                Card(shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("《${rec.book.title}》", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(
                                    text = "${rec.book.providerName} · 共 ${rec.chapterCount} 章 · 约 ${rec.totalChars / 10000} 万字",
                                    fontSize = 11.5.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                                )
                            }
                            IconButton(onClick = { onDeleteNovel(rec.book.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "删除缓存", tint = StatusBadRed)
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Button(
                                onClick = { onReadNovel(rec.book) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("📖 继续阅读", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = { onInspectAds(rec.book.id) },
                                enabled = !inspectingAds,
                                border = BorderStroke(1.dp, StatusBadRed.copy(alpha = 0.55f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusBadRed),
                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 5.dp)
                            ) {
                                Icon(Icons.Default.Policy, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("查广告/网址", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = { onExportTxt(rec.book.id) },
                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 5.dp)
                            ) {
                                Text("导出TXT", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        if (offlineMusic.isNotEmpty()) {
            item(key = "hdr_music") {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "🎵 已离线下载音乐 (${offlineMusic.size} 首 · 含 LRC 歌词)",
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 13.5.sp,
                    color = StatusOkGreen
                )
            }
            items(offlineMusic, key = { "mus_${it.track.id}" }) { track ->
                Card(
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onPlayOfflineMusic(track) }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.MusicNote, contentDescription = null, tint = StatusOkGreen)
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(track.track.title, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val mb = "%.2fMB".format(track.sizeBytes / 1048576.0)
                            val lrcBadge = if (track.lrcFileName.isNotBlank()) "含.lrc同步歌词" else "纯音频"
                            Text(
                                text = "${track.track.artistOrAuthor.ifBlank { "未知歌手" }} · $mb · $lrcBadge",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = { onExportOfflineMusic(track) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text("导出", fontSize = 11.sp)
                        }
                        IconButton(onClick = { onPlayOfflineMusic(track) }) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "播放", tint = StatusOkGreen)
                        }
                        IconButton(onClick = { onDeleteOfflineMusic(track) }) {
                            Icon(Icons.Default.Delete, contentDescription = "删除", tint = StatusBadRed)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsGatewayAndLogsPanel(
    settings: ProbeSettings,
    telemetry: ThreadPoolTelemetry,
    lanShareState: LanShareState,
    logs: List<RuntimeLogEntry>,
    onUpdateSettings: (ProbeSettings) -> Unit,
    onToggleLanShare: () -> Unit,
    onClearLogs: () -> Unit,
    onCopyUrl: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 8.dp)
    ) {
        item {
            ThreadPoolMonitorCard(telemetry = telemetry)
        }

        item {
            Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("⚡ 多线程并发探测引擎参数", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text("最大并发协程数：${settings.maxConcurrency} 线程", fontSize = 12.sp)
                    Slider(
                        value = settings.maxConcurrency.toFloat(),
                        onValueChange = { v -> onUpdateSettings(settings.copy(maxConcurrency = v.toInt().coerceIn(4, 64))) },
                        valueRange = 4f..64f,
                        steps = 14
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("仅探测与放行 HTTPS 安全源", fontSize = 12.5.sp)
                        Switch(
                            checked = settings.httpsOnly,
                            onCheckedChange = { onUpdateSettings(settings.copy(httpsOnly = it)) }
                        )
                    }
                }
            }
        }

        item {
            Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Wifi, contentDescription = null, tint = StatusOkGreen)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("本机(127.0.0.1) & 局域网全生态订阅网关", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                        }
                        Button(
                            onClick = onToggleLanShare,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (lanShareState.running) StatusBadRed else StatusOkGreen
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(if (lanShareState.running) "关闭网关" else "开启网关", fontSize = 11.5.sp, color = Color.White)
                        }
                    }
                    if (lanShareState.running) {
                        Spacer(modifier = Modifier.height(8.dp))
                        listOf(
                            "★ 影视仓全聚合总仓" to lanShareState.loopbackAllInOneMultiUrl,
                            "★ 漫短剧+爱看机器人直连" to lanShareState.loopbackDirectSingleUrl,
                            "开源阅读小说书源" to lanShareState.novelLegadoUrl,
                            "洛雪LX优选音源" to lanShareState.musicLxUrl,
                            "有声听书优选源" to lanShareState.tingshuUrl,
                            "悟道者弹幕库索引" to lanShareState.danmuUrl
                        ).forEach { (label, url) ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onCopyUrl(url) }
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("$label: $url", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("📋 实时运行日志 (${logs.size})", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                if (logs.isNotEmpty()) {
                    TextButton(onClick = onClearLogs) { Text("清空日志", fontSize = 11.5.sp) }
                }
            }
        }

        items(logs, key = { it.id }) { log ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "[${MainViewModel.formatTimestampShort(log.timestampMs)}][${log.tag}] ${log.message}",
                    fontSize = 11.sp,
                    color = if (log.isError) StatusBadRed else MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
