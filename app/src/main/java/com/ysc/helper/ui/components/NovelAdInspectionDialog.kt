package com.ysc.helper.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GppGood
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.ysc.helper.model.NovelAdInspectionReport
import com.ysc.helper.model.NovelAdOccurrence
import com.ysc.helper.model.NovelAdSeverity
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusBadRed
import com.ysc.helper.ui.theme.StatusOkGreen
import com.ysc.helper.ui.theme.StatusWarnAmber

/**
 * V5.1 下载小说全本广告 / 平台植入黄色网站 检测报告弹窗（Requirement 7）：
 * - 相同广告自动合并并明确标示「共出现 N 次」
 * - 点击任意合并组可逐条展开每次出现的具体章号、段落与上下文预览
 * - 点击任意单条明细可一键跳转至小说阅读器对应位置并高亮该疑似广告查看核实
 * - 支持勾选确认后「一键净化移除选中广告」直接更新本地纯净离线 TXT
 */
@Composable
fun NovelAdInspectionDialog(
    report: NovelAdInspectionReport,
    onJumpToOccurrence: (NovelAdOccurrence) -> Unit,
    onStripSelectedAds: (Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val expandedMap = remember(report.inspectedAtMs) { mutableStateMapOf<String, Boolean>() }
    val selectedMap = remember(report.inspectedAtMs) {
        mutableStateMapOf<String, Boolean>().apply {
            report.mergedGroups.forEach { g ->
                put(g.groupId, g.severity != NovelAdSeverity.LOW)
            }
        }
    }

    val selectedSnippets = report.mergedGroups
        .filter { selectedMap[it.groupId] == true }
        .mapTo(LinkedHashSet()) { it.sampleText }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 300.dp, max = 620.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = "🔍《${report.book.title}》广告与不良网址检测报告",
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "已扫描全书 ${report.scannedChapterCount} 章 · 相同广告自动合并为 ${report.mergedGroups.size} 类，累计 ${report.totalOccurrenceCount} 处",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f)
                )

                Spacer(modifier = Modifier.height(8.dp))

                // 分类统计胶囊栏
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    AdStatBadge("涉黄/黑产", report.adultHitCount, StatusBadRed)
                    AdStatBadge("引流网址", report.urlHitCount, StatusWarnAmber)
                    AdStatBadge("站点水印", report.watermarkHitCount, PrimaryBlue)
                    AdStatBadge("跨章植入", report.repeatHitCount, MaterialTheme.colorScheme.secondary)
                }

                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider()

                if (report.mergedGroups.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 36.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.GppGood,
                            contentDescription = null,
                            tint = StatusOkGreen,
                            modifier = Modifier.size(40.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "全书非常纯净！未检出任何涉黄网址、盗版站水印或跨章重复植入广告",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = StatusOkGreen
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.height(6.dp))
                    LazyColumn(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(report.mergedGroups, key = { it.groupId }) { grp ->
                            val isExpanded = expandedMap[grp.groupId] == true
                            val isChecked = selectedMap[grp.groupId] == true
                            val badgeColor = when (grp.severity) {
                                NovelAdSeverity.HIGH -> StatusBadRed
                                NovelAdSeverity.MEDIUM -> StatusWarnAmber
                                NovelAdSeverity.LOW -> PrimaryBlue
                            }

                            Card(
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.35f)),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { expandedMap[grp.groupId] = !isExpanded },
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(
                                            checked = isChecked,
                                            onCheckedChange = { selectedMap[grp.groupId] = it },
                                            modifier = Modifier.size(28.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(5.dp))
                                                        .background(badgeColor.copy(alpha = 0.16f))
                                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                                ) {
                                                    Text(
                                                        text = grp.category.label,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = badgeColor
                                                    )
                                                }
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(5.dp))
                                                        .background(PrimaryBlue.copy(alpha = 0.14f))
                                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                                ) {
                                                    Text(
                                                        text = "合并共出现 ${grp.occurrenceCount} 次",
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        color = PrimaryBlue
                                                    )
                                                }
                                            }
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = grp.sampleText,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = if (isExpanded) 4 else 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Icon(
                                            imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                            contentDescription = "展开逐条明细"
                                        )
                                    }

                                    // 展开显示全部逐条出现位置，点击任意一条直达阅读器对应章节和字符偏移查看
                                    AnimatedVisibility(visible = isExpanded) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 8.dp),
                                            verticalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            HorizontalDivider()
                                            Text(
                                                text = "点击下方任意一条记录，直接跳转至阅读器精确位置高亮查看：",
                                                fontSize = 10.5.sp,
                                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f)
                                            )
                                            grp.occurrences.take(80).forEachIndexed { idx, occ ->
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .background(MaterialTheme.colorScheme.surface)
                                                        .clickable { onJumpToOccurrence(occ) }
                                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = "#${idx + 1} · 第 ${occ.chapterIndex + 1} 章《${occ.chapterTitle}》（第 ${occ.paragraphIndex} 段）",
                                                            fontSize = 11.5.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = PrimaryBlue,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            text = occ.contextSnippet,
                                                            fontSize = 10.5.sp,
                                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Icon(
                                                        imageVector = Icons.Default.OpenInNew,
                                                        contentDescription = "跳转查看",
                                                        tint = StatusOkGreen,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            }
                                            if (grp.occurrences.size > 80) {
                                                Text(
                                                    text = "…其余 ${grp.occurrences.size - 80} 处相同广告已折叠，一键净化时将一并清除",
                                                    fontSize = 10.5.sp,
                                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = {
                                val allSelected = report.mergedGroups.all { selectedMap[it.groupId] == true }
                                report.mergedGroups.forEach { selectedMap[it.groupId] = !allSelected }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text("全选/反选", fontSize = 11.5.sp)
                        }
                        Button(
                            onClick = { onStripSelectedAds(selectedSnippets) },
                            enabled = selectedSnippets.isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(containerColor = StatusOkGreen),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(15.dp), tint = Color.White)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "一键净化选中 (${selectedSnippets.size} 类)",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
            }
        }
    }
}

@Composable
private fun AdStatBadge(label: String, count: Int, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = "$count", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, color = if (count > 0) color else StatusOkGreen)
        Text(text = label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
    }
}
