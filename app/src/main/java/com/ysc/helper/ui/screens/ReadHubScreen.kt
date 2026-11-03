package com.ysc.helper.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownloadDone
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.ysc.helper.comic.ComicReaderEngine
import com.ysc.helper.model.ComicBookItem
import com.ysc.helper.model.ComicChapterItem
import com.ysc.helper.model.NovelAdInspectionReport
import com.ysc.helper.model.NovelAdOccurrence
import com.ysc.helper.model.NovelBookItem
import com.ysc.helper.model.NovelChapterItem
import com.ysc.helper.model.NovelDownloadProgress
import com.ysc.helper.model.OfflineNovelRecord
import com.ysc.helper.model.ReadHubSubTab
import com.ysc.helper.model.ReadableSourceOption
import com.ysc.helper.model.SourceCategoryOption
import com.ysc.helper.novel.NovelEngine
import com.ysc.helper.ui.components.AsyncRefererImage
import com.ysc.helper.ui.components.MultiSourcePickerDialog
import com.ysc.helper.ui.components.NovelAdInspectionDialog
import com.ysc.helper.ui.components.NovelTocFastJumpDialog
import com.ysc.helper.ui.components.SourceCategoryTwoTierBar
import com.ysc.helper.ui.components.TierOptionItem
import com.ysc.helper.ui.theme.AccentPurple
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusBadRed
import com.ysc.helper.ui.theme.StatusOkGreen

const val NOVEL_CATEGORY_OFFLINE = "__offline_novels__"
const val NOVEL_CATEGORY_ADULT_GROUP = "__adult_novel_sources__"

/**
 * V5.1 Tab 3：「书漫阁」（Requirements 2, 3, 4, 6, 7）
 * - 严格遵守「上排选源 · 下排分类分组」双层隔离布局（绝不混排在同一排）；
 * - 完整接入已扫描的开源阅读书源与异次元/阅读漫画源（含独立保留的「🔞 成人书源专组」）；
 * - 支持「一次性搜索全部书源/漫画源」与「勾选指定多源并发搜索」，结果流式秒出；
 * - 小说超长目录支持滑条快速拖动与一键跳转到第 N 章；
 * - 已下载小说内置「🔍广告/涉黄网址深度检测」，相同广告合并说明次数，逐条列出并支持点击直接跳转正文查看与一键净化。
 */
