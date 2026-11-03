package com.ysc.helper.ui.components

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.AutoMode
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TextDecrease
import androidx.compose.material.icons.filled.TextIncrease
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.ysc.helper.model.NovelReaderSession
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusOkGreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class NovelPageTurnMode(val label: String) {
    HORIZONTAL_PAGER("左右翻页"),
    VERTICAL_SCROLL("上下滚动")
}

enum class NovelThemeStyle(val label: String, val bg: Color, val fg: Color, val barBg: Color) {
    PAPER("羊皮护眼", Color(0xFFF6F1E3), Color(0xFF2B251C), Color(0xF2EFE7D3)),
    GREEN("豆沙绿", Color(0xFFDCECD8), Color(0xFF1E2D1E), Color(0xF2CCE2C6)),
    NIGHT("暗夜沉浸", Color(0xFF0F172A), Color(0xFFCBD5E1), Color(0xF20B1120))
}

/**
 * 单页切片：记录该页在当前章节原始正文中的精确字符偏移区间 [startCharOffset, endCharOffset)，
 * 确保无论横竖屏或字号如何调整，均可通过 charOffset 100% 精准找回上次阅读的那句话！
 */
internal data class NovelPaginatedPage(
    val index: Int,
    val text: String,
    val startCharOffset: Int,
    val endCharOffset: Int
)

/**
 * 规整化后的章节排版文本（段首两全角空格、段落间单换行紧凑排版，避免双空行浪费下半屏空间）
 * 同时维护展示字符下标 -> 原始正文字符下标的 O(1) 精确映射表。
 */
internal class NormalizedNovelChapter(
    val displayBody: String,
    val displayToRawOffset: IntArray
) {
    fun rawOffsetAt(displayIndex: Int): Int {
        if (displayToRawOffset.isEmpty()) return 0
        return displayToRawOffset[displayIndex.coerceIn(0, displayToRawOffset.lastIndex)]
    }
}

internal fun normalizeNovelChapterForPagination(rawContent: String): NormalizedNovelChapter {
    if (rawContent.isBlank()) {
        return NormalizedNovelChapter("", intArrayOf(0))
    }
    val sb = StringBuilder(rawContent.length + 64)
    var mapArr = IntArray(rawContent.length + 128)
    var mapSize = 0

    fun recordChar(ch: Char, rawOff: Int) {
        if (mapSize >= mapArr.size) {
            mapArr = mapArr.copyOf(mapArr.size * 2)
        }
        mapArr[mapSize++] = rawOff
        sb.append(ch)
    }

    var cursor = 0
    val len = rawContent.length
    while (cursor < len) {
        val nlIdx = rawContent.indexOf('\n', cursor)
        val lineEndExcl = if (nlIdx >= 0) nlIdx else len
        val nextCursor = if (nlIdx >= 0) nlIdx + 1 else len

        var trimStart = cursor
        while (trimStart < lineEndExcl &&
            (rawContent[trimStart].isWhitespace() || rawContent[trimStart] == '\u3000')
        ) {
            trimStart++
        }
        var trimEnd = lineEndExcl
        while (trimEnd > trimStart &&
            (rawContent[trimEnd - 1].isWhitespace() || rawContent[trimEnd - 1] == '\u3000')
        ) {
            trimEnd--
        }

        if (trimStart < trimEnd) {
            if (sb.isNotEmpty()) {
                recordChar('\n', trimStart)
            }
            recordChar('\u3000', trimStart)
            recordChar('\u3000', trimStart)
            for (i in trimStart until trimEnd) {
                recordChar(rawContent[i], i)
            }
        }
        cursor = nextCursor
    }

    if (mapSize >= mapArr.size) {
        mapArr = mapArr.copyOf(mapSize + 1)
    }
    mapArr[mapSize++] = len
    return NormalizedNovelChapter(
        displayBody = sb.toString(),
        displayToRawOffset = mapArr.copyOf(mapSize)
    )
}

/**
 * 基于真实排版行高坐标（Compose TextMeasurer / StaticLayout）的像素级满屏分页核心：
 * 每一页严格装入当前可用像素高度能容纳的最后一行，彻底根治“只有上半屏有字、下半屏留白”或底部裁切问题！
 */
