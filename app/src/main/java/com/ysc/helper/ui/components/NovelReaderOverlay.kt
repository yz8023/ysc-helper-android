package com.ysc.helper.ui.components

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OfflinePin
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.ysc.helper.model.NovelReaderSession
import com.ysc.helper.ui.theme.StatusOkGreen

private enum class ReaderEyeTheme(
    val label: String,
    val bgColor: Color,
    val textColor: Color,
    val barColor: Color
) {
    PARCHMENT("羊皮护眼", Color(0xFFF6F1E1), Color(0xFF2B251B), Color(0xFFEBE3CE)),
    DAYLIGHT("纯净日间", Color(0xFFFAFAFA), Color(0xFF1E293B), Color(0xFFEFF3F8)),
    NIGHT("沉浸夜间", Color(0xFF111827), Color(0xFFD1D5DB), Color(0xFF0B0F19))
}

/**
 * V5.0 全屏沉浸式护眼小说阅读器：
 * - 支持羊皮护眼 / 纯净日间 / 沉浸夜间三主题一键切换
 * - 支持字号无级调节 (15sp ~ 26sp)
 * - 支持离线整本缓存秒读标识、章节抽屉直达、自动保存阅读进度及页内直接触发「下载整本」
 */
@Composable
fun NovelReaderOverlay(
    session: NovelReaderSession,
    isFavorite: Boolean,
    isDownloadedOffline: Boolean,
    onToggleFavorite: () -> Unit,
    onDownloadFullBook: () -> Unit,
    onSelectChapterIndex: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    BackHandler(onBack = onDismiss)
    var themeOrdinal by rememberSaveable { mutableIntStateOf(0) }
    var fontSizeSp by rememberSaveable { mutableIntStateOf(19) }
    var showTocDialog by remember { mutableStateOf(false) }

    val theme = ReaderEyeTheme.entries.getOrElse(themeOrdinal) { ReaderEyeTheme.PARCHMENT }
    val scrollState = rememberScrollState()

    LaunchedEffect(session.currentChapter.index, session.contentText) {
        scrollState.scrollTo(0)
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = theme.bgColor
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. 顶部控制栏
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(theme.barColor)
                    .statusBarsPadding()
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = theme.textColor)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = session.book.title,
                            color = theme.textColor,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (session.fromOfflineCache || isDownloadedOffline) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(StatusOkGreen.copy(alpha = 0.18f))
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            ) {
                                Text("离线整本", fontSize = 9.5.sp, color = StatusOkGreen, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Text(
                        text = "${session.currentChapter.title} (${session.currentChapter.index + 1}/${session.chapters.size.coerceAtLeast(1)})",
                        color = theme.textColor.copy(alpha = 0.68f),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onDownloadFullBook) {
                    Icon(
                        imageVector = if (isDownloadedOffline) Icons.Default.OfflinePin else Icons.Default.Download,
                        contentDescription = "下载整本",
                        tint = if (isDownloadedOffline) StatusOkGreen else theme.textColor
                    )
                }
                IconButton(onClick = onToggleFavorite) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                        contentDescription = "收藏小说",
                        tint = if (isFavorite) Color(0xFFF59E0B) else theme.textColor
                    )
                }
                IconButton(onClick = { showTocDialog = true }) {
                    Icon(Icons.AutoMirrored.Filled.FormatListBulleted, contentDescription = "目录", tint = theme.textColor)
                }
            }

            // 2. 护眼主题与字号快捷调节条
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(theme.barColor.copy(alpha = 0.65f))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ReaderEyeTheme.entries.forEachIndexed { idx, t ->
                        FilterChip(
                            selected = themeOrdinal == idx,
                            onClick = { themeOrdinal = idx },
                            label = { Text(t.label, fontSize = 10.5.sp) }
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { fontSizeSp = (fontSizeSp - 2).coerceAtLeast(15) },
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) {
                        Text("A-", color = theme.textColor, fontWeight = FontWeight.Bold)
                    }
                    Text("${fontSizeSp}sp", fontSize = 11.sp, color = theme.textColor.copy(alpha = 0.75f))
                    TextButton(
                        onClick = { fontSizeSp = (fontSizeSp + 2).coerceAtMost(26) },
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) {
                        Text("A+", color = theme.textColor, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // 3. 正文阅读区
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    session.loading -> {
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(30.dp))
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("正在加载正文...", color = theme.textColor, fontSize = 13.sp)
                        }
                    }
                    session.contentText.isBlank() -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = session.error.ifBlank { "本章暂无内容" },
                                color = theme.textColor,
                                fontSize = 14.sp
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(onClick = { onSelectChapterIndex(session.currentChapter.index) }) {
                                Text("重新加载本章")
                            }
                        }
                    }
                    else -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(scrollState)
                                .padding(horizontal = 18.dp, vertical = 14.dp)
                        ) {
                            Text(
                                text = session.currentChapter.title,
                                color = theme.textColor,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = (fontSizeSp + 3).sp,
                                lineHeight = (fontSizeSp + 10).sp
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = session.contentText,
                                color = theme.textColor,
                                fontSize = fontSizeSp.sp,
                                lineHeight = (fontSizeSp * 1.68f).sp
                            )
                            Spacer(modifier = Modifier.height(24.dp))
                            HorizontalDivider(color = theme.textColor.copy(alpha = 0.15f))
                            Spacer(modifier = Modifier.height(14.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly
                            ) {
                                OutlinedButton(
                                    onClick = { onSelectChapterIndex(session.currentChapter.index - 1) },
                                    enabled = session.currentChapter.index > 0
                                ) {
                                    Icon(Icons.Default.SkipPrevious, contentDescription = null)
                                    Text("上一章")
                                }
                                Button(
                                    onClick = { onSelectChapterIndex(session.currentChapter.index + 1) },
                                    enabled = session.currentChapter.index + 1 < session.chapters.size
                                ) {
                                    Text("下一章")
                                    Icon(Icons.Default.SkipNext, contentDescription = null)
                                }
                            }
                            Spacer(modifier = Modifier.height(24.dp))
                        }
                    }
                }
            }

            // 4. 底部章节导航条
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(theme.barColor)
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = { onSelectChapterIndex(session.currentChapter.index - 1) },
                    enabled = session.currentChapter.index > 0
                ) {
                    Text("⬅ 上一章", color = theme.textColor, fontSize = 12.sp)
                }
                TextButton(onClick = { showTocDialog = true }) {
                    Text(
                        text = "目录 (${session.currentChapter.index + 1}/${session.chapters.size.coerceAtLeast(1)})",
                        color = theme.textColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                TextButton(
                    onClick = { onSelectChapterIndex(session.currentChapter.index + 1) },
                    enabled = session.currentChapter.index + 1 < session.chapters.size
                ) {
                    Text("下一章 ➡", color = theme.textColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (showTocDialog) {
        Dialog(onDismissRequest = { showTocDialog = false }) {
            Card(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "《${session.book.title}》目录（共 ${session.chapters.size} 章）",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                        itemsIndexed(session.chapters) { idx, ch ->
                            val active = idx == session.currentChapter.index
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showTocDialog = false
                                        onSelectChapterIndex(idx)
                                    }
                                    .padding(vertical = 9.dp, horizontal = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = ch.title,
                                    fontSize = 13.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (active) {
                                    Text("阅读中", fontSize = 11.sp, color = StatusOkGreen)
                                }
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { showTocDialog = false }) { Text("关闭") }
                    }
                }
            }
        }
    }
}
