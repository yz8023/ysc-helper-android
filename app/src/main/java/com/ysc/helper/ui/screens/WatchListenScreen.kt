package com.ysc.helper.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.ysc.helper.audio.AudioMediaEngine
import com.ysc.helper.model.AudioPlayableItem
import com.ysc.helper.model.DramaEpisode
import com.ysc.helper.model.DramaHubState
import com.ysc.helper.model.DramaItem
import com.ysc.helper.model.OfflineMusicRecord
import com.ysc.helper.model.WatchListenSubTab
import com.ysc.helper.ui.components.SourceCategoryTwoTierBar
import com.ysc.helper.ui.components.TierOptionItem
import com.ysc.helper.ui.theme.AccentPurple
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusOkGreen

const val MUSIC_CATEGORY_OFFLINE = "__offline_music_lib__"

/**
 * V5.1 Tab 2：「视听厅」
 * - 严格遵守「上排选源 · 下排分类分组」双层隔离布局（Requirement 4）
 * - 在线音乐全面升级（Requirement 8）：支持选音乐源、全曲播放、一键下载歌曲+同步 LRC 歌词、已下载离线曲库管理与文件导出、点击歌词图标直接展开全屏 LRC 歌词同步舞台
 */
@Composable
fun WatchListenScreen(
    activeSubTab: WatchListenSubTab,
    onSelectSubTab: (WatchListenSubTab) -> Unit,
    favoriteIds: Set<String>,
    // 漫短剧与影视
    dramaState: DramaHubState,
    onRefreshDramaProbes: () -> Unit,
    onSelectDramaCategory: (String) -> Unit,
    onSelectDramaProvider: (String) -> Unit,
    onDramaKeywordChange: (String) -> Unit,
    onSubmitDramaSearch: () -> Unit,
    onOpenDrama: (DramaItem) -> Unit,
    onResumeDrama: (DramaItem) -> Unit,
    onToggleDramaFavorite: (DramaItem) -> Unit,
    onClearDramaHistory: () -> Unit,
    onCloseDramaEpisodes: () -> Unit,
    onPlayDramaEpisode: (DramaItem, DramaEpisode, Long) -> Unit,
    onOpenTvBoxDirectGuide: () -> Unit,
    onCopyDramaTvBoxJson: () -> Unit,
    onExportDramaTvBoxFile: () -> Unit,
    onCopyDramaBclJson: () -> Unit,
    onExportDramaBclFile: () -> Unit,
    // 在线听书
    audiobookProvider: String,
    audiobookCategory: String,
    audiobookKeyword: String,
    audiobookItems: List<AudioPlayableItem>,
    loadingAudiobooks: Boolean,
    selectedAlbum: AudioPlayableItem?,
    albumTracks: List<AudioPlayableItem>,
    loadingAlbumTracks: Boolean,
    onSelectAudiobookProvider: (String) -> Unit,
    onSelectAudiobookCategory: (String) -> Unit,
    onAudiobookKeywordChange: (String) -> Unit,
    onSubmitAudiobookSearch: () -> Unit,
    onOpenAudioItemOrAlbum: (AudioPlayableItem, List<AudioPlayableItem>) -> Unit,
    onCloseAlbumSheet: () -> Unit,
    onPlayAlbumTrack: (AudioPlayableItem, List<AudioPlayableItem>) -> Unit,
    // 在线音乐 + 离线下载曲库 + 歌词
    musicProvider: String,
    musicCategory: String,
    musicKeyword: String,
    musicItems: List<AudioPlayableItem>,
    offlineMusicList: List<OfflineMusicRecord>,
    downloadingMusicIds: Set<String>,
    loadingMusic: Boolean,
    onSelectMusicProvider: (String) -> Unit,
    onSelectMusicCategory: (String) -> Unit,
    onMusicKeywordChange: (String) -> Unit,
    onSubmitMusicSearch: () -> Unit,
    onPlayMusicTrack: (AudioPlayableItem, List<AudioPlayableItem>, Boolean) -> Unit,
    onDownloadMusicTrack: (AudioPlayableItem) -> Unit,
    onPlayOfflineMusic: (OfflineMusicRecord, List<OfflineMusicRecord>) -> Unit,
    onExportOfflineMusic: (OfflineMusicRecord) -> Unit,
    onDeleteOfflineMusic: (OfflineMusicRecord) -> Unit,
    // 通用音频收藏
    onToggleAudioFavorite: (AudioPlayableItem) -> Unit
) {
    val offlineTrackIdSet = remember(offlineMusicList) {
        offlineMusicList.mapTo(HashSet()) { it.track.id }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // 顶部 3 栏分段胶囊
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            WatchListenSubTab.entries.forEach { tab ->
                val icon = when (tab) {
                    WatchListenSubTab.DRAMA_VOD -> Icons.Default.SmartDisplay
                    WatchListenSubTab.AUDIOBOOK -> Icons.Default.Headphones
                    WatchListenSubTab.MUSIC -> Icons.Default.MusicNote
                }
                FilterChip(
                    selected = activeSubTab == tab,
                    onClick = { onSelectSubTab(tab) },
                    leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(15.dp)) },
                    label = {
                        Text(
                            text = tab.title,
                            fontSize = 12.sp,
                            fontWeight = if (activeSubTab == tab) FontWeight.ExtraBold else FontWeight.Medium
                        )
                    }
                )
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (activeSubTab) {
                WatchListenSubTab.DRAMA_VOD -> ShortDramaScreen(
                    state = dramaState,
                    onRefreshProbes = onRefreshDramaProbes,
                    onSelectCategory = onSelectDramaCategory,
                    onSelectProvider = onSelectDramaProvider,
                    onKeywordChange = onDramaKeywordChange,
                    onSubmitSearch = onSubmitDramaSearch,
                    onOpenDrama = onOpenDrama,
                    onResumeDrama = onResumeDrama,
                    onToggleFavorite = onToggleDramaFavorite,
                    onClearHistory = onClearDramaHistory,
                    onCloseEpisodes = onCloseDramaEpisodes,
                    onPlayEpisode = onPlayDramaEpisode,
                    onOpenTvBoxDirectGuide = onOpenTvBoxDirectGuide,
                    onCopyTvBoxJson = onCopyDramaTvBoxJson,
                    onExportTvBoxFile = onExportDramaTvBoxFile,
                    onCopyBclJson = onCopyDramaBclJson,
                    onExportBclFile = onExportDramaBclFile
                )

                WatchListenSubTab.AUDIOBOOK -> {
                    val sourceOpts = remember {
                        AudioMediaEngine.AUDIOBOOK_PROVIDERS.map { (id, name) ->
                            TierOptionItem(id, name, isAccent = id == AudioMediaEngine.PROVIDER_ALL)
                        }
                    }
                    val catOpts = remember {
                        AudioMediaEngine.AUDIOBOOK_CATEGORIES.map { TierOptionItem(it.first, it.first) }
                    }
                    OnlineAudioBrowsePanel(
                        isAudiobookMode = true,
                        sourceOptions = sourceOpts,
                        selectedSourceId = audiobookProvider,
                        onSelectSource = onSelectAudiobookProvider,
                        categoryOptions = catOpts,
                        selectedCategory = audiobookCategory,
                        keyword = audiobookKeyword,
                        items = audiobookItems,
                        offlineMusicList = emptyList(),
                        offlineTrackIds = emptySet(),
                        downloadingTrackIds = emptySet(),
                        loading = loadingAudiobooks,
                        favoriteIds = favoriteIds,
                        onSelectCategory = onSelectAudiobookCategory,
                        onKeywordChange = onAudiobookKeywordChange,
                        onSubmitSearch = onSubmitAudiobookSearch,
                        onClickItem = { item, _ -> onOpenAudioItemOrAlbum(item, audiobookItems) },
                        onDownloadMusic = {},
                        onPlayOfflineMusic = {},
                        onExportOfflineMusic = {},
                        onDeleteOfflineMusic = {},
                        onToggleFavorite = onToggleAudioFavorite
                    )
                }

                WatchListenSubTab.MUSIC -> {
                    val sourceOpts = remember {
                        AudioMediaEngine.MUSIC_PROVIDERS.map { (id, name) ->
                            TierOptionItem(id, name, isAccent = id == AudioMediaEngine.PROVIDER_ALL)
                        }
                    }
                    val catOpts = remember(offlineMusicList.size) {
                        AudioMediaEngine.MUSIC_CATEGORIES.map { TierOptionItem(it, it) } +
                            TierOptionItem(
                                id = MUSIC_CATEGORY_OFFLINE,
                                label = "📥已下载(${offlineMusicList.size})",
                                isAccent = offlineMusicList.isNotEmpty()
                            )
                    }
                    OnlineAudioBrowsePanel(
                        isAudiobookMode = false,
                        sourceOptions = sourceOpts,
                        selectedSourceId = musicProvider,
                        onSelectSource = onSelectMusicProvider,
                        categoryOptions = catOpts,
                        selectedCategory = musicCategory,
                        keyword = musicKeyword,
                        items = musicItems,
                        offlineMusicList = offlineMusicList,
                        offlineTrackIds = offlineTrackIdSet,
                        downloadingTrackIds = downloadingMusicIds,
                        loading = loadingMusic,
                        favoriteIds = favoriteIds,
                        onSelectCategory = onSelectMusicCategory,
                        onKeywordChange = onMusicKeywordChange,
                        onSubmitSearch = onSubmitMusicSearch,
                        onClickItem = { item, openLyrics -> onPlayMusicTrack(item, musicItems, openLyrics) },
                        onDownloadMusic = onDownloadMusicTrack,
                        onPlayOfflineMusic = { entry -> onPlayOfflineMusic(entry, offlineMusicList) },
                        onExportOfflineMusic = onExportOfflineMusic,
                        onDeleteOfflineMusic = onDeleteOfflineMusic,
                        onToggleFavorite = onToggleAudioFavorite
                    )
                }
            }
        }
    }

    // 有声专辑选集弹窗
    if (selectedAlbum != null) {
        Dialog(onDismissRequest = onCloseAlbumSheet) {
            Card(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "🎧《${selectedAlbum.title}》选集",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = "${selectedAlbum.providerName} · ${selectedAlbum.artistOrAuthor}",
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    if (loadingAlbumTracks) {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(160.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp))
                        }
                    } else {
                        LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                            itemsIndexed(albumTracks) { idx, tr ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onPlayAlbumTrack(tr, albumTracks) }
                                        .padding(vertical = 9.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${idx + 1}. ${tr.title}",
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, tint = StatusOkGreen, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onCloseAlbumSheet) { Text("关闭") }
                    }
                }
            }
        }
    }
}

