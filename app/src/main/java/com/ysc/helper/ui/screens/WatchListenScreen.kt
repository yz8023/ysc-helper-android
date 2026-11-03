package com.ysc.helper.ui.screens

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Headphones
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
import com.ysc.helper.model.WatchListenSubTab
import com.ysc.helper.ui.theme.AccentPurple
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusOkGreen

/**
 * V5.0 Tab 2：「视听厅」
 * - 漫短剧与影视（10大绿色引擎：含真果鉴逆向「爱看机器人」28路M3U8直连 + 全果系短剧 + 4大AI漫剧）
 * - 在线听书（博看有声数字馆 6 大正版频道 + 酷我有声直链，支持选集连播与一键收藏）
 * - 在线音乐（酷我全曲MP3直链 + 云音聚合 + AAC高品试听，支持后台边看书边听歌）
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
    audiobookCategory: String,
    audiobookKeyword: String,
    audiobookItems: List<AudioPlayableItem>,
    loadingAudiobooks: Boolean,
    selectedAlbum: AudioPlayableItem?,
    albumTracks: List<AudioPlayableItem>,
    loadingAlbumTracks: Boolean,
    onSelectAudiobookCategory: (String) -> Unit,
    onAudiobookKeywordChange: (String) -> Unit,
    onSubmitAudiobookSearch: () -> Unit,
    onOpenAudioItemOrAlbum: (AudioPlayableItem, List<AudioPlayableItem>) -> Unit,
    onCloseAlbumSheet: () -> Unit,
    onPlayAlbumTrack: (AudioPlayableItem, List<AudioPlayableItem>) -> Unit,
    // 在线音乐
    musicCategory: String,
    musicKeyword: String,
    musicItems: List<AudioPlayableItem>,
    loadingMusic: Boolean,
    onSelectMusicCategory: (String) -> Unit,
    onMusicKeywordChange: (String) -> Unit,
    onSubmitMusicSearch: () -> Unit,
    onPlayMusicTrack: (AudioPlayableItem, List<AudioPlayableItem>) -> Unit,
    // 通用音频收藏
    onToggleAudioFavorite: (AudioPlayableItem) -> Unit
) {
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

                WatchListenSubTab.AUDIOBOOK -> OnlineAudioBrowsePanel(
                    isAudiobookMode = true,
                    categories = AudioMediaEngine.AUDIOBOOK_CATEGORIES.map { it.first },
                    selectedCategory = audiobookCategory,
                    keyword = audiobookKeyword,
                    items = audiobookItems,
                    loading = loadingAudiobooks,
                    favoriteIds = favoriteIds,
                    onSelectCategory = onSelectAudiobookCategory,
                    onKeywordChange = onAudiobookKeywordChange,
                    onSubmitSearch = onSubmitAudiobookSearch,
                    onClickItem = { item -> onOpenAudioItemOrAlbum(item, audiobookItems) },
                    onToggleFavorite = onToggleAudioFavorite
                )

                WatchListenSubTab.MUSIC -> OnlineAudioBrowsePanel(
                    isAudiobookMode = false,
                    categories = AudioMediaEngine.MUSIC_CATEGORIES,
                    selectedCategory = musicCategory,
                    keyword = musicKeyword,
                    items = musicItems,
                    loading = loadingMusic,
                    favoriteIds = favoriteIds,
                    onSelectCategory = onSelectMusicCategory,
                    onKeywordChange = onMusicKeywordChange,
                    onSubmitSearch = onSubmitMusicSearch,
                    onClickItem = { item -> onPlayMusicTrack(item, musicItems) },
                    onToggleFavorite = onToggleAudioFavorite
                )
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
    categories: List<String>,
    selectedCategory: String,
    keyword: String,
    items: List<AudioPlayableItem>,
    loading: Boolean,
    favoriteIds: Set<String>,
    onSelectCategory: (String) -> Unit,
    onKeywordChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onClickItem: (AudioPlayableItem) -> Unit,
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
                        else "搜歌名 / 歌手 / 影视原声（酷我+云音+AAC）...",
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

        // 分类标签栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            categories.forEach { cat ->
                FilterChip(
                    selected = keyword.isBlank() && selectedCategory == cat,
                    onClick = { onSelectCategory(cat) },
                    label = { Text(cat, fontSize = 11.5.sp) }
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        if (loading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (items.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "暂无结果，请换个关键词搜索或点击上方分类刷新",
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
                    val badgeColor = if (isAudiobookMode) AccentPurple else PrimaryBlue
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onClickItem(item) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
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
                            IconButton(onClick = { onToggleFavorite(item) }) {
                                Icon(
                                    imageVector = if (isFav) Icons.Default.Star else Icons.Default.StarBorder,
                                    contentDescription = "加入整体收藏",
                                    tint = if (isFav) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                                )
                            }
                            IconButton(onClick = { onClickItem(item) }) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = "立即播放",
                                    tint = StatusOkGreen
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
