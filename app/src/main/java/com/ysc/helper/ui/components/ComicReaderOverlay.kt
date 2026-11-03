package com.ysc.helper.ui.components

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.ysc.helper.model.ComicChapterItem
import com.ysc.helper.model.ComicReaderSession
import com.ysc.helper.ui.theme.StatusOkGreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 轻量级带防盗链 Referer / User-Agent 与自动降采样保护的 Compose 网络图片组件
 */
@Composable
fun AsyncRefererImage(
    imageUrl: String,
    referer: String,
    userAgent: String,
    fetchBytes: suspend (url: String, referer: String, ua: String) -> ByteArray?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    maxDecodeWidthPx: Int = 1440,
    isComicPage: Boolean = false
) {
    var retryToken by remember(imageUrl) { mutableIntStateOf(0) }

    val decodeState by produceState<Pair<ImageBitmap?, Boolean>>(
        initialValue = null to true,
        key1 = imageUrl,
        key2 = retryToken
    ) {
        if (imageUrl.isBlank()) {
            value = null to false
            return@produceState
        }
        value = null to true
        val bytes = runCatching { fetchBytes(imageUrl, referer, userAgent) }.getOrNull()
        val bmp = if (bytes != null && bytes.isNotEmpty()) {
            withContext(Dispatchers.Default) {
                runCatching {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > maxDecodeWidthPx) {
                        sample *= 2
                    }
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
                }.getOrNull()
            }
        } else null
        value = bmp to false
    }

    val (bitmap, loading) = decodeState
    when {
        bitmap != null -> {
            val ratio = remember(bitmap) {
                if (bitmap.height > 0) bitmap.width.toFloat() / bitmap.height.toFloat() else 0.7f
            }
            val finalMod = if (isComicPage && ratio > 0.05f) {
                modifier.fillMaxWidth().aspectRatio(ratio)
            } else {
                modifier
            }
            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = if (isComicPage) ContentScale.FillWidth else contentScale,
                modifier = finalMod
            )
        }
        loading -> {
            Box(
                modifier = if (isComicPage) modifier.fillMaxWidth().height(260.dp) else modifier,
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
            }
        }
        else -> {
            Box(
                modifier = (if (isComicPage) modifier.fillMaxWidth().height(180.dp) else modifier)
                    .background(Color(0xFF1E293B))
                    .clickable { retryToken++ },
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = if (isComicPage) Icons.Default.Refresh else Icons.Default.BrokenImage,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.55f),
                        modifier = Modifier.size(22.dp)
                    )
                    if (isComicPage) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text("点击重新加载该页", fontSize = 11.sp, color = Color.White.copy(alpha = 0.7f))
                    }
                }
            }
        }
    }
}

/**
 * V5.0 全屏沉浸式竖屏条漫阅读器（支持上下话无缝切换、目录抽屉、收藏同步与防盗链高清图加载）
 */
@Composable
fun ComicReaderOverlay(
    session: ComicReaderSession,
    isFavorite: Boolean,
    fetchImageBytes: suspend (url: String, referer: String, ua: String) -> ByteArray?,
    onToggleFavorite: () -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onSelectChapter: (ComicChapterItem) -> Unit,
    onDismiss: () -> Unit
) {
    BackHandler(onBack = onDismiss)
    var showTocDialog by remember { mutableStateOf(false) }
    var showBars by remember { mutableStateOf(true) }
    val listState = rememberLazyListState()

    LaunchedEffect(session.currentChapter.chapterId) {
        listState.scrollToItem(0)
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF0B0F19)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            when {
                session.loading -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = StatusOkGreen)
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "正在解析「${session.currentChapter.title}」高清图页...",
                            color = Color.White,
                            fontSize = 13.sp
                        )
                    }
                }
                session.pageSet.imageUrls.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = session.error.ifBlank { "该章节暂无可用图页" },
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 14.sp
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = onPrevChapter) { Text("上一话") }
                            Button(onClick = onNextChapter) { Text("下一话") }
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable { showBars = !showBars },
                        contentPadding = PaddingValues(top = 56.dp, bottom = 72.dp)
                    ) {
                        itemsIndexed(
                            items = session.pageSet.imageUrls,
                            key = { idx, url -> "$idx|$url" }
                        ) { _, imgUrl ->
                            AsyncRefererImage(
                                imageUrl = imgUrl,
                                referer = session.pageSet.referer,
                                userAgent = session.pageSet.userAgent,
                                fetchBytes = fetchImageBytes,
                                isComicPage = true
                            )
                        }
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 20.dp, horizontal = 16.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly
                            ) {
                                OutlinedButton(onClick = onPrevChapter) {
                                    Icon(Icons.Default.SkipPrevious, contentDescription = null)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("上一话")
                                }
                                Button(onClick = onNextChapter) {
                                    Text("下一话")
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Icon(Icons.Default.SkipNext, contentDescription = null)
                                }
                            }
                        }
                    }
                }
            }

            if (showBars) {
                // 顶部栏
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(Color(0xD90F172A))
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = session.comic.title,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${session.currentChapter.title} · 共 ${session.pageSet.imageUrls.size} 页 (${session.comic.providerName})",
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = onToggleFavorite) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                            contentDescription = "收藏漫画",
                            tint = if (isFavorite) Color(0xFFFBBF24) else Color.White
                        )
                    }
                    IconButton(onClick = { showTocDialog = true }) {
                        Icon(Icons.AutoMirrored.Filled.FormatListBulleted, contentDescription = "章节目录", tint = Color.White)
                    }
                }

                // 底部快捷切章栏
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(Color(0xD90F172A))
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onPrevChapter) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = null, tint = Color.White)
                        Text("上一话", color = Color.White, fontSize = 12.sp)
                    }
                    val curPage = (listState.firstVisibleItemIndex + 1).coerceAtMost(session.pageSet.imageUrls.size.coerceAtLeast(1))
                    Text(
                        text = if (session.pageSet.imageUrls.isNotEmpty()) "第 $curPage / ${session.pageSet.imageUrls.size} 页" else "加载中",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    TextButton(onClick = onNextChapter) {
                        Text("下一话", color = StatusOkGreen, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Icon(Icons.Default.SkipNext, contentDescription = null, tint = StatusOkGreen)
                    }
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
                        text = "章节目录（共 ${session.chapters.size} 话）",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                        itemsIndexed(session.chapters) { _, ch ->
                            val active = ch.chapterId == session.currentChapter.chapterId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showTocDialog = false
                                        onSelectChapter(ch)
                                    }
                                    .padding(vertical = 9.dp, horizontal = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = ch.title,
                                    fontSize = 13.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                                if (active) {
                                    Text("当前阅读", fontSize = 11.sp, color = StatusOkGreen)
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
