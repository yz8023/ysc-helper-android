package com.ysc.helper.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ysc.helper.model.ComicScanSnapshot
import com.ysc.helper.model.ComicSourceItem
import com.ysc.helper.model.ComicSourceOrigin
import com.ysc.helper.model.ScanProgress
import com.ysc.helper.ui.theme.AccentPurple
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusBadRed
import com.ysc.helper.ui.theme.StatusOkGreen
import java.util.Locale

@Composable
fun ComicScreen(
    isRunning: Boolean,
    isOtherBusy: Boolean,
    progress: ScanProgress,
    snapshot: ComicScanSnapshot?,
    keyword: String,
    originFilter: ComicSourceOrigin?,
    onlyAvailable: Boolean,
    onStartScan: () -> Unit,
    onCancelScan: () -> Unit,
    onKeywordChange: (String) -> Unit,
    onOriginFilterChange: (ComicSourceOrigin?) -> Unit,
    onToggleOnlyAvailable: () -> Unit,
    onCopyYiciyuanJson: () -> Unit,
    onExportYiciyuanFile: () -> Unit,
    onCopyLegadoJson: () -> Unit,
    onExportLegadoFile: () -> Unit,
    onCopyText: (String) -> Unit,
    collapseUpperControls: Boolean = false
) {
    val allItems = snapshot?.items.orEmpty()
    val yiciOkCount = remember(allItems) {
        allItems.count { it.available && it.origin == ComicSourceOrigin.YICIYUAN }
    }
    val legadoOkCount = remember(allItems) {
        allItems.count { it.available && it.origin == ComicSourceOrigin.LEGADO }
    }

    val visibleItems = remember(allItems, keyword, originFilter, onlyAvailable) {
        val q = keyword.trim().lowercase(Locale.ROOT)
        allItems.filter { item ->
            if (onlyAvailable && !item.available) return@filter false
            if (originFilter != null && item.origin != originFilter) return@filter false
            if (q.isNotEmpty()) {
                val hay = "${item.name} ${item.group} ${item.url}".lowercase(Locale.ROOT)
                if (!hay.contains(q)) return@filter false
            }
            true
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        AnimatedVisibility(visible = !collapseUpperControls) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Spacer(modifier = Modifier.height(6.dp))

                // 1. 顶部操作与实时进度面板
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "双格式漫画图源多线程抓取验证",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                        Text(
                            text = "自动解码 eNr(Zlib)/Gzip/JSON · 过滤不良源 · 同时支持异次元与开源阅读",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    if (isRunning) {
                        Button(
                            onClick = onCancelScan,
                            colors = ButtonDefaults.buttonColors(containerColor = StatusBadRed),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("停止", fontSize = 12.sp)
                        }
                    } else {
                        Button(
                            onClick = onStartScan,
                            enabled = !isOtherBusy,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.AutoStories, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("抓取测速", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                if (isRunning) {
                    Spacer(modifier = Modifier.height(10.dp))
                    val frac = if (progress.total > 0) {
                        (progress.completed.toFloat() / progress.total.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    LinearProgressIndicator(
                        progress = { frac },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${progress.completed}/${progress.total} · ${progress.currentUrl}",
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                if (snapshot != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        ComicStatPill("发现总计", "${snapshot.totalDiscovered}", MaterialTheme.colorScheme.onSurface)
                        ComicStatPill("异次元可用", "$yiciOkCount", PrimaryBlue)
                        ComicStatPill("开源阅读可用", "$legadoOkCount", AccentPurple)
                        ComicStatPill("净化拦截", "${snapshot.filteredAdultCount}", StatusOkGreen)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // 2. 双生态一键复制与导出栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "异次元:",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = PrimaryBlue
            )
            OutlinedButton(
                onClick = onCopyYiciyuanJson,
                enabled = yiciOkCount > 0,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(13.dp))
                Spacer(modifier = Modifier.width(3.dp))
                Text("复制($yiciOkCount)", fontSize = 11.sp)
            }
            Button(
                onClick = onExportYiciyuanFile,
                enabled = yiciOkCount > 0,
                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp)
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(13.dp))
                Spacer(modifier = Modifier.width(3.dp))
                Text("导出.json", fontSize = 11.sp)
            }

            VerticalDivider(modifier = Modifier.height(22.dp))

            Text(
                text = "开源阅读:",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = AccentPurple
            )
            OutlinedButton(
                onClick = onCopyLegadoJson,
                enabled = legadoOkCount > 0,
                border = BorderStroke(
                    1.dp,
                    if (legadoOkCount > 0) AccentPurple.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                ),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentPurple),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(13.dp))
                Spacer(modifier = Modifier.width(3.dp))
                Text("复制($legadoOkCount)", fontSize = 11.sp)
            }
            Button(
                onClick = onExportLegadoFile,
                enabled = legadoOkCount > 0,
                colors = ButtonDefaults.buttonColors(containerColor = AccentPurple),
                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp)
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(13.dp))
                Spacer(modifier = Modifier.width(3.dp))
                Text("导出.json", fontSize = 11.sp, color = Color.White)
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // 3. 搜索与格式筛选栏
        OutlinedTextField(
            value = keyword,
            onValueChange = onKeywordChange,
            placeholder = { Text("搜索漫画图源名称或站点域名...", fontSize = 12.sp) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (keyword.isNotEmpty()) {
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

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = onlyAvailable,
                onClick = onToggleOnlyAvailable,
                label = { Text("仅看可用", fontSize = 11.sp) }
            )
            FilterChip(
                selected = originFilter == null,
                onClick = { onOriginFilterChange(null) },
                label = { Text("全部格式", fontSize = 11.sp) }
            )
            FilterChip(
                selected = originFilter == ComicSourceOrigin.YICIYUAN,
                onClick = {
                    onOriginFilterChange(
                        if (originFilter == ComicSourceOrigin.YICIYUAN) null else ComicSourceOrigin.YICIYUAN
                    )
                },
                label = { Text("异次元图源", fontSize = 11.sp) }
            )
            FilterChip(
                selected = originFilter == ComicSourceOrigin.LEGADO,
                onClick = {
                    onOriginFilterChange(
                        if (originFilter == ComicSourceOrigin.LEGADO) null else ComicSourceOrigin.LEGADO
                    )
                },
                label = { Text("开源阅读漫画", fontSize = 11.sp) }
            )
        }

        // 4. 图源卡片列表
        if (visibleItems.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(28.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (snapshot == null) {
                        "点击右上角「抓取测速」，多线程自动拉取并验证异次元与开源阅读可用漫画源"
                    } else {
                        "当前筛选条件下无匹配漫画图源"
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
                items(items = visibleItems, key = { it.id }) { item ->
                    ComicSourceCard(
                        item = item,
                        onCopySingleRule = { onCopyText("[${item.rawJsonText}]") },
                        onCopySiteUrl = { onCopyText(item.url) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ComicStatPill(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = value, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, color = color)
        Text(
            text = label,
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
        )
    }
}

@Composable
private fun ComicSourceCard(
    item: ComicSourceItem,
    onCopySingleRule: () -> Unit,
    onCopySiteUrl: () -> Unit
) {
    val originColor = if (item.origin == ComicSourceOrigin.YICIYUAN) PrimaryBlue else AccentPurple
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(originColor.copy(alpha = 0.15f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = item.origin.label,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = originColor
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = item.name,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (item.available) StatusOkGreen.copy(alpha = 0.16f) else StatusBadRed.copy(alpha = 0.16f)
                        )
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = if (item.available) "${item.latencyMs}ms 可用" else item.errorNote.ifBlank { "不可用" },
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (item.available) StatusOkGreen else StatusBadRed
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = item.url,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "分组: ${item.group}",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row {
                    TextButton(
                        onClick = onCopySiteUrl,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text("复制网址", fontSize = 11.sp)
                    }
                    TextButton(
                        onClick = onCopySingleRule,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(13.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text("复制单源JSON", fontSize = 11.sp)
                    }
                }
            }
        }
    }
}
