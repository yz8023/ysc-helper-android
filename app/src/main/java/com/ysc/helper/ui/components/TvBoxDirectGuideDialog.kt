package com.ysc.helper.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.ysc.helper.model.LanShareState
import com.ysc.helper.network.TvBoxAppLauncher
import com.ysc.helper.ui.theme.AccentPurple
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusOkGreen

/**
 * V4.1 「在影视仓 / TVBox / OK影视 直接使用」三合一引导与一键唤起弹窗
 */
@Composable
fun TvBoxDirectGuideDialog(
    lanShareState: LanShareState,
    onCopyUrl: (String) -> Unit,
    onExportStandaloneDirectJson: () -> Unit,
    onExportFullLocalPackZip: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val installedApp = remember(context) {
        TvBoxAppLauncher.detectInstalledTvBoxApp(context)
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.LiveTv,
                        contentDescription = null,
                        tint = StatusOkGreen,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "在「影视仓 / TVBox」直接使用",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 16.sp,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "关闭")
                    }
                }

                // 方式 1：同手机一键直连（走 127.0.0.1，无需 Wi-Fi，移动流量也能直连！）
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = StatusOkGreen.copy(alpha = 0.10f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "方式一：本机一键直连（推荐 · 移动流量无Wi-Fi也能用）",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = StatusOkGreen
                        )
                        Text(
                            text = "已自动开启本机实时网关，将「芽果/河果/猫果/星果短剧 + 7万部AI漫剧 + 测速影视源 + 防试音直播」聚合成标准接口。打开影视仓 → 配置地址 → 粘贴确定即可！",
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f)
                        )

                        UrlCopyRow(
                            label = "全聚合总多仓",
                            url = lanShareState.loopbackAllInOneMultiUrl,
                            onCopy = onCopyUrl
                        )
                        UrlCopyRow(
                            label = "漫短剧+直播单仓",
                            url = lanShareState.loopbackDirectSingleUrl,
                            onCopy = onCopyUrl
                        )

                        Button(
                            onClick = {
                                onCopyUrl(lanShareState.loopbackAllInOneMultiUrl)
                                if (installedApp != null) {
                                    TvBoxAppLauncher.launchTvBoxApp(context, installedApp.packageName)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = StatusOkGreen),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = if (installedApp != null) Icons.AutoMirrored.Filled.OpenInNew else Icons.Default.ContentCopy,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (installedApp != null) {
                                    "复制直连地址并打开「${installedApp.appLabel}」"
                                } else {
                                    "一键复制本机影视仓总多仓地址"
                                },
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = Color.White
                            )
                        }
                    }
                }

                // 方式 2：电视 / 盒子局域网隔空输入
                if (lanShareState.ipAddress.isNotBlank()) {
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = PrimaryBlue.copy(alpha = 0.10f)
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "方式二：智能电视 / 机顶盒隔空直填（同一 Wi-Fi）",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = PrimaryBlue
                            )
                            Text(
                                text = "在电视端影视仓「推送 / 配置地址」输入下方短链接，免 U 盘同步全部影视、漫短剧与直播：",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
                            )
                            UrlCopyRow(
                                label = "电视总多仓",
                                url = lanShareState.lanAllInOneMultiUrl,
                                onCopy = onCopyUrl
                            )
                            UrlCopyRow(
                                label = "电视漫短剧单仓",
                                url = lanShareState.lanDirectSingleUrl,
                                onCopy = onCopyUrl
                            )
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))

                // 方式 3：免后台永久独立本地文件导入
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "方式三：免后台永久本地包（彻底关掉本助手也能永久看）",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = AccentPurple
                    )
                    Text(
                        text = "采用全部影视仓原生支持的免插件 JSON 协议 (type: 1)，无需下载 JAR 爬虫，保存到手机 /sdcard/Download/ 后在影视仓选本地文件或填 clan://localhost/Download/文件名.json 即可永久使用：",
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onExportStandaloneDirectJson,
                            colors = ButtonDefaults.buttonColors(containerColor = AccentPurple),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(15.dp), tint = Color.White)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("导出免插件漫短剧单仓", fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.Bold)
                        }
                        if (onExportFullLocalPackZip != null) {
                            OutlinedButton(
                                onClick = onExportFullLocalPackZip,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("打包全量离线ZIP", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UrlCopyRow(
    label: String,
    url: String,
    onCopy: (String) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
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
            color = PrimaryBlue,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        IconButton(
            onClick = { onCopy(url) },
            modifier = Modifier.size(26.dp)
        ) {
            Icon(Icons.Default.ContentCopy, contentDescription = "复制", modifier = Modifier.size(14.dp))
        }
    }
}
