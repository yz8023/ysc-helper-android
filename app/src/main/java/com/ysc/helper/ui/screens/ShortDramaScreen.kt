package com.ysc.helper.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.ysc.helper.ui.components.SourceCategoryTwoTierBar
import com.ysc.helper.ui.components.TierOptionItem
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.ysc.helper.duanju.ShortDramaEngine
import com.ysc.helper.model.DramaEpisode
import com.ysc.helper.model.DramaHubState
import com.ysc.helper.model.DramaItem
import com.ysc.helper.model.DramaWatchRecord
import com.ysc.helper.ui.theme.AccentPurple
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusBadRed
import com.ysc.helper.ui.theme.StatusOkGreen

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShortDramaScreen(
    state: DramaHubState,
    onRefreshProbes: () -> Unit,
    onSelectCategory: (String) -> Unit,
    onSelectProvider: (String) -> Unit,
    onKeywordChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onOpenDrama: (DramaItem) -> Unit,
    onResumeDrama: (DramaItem) -> Unit,
    onToggleFavorite: (DramaItem) -> Unit,
    onClearHistory: () -> Unit,
    onCloseEpisodes: () -> Unit,
    onPlayEpisode: (DramaItem, DramaEpisode, Long) -> Unit,
    onOpenTvBoxDirectGuide: () -> Unit,
    onCopyTvBoxJson: () -> Unit,
    onExportTvBoxFile: () -> Unit,
    onCopyBclJson: () -> Unit,
    onExportBclFile: () -> Unit
) {
    val okExportCount = state.exportRepos.count { it.available }
    val favoriteIds = remember(state.favorites) {
        state.favorites.mapTo(HashSet()) { it.id }
    }
    val watchRecordById = remember(state.watchHistory) {
        state.watchHistory.associateBy { it.drama.id }
    }
    var collapseHeader by remember { mutableStateOf(false) }
    val nestedScrollConn = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -18f) collapseHeader = true
                else if (available.y > 18f) collapseHeader = false
                return Offset.Zero
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(nestedScrollConn)
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(6.dp))

        // 1. 直连源健康度 + 影视仓一键直连 + TVBox/别催了短剧仓导出卡片（上滑自动收拢，下滑恢复）
        AnimatedVisibility(visible = !collapseHeader) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "全量绿色漫剧 / 短剧 9 引擎（竖屏连播 + 影视仓直连）",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        Text(
                            text = state.statusNote.ifBlank { "内置暴风/量子/360 AI漫剧、芽果/河果/猫果/非凡/星果全集秒播" },
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f)
                        )
                    }
                    OutlinedButton(
                        onClick = onRefreshProbes,
                        enabled = !state.probing,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(if (state.probing) "检测中" else "刷新体检", fontSize = 11.sp)
                    }
                }

                if (state.probing || state.loadingCatalog || state.resolvingPlay) {
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                    )
                }

                if (state.providers.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(7.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        state.providers.forEach { p ->
                            val c = if (p.available) StatusOkGreen else StatusBadRed
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(c.copy(alpha = 0.14f))
                                    .padding(horizontal = 7.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = if (p.available) "${p.name} ${p.latencyMs}ms" else "${p.name} 不可达",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = c
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // 影视仓直接使用 + 导出 TVBox .json 与 Biecuile .bcl 按钮排
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onOpenTvBoxDirectGuide,
                        colors = ButtonDefaults.buttonColors(containerColor = StatusOkGreen),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Default.LiveTv, contentDescription = null, modifier = Modifier.size(14.dp), tint = Color.White)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("在影视仓直连看", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }

                    VerticalDivider(modifier = Modifier.height(20.dp))

                    OutlinedButton(
                        onClick = onCopyTvBoxJson,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(12.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text("复制JSON", fontSize = 11.sp)
                    }
                    Button(
                        onClick = onExportTvBoxFile,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(12.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text("导出.json", fontSize = 11.sp)
                    }

                    VerticalDivider(modifier = Modifier.height(20.dp))

                    OutlinedButton(
                        onClick = onCopyBclJson,
                        enabled = okExportCount > 0,
                        border = BorderStroke(
                            1.dp,
                            if (okExportCount > 0) AccentPurple.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentPurple),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(12.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text("复制BCL", fontSize = 11.sp)
                    }
                    Button(
                        onClick = onExportBclFile,
                        enabled = okExportCount > 0,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentPurple),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(12.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text("导出.bcl", fontSize = 11.sp, color = Color.White)
                    }
                }
            }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // 2. 多源聚合搜索栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = state.searchKeyword,
                onValueChange = onKeywordChange,
                placeholder = { Text("10 源并发搜 AI漫剧 / 短剧 / 电影热剧 / 国漫...", fontSize = 12.sp) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.searchKeyword.isNotEmpty()) {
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
                enabled = !state.loadingCatalog,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp)
            ) {
                Text("搜剧", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }

        Spacer(modifier = Modifier.height(5.dp))

        // 3. 严格「上排影视源 · 下排分类分组」双层选择器（Requirement 4）
        val vodSourceOptions = remember {
            listOf(
                TierOptionItem("all", "聚合全源", isAccent = true),
                TierOptionItem(ShortDramaEngine.PROVIDER_BAOFENG, "暴风漫短剧"),
                TierOptionItem(ShortDramaEngine.PROVIDER_LIANGZI, "量子漫短剧"),
                TierOptionItem(ShortDramaEngine.PROVIDER_YAGUO, "芽果秒播"),
                TierOptionItem(ShortDramaEngine.PROVIDER_HEGUO, "河果720P"),
                TierOptionItem(ShortDramaEngine.PROVIDER_MAOGUO, "猫果秒播"),
                TierOptionItem(ShortDramaEngine.PROVIDER_FEIFAN, "非凡分集"),
                TierOptionItem(ShortDramaEngine.PROVIDER_ZY360, "360爽文"),
                TierOptionItem(ShortDramaEngine.PROVIDER_XINGGUO, "星果精选"),
                TierOptionItem(ShortDramaEngine.PROVIDER_HONGGUO, "红果片单"),
                TierOptionItem(ShortDramaEngine.PROVIDER_IKANBOT, "🤖爱看机器人")
            )
        }
        val vodCategoryOptions = remember(state.favorites.size, state.watchHistory.size) {
            listOf(
                TierOptionItem(ShortDramaEngine.CATEGORY_MANJU, "漫剧"),
                TierOptionItem(ShortDramaEngine.CATEGORY_AI, "AI漫剧"),
                TierOptionItem(ShortDramaEngine.CATEGORY_HOT, "热播短剧"),
                TierOptionItem(ShortDramaEngine.CATEGORY_FILM, "电影热剧"),
                TierOptionItem(ShortDramaEngine.CATEGORY_DONGMAN, "国产动漫"),
                TierOptionItem(ShortDramaEngine.CATEGORY_ALL, "精选推荐"),
                TierOptionItem(ShortDramaEngine.CATEGORY_FAVORITES, "⭐收藏(${state.favorites.size})"),
                TierOptionItem(ShortDramaEngine.CATEGORY_HISTORY, "🕒历史(${state.watchHistory.size})")
            )
        }
        SourceCategoryTwoTierBar(
            sourceRowTitle = "影视源",
            sourceOptions = vodSourceOptions,
            selectedSourceId = state.selectedProviderFilter,
            onSelectSource = onSelectProvider,
            categoryRowTitle = "分类",
            categoryOptions = vodCategoryOptions,
            selectedCategoryId = if (state.searchKeyword.isBlank()) state.selectedCategory else "",
            onSelectCategory = onSelectCategory,
            trailingSourceAction = if (state.selectedCategory == ShortDramaEngine.CATEGORY_HISTORY && state.watchHistory.isNotEmpty()) {
                {
                    TextButton(
                        onClick = onClearHistory,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text("清空历史", fontSize = 11.sp)
                    }
                }
            } else null
        )

        // 4. 剧集列表
        if (state.dramas.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                if (state.loadingCatalog || state.probing) {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp))
                } else {
                    val emptyHint = when (state.selectedCategory) {
                        ShortDramaEngine.CATEGORY_FAVORITES -> "尚未收藏漫剧/短剧，点击任意剧集右侧 ⭐ 即可加入追剧收藏"
                        ShortDramaEngine.CATEGORY_HISTORY -> "尚无观看记录，播放任意剧集将自动记录集数与进度"
                        else -> "暂无匹配剧集，可切换分类/引擎源或输入关键词搜索"
                    }
                    Text(
                        text = emptyHint,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(items = state.dramas, key = { it.id }) { drama ->
                    DramaCardItem(
                        drama = drama,
                        isFavorite = drama.id in favoriteIds,
                        watchRecord = watchRecordById[drama.id],
                        onToggleFavorite = { onToggleFavorite(drama) },
                        onResume = { onResumeDrama(drama) },
                        onOpenEpisodes = { onOpenDrama(drama) }
                    )
                }
            }
        }
    }

    // 5. 分集选集与一键竖屏连播浮窗（支持 30 集分组、收藏与断点续播）
    val activeDrama = state.selectedDrama
    if (activeDrama != null) {
        val isFav = activeDrama.id in favoriteIds
        val watchRec = watchRecordById[activeDrama.id]
        val groupSize = 30
        val groupCount = ((state.episodes.size + groupSize - 1) / groupSize).coerceAtLeast(1)
        var selectedGroup by remember(activeDrama.id, state.episodes.size) {
            val initIdx = if (watchRec != null) {
                val pos = state.episodes.indexOfFirst { it.index == watchRec.lastEpisodeIndex }.coerceAtLeast(0)
                (pos / groupSize).coerceIn(0, groupCount - 1)
            } else 0
            mutableIntStateOf(initIdx)
        }

        Dialog(onDismissRequest = onCloseEpisodes) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 240.dp, max = 580.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = activeDrama.title,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 16.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${activeDrama.providerName} · ${activeDrama.remark}",
                                fontSize = 11.sp,
                                color = PrimaryBlue
                            )
                        }
                        IconButton(onClick = { onToggleFavorite(activeDrama) }) {
                            Icon(
                                imageVector = if (isFav) Icons.Default.Star else Icons.Default.StarBorder,
                                contentDescription = "收藏",
                                tint = if (isFav) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                            )
                        }
                        IconButton(onClick = onCloseEpisodes) {
                            Icon(Icons.Default.Close, contentDescription = "关闭")
                        }
                    }

                    if (activeDrama.intro.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = activeDrama.intro,
                            fontSize = 11.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    if (state.loadingDetail) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(140.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    } else if (state.episodes.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(120.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("暂未获取到分集列表", fontSize = 13.sp)
                        }
                    } else {
                        val resumeEp = watchRec?.let { rec ->
                            state.episodes.firstOrNull { it.index == rec.lastEpisodeIndex }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (resumeEp != null) {
                                Button(
                                    onClick = { onPlayEpisode(activeDrama, resumeEp, watchRec.lastPositionMs) },
                                    enabled = !state.resolvingPlay,
                                    colors = ButtonDefaults.buttonColors(containerColor = StatusOkGreen),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "续播${resumeEp.title}",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = Color.White
                                    )
                                }
                            }

                            Button(
                                onClick = { onPlayEpisode(activeDrama, state.episodes.first(), 0L) },
                                enabled = !state.resolvingPlay,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (state.resolvingPlay) {
                                        "解析视频流中..."
                                    } else if (resumeEp != null) {
                                        "从第1集重播"
                                    } else {
                                        "竖屏连播全剧 (共${state.episodes.size}集)"
                                    },
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                        }

                        if (groupCount > 1) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                for (g in 0 until groupCount) {
                                    val sIdx = g * groupSize + 1
                                    val eIdx = minOf((g + 1) * groupSize, state.episodes.size)
                                    FilterChip(
                                        selected = selectedGroup == g,
                                        onClick = { selectedGroup = g },
                                        label = { Text("$sIdx-$eIdx", fontSize = 11.sp) }
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        val subStart = selectedGroup * groupSize
                        val subEnd = minOf(subStart + groupSize, state.episodes.size)
                        val visibleEps = state.episodes.subList(subStart, subEnd)

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .verticalScroll(rememberScrollState())
                        ) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                visibleEps.forEach { ep ->
                                    val isLastWatched = watchRec?.lastEpisodeIndex == ep.index
                                    OutlinedButton(
                                        onClick = { onPlayEpisode(activeDrama, ep, 0L) },
                                        enabled = !state.resolvingPlay,
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(
                                            1.dp,
                                            if (isLastWatched) StatusOkGreen else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                                        ),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                    ) {
                                        Text(
                                            text = if (isLastWatched) "▶ ${ep.title}" else ep.title,
                                            fontSize = 11.sp,
                                            fontWeight = if (isLastWatched) FontWeight.Bold else FontWeight.Normal,
                                            color = if (isLastWatched) StatusOkGreen else MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DramaCardItem(
    drama: DramaItem,
    isFavorite: Boolean,
    watchRecord: DramaWatchRecord?,
    onToggleFavorite: () -> Unit,
    onResume: () -> Unit,
    onOpenEpisodes: () -> Unit
) {
    val badgeColor = when (drama.providerId) {
        ShortDramaEngine.PROVIDER_BAOFENG, ShortDramaEngine.PROVIDER_LIANGZI -> AccentPurple
        ShortDramaEngine.PROVIDER_YAGUO, ShortDramaEngine.PROVIDER_HEGUO -> StatusOkGreen
        ShortDramaEngine.PROVIDER_MAOGUO, ShortDramaEngine.PROVIDER_FEIFAN -> PrimaryBlue
        else -> MaterialTheme.colorScheme.secondary
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenEpisodes),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(badgeColor.copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = drama.providerName,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = badgeColor
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = drama.title,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "${drama.category} · ${drama.remark}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (watchRecord != null) {
                        Text(
                            text = "· 上次看至${watchRecord.lastEpisodeTitle}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = StatusOkGreen
                        )
                    }
                }

                if (drama.intro.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = drama.intro,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                    )
                }
            }

            IconButton(
                onClick = onToggleFavorite,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                    contentDescription = "收藏",
                    tint = if (isFavorite) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                    modifier = Modifier.size(20.dp)
                )
            }

            if (watchRecord != null) {
                Button(
                    onClick = onResume,
                    colors = ButtonDefaults.buttonColors(containerColor = StatusOkGreen),
                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("续播", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
                Spacer(modifier = Modifier.width(4.dp))
            }

            Button(
                onClick = onOpenEpisodes,
                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 6.dp),
                shape = RoundedCornerShape(8.dp)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(2.dp))
                Text("选集", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
