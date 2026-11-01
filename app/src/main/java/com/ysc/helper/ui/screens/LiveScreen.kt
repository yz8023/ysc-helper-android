package com.ysc.helper.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ysc.helper.model.LiveChannelGroup
import com.ysc.helper.model.LiveChannelItem
import com.ysc.helper.model.LiveProbeMode
import com.ysc.helper.model.LiveScanSnapshot
import com.ysc.helper.model.ProbeSettings
import com.ysc.helper.model.ScanProgress
import com.ysc.helper.model.ScanStage
import com.ysc.helper.ui.theme.AccentPurple
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusBadRed
import com.ysc.helper.ui.theme.StatusOkGreen
import com.ysc.helper.ui.theme.StatusWarnAmber
import java.util.Locale

private sealed interface LiveRowEntry {
    val key: String

    data class GroupHeader(
        val group: LiveChannelGroup,
        val visibleItems: List<LiveChannelItem>,
        val isExpanded: Boolean,
        val allChecked: Boolean,
        val isBestActive: Boolean
    ) : LiveRowEntry {
        override val key: String = "grp_${group.name}"
    }

    data class ChannelRow(
        val groupName: String,
        val item: LiveChannelItem,
        val isChecked: Boolean
    ) : LiveRowEntry {
        override val key: String = "ch_${item.id}"
    }
}