internal fun packMeasuredLinesIntoPages(
    norm: NormalizedNovelChapter,
    lineTops: FloatArray,
    lineBottoms: FloatArray,
    lineStarts: IntArray,
    lineEnds: IntArray,
    firstPageBudgetPx: Float,
    normalPageBudgetPx: Float
): List<NovelPaginatedPage> {
    val lineCount = lineTops.size
    if (norm.displayBody.isBlank() || lineCount == 0) {
        return listOf(NovelPaginatedPage(0, "", 0, 0))
    }

    val safeNormalBudget = normalPageBudgetPx.coerceAtLeast(120f)
    val safeFirstBudget = firstPageBudgetPx.coerceIn(safeNormalBudget * 0.45f, safeNormalBudget)
    val pages = ArrayList<NovelPaginatedPage>()
    var startLine = 0

    while (startLine < lineCount) {
        val budget = if (pages.isEmpty()) safeFirstBudget else safeNormalBudget
        val pageTop = lineTops[startLine]
        var endLine = startLine
        while (endLine + 1 < lineCount && (lineBottoms[endLine + 1] - pageTop) <= budget + 0.5f) {
            endLine++
        }
        val dispStart = lineStarts[startLine].coerceIn(0, norm.displayBody.length)
        val dispEnd = lineEnds[endLine].coerceIn(dispStart, norm.displayBody.length)
        val rawSlice = norm.displayBody.substring(dispStart, dispEnd).trimEnd('\n', '\r')
        val startRaw = norm.rawOffsetAt(dispStart)
        val endRaw = norm.rawOffsetAt(dispEnd).coerceAtLeast(startRaw)

        if (rawSlice.isNotEmpty() || pages.isEmpty()) {
            pages.add(
                NovelPaginatedPage(
                    index = pages.size,
                    text = rawSlice,
                    startCharOffset = startRaw,
                    endCharOffset = endRaw
                )
            )
        }
        startLine = endLine + 1
    }

    if (pages.isEmpty()) {
        pages.add(NovelPaginatedPage(0, norm.displayBody, 0, norm.rawOffsetAt(norm.displayBody.length)))
    }
    return pages
}

/**
 * 纯逻辑兜底分页器（供未完成像素测量首帧及 JVM 单元测试使用）：
 * 采用紧凑单换行段落与精确视觉行累加，不再因 `\n\n` 双空行导致页面下半屏空置。
 */
internal fun paginateNovelChapterText(
    rawContent: String,
    maxCharsPerPage: Int,
    maxLinesPerPage: Int = 24,
    approxCharsPerLine: Int = 20
): List<NovelPaginatedPage> {
    val norm = normalizeNovelChapterForPagination(rawContent)
    if (norm.displayBody.isBlank()) {
        return listOf(NovelPaginatedPage(0, "", 0, 0))
    }
    val safeLineWidth = approxCharsPerLine.coerceIn(12, 52)
    val safeMaxLines = maxLinesPerPage.coerceIn(8, 56)
    val safeMaxChars = maxCharsPerPage.coerceAtLeast(safeLineWidth * safeMaxLines)

    // 将每个自然段按 safeLineWidth 切分为视觉行，然后复用 packMeasuredLinesIntoPages 满屏装填
    val tops = ArrayList<Float>()
    val bottoms = ArrayList<Float>()
    val starts = ArrayList<Int>()
    val ends = ArrayList<Int>()
    val unitLinePx = 30f
    var curY = 0f

    var cursor = 0
    val text = norm.displayBody
    while (cursor < text.length) {
        val nl = text.indexOf('\n', cursor)
        val paraEnd = if (nl >= 0) nl else text.length
        var pPos = cursor
        while (pPos < paraEnd) {
            val lEnd = minOf(paraEnd, pPos + safeLineWidth)
            val isLastLineOfPara = lEnd >= paraEnd
            val endWithNewline = if (isLastLineOfPara && nl >= 0) nl + 1 else lEnd
            tops.add(curY)
            curY += unitLinePx
            bottoms.add(curY)
            starts.add(pPos)
            ends.add(endWithNewline)
            pPos = lEnd
        }
        cursor = if (nl >= 0) nl + 1 else text.length
    }

    val effectiveBudgetLines = minOf(safeMaxLines, (safeMaxChars / safeLineWidth).coerceAtLeast(8))
    val normalBudgetPx = effectiveBudgetLines * unitLinePx
    val firstBudgetPx = (effectiveBudgetLines - 2).coerceAtLeast(6) * unitLinePx

    return packMeasuredLinesIntoPages(
        norm = norm,
        lineTops = tops.toFloatArray(),
        lineBottoms = bottoms.toFloatArray(),
        lineStarts = starts.toIntArray(),
        lineEnds = ends.toIntArray(),
        firstPageBudgetPx = firstBudgetPx,
        normalPageBudgetPx = normalBudgetPx
    )
}

internal fun findPageIndexForCharOffset(pages: List<NovelPaginatedPage>, charOffset: Int): Int {
    if (pages.isEmpty() || charOffset <= 0) return 0
    val exact = pages.indexOfFirst { charOffset in it.startCharOffset until it.endCharOffset.coerceAtLeast(it.startCharOffset + 1) }
    if (exact >= 0) return exact
    val closest = pages.indexOfLast { it.startCharOffset <= charOffset }
    return if (closest >= 0) closest else 0
}

private fun buildHighlightedAnnotatedText(text: String, snippet: String): AnnotatedString {
    if (snippet.isBlank()) return AnnotatedString(text)
    val probe = snippet.trim().take(28)
    if (probe.length < 3) return AnnotatedString(text)
    val idx = text.indexOf(probe, ignoreCase = true)
    if (idx < 0) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        addStyle(
            style = SpanStyle(
                background = Color(0xFFFDE047),
                color = Color(0xFF7C2D12),
                fontWeight = FontWeight.ExtraBold
            ),
            start = idx,
            end = (idx + probe.length).coerceAtMost(text.length)
        )
    }
}

