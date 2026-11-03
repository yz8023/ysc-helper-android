package com.ysc.helper.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileDownloadDone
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.ysc.helper.model.NovelBookItem
import com.ysc.helper.model.NovelChapterItem
import com.ysc.helper.model.NovelDownloadProgress
import com.ysc.helper.model.OfflineNovelRecord
import com.ysc.helper.model.ReadHubSubTab
import com.ysc.helper.novel.NovelEngine
import com.ysc.helper.ui.components.AsyncRefererImage
import com.ysc.helper.ui.theme.AccentPurple
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusBadRed
import com.ysc.helper.ui.theme.StatusOkGreen

/**
 * V5.0 Tab 3：「书漫阁」
 * - 看漫画：漫客栈 + 包子漫画多域名自动容灾直连，支持搜索、选话、正倒序目录与内置高清防盗链条漫阅读器
 * - 读小说·整本下载：七猫精品 + 酷喔书城双引擎，支持在线搜书护眼阅读、10线程并发「下载整本(.txt)」离线秒读与导出到手机
 */
@Composable
fun ReadHubScreen(
    activeSubTab: ReadHubSubTab,
    onSelectSubTab: (ReadHubSubTab) -> Unit,
    favoriteIds: Set<String>,
    // 漫画阅读模块
    comicBooks: List<ComicBookItem>,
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
    onComicKeywordChange: (String) -> Unit,
    onSubmitComicSearch: () -> Unit,
    onOpenComicToc: (ComicBookItem) -> Unit,
    onCloseComicToc: () -> Unit,
    onOpenComicChapterReader: (ComicBookItem, ComicChapterItem, List<ComicChapterItem>) -> Unit,
    onToggleComicFavorite: (ComicBookItem) -> Unit,
    // 小说阅读与整本下载模块
    novelBooks: List<NovelBookItem>,
    novelCategory: String,
    novelProvider: String,
    novelKeyword: String,
    loadingNovels: Boolean,
    selectedNovelForToc: NovelBookItem?,
    novelChapters: List<NovelChapterItem>,
    loadingNovelToc: Boolean,
    novelDownloadProgress: NovelDownloadProgress,
    offlineNovels: List<OfflineNovelRecord>,
    onSelectNovelCategory: (String) -> Unit,
    onSelectNovelProvider: (String) -> Unit,
    onNovelKeywordChange: (String) -> Unit,
    onSubmitNovelSearch: () -> Unit,
    onOpenNovelReader: (NovelBookItem, Int?) -> Unit,
    onOpenNovelToc: (NovelBookItem) -> Unit,
    onCloseNovelToc: () -> Unit,
    onStartFullNovelDownload: (NovelBookItem) -> Unit,
    onCancelFullNovelDownload: () -> Unit,
    onExportOfflineNovelTxt: (String) -> Unit,
    onToggleNovelFavorite: (NovelBookItem) -> Unit
) {
    val offlineBookIds = remember(offlineNovels) { offlineNovels.mapTo(HashSet()) { it.book.id } }

    Column(modifier = Modifier.fillMaxSize()) {
        // 顶部 2 栏大胶囊切换
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ReadHubSubTab.entries.forEach { tab ->
                val icon = if (tab == ReadHubSubTab.COMIC_READER) Icons.Default.AutoStories else Icons.AutoMirrored.Filled.MenuBook
                FilterChip(
                    selected = activeSubTab == tab,
                    onClick = { onSelectSubTab(tab) },
                    leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = {
                        Text(
                            text = tab.title,
                            fontSize = 12.5.sp,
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
                    selectedCategory = comicCategory,
                    selectedProvider = comicProvider,
                    keyword = comicKeyword,
                    loading = loadingComics,
                    favoriteIds = favoriteIds,
                    fetchImageBytes = fetchImageBytes,
                    onSelectCategory = onSelectComicCategory,
                    onSelectProvider = onSelectComicProvider,
                    onKeywordChange = onComicKeywordChange,
                    onSubmitSearch = onSubmitComicSearch,
                    onOpenComic = onOpenComicToc,
                    onToggleFavorite = onToggleComicFavorite
                )

                ReadHubSubTab.NOVEL_READER -> NovelBrowseAndDownloadPanel(
                    books = novelBooks,
                    selectedCategory = novelCategory,
                    selectedProvider = novelProvider,
                    keyword = novelKeyword,
                    loading = loadingNovels,
                    favoriteIds = favoriteIds,
                    offlineBookIds = offlineBookIds,
                    downloadProgress = novelDownloadProgress,
                    onSelectCategory = onSelectNovelCategory,
                    onSelectProvider = onSelectNovelProvider,
                    onKeywordChange = onNovelKeywordChange,
                    onSubmitSearch = onSubmitNovelSearch,
                    onReadBook = { b -> onOpenNovelReader(b, null) },
                    onOpenToc = onOpenNovelToc,
                    onDownloadFullBook = onStartFullNovelDownload,
                    onCancelDownload = onCancelFullNovelDownload,
                    onExportOfflineTxt = onExportOfflineNovelTxt,
                    onToggleFavorite = onToggleNovelFavorite
                )
            }
        }
    }

    // 漫画章节选择弹窗
    if (selectedComicForToc != null) {
        var reverseOrder by remember { mutableStateOf(false) }
        val displayChapters = remember(comicChapters, reverseOrder) {
            if (reverseOrder) comicChapters.asReversed() else comicChapters
        }
        Dialog(onDismissRequest = onCloseComicToc) {
            Card(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().heightIn(max = 540.dp)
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
                                "${selectedComicForToc.providerName} · 共 ${comicChapters.size} 话",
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
                            Text("暂未解析到章节，请换一个漫画源尝试", fontSize = 12.5.sp)
                        }
                    } else {
                        Button(
                            onClick = {
                                onOpenComicChapterReader(selectedComicForToc, comicChapters.first(), comicChapters)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("🎨 从第 1 话开始阅读（${comicChapters.first().title}）", fontWeight = FontWeight.Bold)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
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

    // 小说目录选择弹窗
    if (selectedNovelForToc != null) {
        Dialog(onDismissRequest = onCloseNovelToc) {
            Card(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().heightIn(max = 540.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("《${selectedNovelForToc.title}》目录（共 ${novelChapters.size} 章）", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    if (loadingNovelToc) {
                        Box(modifier = Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp))
                        }
                    } else {
                        LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                            itemsIndexed(novelChapters) { idx, ch ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenNovelReader(selectedNovelForToc, idx) }
                                        .padding(vertical = 8.dp, horizontal = 4.dp)
                                ) {
                                    Text(
                                        text = ch.title,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onCloseNovelToc) { Text("关闭") }
                    }
                }
            }
        }
    }
}

@Composable
private fun ComicBrowseAndSearchPanel(
    books: List<ComicBookItem>,
    selectedCategory: String,
    selectedProvider: String,
    keyword: String,
    loading: Boolean,
    favoriteIds: Set<String>,
    fetchImageBytes: suspend (String, String, String) -> ByteArray?,
    onSelectCategory: (String) -> Unit,
    onSelectProvider: (String) -> Unit,
    onKeywordChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onOpenComic: (ComicBookItem) -> Unit,
    onToggleFavorite: (ComicBookItem) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = keyword,
                onValueChange = onKeywordChange,
                placeholder = { Text("双源并发搜国漫 / 日漫 / 热血 / 修仙...", fontSize = 12.sp) },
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
                enabled = !loading,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp)
            ) {
                Text("搜漫画", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                ComicReaderEngine.CAT_HOT,
                ComicReaderEngine.CAT_LATEST,
                ComicReaderEngine.CAT_CN,
                ComicReaderEngine.CAT_JP
            ).forEach { cat ->
                FilterChip(
                    selected = keyword.isBlank() && selectedCategory == cat,
                    onClick = { onSelectCategory(cat) },
                    label = { Text(cat, fontSize = 11.5.sp) }
                )
            }
            listOf(
                "all" to "全部图源",
                ComicReaderEngine.PROVIDER_MKZHAN to "漫客栈高清",
                ComicReaderEngine.PROVIDER_BAOZI to "包子漫画"
            ).forEach { (pid, label) ->
                FilterChip(
                    selected = selectedProvider == pid,
                    onClick = { onSelectProvider(pid) },
                    label = { Text(label, fontSize = 11.sp) }
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        if (loading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 20.dp),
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
    selectedCategory: String,
    selectedProvider: String,
    keyword: String,
    loading: Boolean,
    favoriteIds: Set<String>,
    offlineBookIds: Set<String>,
    downloadProgress: NovelDownloadProgress,
    onSelectCategory: (String) -> Unit,
    onSelectProvider: (String) -> Unit,
    onKeywordChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onReadBook: (NovelBookItem) -> Unit,
    onOpenToc: (NovelBookItem) -> Unit,
    onDownloadFullBook: (NovelBookItem) -> Unit,
    onCancelDownload: () -> Unit,
    onExportOfflineTxt: (String) -> Unit,
    onToggleFavorite: (NovelBookItem) -> Unit
) {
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
                placeholder = { Text("搜书名 / 作者 / 主角（支持阅读与一键整本TXT下载）...", fontSize = 12.sp) },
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
                enabled = !loading,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp)
            ) {
                Text("搜小说", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            NovelEngine.CATEGORIES.forEach { cat ->
                FilterChip(
                    selected = keyword.isBlank() && selectedCategory == cat,
                    onClick = { onSelectCategory(cat) },
                    label = { Text(cat, fontSize = 11.5.sp) }
                )
            }
            listOf(
                "all" to "聚合书城",
                NovelEngine.PROVIDER_QIMAO to "七猫精品",
                NovelEngine.PROVIDER_KUWO to "酷喔书城"
            ).forEach { (pid, label) ->
                FilterChip(
                    selected = selectedProvider == pid,
                    onClick = { onSelectProvider(pid) },
                    label = { Text(label, fontSize = 11.sp) }
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        if (loading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 20.dp)
            ) {
                items(books, key = { it.id }) { book ->
                    val isFav = book.id in favoriteIds
                    val isOffline = book.id in offlineBookIds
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

                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { onReadBook(book) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(if (isOffline) "📖 离线秒读" else "📖 在线阅读", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = { onOpenToc(book) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.FormatListBulleted, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text("目录", fontSize = 11.5.sp)
                                }
                                if (isOffline) {
                                    Button(
                                        onClick = { onExportOfflineTxt(book.id) },
                                        colors = ButtonDefaults.buttonColors(containerColor = StatusOkGreen),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                    ) {
                                        Icon(Icons.Default.FileDownloadDone, contentDescription = null, modifier = Modifier.size(14.dp), tint = Color.White)
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Text("导出TXT", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                    }
                                } else {
                                    OutlinedButton(
                                        onClick = { onDownloadFullBook(book) },
                                        enabled = !downloadProgress.running,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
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
