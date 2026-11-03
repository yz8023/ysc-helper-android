package com.ysc.helper.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.ysc.helper.data.local.ScanHistoryEntity
import com.ysc.helper.ui.theme.AccentPurple
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusBadRed
import com.ysc.helper.ui.theme.StatusOkGreen
import com.ysc.helper.ui.theme.StatusWarnAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class HistoryTypeMeta(
    val recordType: String,
    val label: String,
    val color: Color
)

private val ALL_HISTORY_TYPES = listOf(
    HistoryTypeMeta(ScanHistoryEntity.TYPE_REPO, "🎬影视源", PrimaryBlue),
    HistoryTypeMeta(ScanHistoryEntity.TYPE_LIVE, "📺直播源", StatusOkGreen),
    HistoryTypeMeta(ScanHistoryEntity.TYPE_COMIC, "🎨漫画源", Color(0xFFEC4899)),
    HistoryTypeMeta(ScanHistoryEntity.TYPE_NOVEL, "📚小说源", AccentPurple),
    HistoryTypeMeta(ScanHistoryEntity.TYPE_MUSIC, "🎵音乐源", Color(0xFF0EA5E9)),
    HistoryTypeMeta(ScanHistoryEntity.TYPE_AUDIOBOOK, "🎧听书源", Color(0xFFF59E0B)),
    HistoryTypeMeta(ScanHistoryEntity.TYPE_DANMU, "💬云弹幕", Color(0xFF14B8A6))
)

/**
 * V5.1 全品类完整扫描历史中心（Requirement 3）：
 * 1. 完整归档并展示全部 7 类扫描结果（影视源 / 直播源 / 漫画源 / 小说源 / 音乐源 / 听书源 / 云弹幕，最多保留 80 份 GZIP 快照）；
 * 2. 支持点击「完整结果」在当前页直接展开搜索全部扫描出的源 URL 与测速明细；
 * 3. 支持点击「恢复应用」一键将完整结果恢复至「源中心」并同步挂载至「书漫阁」多源搜索！
 */