/**
 * V5.1 小说全屏沉浸式阅读器（Requirements 2, 6, 7）：
 * - 全屏无干扰沉浸阅读：默认隐藏系统状态栏/导航栏与一切多余工具栏，点击屏幕中央 1/3 区域呼出/收起设置菜单；
 * - 左右翻页 + 上下滚动双模式：左右翻页支持手势滑动与左 1/3 上一页、右 1/3 下一页单手点击翻页；
 * - 自动翻页 + 自动加载下一章：支持 3~20 秒可调自动翻页/自动滚屏，读至章末无缝自动加载并进入下一章，后台提前预缓存下一章；
 * - 毫秒级精准断点记忆：实时记录（章节索引 + 精确字符偏移 + 页码 + 滚动偏移），下次点进书籍直接秒跳至上次读到的那一页，零手动翻找；
 * - 超长目录滑条快选 + 一键跳第 N 章、亮度调节、广告命中高亮定位、一键换书源。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NovelReaderOverlay(
    session: NovelReaderSession,
    isFavorite: Boolean,
    isDownloadingBook: Boolean,
    downloadProgressText: String,
    onToggleFavorite: () -> Unit,
    onDownloadBook: () -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onPreloadNextChapter: () -> Unit,
    onSaveExactProgress: (
        chapterIndex: Int,
        charOffset: Int,
        pageIndex: Int,
        scrollIndex: Int,
        scrollOffset: Int
    ) -> Unit,
    onSelectChapterIndex: (Int) -> Unit,
    onSwitchBookSource: () -> Unit,
    onDismiss: () -> Unit
) {
    BackHandler(onBack = onDismiss)
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    // 默认沉浸全屏：隐藏所有工具栏与非必要设置，仅在点击屏幕中央时显示
    var showHud by remember { mutableStateOf(false) }
    var showSettingsPanel by remember { mutableStateOf(false) }
    var showTocDialog by remember { mutableStateOf(false) }

    var themeIndex by rememberSaveable { mutableIntStateOf(0) }
    var fontSizeSp by rememberSaveable { mutableIntStateOf(18) }
    var pageTurnModeOrdinal by rememberSaveable { mutableIntStateOf(NovelPageTurnMode.HORIZONTAL_PAGER.ordinal) }
    var autoPageTurnEnabled by rememberSaveable { mutableStateOf(false) }
    var autoPageIntervalSec by rememberSaveable { mutableFloatStateOf(8f) }
    var autoLoadNextChapter by rememberSaveable { mutableStateOf(true) }
    var followSystemBrightness by rememberSaveable { mutableStateOf(true) }
    var customBrightness by rememberSaveable { mutableFloatStateOf(0.65f) }

    val pageTurnMode = NovelPageTurnMode.entries.getOrElse(pageTurnModeOrdinal) { NovelPageTurnMode.HORIZONTAL_PAGER }
    val theme = NovelThemeStyle.entries[themeIndex.coerceIn(0, NovelThemeStyle.entries.lastIndex)]

    ApplyReaderWindowBrightness(
        followSystem = followSystemBrightness,
        brightness = customBrightness
    )

    // 真正全屏阅读：隐藏系统状态栏与底部导航栏，呼出 HUD 或退出阅读器时自动恢复
    DisposableEffect(showHud) {
        val activity = context as? Activity
        val window = activity?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, view)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (!showHud) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            val act = context as? Activity
            val win = act?.window
            if (win != null) {
                WindowCompat.getInsetsController(win, view).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // 自动翻页开启时保持屏幕常亮
    DisposableEffect(autoPageTurnEnabled) {
        val prev = view.keepScreenOn
        if (autoPageTurnEnabled) view.keepScreenOn = true
        onDispose { view.keepScreenOn = prev }
    }

    // 章节加载完成后立即后台静默预缓存下一章，实现章末无缝秒切下一章
    LaunchedEffect(session.currentChapter.index, session.loading, session.contentText) {
        if (!session.loading && !session.contentText.isBlank()) {
            delay(400)
            onPreloadNextChapter()
        }
    }

    // 首次精准跳转提示角标（2.2秒后自动消失）
    var restoredBannerText by remember { mutableStateOf("") }
    LaunchedEffect(session.book.id) {
        if (session.highlightSnippet.isNotBlank()) {
            restoredBannerText = "🔍 已定位至检测命中位置（第 ${session.currentChapter.index + 1} 章）"
            delay(2800)
            restoredBannerText = ""
        } else if (session.initialCharOffset > 0 || session.initialPageIndex > 0 || session.initialScrollIndex > 0 || session.currentChapter.index > 0) {
            restoredBannerText = "📍 已自动跳转至上次阅读位置（第 ${session.currentChapter.index + 1} 章）"
            delay(2200)
            restoredBannerText = ""
        }
    }

    val listState = rememberLazyListState()
    val rawContent = session.contentText
    val paragraphs = remember(rawContent) {
        rawContent.lines().map { it.trim().trim('\u3000') }.filter { it.isNotEmpty() }
    }
    // 竖向滚动段落起始偏移表，用于竖滚 <-> 左右翻页无损互通阅读位置
    val paragraphOffsets = remember(paragraphs, rawContent) {
        val offsets = IntArray(paragraphs.size)
        var pos = 0
        paragraphs.forEachIndexed { idx, p ->
            val found = rawContent.indexOf(p, pos)
            if (found >= 0) {
                offsets[idx] = found
                pos = found + p.length
            } else {
                offsets[idx] = pos
            }
        }
        offsets
    }

    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer(cacheSize = 8)
    var measuredBodyBoxPx by remember { mutableStateOf(IntSize.Zero) }

    val bodyTextStyle = remember(fontSizeSp) {
        TextStyle(
            fontSize = fontSizeSp.sp,
            lineHeight = (fontSizeSp * 1.56f).sp,
            platformStyle = PlatformTextStyle(includeFontPadding = false),
            lineHeightStyle = LineHeightStyle(
                alignment = LineHeightStyle.Alignment.Proportional,
                trim = LineHeightStyle.Trim.None
            )
        )
    }
    val chapterTitleStyle = remember(fontSizeSp) {
        TextStyle(
            fontSize = (fontSizeSp + 3).sp,
            lineHeight = ((fontSizeSp + 3) * 1.35f).sp,
            fontWeight = FontWeight.Bold,
            platformStyle = PlatformTextStyle(includeFontPadding = false)
        )
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = theme.bg
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val fallbackWidthPx = with(density) {
                (maxWidth - 36.dp).coerceAtLeast(240.dp).roundToPx()
            }
            val fallbackHeightPx = with(density) {
                (maxHeight - 64.dp).coerceAtLeast(360.dp).roundToPx()
            }
            val viewportWidthPx = if (measuredBodyBoxPx.width > 120) measuredBodyBoxPx.width else fallbackWidthPx
            val viewportHeightPx = if (measuredBodyBoxPx.height > 200) measuredBodyBoxPx.height else fallbackHeightPx
            val titleGapPx = with(density) { 8.dp.roundToPx() }

            val normalizedChapter = remember(rawContent) {
                normalizeNovelChapterForPagination(rawContent)
            }

            val pages = remember(
                normalizedChapter,
                session.currentChapter.title,
                viewportWidthPx,
                viewportHeightPx,
                bodyTextStyle,
                chapterTitleStyle,
                density.density,
                density.fontScale
            ) {
                if (normalizedChapter.displayBody.isBlank()) {
                    listOf(NovelPaginatedPage(0, "", 0, 0))
                } else {
                    val safeWidth = viewportWidthPx.coerceAtLeast(180)
                    val titleText = session.currentChapter.title.ifBlank { "正文" }
                    val titleMeasured = textMeasurer.measure(
                        text = AnnotatedString(titleText),
                        style = chapterTitleStyle,
                        constraints = Constraints(maxWidth = safeWidth)
                    )
                    val firstPageBudget = (viewportHeightPx - titleMeasured.size.height - titleGapPx - 2).toFloat()
                    val bodyLayout = textMeasurer.measure(
                        text = AnnotatedString(normalizedChapter.displayBody),
                        style = bodyTextStyle,
                        constraints = Constraints(maxWidth = safeWidth)
                    )
                    val lc = bodyLayout.lineCount
                    val tops = FloatArray(lc) { bodyLayout.getLineTop(it) }
                    val bottoms = FloatArray(lc) { bodyLayout.getLineBottom(it) }
                    val starts = IntArray(lc) { bodyLayout.getLineStart(it) }
                    val ends = IntArray(lc) { bodyLayout.getLineEnd(it, visibleEnd = false) }
                    packMeasuredLinesIntoPages(
                        norm = normalizedChapter,
                        lineTops = tops,
                        lineBottoms = bottoms,
                        lineStarts = starts,
                        lineEnds = ends,
                        firstPageBudgetPx = firstPageBudget,
                        normalPageBudgetPx = (viewportHeightPx - 2).toFloat()
                    )
                }
            }

            val initialPageForChapter = remember(session.currentChapter.index, pages.size, session.initialCharOffset, session.initialPageIndex) {
                when {
                    session.initialCharOffset > 0 -> findPageIndexForCharOffset(pages, session.initialCharOffset)
                    session.initialPageIndex > 0 -> session.initialPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                    else -> 0
                }
            }

            val pagerState = rememberPagerState(
                initialPage = initialPageForChapter.coerceIn(0, (pages.size - 1).coerceAtLeast(0)),
                pageCount = { pages.size.coerceAtLeast(1) }
            )

            // 章节或断点切换后立即同步定位到精确页码 / 滚动段落（无需手动翻找）
            var restoredChapterToken by remember { mutableStateOf("") }
            val currentToken = "${session.book.id}#${session.currentChapter.index}#${rawContent.length}#${session.initialCharOffset}"
            LaunchedEffect(currentToken, pages.size, pageTurnMode) {
                if (rawContent.isBlank()) return@LaunchedEffect
                if (restoredChapterToken != currentToken) {
                    restoredChapterToken = currentToken
                    val targetPage = when {
                        session.initialCharOffset > 0 -> findPageIndexForCharOffset(pages, session.initialCharOffset)
                        session.initialPageIndex > 0 -> session.initialPageIndex.coerceIn(0, pages.lastIndex.coerceAtLeast(0))
                        else -> 0
                    }
                    if (pageTurnMode == NovelPageTurnMode.HORIZONTAL_PAGER) {
                        pagerState.scrollToPage(targetPage)
                    } else {
                        val targetPara = when {
                            session.initialScrollIndex > 0 -> session.initialScrollIndex.coerceIn(0, paragraphs.size)
                            session.initialCharOffset > 0 -> {
                                val pIdx = paragraphOffsets.indexOfLast { it <= session.initialCharOffset }.coerceAtLeast(0)
                                (pIdx + 1).coerceAtMost(paragraphs.size)
                            }
                            else -> 0
                        }
                        listState.scrollToItem(targetPara, session.initialScrollOffset.coerceAtLeast(0))
                    }
                }
            }

            // 实时持久化精确进度（防抖 + 退出立即落盘）
            val currentPagerPage = pagerState.currentPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
            val currentVerticalIdx by remember { derivedStateOf { listState.firstVisibleItemIndex } }
            val currentVerticalOffset by remember { derivedStateOf { listState.firstVisibleItemScrollOffset } }

            val activeCharOffset = remember(
                pageTurnMode,
                currentPagerPage,
                pages,
                currentVerticalIdx,
                paragraphOffsets
            ) {
                if (pageTurnMode == NovelPageTurnMode.HORIZONTAL_PAGER) {
                    pages.getOrNull(currentPagerPage)?.startCharOffset ?: 0
                } else {
                    val pIdx = (currentVerticalIdx - 1).coerceIn(0, (paragraphOffsets.size - 1).coerceAtLeast(0))
                    if (currentVerticalIdx <= 0) 0 else paragraphOffsets.getOrElse(pIdx) { 0 }
                }
            }

            LaunchedEffect(
                session.currentChapter.index,
                activeCharOffset,
                currentPagerPage,
                currentVerticalIdx,
                currentVerticalOffset,
                rawContent.isNotEmpty()
            ) {
                if (rawContent.isEmpty() || session.loading) return@LaunchedEffect
                delay(280)
                onSaveExactProgress(
                    session.currentChapter.index,
                    activeCharOffset,
                    currentPagerPage,
                    currentVerticalIdx,
                    currentVerticalOffset
                )
            }

            DisposableEffect(session.book.id) {
                onDispose {
                    if (rawContent.isNotEmpty()) {
                        onSaveExactProgress(
                            session.currentChapter.index,
                            activeCharOffset,
                            currentPagerPage,
                            currentVerticalIdx,
                            currentVerticalOffset
                        )
                    }
                }
            }

            // 自动翻页定时器 + 章末自动加载下一章
            var autoProgressFraction by remember { mutableFloatStateOf(0f) }
            LaunchedEffect(
                autoPageTurnEnabled,
                autoPageIntervalSec,
                pageTurnMode,
                session.currentChapter.index,
                pages.size,
                session.loading,
                showHud
            ) {
                autoProgressFraction = 0f
                if (!autoPageTurnEnabled || session.loading || rawContent.isBlank() || showHud) return@LaunchedEffect
                if (pageTurnMode == NovelPageTurnMode.HORIZONTAL_PAGER) {
                    while (autoPageTurnEnabled) {
                        val totalMs = (autoPageIntervalSec * 1000f).toLong().coerceAtLeast(2500L)
                        val stepMs = 100L
                        var elapsed = 0L
                        while (elapsed < totalMs && autoPageTurnEnabled && !showHud) {
                            delay(stepMs)
                            elapsed += stepMs
                            autoProgressFraction = (elapsed.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
                        }
                        autoProgressFraction = 0f
                        if (!autoPageTurnEnabled || showHud) break
                        if (pagerState.currentPage < pages.lastIndex) {
                            pagerState.animateScrollToPage(pagerState.currentPage + 1)
                        } else if (autoLoadNextChapter && session.currentChapter.index < session.chapters.lastIndex) {
                            onNextChapter()
                            break
                        } else {
                            autoPageTurnEnabled = false
                            break
                        }
                    }
                } else {
                    // 竖滚模式平滑自动滚屏 + 触底自动加载下一章
                    val pxPerTick = (120f / autoPageIntervalSec.coerceAtLeast(3f)).coerceIn(4f, 42f)
                    while (autoPageTurnEnabled && !showHud) {
                        delay(45)
                        val scrolled = listState.scrollBy(pxPerTick)
                        if (scrolled < 0.5f && !listState.canScrollForward) {
                            if (autoLoadNextChapter && session.currentChapter.index < session.chapters.lastIndex) {
                                delay(350)
                                onNextChapter()
                            } else {
                                autoPageTurnEnabled = false
                            }
                            break
                        }
                    }
                }
            }

            // 竖向滚动滑到底部时自动无缝加载下一章（当开启 autoLoadNextChapter 时）
            val verticalReachedBottom by remember {
                derivedStateOf {
                    val info = listState.layoutInfo
                    val lastVis = info.visibleItemsInfo.lastOrNull()?.index ?: 0
                    info.totalItemsCount > 2 && lastVis >= info.totalItemsCount - 1 && !listState.canScrollForward
                }
            }
            var autoAdvancingLock by remember(session.currentChapter.index) { mutableStateOf(false) }

            // 正文渲染主区
            when {
                session.loading -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = PrimaryBlue)
                        Spacer(modifier = Modifier.height(10.dp))
                        val chTitle = session.chapters.getOrNull(session.currentChapter.index)?.title ?: "章节"
                        Text("正在加载「$chTitle」...", color = theme.fg, fontSize = 13.sp)
                    }
                }
                rawContent.isBlank() -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = session.error.ifBlank { "当前书源该章节暂无可用正文，可点击下方一键换源" },
                            color = theme.fg,
                            fontSize = 14.sp
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = onPrevChapter) { Text("上一章") }
                            Button(onClick = onSwitchBookSource) {
                                Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("搜索其他书源")
                            }
                            OutlinedButton(onClick = onNextChapter) { Text("下一章") }
                        }
                    }
                }
                pageTurnMode == NovelPageTurnMode.HORIZONTAL_PAGER -> {
                    // 左右翻页模式（手势滑动 + 左1/3上一页、中1/3呼出菜单、右1/3下一页；像素级满屏排版无半屏留白）
                    val chTitle = session.currentChapter.title
                    val safePageIdx = pagerState.currentPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                    val totalCh = session.chapters.size.coerceAtLeast(1)
                    val bookPct = (((session.currentChapter.index + (safePageIdx + 1f) / pages.size.coerceAtLeast(1)) / totalCh) * 100f)
                        .coerceIn(0f, 100f)

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(pages.size, session.currentChapter.index, autoLoadNextChapter, showHud) {
                                detectTapGestures { offset ->
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    val ratio = offset.x / w
                                    when {
                                        showHud -> {
                                            showHud = false
                                            showSettingsPanel = false
                                        }
                                        ratio < 0.32f -> {
                                            scope.launch {
                                                if (pagerState.currentPage > 0) {
                                                    pagerState.animateScrollToPage(pagerState.currentPage - 1)
                                                } else if (session.currentChapter.index > 0) {
                                                    onPrevChapter()
                                                }
                                            }
                                        }
                                        ratio > 0.68f -> {
                                            scope.launch {
                                                if (pagerState.currentPage < pages.lastIndex) {
                                                    pagerState.animateScrollToPage(pagerState.currentPage + 1)
                                                } else if (autoLoadNextChapter && session.currentChapter.index < session.chapters.lastIndex) {
                                                    onNextChapter()
                                                } else {
                                                    showHud = true
                                                }
                                            }
                                        }
                                        else -> {
                                            showHud = !showHud
                                            if (!showHud) showSettingsPanel = false
                                        }
                                    }
                                }
                            }
                            .padding(horizontal = 18.dp, vertical = 10.dp)
                    ) {
                        // 极简顶部微型章节角标（仅1行微弱文字，真全屏阅读感）
                        Text(
                            text = chTitle,
                            color = theme.fg.copy(alpha = 0.45f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        // 正文满屏分页区：直接实测真实像素宽高，确保每一页自顶到底铺满整块阅读视口
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .onSizeChanged { sz ->
                                    if (sz.width > 0 && sz.height > 0 && sz != measuredBodyBoxPx) {
                                        measuredBodyBoxPx = sz
                                    }
                                }
                        ) { pageIdx ->
                            val page = pages.getOrNull(pageIdx)
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.Top
                            ) {
                                if (pageIdx == 0) {
                                    Text(
                                        text = chTitle.ifBlank { "正文" },
                                        color = theme.fg,
                                        style = chapterTitleStyle,
                                        modifier = Modifier.padding(bottom = 8.dp)
                                    )
                                }
                                val bodyText = page?.text.orEmpty()
                                if (session.highlightSnippet.isNotBlank()) {
                                    Text(
                                        text = buildHighlightedAnnotatedText(bodyText, session.highlightSnippet),
                                        color = theme.fg,
                                        style = bodyTextStyle,
                                        softWrap = true,
                                        overflow = TextOverflow.Clip,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                } else {
                                    Text(
                                        text = bodyText,
                                        color = theme.fg,
                                        style = bodyTextStyle,
                                        softWrap = true,
                                        overflow = TextOverflow.Clip,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }

                        // 极简底栏页码与全书进度微字
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = buildString {
                                    append("第 ${session.currentChapter.index + 1}/$totalCh 章")
                                    if (autoPageTurnEnabled) append(" · 自动翻页 ${autoPageIntervalSec.roundToInt()}s")
                                },
                                color = theme.fg.copy(alpha = 0.45f),
                                fontSize = 10.5.sp
                            )
                            Text(
                                text = "${safePageIdx + 1}/${pages.size} 页 · ${"%.1f".format(bookPct)}%",
                                color = theme.fg.copy(alpha = 0.45f),
                                fontSize = 10.5.sp
                            )
                        }
                    }
                }
                else -> {
                    // 上下滚动模式（点击屏幕呼出/隐藏工具栏 + 到底部自动加载下一章）
                    val chTitle = session.currentChapter.title

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable {
                                showHud = !showHud
                                if (!showHud) showSettingsPanel = false
                            },
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 22.dp)
                    ) {
                        item(key = "chapter_header_${session.currentChapter.index}") {
                            Text(
                                text = chTitle,
                                color = theme.fg,
                                fontSize = (fontSizeSp + 4).sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(bottom = 14.dp)
                            )
                        }
                        itemsIndexed(paragraphs) { idx, para ->
                            val formatted = "　　$para"
                            if (session.highlightSnippet.isNotBlank()) {
                                Text(
                                    text = buildHighlightedAnnotatedText(formatted, session.highlightSnippet),
                                    color = theme.fg,
                                    fontSize = fontSizeSp.sp,
                                    lineHeight = (fontSizeSp * 1.72).sp,
                                    modifier = Modifier.padding(bottom = 12.dp)
                                )
                            } else {
                                Text(
                                    text = formatted,
                                    color = theme.fg,
                                    fontSize = fontSizeSp.sp,
                                    lineHeight = (fontSizeSp * 1.72).sp,
                                    modifier = Modifier.padding(bottom = 12.dp)
                                )
                            }
                            if (idx == (paragraphs.size * 0.7).toInt()) {
                                LaunchedEffect(session.currentChapter.index) { onPreloadNextChapter() }
                            }
                        }
                        item(key = "chapter_footer_${session.currentChapter.index}") {
                            LaunchedEffect(verticalReachedBottom, autoLoadNextChapter, session.currentChapter.index) {
                                if (verticalReachedBottom && autoLoadNextChapter &&
                                    !autoAdvancingLock && session.currentChapter.index < session.chapters.lastIndex
                                ) {
                                    autoAdvancingLock = true
                                    delay(320)
                                    onNextChapter()
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 22.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly
                            ) {
                                OutlinedButton(onClick = onPrevChapter) {
                                    Icon(Icons.Default.SkipPrevious, contentDescription = null)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("上一章")
                                }
                                Button(onClick = onNextChapter) {
                                    Text(if (autoLoadNextChapter) "正在自动续接下一章..." else "下一章")
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Icon(Icons.Default.SkipNext, contentDescription = null)
                                }
                            }
                        }
                    }
                }
            }

            // 自动翻页倒计时极细进度线（仅 2dp 贴底，完全不打扰阅读）
            if (autoPageTurnEnabled && !showHud && pageTurnMode == NovelPageTurnMode.HORIZONTAL_PAGER) {
                LinearProgressIndicator(
                    progress = { autoProgressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .align(Alignment.BottomCenter),
                    color = StatusOkGreen.copy(alpha = 0.75f),
                    trackColor = Color.Transparent
                )
            }

            // 断点自动恢复提示浮标
            if (restoredBannerText.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xD90F172A),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 28.dp)
                ) {
                    Text(
                        text = restoredBannerText,
                        color = Color.White,
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
            }

            // 点击中央呼出的顶部与底部 HUD 菜单（平时彻底隐藏，保持全屏纯净阅读）
            if (showHud) {
                // 顶部栏
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(theme.barBg)
                        .statusBarsPadding()
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = theme.fg)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = session.book.title,
                            color = theme.fg,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = buildString {
                                append("第 ${session.currentChapter.index + 1}/${session.chapters.size} 章 · ${session.book.providerName}")
                                if (downloadProgressText.isNotBlank()) append(" · $downloadProgressText")
                            },
                            color = theme.fg.copy(alpha = 0.7f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = onSwitchBookSource) {
                        Icon(Icons.Default.FindReplace, contentDescription = "换源搜索", tint = PrimaryBlue)
                    }
                    IconButton(onClick = onToggleFavorite) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                            contentDescription = "加入书架",
                            tint = if (isFavorite) Color(0xFFF59E0B) else theme.fg
                        )
                    }
                    IconButton(onClick = onDownloadBook, enabled = !isDownloadingBook) {
                        if (isDownloadingBook) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.Download, contentDescription = "缓存全本", tint = theme.fg)
                        }
                    }
                    IconButton(onClick = { showTocDialog = true }) {
                        Icon(Icons.AutoMirrored.Filled.FormatListBulleted, contentDescription = "目录快跳", tint = theme.fg)
                    }
                }

                // 底部精简控制栏 + 可折叠高级设置面板（隐藏不必要设置，按需展开）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(theme.barBg)
                        .navigationBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    // 章节快拖进度条（直接在底栏也能拖拽跳章）
                    if (session.chapters.size > 1) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = onPrevChapter, contentPadding = PaddingValues(horizontal = 6.dp)) {
                                Text("上一章", color = theme.fg, fontSize = 11.5.sp)
                            }
                            var dragChapter by remember(session.currentChapter.index) {
                                mutableFloatStateOf(session.currentChapter.index.toFloat())
                            }
                            Slider(
                                value = dragChapter.coerceIn(0f, session.chapters.lastIndex.toFloat()),
                                onValueChange = { dragChapter = it },
                                onValueChangeFinished = {
                                    val target = dragChapter.roundToInt().coerceIn(0, session.chapters.lastIndex)
                                    if (target != session.currentChapter.index) {
                                        onSelectChapterIndex(target)
                                    }
                                },
                                valueRange = 0f..session.chapters.lastIndex.toFloat(),
                                modifier = Modifier.weight(1f),
                                colors = SliderDefaults.colors(
                                    thumbColor = PrimaryBlue,
                                    activeTrackColor = PrimaryBlue
                                )
                            )
                            TextButton(onClick = onNextChapter, contentPadding = PaddingValues(horizontal = 6.dp)) {
                                Text("下一章", color = PrimaryBlue, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    // 核心快捷排：目录快跳 | 左右/上下翻页 | 自动翻页 | 阅读设置(展开/收起)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = false,
                            onClick = { showTocDialog = true },
                            label = { Text("目录(${session.chapters.size})", fontSize = 11.sp) }
                        )
                        FilterChip(
                            selected = pageTurnMode == NovelPageTurnMode.HORIZONTAL_PAGER,
                            onClick = {
                                pageTurnModeOrdinal = if (pageTurnMode == NovelPageTurnMode.HORIZONTAL_PAGER) {
                                    NovelPageTurnMode.VERTICAL_SCROLL.ordinal
                                } else {
                                    NovelPageTurnMode.HORIZONTAL_PAGER.ordinal
                                }
                            },
                            label = { Text(pageTurnMode.label, fontSize = 11.sp) }
                        )
                        FilterChip(
                            selected = autoPageTurnEnabled,
                            onClick = {
                                autoPageTurnEnabled = !autoPageTurnEnabled
                                if (autoPageTurnEnabled) {
                                    showHud = false
                                    showSettingsPanel = false
                                }
                            },
                            leadingIcon = {
                                Icon(Icons.Default.AutoMode, contentDescription = null, modifier = Modifier.size(14.dp))
                            },
                            label = { Text(if (autoPageTurnEnabled) "停止自翻" else "自动翻页", fontSize = 11.sp) }
                        )
                        FilterChip(
                            selected = showSettingsPanel,
                            onClick = { showSettingsPanel = !showSettingsPanel },
                            leadingIcon = {
                                Icon(Icons.Default.Brightness6, contentDescription = null, modifier = Modifier.size(14.dp))
                            },
                            label = { Text(if (showSettingsPanel) "收起设置" else "亮度/更多", fontSize = 11.sp) }
                        )
                    }

                    // 次要设置默认折叠隐藏，需要时展开：亮度调节、自动翻页速度、自动加载下一章、背景主题、字号
                    if (showSettingsPanel) {
                        Spacer(modifier = Modifier.height(6.dp))
                        HorizontalDivider(color = theme.fg.copy(alpha = 0.12f))
                        ReaderBrightnessBar(
                            followSystem = followSystemBrightness,
                            brightness = customBrightness,
                            tintColor = theme.fg,
                            onToggleFollowSystem = { followSystemBrightness = it },
                            onBrightnessChange = { customBrightness = it }
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("自翻速度 ${autoPageIntervalSec.roundToInt()}s", color = theme.fg, fontSize = 11.sp)
                            Slider(
                                value = autoPageIntervalSec,
                                onValueChange = { autoPageIntervalSec = it },
                                valueRange = 3f..20f,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 8.dp)
                            )
                            FilterChip(
                                selected = autoLoadNextChapter,
                                onClick = { autoLoadNextChapter = !autoLoadNextChapter },
                                label = { Text("自动下一章", fontSize = 10.5.sp) }
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                NovelThemeStyle.entries.forEachIndexed { idx, style ->
                                    FilterChip(
                                        selected = themeIndex == idx,
                                        onClick = { themeIndex = idx },
                                        label = { Text(style.label, fontSize = 11.sp) }
                                    )
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { fontSizeSp = (fontSizeSp - 2).coerceAtLeast(14) }) {
                                    Icon(Icons.Default.TextDecrease, contentDescription = "缩小字号", tint = theme.fg)
                                }
                                Text("${fontSizeSp}sp", color = theme.fg, fontSize = 11.5.sp)
                                IconButton(onClick = { fontSizeSp = (fontSizeSp + 2).coerceAtMost(30) }) {
                                    Icon(Icons.Default.TextIncrease, contentDescription = "放大字号", tint = theme.fg)
                                }
                            }
                        }
                    }
                }
            }

            // 夜间超暗软件遮罩层
            ReaderSoftwareDimVeil(
                followSystem = followSystemBrightness,
                brightness = customBrightness
            )
        }
    }

    // 超长目录快速滑条 + 一键跳第 N 章对话框（Requirement 6）
    if (showTocDialog) {
        NovelTocFastJumpDialog(
            bookTitle = session.book.title,
            chapters = session.chapters,
            currentChapterIndex = session.currentChapter.index,
            onSelectChapterIndex = { idx ->
                showTocDialog = false
                showHud = false
                onSelectChapterIndex(idx)
            },
            onDismiss = { showTocDialog = false }
        )
    }
}
