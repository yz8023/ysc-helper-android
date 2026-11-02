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
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WifiTethering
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ysc.helper.model.LanShareState
import com.ysc.helper.model.ProbeSettings
import com.ysc.helper.model.ScanProgress
import com.ysc.helper.model.ScanStage
import com.ysc.helper.model.SeedLine
import com.ysc.helper.model.ThreadPoolTelemetry
import com.ysc.helper.ui.components.ThreadPoolMonitorCard
import com.ysc.helper.ui.theme.AccentPurple
import com.ysc.helper.ui.theme.StatusBadRed
import com.ysc.helper.ui.theme.StatusOkGreen
import kotlin.math.roundToInt

@Composable
fun TaskScreen(
    isRunning: Boolean,
    isLiveRunning: Boolean,
    progress: ScanProgress,
    batchInputText: String,
    telemetry: ThreadPoolTelemetry,
    settings: ProbeSettings,
    customSeeds: List<SeedLine>,
    lanShareState: LanShareState,
    onBatchInputChange: (String) -> Unit,
    onStartFullScan: () -> Unit,
    onStartGivenInputScan: () -> Unit,
    onCancelScan: () -> Unit,
    onUpdateSettings: (ProbeSettings) -> Unit,
    onAddCustomSeed: (name: String, url: String, probeNow: Boolean) -> Unit,
    onRemoveCustomSeed: (url: String) -> Unit,
    onToggleLanShare: () -> Unit,
    onOpenTvBoxDirectGuide: () -> Unit,
    onCopyUrl: (String) -> Unit
) {
    var customName by rememberSaveable { mutableStateOf("") }
    var customUrl by rememberSaveable { mutableStateOf("") }
    val anyBusy = isRunning || isLiveRunning

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. V3.0 全网主任务控制面板（支持中途停止并保留已完成结果）
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                if (!isRunning) {
                    Button(
                        onClick = onStartFullScan,
                        enabled = !isLiveRunning,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("开始全网扫描验证", fontWeight = FontWeight.Bold, fontSize = 15.sp)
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
                        Text("停止本次扫描（保留已完成结果）", fontWeight = FontWeight.Bold, fontSize = 14.sp)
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
                    text = "自动多线程抓源并递归展开多仓、解码 Base64 / 图片隐写(**) / AES($#)，结果自动按实测速度由快到慢排序。中途停止亦可保留已测结果。",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f)
                )
            }
        }

        // 2. V3.0 新增：手动批量粘贴验证面板（「⚡ 仅验证输入」scanGiven 模式）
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
                        text = "手动粘贴批量验证",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    if (batchInputText.isNotEmpty() && !anyBusy) {
                        TextButton(onClick = { onBatchInputChange("") }) {
                            Icon(Icons.Default.Clear, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(2.dp))
                            Text("清空", fontSize = 12.sp)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = batchInputText,
                    onValueChange = onBatchInputChange,
                    placeholder = {
                        Text(
                            "粘贴线路地址，一行一个（支持 # 注释行，兼容「名称,https://...」格式）",
                            fontSize = 12.sp
                        )
                    },
                    minLines = 3,
                    maxLines = 6,
                    enabled = !anyBusy,
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = onStartGivenInputScan,
                    enabled = !anyBusy && (batchInputText.isNotBlank() || customSeeds.isNotEmpty()),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentPurple)
                ) {
                    Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("仅验证输入（极速直测，不抓全网页面）", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }

        // 3. 多线程池实时监控卡片
        ThreadPoolMonitorCard(telemetry = telemetry)

        // 4. 多线程与安全策略配置面板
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
                    Text("全局并发线程数（直播流自动 2x 加速）", fontSize = 13.sp)
                    val liveThreads = (settings.maxConcurrency * 2).coerceIn(16, 64)
                    Text(
                        "${settings.maxConcurrency} 线程 (直播 ${liveThreads} 并发)",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = settings.maxConcurrency.toFloat(),
                    onValueChange = { v ->
                        onUpdateSettings(settings.copy(maxConcurrency = v.roundToInt().coerceIn(4, 64)))
                    },
                    valueRange = 4f..64f,
                    steps = 14,
                    enabled = !anyBusy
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
                                enabled = !anyBusy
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
                        enabled = !anyBusy
                    )
                }
            }
        }

        // 4.5 V4.1 升级：本机直连「影视仓」+ 局域网一键推送电视 / 盒子网关服务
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
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            Icons.Default.WifiTethering,
                            contentDescription = null,
                            tint = if (lanShareState.running) StatusOkGreen else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Column {
                            Text(
                                text = "影视仓本机直连 & 电视隔空网关",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (lanShareState.running) {
                                    "网关运行中 · 已响应影视仓拉取 ${lanShareState.requestCount} 次"
                                } else {
                                    "支持同手机无Wi-Fi直连 (127.0.0.1) 与同局域网电视免U盘直填"
                                },
                                fontSize = 11.sp,
                                color = if (lanShareState.running) StatusOkGreen else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                            )
                        }
                    }
                    Switch(
                        checked = lanShareState.running,
                        onCheckedChange = { onToggleLanShare() }
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = onOpenTvBoxDirectGuide,
                    colors = ButtonDefaults.buttonColors(containerColor = StatusOkGreen),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.LiveTv, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("一键在「影视仓 / TVBox」直接使用（三合一向导）", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }

                if (lanShareState.running) {
                    Spacer(modifier = Modifier.height(10.dp))
                    val linkItems = buildList {
                        add("本机总多仓(推荐)" to lanShareState.loopbackAllInOneMultiUrl)
                        add("本机漫短剧单仓" to lanShareState.loopbackDirectSingleUrl)
                        if (lanShareState.lanAllInOneMultiUrl.isNotBlank()) {
                            add("电视总多仓(Wi-Fi)" to lanShareState.lanAllInOneMultiUrl)
                        }
                        if (lanShareState.vodUrl.isNotBlank()) {
                            add("影视多仓订阅" to lanShareState.vodUrl)
                            add("Biecuile(.bcl)" to lanShareState.vodBclUrl)
                            add("离线本地包ZIP" to lanShareState.localPackZipUrl)
                            add("优选直播 M3U" to lanShareState.liveM3uUrl)
                            add("优选直播 TXT" to lanShareState.liveTxtUrl)
                            add("漫剧/短剧多仓" to lanShareState.duanjuJsonUrl)
                            add("漫剧/短剧BCL" to lanShareState.duanjuBclUrl)
                            add("异次元漫画源" to lanShareState.comicYiciyuanUrl)
                            add("开源阅读漫画" to lanShareState.comicLegadoUrl)
                        }
                    }
                    linkItems.forEach { (label, url) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "$label：",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = url,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { onCopyUrl(url) },
                                modifier = Modifier.size(26.dp)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "复制", modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }
        }

        // 5. 常驻自定义种子库管理
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "常驻自定义种子库 (${customSeeds.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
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
                        enabled = customUrl.isNotBlank() && !anyBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("加入常驻库")
                    }

                    Button(
                        onClick = {
                            if (customUrl.isNotBlank()) {
                                onAddCustomSeed(customName, customUrl, true)
                                customName = ""
                                customUrl = ""
                            }
                        },
                        enabled = customUrl.isNotBlank() && !anyBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("添加并测速")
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
