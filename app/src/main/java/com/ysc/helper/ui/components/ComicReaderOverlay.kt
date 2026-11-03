package com.ysc.helper.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.ysc.helper.model.ComicLoadedChapterBlock
import com.ysc.helper.model.ComicReaderSession
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusOkGreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * 28MB 内存级已解码 ImageBitmap LRU 缓存 + 页面宽高比记忆池：
 * 1. 条漫页默认使用 RGB_565 解码（内存减半、解码速度翻倍）；
 * 2. 上下回滑已看过的页面或网格封面时，首帧 0ms 同步命中直接渲染，彻底消除二次转圈与重解码卡顿！
 */
private object DecodedComicBitmapPool {
    private val bitmapLru = object : LruCache<String, ImageBitmap>(28 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int {
            return (value.width * value.height * 2).coerceAtLeast(1024)
        }
    }
    val ratioCache = ConcurrentHashMap<String, Float>()

    fun get(key: String): ImageBitmap? = synchronized(bitmapLru) { bitmapLru.get(key) }

    fun put(key: String, bmp: ImageBitmap) {
        synchronized(bitmapLru) { bitmapLru.put(key, bmp) }
        if (bmp.width > 0 && bmp.height > 0) {
            if (ratioCache.size > 2000) ratioCache.clear()
            ratioCache[key] = bmp.width.toFloat() / bmp.height.toFloat()
        }
    }
}

/**
 * 轻量级带防盗链 Referer / User-Agent、双层缓存瞬时命中与自动降采样保护的 Compose 网络图片组件
 */
@Composable
fun AsyncRefererImage(
    imageUrl: String,
    referer: String,
    userAgent: String,
    fetchBytes: suspend (url: String, referer: String, ua: String) -> ByteArray?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    maxDecodeWidthPx: Int = 0,
    isComicPage: Boolean = false,
    pageHintLabel: String = ""
) {
    var retryToken by remember(imageUrl) { mutableIntStateOf(0) }
    val targetMaxWidth = if (maxDecodeWidthPx > 0) maxDecodeWidthPx else if (isComicPage) 1280 else 480
    val cacheKey = "$targetMaxWidth|$imageUrl"
    val memHit = remember(cacheKey, retryToken) {
        if (retryToken == 0 && imageUrl.isNotBlank()) DecodedComicBitmapPool.get(cacheKey) else null
    }

    val decodeState by produceState<Pair<ImageBitmap?, Boolean>>(
        initialValue = if (memHit != null) (memHit to false) else (null to imageUrl.isNotBlank()),
        key1 = cacheKey,
        key2 = retryToken
    ) {
        if (imageUrl.isBlank()) {
            value = null to false
            return@produceState
        }
        if (retryToken == 0) {
            DecodedComicBitmapPool.get(cacheKey)?.let { hit ->
                value = hit to false
                return@produceState
            }
        }
        value = null to true
        val bytes = runCatching { fetchBytes(imageUrl, referer, userAgent) }.getOrNull()
        val bmp = if (bytes != null && bytes.isNotEmpty()) {
            withContext(Dispatchers.Default) {
                runCatching {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > targetMaxWidth) {
                        sample *= 2
                    }
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = if (isComicPage) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
                    }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
                }.getOrNull()
            }
        } else null
        if (bmp != null) {
            DecodedComicBitmapPool.put(cacheKey, bmp)
        }
        value = bmp to false
    }

    val (bitmap, loading) = decodeState
    val knownRatio = DecodedComicBitmapPool.ratioCache[cacheKey]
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
            val placeholderMod = if (isComicPage) {
                if (knownRatio != null && knownRatio > 0.05f) {
                    modifier.fillMaxWidth().aspectRatio(knownRatio)
                } else {
                    modifier.fillMaxWidth().height(260.dp)
                }
            } else modifier
            Box(
                modifier = placeholderMod,
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = StatusOkGreen)
                    if (isComicPage && pageHintLabel.isNotBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(pageHintLabel, fontSize = 11.sp, color = Color.White.copy(alpha = 0.62f))
                    }
                }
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

private sealed class ComicStreamEntry(val itemKey: String) {
    data class ChapterBanner(
        val chapter: ComicChapterItem,
        val pageCount: Int
    ) : ComicStreamEntry("banner:${chapter.chapterId}")

    data class PageImage(
        val chapter: ComicChapterItem,
        val pageIndexInChapter: Int,
        val totalPagesInChapter: Int,
        val imageUrl: String,
        val referer: String,
        val userAgent: String
    ) : ComicStreamEntry("img:${chapter.chapterId}:$pageIndexInChapter:$imageUrl")
}

/**
 * V5.1 全屏沉浸式竖屏条漫连续阅读器（Requirement 1）：
 * 1. 当前话尚未看完（距离底部 ≤ 5 张图）时，后台自动提前预加载下一话图页序列并预热首屏图片进 24MB LRU 缓存；
 * 2. 自动无缝把下一话拼接到连续阅读流末尾，滑到底直接丝滑进入下一话，零打断；
 * 3. 页内滑动时同时提前 3 页预拉取后续图片字节；
 * 4. 内置硬件级屏幕亮度无级调节 + 夜间超暗滤镜叠层。
 */
