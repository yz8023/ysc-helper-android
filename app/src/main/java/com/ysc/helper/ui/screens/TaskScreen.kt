package com.ysc.helper.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ysc.helper.model.ProbeSettings
import com.ysc.helper.model.ScanProgress
import com.ysc.helper.model.ScanStage
import com.ysc.helper.model.SeedLine
import com.ysc.helper.model.ThreadPoolTelemetry
import com.ysc.helper.ui.components.ThreadPoolMonitorCard
import com.ysc.helper.ui.theme.StatusBadRed
import kotlin.math.roundToInt

@Composable
fun TaskScreen(
    isRunning: Boolean,
    progress: ScanProgress,
    telemetry: ThreadPoolTelemetry,
    settings: ProbeSettings,
    customSeeds: List<SeedLine>,
    onStartFullScan: () -> Unit,
    onStartCustomOnlyScan: () -> Unit,
    onCancelScan: () -> Unit,
    onUpdateSettings: (ProbeSettings) -> Unit,
    onAddCustomSeed: (name: String, url: String, probeNow: Boolean) -> Unit,
    onRemoveCustomSeed: (url: String) -> Unit
) {
    var customName by rememberSaveable { mutableStateOf("") }
    var customUrl by rememberSaveable { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. 主任务控制面板
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                if (!isRunning) {
                    Button(
                        onClick = onStartFullScan,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("全网搜寻与多线程极速验证", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                } else {
                    Button(
                        onClick = onCancelScan,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = StatusBadRed)
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("立即停止多线程任务", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                }

                if (progress.stage != ScanStage.IDLE) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${progress.stage.title}" +
                                if (progress.total > 0) " (${progress.completed}/${progress.total})" else "",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "${progress.percent}% · ${progress.elapsedMs / 1000}s",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                        )
                    }

                    if (progress.currentUrl.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = progress.currentUrl,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { progress.fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(9.dp),
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "原生多线程引擎直接基于 OkHttp 连接池 + CPU 解析池并发探测，支持单仓/多仓递归展开、图片隐写(**)、AES 加密($#)解码与 Single-Flight 智能去重。",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f)
                )
            }
        }

        // 2. 多线程池实时监控卡片
        ThreadPoolMonitorCard(telemetry = telemetry)

        // 3. 多线程与安全策略配置面板
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "多线程并发与安全参数",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("全局并发工作线程数", fontSize = 13.sp)
                    Text(
                        "${settings.maxConcurrency} 线程",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = settings.maxConcurrency.toFloat(),
                    onValueChange = { v ->
                        onUpdateSettings(settings.copy(maxConcurrency = v.roundToInt().coerceIn(4, 32)))
                    },
                    valueRange = 4f..32f,
                    steps = 6,
                    enabled = !isRunning
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("每节点测速采样次数", fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(1 to "1次(极速复用)", 2 to "2次", 3 to "3次(中位数)").forEach { (cnt, label) ->
                            FilterChip(
                                selected = settings.speedSamples == cnt,
                                onClick = { onUpdateSettings(settings.copy(speedSamples = cnt)) },
                                label = { Text(label, fontSize = 11.sp) },
                                enabled = !isRunning
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("严格仅允许 HTTPS 接口", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(
                            "开启后自动拦截所有明文 http:// 源以防中间人篡改 JAR 插件",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                        )
                    }
                    Switch(
                        checked = settings.httpsOnly,
                        onCheckedChange = { onUpdateSettings(settings.copy(httpsOnly = it)) },
                        enabled = !isRunning
                    )
                }
            }
        }

        // 4. 自定义接口源管理（解决原版硬编码无法自定义测试的缺陷）
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "自定义接口源 (${customSeeds.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    if (customSeeds.isNotEmpty() && !isRunning) {
                        OutlinedButton(onClick = onStartCustomOnlyScan) {
                            Text("仅验证自定义源", fontSize = 12.sp)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = customName,
                    onValueChange = { customName = it },
                    label = { Text("备注名称 (可选)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = customUrl,
                    onValueChange = { customUrl = it },
                    label = { Text("单仓或多仓接口 URL (支持中文域名)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            if (customUrl.isNotBlank()) {
                                onAddCustomSeed(customName, customUrl, false)
                                customName = ""
                                customUrl = ""
                            }
                        },
                        enabled = customUrl.isNotBlank() && !isRunning,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("加入列表")
                    }

                    Button(
                        onClick = {
                            if (customUrl.isNotBlank()) {
                                onAddCustomSeed(customName, customUrl, true)
                                customName = ""
                                customUrl = ""
                            }
                        },
                        enabled = customUrl.isNotBlank() && !isRunning,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("添加并立即测速")
                    }
                }

                if (customSeeds.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    customSeeds.forEach { seed ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                if (seed.name.isNotBlank()) {
                                    Text(seed.name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Text(
                                    seed.url,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = { onRemoveCustomSeed(seed.url) },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = "删除",
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
