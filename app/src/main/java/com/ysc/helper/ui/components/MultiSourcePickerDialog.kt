package com.ysc.helper.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.ysc.helper.model.ReadableSourceOption
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusBadRed
import com.ysc.helper.ui.theme.StatusOkGreen
import java.util.Locale

/**
 * V5.1 多书源 / 多图源 自选并发搜索选择器（Requirement 3c）：
 * 支持勾选任意 1~N 个内置旗舰源与「源中心」扫描出的开源阅读/异次元源，一次性并发搜书/搜漫！
 */
@Composable
fun MultiSourcePickerDialog(
    title: String,
    allSources: List<ReadableSourceOption>,
    initialSelectedIds: Set<String>,
    onConfirmSelection: (Set<String>) -> Unit,
    onSelectAllAndSearch: () -> Unit,
    onDismiss: () -> Unit
) {
    var filterKw by remember { mutableStateOf("") }
    val selectedList = remember(allSources) {
        mutableStateListOf<String>().apply {
            if (initialSelectedIds.isNotEmpty()) addAll(initialSelectedIds)
            else addAll(allSources.filter { it.isBuiltIn }.map { it.providerId })
        }
    }

    val visibleSources = remember(allSources, filterKw) {
        val q = filterKw.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) allSources
        else allSources.filter { "${it.name} ${it.group}".lowercase(Locale.ROOT).contains(q) }
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 300.dp, max = 600.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                Text(
                    text = "共 ${allSources.size} 个可用源（内置 ${allSources.count { it.isBuiltIn }} + 源中心已扫描 ${allSources.count { !it.isBuiltIn }}）· 已勾选 ${selectedList.size} 个",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                )

                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = filterKw,
                    onValueChange = { filterKw = it },
                    placeholder = { Text("筛选源名称或分组...", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                // 快捷选择胶囊排
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = false,
                        onClick = {
                            selectedList.clear()
                            selectedList.addAll(allSources.map { it.providerId })
                        },
                        label = { Text("全选全部(${allSources.size})", fontSize = 10.5.sp) }
                    )
                    FilterChip(
                        selected = false,
                        onClick = {
                            selectedList.clear()
                            selectedList.addAll(allSources.filter { !it.isAdult }.map { it.providerId })
                        },
                        label = { Text("常规全选(不含成人)", fontSize = 10.5.sp) }
                    )
                    if (allSources.any { it.isAdult }) {
                        FilterChip(
                            selected = false,
                            onClick = {
                                selectedList.clear()
                                selectedList.addAll(allSources.filter { it.isAdult }.map { it.providerId })
                            },
                            label = { Text("仅选🔞成人专组", fontSize = 10.5.sp) }
                        )
                    }
                    FilterChip(
                        selected = false,
                        onClick = {
                            selectedList.clear()
                            selectedList.addAll(allSources.filter { it.isBuiltIn }.map { it.providerId })
                        },
                        label = { Text("仅内置高速源", fontSize = 10.5.sp) }
                    )
                    FilterChip(
                        selected = false,
                        onClick = { selectedList.clear() },
                        label = { Text("清空", fontSize = 10.5.sp) }
                    )
                }

                HorizontalDivider()

                LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                    items(visibleSources, key = { it.providerId }) { opt ->
                        val checked = opt.providerId in selectedList
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (checked) selectedList.remove(opt.providerId)
                                    else selectedList.add(opt.providerId)
                                }
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { c ->
                                    if (c) {
                                        if (opt.providerId !in selectedList) selectedList.add(opt.providerId)
                                    } else {
                                        selectedList.remove(opt.providerId)
                                    }
                                },
                                modifier = Modifier.size(28.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = opt.name,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = buildString {
                                        append(opt.group.ifBlank { if (opt.isBuiltIn) "内置引擎" else "扫描源" })
                                        if (opt.latencyMs > 0L) append(" · ${opt.latencyMs}ms")
                                    },
                                    fontSize = 10.5.sp,
                                    color = if (opt.isAdult) StatusBadRed else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                )
                            }
                            if (opt.isBuiltIn) {
                                Text("内置", fontSize = 10.sp, color = StatusOkGreen, fontWeight = FontWeight.Bold)
                            } else {
                                Text("已扫描", fontSize = 10.sp, color = PrimaryBlue, fontWeight = FontWeight.Bold)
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
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(onClick = onSelectAllAndSearch) {
                        Text("一键搜全源", fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = { onConfirmSelection(selectedList.toSet()) },
                        enabled = selectedList.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text("搜所选 (${selectedList.size} 源)", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