@Composable
private fun OnlineAudioBrowsePanel(
    isAudiobookMode: Boolean,
    sourceOptions: List<TierOptionItem>,
    selectedSourceId: String,
    onSelectSource: (String) -> Unit,
    categoryOptions: List<TierOptionItem>,
    selectedCategory: String,
    keyword: String,
    items: List<AudioPlayableItem>,
    offlineMusicList: List<OfflineMusicRecord>,
    offlineTrackIds: Set<String>,
    downloadingTrackIds: Set<String>,
    loading: Boolean,
    favoriteIds: Set<String>,
    onSelectCategory: (String) -> Unit,
    onKeywordChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onClickItem: (AudioPlayableItem, Boolean) -> Unit,
    onDownloadMusic: (AudioPlayableItem) -> Unit,
    onPlayOfflineMusic: (OfflineMusicRecord) -> Unit,
    onExportOfflineMusic: (OfflineMusicRecord) -> Unit,
    onDeleteOfflineMusic: (OfflineMusicRecord) -> Unit,
    onToggleFavorite: (AudioPlayableItem) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        // 搜索栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = keyword,
                onValueChange = onKeywordChange,
                placeholder = {
                    Text(
                        if (isAudiobookMode) "搜有声小说 / 评书 / 国学 / 历史..."
                        else "搜歌名 / 歌手 / 影视原声（支持同步LRC歌词与下载）...",
                        fontSize = 12.sp
                    )
                },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (keyword.isNotEmpty()) {
                        IconButton(onClick = {
                            onKeywordChange("")
                            onSubmitSearch()
                        }) {
                            Icon(Icons.Default.Clear, contentDescription = "清空")
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmitSearch() }),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = onSubmitSearch,
                enabled = !loading,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp)
            ) {
                Text(if (isAudiobookMode) "搜听书" else "搜音乐", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // 严格「上排选源 · 下排分类分组」双层选择器（Requirement 4）
        SourceCategoryTwoTierBar(
            sourceRowTitle = if (isAudiobookMode) "听书源" else "音乐源",
            sourceOptions = sourceOptions,
            selectedSourceId = selectedSourceId,
            onSelectSource = onSelectSource,
            categoryRowTitle = "分类",
            categoryOptions = categoryOptions,
            selectedCategoryId = if (keyword.isBlank()) selectedCategory else "",
            onSelectCategory = onSelectCategory
        )

        Spacer(modifier = Modifier.height(6.dp))

        // 离线已下载音乐曲库视图
        if (!isAudiobookMode && keyword.isBlank() && selectedCategory == MUSIC_CATEGORY_OFFLINE) {
            if (offlineMusicList.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "尚未下载本地歌曲，点击任意音乐右侧 ⬇ 即可缓存音频与 LRC 歌词",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                    contentPadding = PaddingValues(bottom = 20.dp)
                ) {
                    items(offlineMusicList, key = { "offline_${it.track.id}" }) { entry ->
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPlayOfflineMusic(entry) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(StatusOkGreen.copy(alpha = 0.15f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = StatusOkGreen)
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.track.title,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val mb = "%.2fMB".format(entry.sizeBytes / 1048576.0)
                                    val lrcTag = if (entry.lrcFileName.isNotBlank()) "含LRC歌词" else "纯音频"
                                    Text(
                                        text = "${entry.track.artistOrAuthor.ifBlank { "未知歌手" }} · ${entry.track.providerName} · $mb · $lrcTag",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(onClick = { onExportOfflineMusic(entry) }) {
                                    Icon(Icons.Default.IosShare, contentDescription = "导出文件", tint = PrimaryBlue)
                                }
                                IconButton(onClick = { onDeleteOfflineMusic(entry) }) {
                                    Icon(
                                        Icons.Default.DeleteOutline,
                                        contentDescription = "删除缓存",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                                IconButton(onClick = { onPlayOfflineMusic(entry) }) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = "离线播放", tint = StatusOkGreen)
                                }
                            }
                        }
                    }
                }
            }
            return@Column
        }

        if (loading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (items.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "暂无结果，请切换上方音源/分类或输入关键词搜索",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(7.dp),
                contentPadding = PaddingValues(bottom = 20.dp)
            ) {
                items(items, key = { it.id }) { item ->
                    val isFav = item.id in favoriteIds
                    val isCached = item.id in offlineTrackIds
                    val isDownloading = item.id in downloadingTrackIds
                    val badgeColor = if (isAudiobookMode) AccentPurple else PrimaryBlue
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onClickItem(item, false) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(badgeColor.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isAudiobookMode) Icons.Default.Album else Icons.Default.MusicNote,
                                    contentDescription = null,
                                    tint = badgeColor
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = listOf(item.providerName, item.artistOrAuthor, item.remark)
                                        .filter { it.isNotBlank() }
                                        .joinToString(" · "),
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (!isAudiobookMode) {
                                // 打开全屏同步歌词舞台播放
                                IconButton(
                                    onClick = { onClickItem(item, true) },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Lyrics,
                                        contentDescription = "播放并展开歌词",
                                        tint = PrimaryBlue,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                // 一键下载歌曲 + LRC 歌词
                                IconButton(
                                    onClick = { onDownloadMusic(item) },
                                    enabled = !isDownloading,
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    if (isDownloading) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(
                                            imageVector = if (isCached) Icons.Default.CheckCircle else Icons.Default.Download,
                                            contentDescription = "下载歌曲与歌词",
                                            tint = if (isCached) StatusOkGreen else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                }
                            }

                            IconButton(onClick = { onToggleFavorite(item) }, modifier = Modifier.size(34.dp)) {
                                Icon(
                                    imageVector = if (isFav) Icons.Default.Star else Icons.Default.StarBorder,
                                    contentDescription = "加入整体收藏",
                                    tint = if (isFav) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            IconButton(onClick = { onClickItem(item, false) }, modifier = Modifier.size(34.dp)) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = "立即播放",
                                    tint = StatusOkGreen,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