@Composable
fun LiveScreen(
    isLiveRunning: Boolean,
    isVodRunning: Boolean,
    liveProgress: ScanProgress,
    settings: ProbeSettings,
    snapshot: LiveScanSnapshot?,
    expandedGroups: Set<String>,
    selectedUrls: Set<String>,
    bestActiveGroups: Set<String>,
    keyword: String,
    onlyAvailable: Boolean,
    onStartLiveScan: () -> Unit,
    onCancelLiveScan: () -> Unit,
    onUpdateSettings: (ProbeSettings) -> Unit,
    onKeywordChange: (String) -> Unit,
    onToggleOnlyAvailable: () -> Unit,
    onToggleGroupExpand: (String) -> Unit,
    onExpandOrCollapseAll: (Boolean) -> Unit,
    onToggleChannelSelected: (groupName: String, url: String) -> Unit,
    onToggleGroupSelectAll: (group: LiveChannelGroup, selectAll: Boolean) -> Unit,
    onToggleGroupSelectBest: (group: LiveChannelGroup) -> Unit,
    onSelectBestAllGroups: () -> Unit,
    onClearSelection: () -> Unit,
    onExportM3uFile: () -> Unit,
    onCopyM3uText: () -> Unit,
    onCopyTxtText: () -> Unit,
    onPlayChannel: (LiveChannelItem) -> Unit,
    onCopyStreamUrl: (String) -> Unit
) {
    val q = keyword.trim().lowercase(Locale.ROOT)

    // 虚拟化展开行构建：保证数百个直播频道在低端电视盒与手机上依然 60fps 丝滑滚动
    val flattenedEntries = remember(snapshot, expandedGroups, selectedUrls, bestActiveGroups, q, onlyAvailable) {
        if (snapshot == null) return@remember emptyList<LiveRowEntry>()
        val list = ArrayList<LiveRowEntry>()
        for (grp in snapshot.groups) {
            val filteredItems = grp.items.filter { ch ->
                if (onlyAvailable && !ch.ok) return@filter false
                if (q.isNotEmpty()) {
                    val hay = "${ch.name} ${ch.canonicalKey} ${ch.quality} ${grp.name}".lowercase(Locale.ROOT)
                    if (!hay.contains(q)) return@filter false
                }
                true
            }
            if (filteredItems.isEmpty() && (q.isNotEmpty() || onlyAvailable)) continue

            val okUrls = grp.items.filter { it.ok && it.url.isNotBlank() }.map { it.url }
            val checkTargets = okUrls.ifEmpty { grp.items.map { it.url } }
            val allChecked = checkTargets.isNotEmpty() && checkTargets.all { it in selectedUrls }
            val isExpanded = grp.name in expandedGroups || q.isNotEmpty()

            list.add(
                LiveRowEntry.GroupHeader(
                    group = grp,
                    visibleItems = filteredItems,
                    isExpanded = isExpanded,
                    allChecked = allChecked,
                    isBestActive = grp.name in bestActiveGroups
                )
            )
            if (isExpanded) {
                for (ch in filteredItems) {
                    list.add(
                        LiveRowEntry.ChannelRow(
                            groupName = grp.name,
                            item = ch,
                            isChecked = ch.url in selectedUrls
                        )
                    )
                }
            }
        }
        list
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // 主滚动区
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // 1. 顶部直播源抓取控制卡片
            item(key = "live_top_control") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        if (!isLiveRunning) {
                            Button(
                                onClick = onStartLiveScan,
                                enabled = !isVodRunning,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.LiveTv, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("抓取最新直播源（M3U / TXT 真流实测）", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            }
                        } else {
                            Button(
                                onClick = onCancelLiveScan,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = StatusBadRed)
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("停止抓取（保留已测频道）", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            }
                        }

                        if (isLiveRunning || (liveProgress.stage != ScanStage.IDLE && snapshot == null)) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${liveProgress.stage.title}" +
                                        if (liveProgress.total > 0) " (${liveProgress.completed}/${liveProgress.total})" else "",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "${liveProgress.percent}% · ${liveProgress.elapsedMs / 1000}s",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                                )
                            }
                            if (liveProgress.currentUrl.isNotBlank()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = liveProgress.currentUrl,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            LinearProgressIndicator(
                                progress = { liveProgress.fraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp),
                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LiveProbeMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = settings.liveProbeMode == mode,
                                    onClick = { onUpdateSettings(settings.copy(liveProbeMode = mode)) },
                                    label = { Text(mode.label, fontSize = 11.sp) },
                                    enabled = !isLiveRunning
                                )
                            }
                            FilterChip(
                                selected = settings.skipUnreachableIpv6,
                                onClick = {
                                    onUpdateSettings(settings.copy(skipUnreachableIpv6 = !settings.skipUnreachableIpv6))
                                },
                                label = { Text("无IPv6时快跳", fontSize = 11.sp) },
                                enabled = !isLiveRunning
                            )
                        }

                        Spacer(modifier = Modifier.height(4.dp))
                        val liveThreads = (settings.maxConcurrency * 2).coerceIn(16, 64)
                        Text(
                            text = "当前并发：$liveThreads 路真流流水线（${settings.liveProbeMode.desc}），点右侧「▶」可直接内嵌试播换源。",
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    }
                }
            }

            if (snapshot == null || snapshot.groups.isEmpty()) {
                item(key = "live_empty_hint") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "尚未抓取直播源，点击上方按钮开始多线程实测",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                        )
                    }
                }
            } else {
                // 2. V3.0 三宫格统计卡片（可用频道 / 分组 / 央视可用）
                item(key = "live_summary_cards") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LiveStatCard(
                            value = "${snapshot.availableCount}",
                            label = "可用频道",
                            highlightColor = StatusOkGreen,
                            modifier = Modifier.weight(1f)
                        )
                        LiveStatCard(
                            value = "${snapshot.groups.size}",
                            label = "分组",
                            modifier = Modifier.weight(1f)
                        )
                        LiveStatCard(
                            value = "${snapshot.cctvAvailableCount}",
                            label = "央视可用",
                            highlightColor = PrimaryBlue,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // 3. 源状态统计 + 一键全优选 + 全部展开/收起
                item(key = "live_toolbar") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val incNote = if (snapshot.incompleteCount > 0) " · ${snapshot.incompleteCount} 未测" else ""
                            val skipNote = if (snapshot.skippedSmartCount > 0) " · 智跳 ${snapshot.skippedSmartCount}" else ""
                            Text(
                                text = "实测 ${snapshot.probedCount} 条 · 源 ${snapshot.listsOk}/${snapshot.listsTotal}$skipNote$incNote",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = onSelectBestAllGroups,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("全组优选", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            val allOpen = expandedGroups.size >= snapshot.groups.size
                            TextButton(
                                onClick = { onExpandOrCollapseAll(!allOpen) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(if (allOpen) "全部收起" else "全部展开", fontSize = 11.sp)
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = keyword,
                                onValueChange = onKeywordChange,
                                placeholder = { Text("搜索频道 (如 CCTV-5 / 卫视 / 4K)...", fontSize = 12.sp) },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                trailingIcon = {
                                    if (keyword.isNotEmpty()) {
                                        IconButton(onClick = { onKeywordChange("") }) {
                                            Icon(Icons.Default.Clear, contentDescription = "清空", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = onlyAvailable,
                                onClick = onToggleOnlyAvailable,
                                label = { Text("仅可用", fontSize = 11.sp) }
                            )
                        }
                    }
                }

                // 4. 分组折叠头与频道明细行
                items(
                    items = flattenedEntries,
                    key = { it.key }
                ) { entry ->
                    when (entry) {
                        is LiveRowEntry.GroupHeader -> LiveGroupHeaderCard(
                            header = entry,
                            onToggleExpand = { onToggleGroupExpand(entry.group.name) },
                            onToggleSelectAll = { checked -> onToggleGroupSelectAll(entry.group, checked) },
                            onToggleSelectBest = { onToggleGroupSelectBest(entry.group) }
                        )

                        is LiveRowEntry.ChannelRow -> LiveChannelItemRow(
                            row = entry,
                            onToggleCheck = { onToggleChannelSelected(entry.groupName, entry.item.url) },
                            onPlay = { onPlayChannel(entry.item) },
                            onCopyUrl = { onCopyStreamUrl(entry.item.url) }
                        )
                    }
                }
            }
        }

        // 5. V3.0 底部常驻已选计数与导出操作栏（对应原版 .live-bar）
        if (snapshot != null && snapshot.groups.isNotEmpty()) {
            Surface(
                tonalElevation = 4.dp,
                shadowElevation = 6.dp,
                color = MaterialTheme.colorScheme.surface
            ) {
                Column {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "已选 ",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                        )
                        Text(
                            text = "${selectedUrls.size}",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = PrimaryBlue
                        )
                        Text(
                            text = " 条",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                        )

                        if (selectedUrls.isNotEmpty()) {
                            TextButton(
                                onClick = onClearSelection,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                            ) {
                                Text("清空", fontSize = 11.sp)
                            }
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        OutlinedButton(
                            onClick = onCopyTxtText,
                            enabled = selectedUrls.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp)
                        ) {
                            Text("复制TXT", fontSize = 11.sp)
                        }

                        Spacer(modifier = Modifier.width(6.dp))

                        OutlinedButton(
                            onClick = onCopyM3uText,
                            enabled = selectedUrls.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(13.dp))
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("M3U", fontSize = 11.sp)
                        }

                        Spacer(modifier = Modifier.width(6.dp))

                        Button(
                            onClick = onExportM3uFile,
                            enabled = selectedUrls.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("导出 M3U", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveGroupHeaderCard(
    header: LiveRowEntry.GroupHeader,
    onToggleExpand: () -> Unit,
    onToggleSelectAll: (Boolean) -> Unit,
    onToggleSelectBest: () -> Unit
) {
    val grp = header.group
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggleExpand() },
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = header.allChecked,
                onCheckedChange = { onToggleSelectAll(it) },
                modifier = Modifier.size(32.dp)
            )

            Spacer(modifier = Modifier.width(4.dp))

            // V3.0 核心交互按钮：「选择最优」(toggleBest)
            Surface(
                onClick = onToggleSelectBest,
                shape = RoundedCornerShape(999.dp),
                color = if (header.isBestActive) PrimaryBlue else MaterialTheme.colorScheme.surfaceVariant,
                border = if (header.isBestActive) null else BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                )
            ) {
                Text(
                    text = "选择最优",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (header.isBestActive) Color.White else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Text(
                text = grp.name,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            Text(
                text = "${grp.okCount}/${grp.items.size} 可用",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (grp.okCount > 0) StatusOkGreen else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
            )

            Spacer(modifier = Modifier.width(4.dp))

            Icon(
                imageVector = if (header.isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun LiveChannelItemRow(
    row: LiveRowEntry.ChannelRow,
    onToggleCheck: () -> Unit,
    onPlay: () -> Unit,
    onCopyUrl: () -> Unit
) {
    val item = row.item
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 10.dp)
            .alpha(if (item.ok) 1f else 0.55f)
            .clickable { onToggleCheck() },
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = row.isChecked,
                onCheckedChange = { onToggleCheck() },
                modifier = Modifier.size(28.dp)
            )

            Spacer(modifier = Modifier.width(6.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = item.name,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (item.ok && item.quality.isNotBlank()) {
                        Spacer(modifier = Modifier.width(6.dp))
                        val qColor = when (item.quality) {
                            "4K" -> AccentPurple
                            "1080P" -> StatusOkGreen
                            "720P" -> PrimaryBlue
                            else -> Color(0xFF0D9488)
                        }
                        Box(
                            modifier = Modifier
                                .background(qColor.copy(alpha = 0.14f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = item.quality,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = qColor
                            )
                        }
                    }
                }

                Text(
                    text = item.url,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            if (item.ok) {
                Column(horizontalAlignment = Alignment.End) {
                    if (item.bitrateKbps > 0) {
                        Text(
                            text = "${item.bitrateKbps}Kbps",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = PrimaryBlue
                        )
                    }
                    if (item.ttfbMs > 0) {
                        val msColor = when {
                            item.ttfbMs < 800 -> StatusOkGreen
                            item.ttfbMs < 2000 -> StatusWarnAmber
                            else -> StatusBadRed
                        }
                        Text(
                            text = "${item.ttfbMs}ms",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = msColor
                        )
                    }
                }
            } else {
                Text(
                    text = item.note.ifBlank { "不可用" },
                    fontSize = 11.sp,
                    color = StatusBadRed,
                    maxLines = 1
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            if (item.ok) {
                Surface(
                    onClick = onPlay,
                    shape = RoundedCornerShape(6.dp),
                    color = PrimaryBlue
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "试播",
                            tint = Color.White,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "播放",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White
                        )
                    }
                }
                Spacer(modifier = Modifier.width(4.dp))
            }

            Surface(
                onClick = onCopyUrl,
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Text(
                    text = "复制",
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun LiveStatCard(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    highlightColor: Color? = null
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 18.sp,
                color = highlightColor ?: MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = label,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
            )
        }
    }
}