@Composable
fun ComicReaderOverlay(
    session: ComicReaderSession,
    isFavorite: Boolean,
    fetchImageBytes: suspend (url: String, referer: String, ua: String) -> ByteArray?,
    onToggleFavorite: () -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onPreloadAndAppendNextChapter: () -> Unit,
    onChapterViewportChanged: (ComicChapterItem) -> Unit,
    onSelectChapter: (ComicChapterItem) -> Unit,
    onDismiss: () -> Unit
) {
    BackHandler(onBack = onDismiss)
    var showTocDialog by remember { mutableStateOf(false) }
    var showBars by remember { mutableStateOf(false) }
    var showBrightnessRow by remember { mutableStateOf(false) }
    var followSystemBrightness by rememberSaveable { mutableStateOf(true) }
    var customBrightness by rememberSaveable { mutableFloatStateOf(0.65f) }

    ApplyReaderWindowBrightness(
        followSystem = followSystemBrightness,
        brightness = customBrightness
    )

    val listState = rememberLazyListState()

    val effectiveBlocks = remember(session.loadedBlocks, session.currentChapter, session.pageSet) {
        session.loadedBlocks.ifEmpty {
            if (session.pageSet.imageUrls.isNotEmpty()) {
                listOf(ComicLoadedChapterBlock(session.currentChapter, session.pageSet))
            } else emptyList()
        }
    }

    val streamEntries = remember(effectiveBlocks) {
        val out = ArrayList<ComicStreamEntry>(effectiveBlocks.sumOf { it.pageSet.imageUrls.size + 1 })
        for (blk in effectiveBlocks) {
            val urls = blk.pageSet.imageUrls
            out.add(ComicStreamEntry.ChapterBanner(blk.chapter, urls.size))
            urls.forEachIndexed { idx, u ->
                out.add(
                    ComicStreamEntry.PageImage(
                        chapter = blk.chapter,
                        pageIndexInChapter = idx,
                        totalPagesInChapter = urls.size,
                        imageUrl = u,
                        referer = blk.pageSet.referer,
                        userAgent = blk.pageSet.userAgent
                    )
                )
            }
        }
        out
    }

    // 当用户主动跳选新起始话（loadedBlocks 重置为单话）时回到顶部
    val rootFirstChapterId = effectiveBlocks.firstOrNull()?.chapter?.chapterId ?: session.currentChapter.chapterId
    LaunchedEffect(rootFirstChapterId) {
        listState.scrollToItem(0)
    }

    val firstVisibleIdx by remember { derivedStateOf { listState.firstVisibleItemIndex } }
    val lastVisibleIdx by remember {
        derivedStateOf { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
    }

    // 1. 当前页向后 8 张图并发滑窗提前预热（由底层单飞池托管，快速滑动绝不中断正在下载的图片流！）
    LaunchedEffect(lastVisibleIdx, streamEntries.size) {
        if (streamEntries.isEmpty()) return@LaunchedEffect
        val start = (lastVisibleIdx + 1).coerceAtLeast(0)
        val end = (lastVisibleIdx + 8).coerceAtMost(streamEntries.lastIndex)
        if (start > end) return@LaunchedEffect
        coroutineScope {
            for (i in start..end) {
                val entry = streamEntries.getOrNull(i) as? ComicStreamEntry.PageImage ?: continue
                launch(Dispatchers.IO) {
                    runCatching { fetchImageBytes(entry.imageUrl, entry.referer, entry.userAgent) }
                }
            }
        }
    }

    // 2. 看完之前提前加载并自动无缝续接下一话（距离当前已加载流末尾 ≤ 8 项即触发！）
    LaunchedEffect(lastVisibleIdx, streamEntries.size, session.preloadingNext) {
        if (streamEntries.isNotEmpty() && !session.preloadingNext) {
            val remaining = streamEntries.lastIndex - lastVisibleIdx
            if (remaining <= 8) {
                onPreloadAndAppendNextChapter()
            }
        }
    }

    // 3. 实时同步当前视口所在话数与页码进度
    val currentVisibleEntry = streamEntries.getOrNull(firstVisibleIdx.coerceIn(0, (streamEntries.size - 1).coerceAtLeast(0)))
    val visibleChapter = when (currentVisibleEntry) {
        is ComicStreamEntry.ChapterBanner -> currentVisibleEntry.chapter
        is ComicStreamEntry.PageImage -> currentVisibleEntry.chapter
        null -> session.currentChapter
    }

    LaunchedEffect(visibleChapter.chapterId) {
        if (visibleChapter.chapterId != session.currentChapter.chapterId) {
            onChapterViewportChanged(visibleChapter)
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF0B0F19)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            when {
                session.loading && streamEntries.isEmpty() -> {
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
                streamEntries.isEmpty() -> {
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
                        contentPadding = PaddingValues(top = 24.dp, bottom = 64.dp)
                    ) {
                        itemsIndexed(
                            items = streamEntries,
                            key = { _, item -> item.itemKey }
                        ) { _, entry ->
                            when (entry) {
                                is ComicStreamEntry.ChapterBanner -> {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(Color(0xFF111827))
                                            .padding(vertical = 10.dp, horizontal = 16.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "—— ${entry.chapter.title}（共 ${entry.pageCount} 页）——",
                                            color = StatusOkGreen,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                is ComicStreamEntry.PageImage -> {
                                    AsyncRefererImage(
                                        imageUrl = entry.imageUrl,
                                        referer = entry.referer,
                                        userAgent = entry.userAgent,
                                        fetchBytes = fetchImageBytes,
                                        isComicPage = true,
                                        pageHintLabel = "第 ${entry.pageIndexInChapter + 1}/${entry.totalPagesInChapter} 页"
                                    )
                                }
                            }
                        }

                        item(key = "stream_footer_status") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 22.dp, horizontal = 16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                if (session.preloadingNext) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = StatusOkGreen
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "正在自动预加载并续接下一话...",
                                            color = StatusOkGreen,
                                            fontSize = 12.sp
                                        )
                                    }
                                } else {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceEvenly
                                    ) {
                                        OutlinedButton(onClick = onPrevChapter) {
                                            Icon(Icons.Default.SkipPrevious, contentDescription = null)
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("上一话")
                                        }
                                        Button(onClick = onNextChapter) {
                                            Text("手动下一话")
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Icon(Icons.Default.SkipNext, contentDescription = null)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 沉浸状态下右下角微型页码角标（不遮挡画面）
            if (!showBars && streamEntries.isNotEmpty()) {
                val pageInfoText = when (currentVisibleEntry) {
                    is ComicStreamEntry.PageImage ->
                        "${currentVisibleEntry.chapter.title} · ${currentVisibleEntry.pageIndexInChapter + 1}/${currentVisibleEntry.totalPagesInChapter}"
                    else -> visibleChapter.title
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(end = 10.dp, bottom = 6.dp)
                        .background(Color(0x990F172A), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(text = pageInfoText, color = Color.White.copy(alpha = 0.78f), fontSize = 10.sp)
                }
            }

            if (showBars) {
                // 顶部栏
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(Color(0xE60F172A))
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
                            text = "${visibleChapter.title} · 已连载缓存 ${effectiveBlocks.size} 话 (${session.comic.providerName})",
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = { showBrightnessRow = !showBrightnessRow }) {
                        Icon(
                            imageVector = Icons.Default.Brightness6,
                            contentDescription = "亮度调节",
                            tint = if (!followSystemBrightness) StatusOkGreen else Color.White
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

                // 底部快捷切章 + 亮度调节抽屉栏
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(Color(0xEC0F172A))
                        .navigationBarsPadding()
                ) {
                    if (showBrightnessRow) {
                        ReaderBrightnessBar(
                            followSystem = followSystemBrightness,
                            brightness = customBrightness,
                            tintColor = Color.White,
                            onToggleFollowSystem = { followSystemBrightness = it },
                            onBrightnessChange = { customBrightness = it }
                        )
                        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
                    } else {
                        ReaderBrightnessBar(
                            followSystem = followSystemBrightness,
                            brightness = customBrightness,
                            tintColor = Color.White,
                            onToggleFollowSystem = { followSystemBrightness = it },
                            onBrightnessChange = { customBrightness = it }
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = onPrevChapter) {
                            Icon(Icons.Default.SkipPrevious, contentDescription = null, tint = Color.White)
                            Text("上一话", color = Color.White, fontSize = 12.sp)
                        }
                        val pageDesc = when (currentVisibleEntry) {
                            is ComicStreamEntry.PageImage ->
                                "第 ${currentVisibleEntry.pageIndexInChapter + 1}/${currentVisibleEntry.totalPagesInChapter} 页 · 自动连载已开启"
                            else -> "点击屏幕隐藏工具栏"
                        }
                        Text(
                            text = pageDesc,
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        TextButton(onClick = onNextChapter) {
                            Text("下一话", color = StatusOkGreen, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Icon(Icons.Default.SkipNext, contentDescription = null, tint = StatusOkGreen)
                        }
                    }
                }
            }

            // 超暗护眼软件遮罩叠层
            ReaderSoftwareDimVeil(
                followSystem = followSystemBrightness,
                brightness = customBrightness
            )
        }
    }

    if (showTocDialog) {
        Dialog(onDismissRequest = { showTocDialog = false }) {
            Card(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 540.dp)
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
                            val active = ch.chapterId == visibleChapter.chapterId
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
                                    fontWeight = if (active) FontWeight.ExtraBold else FontWeight.Normal,
                                    color = if (active) PrimaryBlue else MaterialTheme.colorScheme.onSurface
                                )
                                if (active) {
                                    Text("当前阅读", fontSize = 11.sp, color = StatusOkGreen, fontWeight = FontWeight.Bold)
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