@Composable
fun ReadHubScreen(
    activeSubTab: ReadHubSubTab,
    onSelectSubTab: (ReadHubSubTab) -> Unit,
    favoriteIds: Set<String>,
    // 漫画阅读模块 + 已扫描漫画源 + 多源搜索
    comicBooks: List<ComicBookItem>,
    comicSourceOptions: List<ReadableSourceOption>,
    comicCategoryOptions: List<SourceCategoryOption>,
    selectedComicMultiSourceIds: Set<String>,
    comicMultiSearchStatus: String,
    comicCategory: String,
    comicProvider: String,
    comicKeyword: String,
    loadingComics: Boolean,
    selectedComicForToc: ComicBookItem?,
    comicChapters: List<ComicChapterItem>,
    loadingComicToc: Boolean,
    fetchImageBytes: suspend (String, String, String) -> ByteArray?,
    onSelectComicCategory: (String) -> Unit,
    onSelectComicProvider: (String) -> Unit,
    onApplyComicMultiSources: (Set<String>, Boolean) -> Unit,
    onComicKeywordChange: (String) -> Unit,
    onSubmitComicSearch: () -> Unit,
    onOpenComicToc: (ComicBookItem) -> Unit,
    onCloseComicToc: () -> Unit,
    onOpenComicChapterReader: (ComicBookItem, ComicChapterItem, List<ComicChapterItem>) -> Unit,
    onToggleComicFavorite: (ComicBookItem) -> Unit,
    // 小说阅读、扫描书源多源搜书、整本下载与广告/涉黄网址检测模块
    novelBooks: List<NovelBookItem>,
    novelSourceOptions: List<ReadableSourceOption>,
    novelCategoryOptions: List<SourceCategoryOption>,
    selectedNovelMultiSourceIds: Set<String>,
    novelMultiSearchStatus: String,
    novelCategory: String,
    novelProvider: String,
    novelKeyword: String,
    loadingNovels: Boolean,
    selectedNovelForToc: NovelBookItem?,
    novelChapters: List<NovelChapterItem>,
    loadingNovelToc: Boolean,
    novelDownloadProgress: NovelDownloadProgress,
    offlineNovels: List<OfflineNovelRecord>,
    adInspectionReport: NovelAdInspectionReport?,
    inspectingNovelAds: Boolean,
    onSelectNovelCategory: (String) -> Unit,
    onSelectNovelProvider: (String) -> Unit,
    onApplyNovelMultiSources: (Set<String>, Boolean) -> Unit,
    onNovelKeywordChange: (String) -> Unit,
    onSubmitNovelSearch: () -> Unit,
    onOpenNovelReader: (NovelBookItem, Int?) -> Unit,
    onOpenNovelToc: (NovelBookItem) -> Unit,
    onCloseNovelToc: () -> Unit,
    onStartFullNovelDownload: (NovelBookItem) -> Unit,
    onCancelFullNovelDownload: () -> Unit,
    onExportOfflineNovelTxt: (String) -> Unit,
    onInspectOfflineNovelAds: (String) -> Unit,
    onJumpToNovelAdOccurrence: (NovelBookItem, NovelAdOccurrence) -> Unit,
    onStripOfflineNovelAds: (String, Set<String>) -> Unit,
    onDismissAdInspectionReport: () -> Unit,
    onDeleteOfflineNovel: (String) -> Unit,
    onToggleNovelFavorite: (NovelBookItem) -> Unit
) {
    val offlineBookIds = remember(offlineNovels) { offlineNovels.mapTo(HashSet()) { it.book.id } }
    val savedProgressByBookId = remember(offlineNovels) {
        offlineNovels.associateBy { it.book.id }
    }

    var showComicMultiPicker by remember { mutableStateOf(false) }
    var showNovelMultiPicker by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        // 顶部 2 栏大胶囊切换 + 扫描源接入数徽标
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ReadHubSubTab.entries.forEach { tab ->
                val icon = if (tab == ReadHubSubTab.COMIC_READER) Icons.Default.AutoStories else Icons.AutoMirrored.Filled.MenuBook
                val srcCount = if (tab == ReadHubSubTab.COMIC_READER) comicSourceOptions.size else novelSourceOptions.size
                FilterChip(
                    selected = activeSubTab == tab,
                    onClick = { onSelectSubTab(tab) },
                    leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = {
                        Text(
                            text = "${tab.title} (${srcCount}源)",
                            fontSize = 12.sp,
                            fontWeight = if (activeSubTab == tab) FontWeight.ExtraBold else FontWeight.Medium
                        )
                    }
                )
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (activeSubTab) {
                ReadHubSubTab.COMIC_READER -> ComicBrowseAndSearchPanel(
                    books = comicBooks,
                    sourceOptions = comicSourceOptions,
                    categoryOptions = comicCategoryOptions,
                    selectedMultiIds = selectedComicMultiSourceIds,
                    multiSearchStatus = comicMultiSearchStatus,
                    selectedCategory = comicCategory,
                    selectedProvider = comicProvider,
                    keyword = comicKeyword,
                    loading = loadingComics,
                    favoriteIds = favoriteIds,
                    fetchImageBytes = fetchImageBytes,
                    onSelectCategory = onSelectComicCategory,
                    onSelectProvider = onSelectComicProvider,
                    onOpenMultiSourcePicker = { showComicMultiPicker = true },
                    onKeywordChange = onComicKeywordChange,
                    onSubmitSearch = onSubmitComicSearch,
                    onOpenComic = onOpenComicToc,
                    onToggleFavorite = onToggleComicFavorite
                )

                ReadHubSubTab.NOVEL_READER -> NovelBrowseAndDownloadPanel(
                    books = novelBooks,
                    sourceOptions = novelSourceOptions,
                    categoryOptions = novelCategoryOptions,
                    selectedMultiIds = selectedNovelMultiSourceIds,
                    multiSearchStatus = novelMultiSearchStatus,
                    selectedCategory = novelCategory,
                    selectedProvider = novelProvider,
                    keyword = novelKeyword,
                    loading = loadingNovels,
                    favoriteIds = favoriteIds,
                    offlineBookIds = offlineBookIds,
                    offlineRecords = offlineNovels,
                    inspectingAds = inspectingNovelAds,
                    downloadProgress = novelDownloadProgress,
                    onSelectCategory = onSelectNovelCategory,
                    onSelectProvider = onSelectNovelProvider,
                    onOpenMultiSourcePicker = { showNovelMultiPicker = true },
                    onKeywordChange = onNovelKeywordChange,
                    onSubmitSearch = onSubmitNovelSearch,
                    onReadBook = { b -> onOpenNovelReader(b, null) },
                    onOpenToc = onOpenNovelToc,
                    onDownloadFullBook = onStartFullNovelDownload,
                    onCancelDownload = onCancelFullNovelDownload,
                    onExportOfflineTxt = onExportOfflineNovelTxt,
                    onInspectOfflineAds = onInspectOfflineNovelAds,
                    onDeleteOfflineNovel = onDeleteOfflineNovel,
                    onToggleFavorite = onToggleNovelFavorite
                )
            }
        }
    }

    // 漫画多源自由勾选弹窗（Requirement 3）
    if (showComicMultiPicker) {
        MultiSourcePickerDialog(
            title = "选择要搜索的漫画图源（共 ${comicSourceOptions.size} 源）",
            allSources = comicSourceOptions,
            initialSelectedIds = selectedComicMultiSourceIds,
            onConfirmSelection = { ids ->
                showComicMultiPicker = false
                onApplyComicMultiSources(ids, false)
            },
            onSelectAllAndSearch = {
                showComicMultiPicker = false
                onApplyComicMultiSources(comicSourceOptions.mapTo(LinkedHashSet()) { it.providerId }, true)
            },
            onDismiss = { showComicMultiPicker = false }
        )
    }

    // 小说多源自由勾选弹窗（含独立成人书源专组，Requirement 2 & 3）
    if (showNovelMultiPicker) {
        MultiSourcePickerDialog(
            title = "选择要搜索的小说书源（共 ${novelSourceOptions.size} 源）",
            allSources = novelSourceOptions,
            initialSelectedIds = selectedNovelMultiSourceIds,
            onConfirmSelection = { ids ->
                showNovelMultiPicker = false
                onApplyNovelMultiSources(ids, false)
            },
            onSelectAllAndSearch = {
                showNovelMultiPicker = false
                onApplyNovelMultiSources(novelSourceOptions.mapTo(LinkedHashSet()) { it.providerId }, true)
            },
            onDismiss = { showNovelMultiPicker = false }
        )
    }

    // 漫画章节选择弹窗（V5.2 增强：千话长篇支持关键词筛选 + 百分比滑条极速跳话）
    if (selectedComicForToc != null) {
        var reverseOrder by remember { mutableStateOf(false) }
        var tocFilter by remember { mutableStateOf("") }
        var jumpFraction by remember { mutableFloatStateOf(0f) }
        val tocListState = rememberLazyListState()
        val tocScope = rememberCoroutineScope()
        val displayChapters = remember(comicChapters, reverseOrder, tocFilter) {
            val base = if (reverseOrder) comicChapters.asReversed() else comicChapters
            val kw = tocFilter.trim()
            if (kw.isEmpty()) base else base.filter { it.title.contains(kw, ignoreCase = true) }
        }
        Dialog(onDismissRequest = onCloseComicToc) {
            Card(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(selectedComicForToc.title, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, maxLines = 1)
                            Text(
                                "${selectedComicForToc.providerName} · 共 ${comicChapters.size} 话（首屏并发预热 + 滑底自动续话）",
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                            )
                        }
                        TextButton(onClick = { reverseOrder = !reverseOrder }) {
                            Icon(Icons.Default.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(if (reverseOrder) "倒序" else "正序", fontSize = 11.5.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    if (loadingComicToc) {
                        Box(modifier = Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp))
                        }
                    } else if (comicChapters.isEmpty()) {
                        Box(modifier = Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                            Text("暂未解析到章节，可点击「多源搜漫」切换其他图源", fontSize = 12.5.sp)
                        }
                    } else {
                        Button(
                            onClick = {
                                onOpenComicChapterReader(selectedComicForToc, comicChapters.first(), comicChapters)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("🎨 从第 1 话开始连续阅读（${comicChapters.first().title}）", fontWeight = FontWeight.Bold)
                        }
                        if (comicChapters.size >= 25) {
                            Spacer(modifier = Modifier.height(6.dp))
                            OutlinedTextField(
                                value = tocFilter,
                                onValueChange = { tocFilter = it },
                                placeholder = { Text("搜话数或标题（如 300）...", fontSize = 11.5.sp) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (tocFilter.isBlank() && displayChapters.size > 1) {
                                val targetIdx = (jumpFraction * (displayChapters.size - 1)).toInt()
                                    .coerceIn(0, displayChapters.lastIndex)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "快跳: ${displayChapters[targetIdx].title}",
                                        fontSize = 11.sp,
                                        color = PrimaryBlue,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.width(110.dp)
                                    )
                                    Slider(
                                        value = jumpFraction,
                                        onValueChange = { f ->
                                            jumpFraction = f
                                            val idx = (f * (displayChapters.size - 1)).toInt()
                                                .coerceIn(0, displayChapters.lastIndex)
                                            tocScope.launch { tocListState.scrollToItem(idx) }
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        LazyColumn(
                            state = tocListState,
                            modifier = Modifier.weight(1f, fill = false)
                        ) {
                            items(displayChapters, key = { it.chapterId }) { ch ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            onOpenComicChapterReader(selectedComicForToc, ch, comicChapters)
                                        }
                                        .padding(vertical = 8.dp, horizontal = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(ch.title, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("阅读", fontSize = 11.sp, color = PrimaryBlue)
                                }
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onCloseComicToc) { Text("关闭") }
                    }
                }
            }
        }
    }

    // 小说超长目录滑条快选 + 一键跳转到第 N 章弹窗（Requirement 6）
    if (selectedNovelForToc != null) {
        if (loadingNovelToc) {
            Dialog(onDismissRequest = onCloseNovelToc) {
                Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("正在拉取《${selectedNovelForToc.title}》全本章节目录...", fontSize = 13.sp)
                    }
                }
            }
        } else {
            NovelTocFastJumpDialog(
                bookTitle = selectedNovelForToc.title,
                chapters = novelChapters,
                currentChapterIndex = 0,
                onSelectChapterIndex = { idx ->
                    onOpenNovelReader(selectedNovelForToc, idx)
                },
                onDismiss = onCloseNovelToc
            )
        }
    }

    // 离线小说广告 & 涉黄网址深度检测报告弹窗（Requirement 7）
    if (adInspectionReport != null) {
        NovelAdInspectionDialog(
            report = adInspectionReport,
            onJumpToOccurrence = { occ ->
                onJumpToNovelAdOccurrence(adInspectionReport.book, occ)
            },
            onStripSelectedAds = { snippets ->
                onStripOfflineNovelAds(adInspectionReport.book.id, snippets)
            },
            onDismiss = onDismissAdInspectionReport
        )
    }
}

@Composable
private fun ComicBrowseAndSearchPanel(
    books: List<ComicBookItem>,
    sourceOptions: List<ReadableSourceOption>,
    categoryOptions: List<SourceCategoryOption>,
    selectedMultiIds: Set<String>,
    multiSearchStatus: String,
    selectedCategory: String,
    selectedProvider: String,
    keyword: String,
    loading: Boolean,
    favoriteIds: Set<String>,
    fetchImageBytes: suspend (String, String, String) -> ByteArray?,
    onSelectCategory: (String) -> Unit,
    onSelectProvider: (String) -> Unit,
    onOpenMultiSourcePicker: () -> Unit,
    onKeywordChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onOpenComic: (ComicBookItem) -> Unit,
    onToggleFavorite: (ComicBookItem) -> Unit
) {
    val tierSources = remember(sourceOptions, selectedMultiIds.size) {
        buildList {
            add(TierOptionItem(ComicReaderEngine.PROVIDER_ALL, "🔥全源搜索(${sourceOptions.size})", isAccent = true))
            add(
                TierOptionItem(
                    ComicReaderEngine.PROVIDER_CUSTOM_MULTI,
                    if (selectedMultiIds.isEmpty()) "🎯自选多源" else "🎯自选(${selectedMultiIds.size}源)",
                    isAccent = selectedMultiIds.isNotEmpty()
                )
            )
            sourceOptions.take(200).forEach { opt ->
                add(TierOptionItem(opt.providerId, opt.name))
            }
        }
    }
    val tierCategories = remember(categoryOptions) {
        if (categoryOptions.isNotEmpty()) {
            categoryOptions.map { TierOptionItem(it.id, it.label, isAccent = it.isAccent) }
        } else {
            listOf(
                TierOptionItem(ComicReaderEngine.CAT_HOT, ComicReaderEngine.CAT_HOT),
                TierOptionItem(ComicReaderEngine.CAT_LATEST, ComicReaderEngine.CAT_LATEST),
                TierOptionItem(ComicReaderEngine.CAT_CN, ComicReaderEngine.CAT_CN),
                TierOptionItem(ComicReaderEngine.CAT_JP, ComicReaderEngine.CAT_JP)
            )
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = keyword,
                onValueChange = onKeywordChange,
                placeholder = { Text("搜漫画名 / 作者（支持全图源并发搜与自选图源搜）...", fontSize = 12.sp) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (keyword.isNotEmpty()) {
                        IconButton(onClick = {
                            onKeywordChange("")
                            onSubmitSearch()
                        }) {
                            Icon(Icons.Default.Clear, contentDescription = "清空")
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmitSearch() }),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = onSubmitSearch,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp)
            ) {
                Text("搜漫画", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // 严格「上排漫画源 · 下排分类分组」双层选择器（Requirement 3 & 4）
        SourceCategoryTwoTierBar(
            sourceRowTitle = "漫画源",
            sourceOptions = tierSources,
            selectedSourceId = selectedProvider,
            onSelectSource = { id ->
                if (id == ComicReaderEngine.PROVIDER_CUSTOM_MULTI && selectedMultiIds.isEmpty()) {
                    onOpenMultiSourcePicker()
                } else {
                    onSelectProvider(id)
                }
            },
            categoryRowTitle = "分类",
            categoryOptions = tierCategories,
            selectedCategoryId = if (keyword.isBlank()) selectedCategory else "",
            onSelectCategory = onSelectCategory,
            trailingSourceAction = {
                OutlinedButton(
                    onClick = onOpenMultiSourcePicker,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.height(30.dp)
                ) {
                    Icon(Icons.Default.Checklist, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("选源", fontSize = 11.sp)
                }
            }
        )

        if (multiSearchStatus.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = multiSearchStatus,
                fontSize = 11.sp,
                color = PrimaryBlue,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        if (loading && books.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (books.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (keyword.isNotBlank()) "当前所选漫画源未搜到「$keyword」" else "当前图源分类暂无推荐，可直接输入关键词搜索",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                    )
                    if (keyword.isNotBlank() && selectedProvider != ComicReaderEngine.PROVIDER_ALL) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(onClick = { onSelectProvider(ComicReaderEngine.PROVIDER_ALL) }) {
                            Text("🔥 一键切换搜索全部 ${sourceOptions.size} 个漫画源")
                        }
                    }
                }
            }
        } else {
            if (loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.5.dp))
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 20.dp, top = 4.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(books, key = { it.id }) { comic ->
                    val isFav = comic.id in favoriteIds
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenComic(comic) }
                    ) {
                        Column {
                            Box(modifier = Modifier.fillMaxWidth().height(165.dp)) {
                                AsyncRefererImage(
                                    imageUrl = comic.coverUrl,
                                    referer = comic.coverReferer,
                                    userAgent = ComicReaderEngine.DESKTOP_UA,
                                    fetchBytes = fetchImageBytes,
                                    maxDecodeWidthPx = 480,
                                    modifier = Modifier.fillMaxSize()
                                )
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .padding(6.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Color(0xB30F172A))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(comic.providerName, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                                IconButton(
                                    onClick = { onToggleFavorite(comic) },
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isFav) Icons.Default.Star else Icons.Default.StarBorder,
                                        contentDescription = "收藏",
                                        tint = if (isFav) Color(0xFFFBBF24) else Color.White
                                    )
                                }
                            }
                            Column(modifier = Modifier.padding(8.dp)) {
                                Text(
                                    text = comic.title,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = listOf(comic.author, comic.tags).filter { it.isNotBlank() }.joinToString(" · "),
                                    fontSize = 10.5.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NovelBrowseAndDownloadPanel(
    books: List<NovelBookItem>,
    sourceOptions: List<ReadableSourceOption>,
    categoryOptions: List<SourceCategoryOption>,
    selectedMultiIds: Set<String>,
    multiSearchStatus: String,
    selectedCategory: String,
    selectedProvider: String,
    keyword: String,
    loading: Boolean,
    favoriteIds: Set<String>,
    offlineBookIds: Set<String>,
    offlineRecords: List<OfflineNovelRecord>,
    inspectingAds: Boolean,
    downloadProgress: NovelDownloadProgress,
    onSelectCategory: (String) -> Unit,
    onSelectProvider: (String) -> Unit,
    onOpenMultiSourcePicker: () -> Unit,
    onKeywordChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onReadBook: (NovelBookItem) -> Unit,
    onOpenToc: (NovelBookItem) -> Unit,
    onDownloadFullBook: (NovelBookItem) -> Unit,
    onCancelDownload: () -> Unit,
    onExportOfflineTxt: (String) -> Unit,
    onInspectOfflineAds: (String) -> Unit,
    onDeleteOfflineNovel: (String) -> Unit,
    onToggleFavorite: (NovelBookItem) -> Unit
) {
    val offlineRecordMap = remember(offlineRecords) { offlineRecords.associateBy { it.book.id } }
    val adultSources = remember(sourceOptions) { sourceOptions.filter { it.isAdult } }
    val sourceVisibleOptions = remember(sourceOptions, selectedCategory) {
        if (selectedCategory == NOVEL_CATEGORY_ADULT_GROUP && adultSources.isNotEmpty()) {
            adultSources
        } else {
            sourceOptions
        }
    }

    val tierSources = remember(sourceVisibleOptions, sourceOptions.size, selectedMultiIds.size) {
        buildList {
            add(TierOptionItem(NovelEngine.PROVIDER_ALL, "🔥全源搜书(${sourceOptions.size})", isAccent = true))
            add(
                TierOptionItem(
                    NovelEngine.PROVIDER_CUSTOM_MULTI,
                    if (selectedMultiIds.isEmpty()) "🎯自选多源" else "🎯自选(${selectedMultiIds.size}源)",
                    isAccent = selectedMultiIds.isNotEmpty()
                )
            )
            sourceVisibleOptions.take(250).forEach { opt ->
                val label = if (opt.isAdult) "🔞${opt.name}" else opt.name
                add(TierOptionItem(opt.providerId, label, isAccent = opt.isAdult))
            }
        }
    }

    val tierCategories = remember(categoryOptions, offlineRecords.size, adultSources.size) {
        buildList {
            if (categoryOptions.isNotEmpty()) {
                categoryOptions.forEach { catOpt ->
                    add(TierOptionItem(catOpt.id, catOpt.label, isAccent = catOpt.isAccent))
                }
            } else {
                NovelEngine.CATEGORIES.filter { it != NovelEngine.ADULT_GROUP_LABEL }.forEach { cat ->
                    add(TierOptionItem(cat, cat))
                }
            }
            add(
                TierOptionItem(
                    id = NOVEL_CATEGORY_OFFLINE,
                    label = "📥已下载整本(${offlineRecords.size})",
                    isAccent = offlineRecords.isNotEmpty()
                )
            )
            if (adultSources.isNotEmpty()) {
                add(
                    TierOptionItem(
                        id = NOVEL_CATEGORY_ADULT_GROUP,
                        label = "🔞成人书源专组(${adultSources.size})",
                        isAccent = true
                    )
                )
            }
        }
    }

    val displayBooks = remember(books, offlineRecords, selectedCategory, keyword) {
        if (keyword.isBlank() && selectedCategory == NOVEL_CATEGORY_OFFLINE) {
            offlineRecords.map { it.book }
        } else {
            books
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        // 多线程整本下载实时进度横幅
        if (downloadProgress.running || downloadProgress.statusText.isNotBlank()) {
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = PrimaryBlue.copy(alpha = 0.12f)),
                border = BorderStroke(1.dp, PrimaryBlue.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = downloadProgress.statusText.ifBlank { "整本下载任务就绪" },
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (downloadProgress.running) {
                            TextButton(
                                onClick = onCancelDownload,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text("取消", color = StatusBadRed, fontSize = 11.sp)
                            }
                        }
                    }
                    if (downloadProgress.running) {
                        val frac = if (downloadProgress.totalChapters > 0) {
                            (downloadProgress.completedChapters.toFloat() / downloadProgress.totalChapters).coerceIn(0f, 1f)
                        } else 0f
                        LinearProgressIndicator(
                            progress = { frac },
                            modifier = Modifier.fillMaxWidth().height(4.dp)
                        )
                    }
                }
            }
        }

        // 搜索栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = keyword,
                onValueChange = onKeywordChange,
                placeholder = { Text("搜书名 / 作者（支持全书源一键搜或自选书源搜）...", fontSize = 12.sp) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (keyword.isNotEmpty()) {
                        IconButton(onClick = {
                            onKeywordChange("")
                            onSubmitSearch()
                        }) {
                            Icon(Icons.Default.Clear, contentDescription = "清空")
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmitSearch() }),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = onSubmitSearch,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp)
            ) {
                Text("搜小说", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // 严格「上排小说书源 · 下排分类分组」双层隔离选择器（Requirements 2, 3, 4）
        SourceCategoryTwoTierBar(
            sourceRowTitle = "书源",
            sourceOptions = tierSources,
            selectedSourceId = selectedProvider,
            onSelectSource = { id ->
                if (id == NovelEngine.PROVIDER_CUSTOM_MULTI && selectedMultiIds.isEmpty()) {
                    onOpenMultiSourcePicker()
                } else {
                    onSelectProvider(id)
                }
            },
            categoryRowTitle = "分类",
            categoryOptions = tierCategories,
            selectedCategoryId = if (keyword.isBlank()) selectedCategory else "",
            onSelectCategory = { cat ->
                if (cat == NOVEL_CATEGORY_ADULT_GROUP && adultSources.isNotEmpty()) {
                    onSelectCategory(cat)
                    onOpenMultiSourcePicker()
                } else {
                    onSelectCategory(cat)
                }
            },
            trailingSourceAction = {
                OutlinedButton(
                    onClick = onOpenMultiSourcePicker,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.height(30.dp)
                ) {
                    Icon(Icons.Default.Checklist, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("选书源", fontSize = 11.sp)
                }
            }
        )

        if (multiSearchStatus.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = multiSearchStatus,
                fontSize = 11.sp,
                color = PrimaryBlue,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        if (loading && displayBooks.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (displayBooks.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(16.dp)) {
                    val emptyText = when {
                        selectedCategory == NOVEL_CATEGORY_OFFLINE && keyword.isBlank() ->
                            "尚未下载离线小说，点击任意书籍卡片「下载整本」即可缓存至本地并支持广告/涉黄网址深度检测"
                        keyword.isNotBlank() ->
                            "当前书源未找到《$keyword》，可点击下方按钮一次性搜索全部书源或指定书源"
                        else ->
                            "当前扫描书源需输入书名/作者关键词检索，或切换七猫/酷喔查看榜单"
                    }
                    Text(
                        text = emptyText,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                    )
                    if (keyword.isNotBlank() && selectedProvider != NovelEngine.PROVIDER_ALL) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onSelectProvider(NovelEngine.PROVIDER_ALL) }) {
                                Text("🔥 一次性搜索全部 ${sourceOptions.size} 个书源")
                            }
                            OutlinedButton(onClick = onOpenMultiSourcePicker) {
                                Text("🎯 选择指定书源")
                            }
                        }
                    }
                }
            }
        } else {
            if (loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.5.dp))
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 20.dp, top = 4.dp)
            ) {
                items(displayBooks, key = { it.id }) { book ->
                    val isFav = book.id in favoriteIds
                    val isOffline = book.id in offlineBookIds
                    val offlineRec = offlineRecordMap[book.id]
                    val looksLegacyEmptyShell = offlineRec != null &&
                        offlineRec.chapterCount >= 4 &&
                        (offlineRec.totalChars / offlineRec.chapterCount.coerceAtLeast(1)) < 220L
                    Card(
                        shape = RoundedCornerShape(13.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = "《${book.title}》",
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 14.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(5.dp))
                                                .background(AccentPurple.copy(alpha = 0.14f))
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(book.providerName, fontSize = 10.sp, color = AccentPurple, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Text(
                                        text = listOf(book.author, book.category, book.wordCountText)
                                            .filter { it.isNotBlank() }
                                            .joinToString(" · "),
                                        fontSize = 11.5.sp,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                                    )
                                }
                                IconButton(onClick = { onToggleFavorite(book) }) {
                                    Icon(
                                        imageVector = if (isFav) Icons.Default.Star else Icons.Default.StarBorder,
                                        contentDescription = "收藏",
                                        tint = if (isFav) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                                    )
                                }
                            }

                            if (book.intro.isNotBlank()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = book.intro.replace("\n", " "),
                                    fontSize = 11.5.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (looksLegacyEmptyShell) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "⚠️ 检测到旧版空壳缓存（如误用漫画源导致缺正文），点击右侧「换源修复」自动匹配真文字书源重下",
                                    fontSize = 11.sp,
                                    color = StatusBadRed,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Button(
                                    onClick = { onReadBook(book) },
                                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 6.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        text = if (isOffline) "📖 阅读" else "📖 在线阅读",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                OutlinedButton(
                                    onClick = { onOpenToc(book) },
                                    contentPadding = PaddingValues(horizontal = 7.dp, vertical = 6.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.FormatListBulleted, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(2.dp))
                                    Text("目录", fontSize = 11.sp)
                                }
                                if (isOffline) {
                                    OutlinedButton(
                                        onClick = { onDownloadFullBook(book) },
                                        enabled = !downloadProgress.running,
                                        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 6.dp)
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(13.dp))
                                        Spacer(modifier = Modifier.width(2.dp))
                                        Text(
                                            text = if (looksLegacyEmptyShell) "换源修复" else "重下",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { onInspectOfflineAds(book.id) },
                                        enabled = !inspectingAds,
                                        border = BorderStroke(1.dp, Color(0xFFDC2626).copy(alpha = 0.55f)),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFDC2626)),
                                        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 6.dp)
                                    ) {
                                        Icon(Icons.Default.Policy, contentDescription = null, modifier = Modifier.size(13.dp))
                                        Spacer(modifier = Modifier.width(2.dp))
                                        Text("查广告", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                    Button(
                                        onClick = { onExportOfflineTxt(book.id) },
                                        colors = ButtonDefaults.buttonColors(containerColor = StatusOkGreen),
                                        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 6.dp)
                                    ) {
                                        Icon(Icons.Default.FileDownloadDone, contentDescription = null, modifier = Modifier.size(13.dp), tint = Color.White)
                                        Spacer(modifier = Modifier.width(2.dp))
                                        Text("导出", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                    }
                                    IconButton(
                                        onClick = { onDeleteOfflineNovel(book.id) },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "删除离线缓存",
                                            tint = StatusBadRed.copy(alpha = 0.85f),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                } else {
                                    OutlinedButton(
                                        onClick = { onDownloadFullBook(book) },
                                        enabled = !downloadProgress.running,
                                        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 6.dp)
                                    ) {
                                        Icon(Icons.Default.SaveAlt, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Text("下载整本", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