@Composable
fun HistoryScreen(
    historyItems: List<ScanHistoryEntity>,
    loadSnapshotItems: suspend (ScanHistoryEntity) -> List<Triple<String, String, Boolean>>,
    onCopyText: (String) -> Unit,
    onRestore: (ScanHistoryEntity) -> Unit,
    onDelete: (Long) -> Unit,
    onClearAll: () -> Unit,
    onExportScanBackup: () -> Unit = {},
    onImportScanBackupMerge: () -> Unit = {},
    onImportScanBackupReplace: () -> Unit = {}
) {
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()) }
    var selectedTypeFilter by rememberSaveable { mutableStateOf("ALL") }
    var inspectingEntity by remember { mutableStateOf<ScanHistoryEntity?>(null) }

    val filteredHistory = remember(historyItems, selectedTypeFilter) {
        if (selectedTypeFilter == "ALL") historyItems
        else historyItems.filter { it.recordType == selectedTypeFilter }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // V5.3 全量扫描数据备份与还原控制台（即使新装机 0 历史记录亦可直接一键导入还原！）
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp)
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    text = "💾 扫描数据全量备份与还原（含全 7 类源快照 + 自定义源 + 收藏进度）",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = PrimaryBlue
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = "换机或重装前导出单个 .json 备份包，导入后即刻自动挂载至「源中心 / 视听馆 / 书漫阁」无需重扫",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Button(
                        onClick = onExportScanBackup,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("备份导出", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = onImportScanBackupMerge,
                        colors = ButtonDefaults.buttonColors(containerColor = StatusOkGreen),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(14.dp), tint = Color.White)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("合并还原", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                    OutlinedButton(
                        onClick = onImportScanBackupReplace,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(3.dp))
                        Text("覆盖还原", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        if (historyItems.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "暂无本机历史归档记录\n• 若已有备份包，可点击上方「合并还原 / 覆盖还原」秒级恢复全部扫描源\n• 或在「源中心」完成任一分类抓取后自动归档（最多保留 80 份快照）",
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    lineHeight = 20.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.58f)
                )
            }
            return@Column
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "全品类完整扫描历史：共 ${historyItems.size} 份快照",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
            )
            TextButton(onClick = onClearAll) {
                Text("清空全部", fontSize = 12.sp, color = StatusBadRed)
            }
        }

        // 7 大扫描类型独立筛选栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 2.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = selectedTypeFilter == "ALL",
                onClick = { selectedTypeFilter = "ALL" },
                label = { Text("全部(${historyItems.size})", fontSize = 11.sp) }
            )
            ALL_HISTORY_TYPES.forEach { meta ->
                val cnt = historyItems.count { it.recordType == meta.recordType }
                FilterChip(
                    selected = selectedTypeFilter == meta.recordType,
                    onClick = { selectedTypeFilter = meta.recordType },
                    label = { Text("${meta.label}($cnt)", fontSize = 11.sp) }
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(items = filteredHistory, key = { it.id }) { item ->
                val meta = ALL_HISTORY_TYPES.firstOrNull { it.recordType == item.recordType }
                    ?: HistoryTypeMeta(item.recordType, item.recordType, PrimaryBlue)
                val accentColor = meta.color

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { inspectingEntity = item },
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .width(4.dp)
                                .fillMaxHeight()
                                .background(accentColor)
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = accentColor.copy(alpha = 0.14f)
                                    ) {
                                        Text(
                                            text = meta.label,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = accentColor,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }

                                    if (item.cancelled) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = StatusWarnAmber.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = "部分结果",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = StatusWarnAmber,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = dateFormat.format(Date(item.timestamp)),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                }

                                TextButton(
                                    onClick = { onDelete(item.id) },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                ) {
                                    Text("删除", fontSize = 11.5.sp, color = StatusBadRed)
                                }
                            }

                            Spacer(modifier = Modifier.height(4.dp))

                            val summaryText = when (item.recordType) {
                                ScanHistoryEntity.TYPE_LIVE ->
                                    "实测 ${item.totalNodesScanned} 频道 · 可用 ${item.availableTotal} · 央视 ${item.cctvAvailable} · 列表 ${item.listsOk}/${item.listsTotal} · ${item.durationMs / 1000}s"
                                ScanHistoryEntity.TYPE_COMIC ->
                                    "发现 ${item.topLevelTotal} 条 · 测速 ${item.totalNodesScanned} 条 · 可用 ${item.availableTotal} (异次元 ${item.availableSingles} / 阅读 ${item.availableMultis}) · ${item.durationMs / 1000}s"
                                ScanHistoryEntity.TYPE_NOVEL ->
                                    "发现 ${item.topLevelTotal} 条 · 测速 ${item.totalNodesScanned} 条 · 可用 ${item.availableTotal} (常规 ${item.availableSingles} / 🔞成人专组 ${item.availableMultis}) · ${item.durationMs / 1000}s"
                                ScanHistoryEntity.TYPE_MUSIC, ScanHistoryEntity.TYPE_AUDIOBOOK ->
                                    "共扫描 ${item.totalNodesScanned} 路音源 · 在线可用 ${item.availableTotal} 路 · 平均延迟 ${item.avgLatencyMs ?: 0}ms"
                                ScanHistoryEntity.TYPE_DANMU ->
                                    "共探测 ${item.totalNodesScanned} 路云弹幕 · 在线可用 ${item.availableTotal} 路 · 平均延迟 ${item.avgLatencyMs ?: 0}ms"
                                else ->
                                    "共 ${item.totalNodesScanned} 节点 · 可用 ${item.availableTotal} · 多仓 ${item.availableMultis} · 导出单仓 ${item.exportableUniqueCount} · ${item.durationMs / 1000}s"
                            }

                            Text(
                                text = summaryText,
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
                            )

                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = { inspectingEntity = item },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text("查看完整结果 (${item.totalNodesScanned})", fontSize = 11.5.sp)
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Button(
                                    onClick = { onRestore(item) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                                ) {
                                    Text("恢复并跳转使用", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // 完整扫描结果明细查看弹窗（无需离开历史页即可检索、复制任意单条结果！）
    val target = inspectingEntity
    if (target != null) {
        val loadedItems by produceState<Pair<List<Triple<String, String, Boolean>>, Boolean>>(
            initialValue = emptyList<Triple<String, String, Boolean>>() to true,
            key1 = target.id
        ) {
            value = emptyList<Triple<String, String, Boolean>>() to true
            val list = runCatching { loadSnapshotItems(target) }.getOrDefault(emptyList())
            value = list to false
        }
        val (allRows, loading) = loadedItems
        var detailKeyword by remember { mutableStateOf("") }
        var detailOnlyOk by remember { mutableStateOf(true) }

        val visibleRows = remember(allRows, detailKeyword, detailOnlyOk) {
            val q = detailKeyword.trim().lowercase(Locale.ROOT)
            allRows.filter { (title, urlLat, ok) ->
                (!detailOnlyOk || ok) &&
                    (q.isEmpty() || "$title $urlLat".lowercase(Locale.ROOT).contains(q))
            }
        }

        Dialog(onDismissRequest = { inspectingEntity = null }) {
            Card(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 580.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    val meta = ALL_HISTORY_TYPES.firstOrNull { it.recordType == target.recordType }
                    Text(
                        text = "${meta?.label ?: "扫描"} 完整结果明细（共 ${allRows.size} 条）",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = "扫描时间：${dateFormat.format(Date(target.timestamp))} · 当前展示 ${visibleRows.size} 条",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = detailKeyword,
                            onValueChange = { detailKeyword = it },
                            placeholder = { Text("搜索名称 / 分组 / URL...", fontSize = 11.5.sp) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = detailOnlyOk,
                            onClick = { detailOnlyOk = !detailOnlyOk },
                            label = { Text("仅可用", fontSize = 11.sp) }
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    if (loading) {
                        Box(modifier = Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    } else {
                        LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                            items(visibleRows) { (title, urlLat, ok) ->
                                val rawUrl = urlLat.substringBeforeLast(" (")
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onCopyText(rawUrl) }
                                        .padding(vertical = 7.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = title,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 12.5.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = if (ok) "可用" else "不可达",
                                                fontSize = 10.sp,
                                                color = if (ok) StatusOkGreen else StatusBadRed,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        Text(
                                            text = urlLat,
                                            fontSize = 10.5.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(onClick = { onCopyText(rawUrl) }, modifier = Modifier.size(30.dp)) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = "复制", modifier = Modifier.size(15.dp))
                                    }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { inspectingEntity = null }) { Text("关闭") }
                        Spacer(modifier = Modifier.width(6.dp))
                        Button(
                            onClick = {
                                val entityToRestore = target
                                inspectingEntity = null
                                onRestore(entityToRestore)
                            }
                        ) {
                            Text("恢复到源中心 & 书漫阁")
                        }
                    }
                }
            }
        }
    }
}
