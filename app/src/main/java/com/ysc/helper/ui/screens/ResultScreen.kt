package com.ysc.helper.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UnfoldLess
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ysc.helper.model.FilterState
import com.ysc.helper.model.LocalPackProgress
import com.ysc.helper.model.RepoKind
import com.ysc.helper.model.ScanStatistics
import com.ysc.helper.model.SpeedGrade
import com.ysc.helper.ui.components.RepoTreeCard
import com.ysc.helper.ui.theme.AccentPurple
import com.ysc.helper.ui.theme.StatusOkGreen
import com.ysc.helper.viewmodel.FilteredTreeData
import com.ysc.helper.viewmodel.VodTreeFilter

@Composable
fun ResultScreen(
    statistics: ScanStatistics,
    filteredTree: FilteredTreeData,
    filterState: FilterState,
    expandedNodeIds: Set<String>,
    localPackProgress: LocalPackProgress,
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
    onCopyClanUri: () -> Unit,
    onCopySingleUrl: (String) -> Unit,
    collapseUpperControls: Boolean = false
) {
    // 严格以用户控制的 expandedNodeIds 作为唯一展开状态数据源
    val flattenedVisibleNodes = remember(filteredTree.visibleRoots, expandedNodeIds) {
        VodTreeFilter.flattenVisibleNodes(filteredTree.visibleRoots, expandedNodeIds)
    }

    val totalExpandableCount = filteredTree.expandableMultiIds.size
    val activeExpandedCount = remember(filteredTree.expandableMultiIds, expandedNodeIds) {
        filteredTree.expandableMultiIds.count { it in expandedNodeIds }
    }
    val canExport = statistics.exportableUniqueCount > 0

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        AnimatedVisibility(visible = !collapseUpperControls) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Spacer(modifier = Modifier.height(6.dp))

                // 1. 统计摘要卡片组
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SummaryStatCard(
                        label = "扫描总节点",
                        value = "${statistics.totalNodesScanned}",
                        modifier = Modifier.weight(1f)
                    )
                    SummaryStatCard(
                        label = "去重可用单仓",
                        value = "${statistics.exportableUniqueCount}",
                        highlightColor = StatusOkGreen,
                        modifier = Modifier.weight(1f)
                    )
                    SummaryStatCard(
                        label = "有效多仓",
                        value = "${statistics.availableMultis}",
                        modifier = Modifier.weight(1f)
                    )
                    SummaryStatCard(
                        label = "平均延迟",
                        value = statistics.avgLatencyMs?.let { "${it}ms" } ?: "-",
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                // 2. 搜索框
                OutlinedTextField(
                    value = filterState.keyword,
                    onValueChange = onKeywordChange,
                    placeholder = { Text("搜索线路名称或接口 URL...", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (filterState.keyword.isNotEmpty()) {
                            IconButton(onClick = { onKeywordChange("") }) {
                                Icon(Icons.Default.Clear, contentDescription = "清空")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        // 3. 筛选标签栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = filterState.availableOnly == true,
                onClick = {
                    onAvailFilterChange(if (filterState.availableOnly == true) null else true)
                },
                label = { Text("仅看可用", fontSize = 11.sp) }
            )
            FilterChip(
                selected = filterState.kind == RepoKind.SINGLE,
                onClick = {
                    onKindFilterChange(if (filterState.kind == RepoKind.SINGLE) null else RepoKind.SINGLE)
                },
                label = { Text("单线路", fontSize = 11.sp) }
            )
            FilterChip(
                selected = filterState.kind?.isMulti == true,
                onClick = {
                    onKindFilterChange(
                        if (filterState.kind?.isMulti == true) null else RepoKind.MULTI_STOREHOUSE
                    )
                },
                label = { Text("多仓", fontSize = 11.sp) }
            )
            FilterChip(
                selected = filterState.speedGrade == SpeedGrade.FAST,
                onClick = {
                    onSpeedFilterChange(
                        if (filterState.speedGrade == SpeedGrade.FAST) null else SpeedGrade.FAST
                    )
                },
                label = { Text("极速(<500ms)", fontSize = 11.sp) }
            )
        }

        // 4A. 多仓树展开与收起控制栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (totalExpandableCount > 0) {
                    "匹配 ${filteredTree.matchedNodeCount} 条 · 多仓已展开 $activeExpandedCount/$totalExpandableCount"
                } else {
                    "匹配 ${filteredTree.matchedNodeCount} 条"
                },
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
            )
            Spacer(modifier = Modifier.weight(1f))
            TextButton(
                onClick = { onExpandOrCollapseAll(true) },
                enabled = totalExpandableCount > 0 && activeExpandedCount < totalExpandableCount,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Icon(Icons.Default.UnfoldMore, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(2.dp))
                Text("全部展开", fontSize = 11.sp)
            }
            TextButton(
                onClick = { onExpandOrCollapseAll(false) },
                enabled = activeExpandedCount > 0,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Icon(Icons.Default.UnfoldLess, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(2.dp))
                Text("全部收起", fontSize = 11.sp)
            }
        }

        // 4B. 双生态一键复制与文件导出栏（上滑时自动收拢，下滑恢复显示）
        AnimatedVisibility(visible = !collapseUpperControls) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "影视仓:",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                OutlinedButton(
                    onClick = onCopyConfigJson,
                    enabled = canExport,
                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("复制JSON", fontSize = 11.sp)
                }
                Button(
                    onClick = onExportSaveFile,
                    enabled = canExport,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("导出.json", fontSize = 11.sp)
                }

                VerticalDivider(
                    modifier = Modifier
                        .height(22.dp)
                        .padding(horizontal = 2.dp)
                )

                Text(
                    text = "Biecuile:",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = AccentPurple
                )
                OutlinedButton(
                    onClick = onCopyBclConfig,
                    enabled = canExport,
                    border = BorderStroke(
                        1.dp,
                        if (canExport) AccentPurple.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentPurple),
                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("复制BCL", fontSize = 11.sp)
                }
                Button(
                    onClick = onExportSaveBclFile,
                    enabled = canExport,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentPurple),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("导出.bcl", fontSize = 11.sp, color = Color.White)
                }

                VerticalDivider(
                    modifier = Modifier
                        .height(22.dp)
                        .padding(horizontal = 2.dp)
                )

                Text(
                    text = "离线本地包:",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = StatusOkGreen
                )
                Button(
                    onClick = onExportLocalPackZip,
                    enabled = canExport && !localPackProgress.running,
                    colors = ButtonDefaults.buttonColors(containerColor = StatusOkGreen),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.FolderZip, contentDescription = null, modifier = Modifier.size(13.dp), tint = Color.White)
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = if (localPackProgress.running) "正在打包..." else "打包离线ZIP",
                        fontSize = 11.sp,
                        color = Color.White
                    )
                }
                OutlinedButton(
                    onClick = onCopyClanUri,
                    border = BorderStroke(1.dp, StatusOkGreen.copy(alpha = 0.65f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusOkGreen),
                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("复制clan://", fontSize = 11.sp)
                }
            }
        }

        if (localPackProgress.running || localPackProgress.lastSummary.isNotBlank()) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                shape = RoundedCornerShape(10.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    if (localPackProgress.running) {
                        val frac = if (localPackProgress.total > 0) {
                            (localPackProgress.completed.toFloat() / localPackProgress.total.toFloat()).coerceIn(0f, 1f)
                        } else 0f
                        LinearProgressIndicator(
                            progress = { frac },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "${localPackProgress.completed}/${localPackProgress.total} · ${localPackProgress.stageText}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Text(
                            text = "📦 ${localPackProgress.lastSummary} · 解压至 /sdcard/TVBox/ 填 clan://localhost/TVBox/duo.json",
                            fontSize = 11.sp,
                            color = StatusOkGreen
                        )
                    }
                }
            }
        }

        // 5. 虚拟化树形列表
        if (flattenedVisibleNodes.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (statistics.totalNodesScanned == 0) {
                        "尚无检测结果，请前往「任务」页启动多线程搜寻验证"
                    } else {
                        "当前筛选条件下无匹配线路"
                    },
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(
                    items = flattenedVisibleNodes,
                    key = { it.id }
                ) { node ->
                    RepoTreeCard(
                        node = node,
                        isExpanded = node.id in expandedNodeIds,
                        onToggleExpand = onToggleNodeExpand,
                        onCopyUrl = onCopySingleUrl
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryStatCard(
    label: String,
    value: String,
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
                fontSize = 17.sp,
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
