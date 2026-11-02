package com.ysc.helper.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.material3.VerticalDivider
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
import com.ysc.helper.duanju.ShortDramaEngine
import com.ysc.helper.model.DramaEpisode
import com.ysc.helper.model.DramaHubState
import com.ysc.helper.model.DramaItem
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
    onCloseEpisodes: () -> Unit,
    onPlayEpisode: (DramaItem, DramaEpisode) -> Unit,
    onCopyTvBoxJson: () -> Unit,
    onExportTvBoxFile: () -> Unit,
    onCopyBclJson: () -> Unit,
    onExportBclFile: () -> Unit
) {
    val okExportCount = state.exportRepos.count { it.available }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(10.dp))

        // 1. 直连源健康度 + TVBox/别催了短剧仓导出卡片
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
                            text = "绿色漫剧 / 短剧双引擎（直连秒播 + 接口导出）",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        Text(
                            text = state.statusNote.ifBlank { "内置红果漫剧、芽果、猫果、星果直连源与短剧接口仓" },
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
                    Spacer(modifier = Modifier.height(8.dp))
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

                // 导出 TVBox .json 与 Biecuile .bcl 按钮排
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "导出短剧仓($okExportCount):",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryBlue
                    )
                    OutlinedButton(
                        onClick = onCopyTvBoxJson,
                        enabled = okExportCount > 0,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(12.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text("复制JSON", fontSize = 11.sp)
                    }
                    Button(
                        onClick = onExportTvBoxFile,
                        enabled = okExportCount > 0,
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

        Spacer(modifier = Modifier.height(8.dp))

        // 2. 多源聚合搜索栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = state.searchKeyword,
                onValueChange = onKeywordChange,
                placeholder = { Text("全网搜漫剧 / 短剧剧名...", fontSize = 12.sp) },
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

        Spacer(modifier = Modifier.height(4.dp))

        // 3. 频道分类与直连源切换栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(
                ShortDramaEngine.CATEGORY_MANJU,
                ShortDramaEngine.CATEGORY_HOT,
                ShortDramaEngine.CATEGORY_AI,
                ShortDramaEngine.CATEGORY_ALL
            ).forEach { cat ->
                FilterChip(
                    selected = state.searchKeyword.isBlank() && state.selectedCategory == cat,
                    onClick = { onSelectCategory(cat) },
                    label = { Text(cat, fontSize = 11.sp) }
                )
            }

            VerticalDivider(modifier = Modifier.height(20.dp))

            listOf(
                "all" to "聚合全源",
                ShortDramaEngine.PROVIDER_YAGUO to "芽果秒播",
                ShortDramaEngine.PROVIDER_MAOGUO to "猫果秒播",
                ShortDramaEngine.PROVIDER_HONGGUO to "红果漫剧",
                ShortDramaEngine.PROVIDER_XINGGUO to "星果精选"
            ).forEach { (pid, label) ->
                FilterChip(
                    selected = state.selectedProviderFilter == pid,
                    onClick = { onSelectProvider(pid) },
                    label = { Text(label, fontSize = 11.sp) }
                )
            }
        }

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
                    Text(
                        text = "暂无匹配剧集，可切换分类或输入关键词搜索",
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
                        onClick = { onOpenDrama(drama) }
                    )
                }
            }
        }
    }

    // 5. 分集选集与秒播浮窗
    val activeDrama = state.selectedDrama
    if (activeDrama != null) {
        Dialog(onDismissRequest = onCloseEpisodes) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 240.dp, max = 560.dp)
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
                        Button(
                            onClick = { onPlayEpisode(activeDrama, state.episodes.first()) },
                            enabled = !state.resolvingPlay,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (state.resolvingPlay) {
                                    "正在解析播放流..."
                                } else {
                                    "立即连播第1集（共 ${state.episodes.size} 集，支持自动连播）"
                                },
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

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
                                state.episodes.forEach { ep ->
                                    OutlinedButton(
                                        onClick = { onPlayEpisode(activeDrama, ep) },
                                        enabled = !state.resolvingPlay,
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                    ) {
                                        Text(ep.title, fontSize = 11.sp)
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
    onClick: () -> Unit
) {
    val badgeColor = when (drama.providerId) {
        ShortDramaEngine.PROVIDER_YAGUO -> StatusOkGreen
        ShortDramaEngine.PROVIDER_MAOGUO -> PrimaryBlue
        ShortDramaEngine.PROVIDER_HONGGUO -> AccentPurple
        else -> MaterialTheme.colorScheme.secondary
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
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
                Text(
                    text = "${drama.category} · ${drama.remark}",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.primary
                )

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

            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = onClick,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                shape = RoundedCornerShape(8.dp)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(2.dp))
                Text("选集播放", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
