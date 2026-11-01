package com.ysc.helper.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ysc.helper.model.PayloadFormat
import com.ysc.helper.model.RepoKind
import com.ysc.helper.model.RepoNode
import com.ysc.helper.model.SecurityFlag
import com.ysc.helper.model.SpeedGrade
import com.ysc.helper.ui.theme.AccentPurple
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusBadRed
import com.ysc.helper.ui.theme.StatusOkGreen
import com.ysc.helper.ui.theme.StatusWarnAmber
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RepoTreeCard(
    node: RepoNode,
    isExpanded: Boolean,
    onToggleExpand: (String) -> Unit,
    onCopyUrl: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val indentDp = (node.depth.coerceAtMost(4) * 14).dp
    val canExpand = node.kind.isMulti && node.children.isNotEmpty()

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = indentDp)
            .alpha(if (node.available) 1f else 0.68f)
            .then(
                if (canExpand) Modifier.clickable { onToggleExpand(node.id) } else Modifier
            ),
        shape = RoundedCornerShape(12.dp),
        border = if (canExpand && isExpanded) {
            BorderStroke(1.dp, AccentPurple.copy(alpha = 0.45f))
        } else {
            null
        },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (canExpand) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = AccentPurple.copy(alpha = if (isExpanded) 0.22f else 0.12f),
                        modifier = Modifier.clickable { onToggleExpand(node.id) }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Icon(
                                imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = if (isExpanded) "收起子仓" else "展开子仓",
                                tint = AccentPurple,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (isExpanded) "收起" else "展开(${node.children.size})",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = AccentPurple
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                }

                Text(
                    text = node.name.ifBlank { node.url },
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Spacer(modifier = Modifier.width(6.dp))

                PillBadge(
                    text = if (node.kind.isMulti) "多仓" else if (node.kind == RepoKind.SINGLE) "单线路" else "未知",
                    bgColor = if (node.kind.isMulti) AccentPurple else if (node.kind == RepoKind.SINGLE) PrimaryBlue else Color(0xFF6B7280)
                )

                Spacer(modifier = Modifier.width(4.dp))

                PillBadge(
                    text = if (node.available) "可用" else "不可用",
                    bgColor = if (node.available) StatusOkGreen else StatusBadRed
                )

                if (node.available && !node.kind.isMulti) {
                    Spacer(modifier = Modifier.width(4.dp))
                    PillBadge(
                        text = node.speedGrade.label,
                        bgColor = when (node.speedGrade) {
                            SpeedGrade.FAST -> StatusOkGreen
                            SpeedGrade.MEDIUM -> StatusWarnAmber
                            SpeedGrade.SLOW, SpeedGrade.UNAVAILABLE -> StatusBadRed
                        }
                    )
                }

                IconButton(
                    onClick = { onCopyUrl(node.url) },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "复制接口地址",
                        modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                    )
                }
            }

            Text(
                text = node.url,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(6.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (node.available) {
                    node.totalMs?.let { ms ->
                        MetaText("延迟 ${ms}ms")
                    }
                    node.speedKbps?.let { kbps ->
                        val speedStr = if (kbps >= 1024.0) {
                            String.format(Locale.US, "%.2fMB/s", kbps / 1024.0)
                        } else {
                            String.format(Locale.US, "%.0fKB/s", kbps)
                        }
                        MetaText("速率 $speedStr")
                    }
                    if (node.kind.isMulti) {
                        val totalDecl = if (node.declaredChildCount > node.children.size) {
                            "${node.children.size}/${node.declaredChildCount}"
                        } else {
                            "${node.children.size}"
                        }
                        MetaText("子仓 $totalDecl 个")
                        Text(
                            text = "✓ ${node.availableChildCount} 可用",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = StatusOkGreen
                        )
                        if (node.error.isNotBlank()) {
                            Text(
                                text = node.error,
                                fontSize = 11.sp,
                                color = StatusWarnAmber
                            )
                        }
                    } else if (node.siteCount > 0) {
                        MetaText("站点 ${node.siteCount}")
                    }
                    if (node.note.isNotBlank()) {
                        Text(
                            text = node.note,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = PrimaryBlue
                        )
                    } else if (node.payloadFormat != PayloadFormat.PLAIN_JSON && node.payloadFormat != PayloadFormat.UNRECOGNIZED) {
                        MetaText(node.payloadFormat.label)
                    }
                    if (SecurityFlag.CLEARTEXT_SPIDER_JAR in node.securityFlags) {
                        Text(
                            text = "⚠ 明文JAR插件风险",
                            fontSize = 11.sp,
                            color = StatusBadRed,
                            fontWeight = FontWeight.Medium
                        )
                    } else if (SecurityFlag.CLEARTEXT_HTTP in node.securityFlags) {
                        Text(
                            text = "HTTP明文",
                            fontSize = 11.sp,
                            color = StatusWarnAmber
                        )
                    }
                } else {
                    Text(
                        text = "原因：${node.error.ifBlank { "不可用" }}",
                        fontSize = 11.sp,
                        color = StatusBadRed.copy(alpha = 0.85f)
                    )
                }
            }
        }
    }
}

@Composable
private fun PillBadge(text: String, bgColor: Color) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bgColor
    ) {
        Text(
            text = text,
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun MetaText(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
    )
}
