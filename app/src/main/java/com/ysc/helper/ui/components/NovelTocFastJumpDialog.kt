package com.ysc.helper.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.ysc.helper.model.NovelChapterItem
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusOkGreen
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * V5.1 小说千章大目录极速滑条定位 + 一键章号直达弹窗（Requirement 6）：
 * - 支持千章/万章目录进度滑条实时拖拽预览并秒级定位列表
 * - 支持输入具体章号（1 ~ N）一键「直达阅读」或「定位目录」
 * - 支持 首章 / 25% / 50% / 75% / 最新章 快捷锚点与正序/倒序切换
 */
@Composable
fun NovelTocFastJumpDialog(
    bookTitle: String,
    chapters: List<NovelChapterItem>,
    currentChapterIndex: Int,
    loading: Boolean = false,
    onSelectChapterIndex: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var reverseOrder by remember { mutableStateOf(false) }
    var jumpInput by remember { mutableStateOf("") }

    val displayChapters = remember(chapters, reverseOrder) {
        if (reverseOrder) chapters.asReversed() else chapters
    }

    val listState = rememberLazyListState()
    val maxListIdx = (displayChapters.size - 1).coerceAtLeast(0)

    var sliderValue by remember(chapters.size, currentChapterIndex, reverseOrder) {
        val initPos = if (displayChapters.isEmpty()) 0 else {
            displayChapters.indexOfFirst { it.index == currentChapterIndex }.coerceAtLeast(0)
        }
        mutableFloatStateOf(initPos.toFloat())
    }
    var isDraggingSlider by remember { mutableStateOf(false) }

    LaunchedEffect(chapters.size, currentChapterIndex, reverseOrder) {
        if (displayChapters.isNotEmpty()) {
            val pos = displayChapters.indexOfFirst { it.index == currentChapterIndex }.coerceAtLeast(0)
            sliderValue = pos.toFloat()
            listState.scrollToItem((pos - 2).coerceAtLeast(0))
        }
    }

    LaunchedEffect(listState.firstVisibleItemIndex) {
        if (!isDraggingSlider && displayChapters.isNotEmpty()) {
            sliderValue = listState.firstVisibleItemIndex.coerceIn(0, maxListIdx).toFloat()
        }
    }

    fun jumpListToOriginalIndex(origIdx: Int) {
        if (displayChapters.isEmpty()) return
        val safeOrig = origIdx.coerceIn(0, chapters.lastIndex)
        val posInDisplay = displayChapters.indexOfFirst { it.index == safeOrig }.coerceAtLeast(0)
        sliderValue = posInDisplay.toFloat()
        scope.launch {
            listState.scrollToItem(posInDisplay)
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 320.dp, max = 600.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                // 1. 标题与正/倒序切换
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "《$bookTitle》目录",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (chapters.isNotEmpty()) {
                                "共 ${chapters.size} 章 · 当前第 ${(currentChapterIndex + 1).coerceIn(1, chapters.size)} 章"
                            } else "正在加载目录...",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                        )
                    }
                    TextButton(onClick = { reverseOrder = !reverseOrder }) {
                        Icon(Icons.Default.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text(if (reverseOrder) "倒序" else "正序", fontSize = 11.5.sp)
                    }
                }

                if (loading) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(200.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp))
                    }
                } else if (chapters.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(150.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("暂未解析到章节目录", fontSize = 13.sp)
                    }
                } else {
                    Spacer(modifier = Modifier.height(6.dp))

                    // 2. 一键输入章号跳转栏
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = jumpInput,
                            onValueChange = { v -> jumpInput = v.filter { it.isDigit() }.take(6) },
                            placeholder = { Text("输入章号 (1~${chapters.size})", fontSize = 11.5.sp) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Go
                            ),
                            keyboardActions = KeyboardActions(
                                onGo = {
                                    val num = jumpInput.toIntOrNull()
                                    if (num != null && chapters.isNotEmpty()) {
                                        onSelectChapterIndex((num - 1).coerceIn(0, chapters.lastIndex))
                                    }
                                }
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = {
                                val num = jumpInput.toIntOrNull() ?: return@OutlinedButton
                                jumpListToOriginalIndex(num - 1)
                            },
                            enabled = jumpInput.isNotBlank(),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                        ) {
                            Text("定位", fontSize = 11.5.sp)
                        }
                        Button(
                            onClick = {
                                val num = jumpInput.toIntOrNull() ?: return@Button
                                onSelectChapterIndex((num - 1).coerceIn(0, chapters.lastIndex))
                            },
                            enabled = jumpInput.isNotBlank(),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Text("直达阅读", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    // 3. 快捷百分比锚点胶囊
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val last = chapters.lastIndex
                        listOf(
                            "首章" to 0,
                            "25%" to (last * 0.25f).roundToInt(),
                            "50%" to (last * 0.50f).roundToInt(),
                            "75%" to (last * 0.75f).roundToInt(),
                            "最新章" to last
                        ).forEach { (lbl, idx) ->
                            FilterChip(
                                selected = false,
                                onClick = { jumpListToOriginalIndex(idx) },
                                label = { Text(lbl, fontSize = 10.5.sp) }
                            )
                        }
                    }

                    // 4. 快速拖动滑条 + 实时预览气泡
                    if (displayChapters.size > 1) {
                        val previewPos = sliderValue.roundToInt().coerceIn(0, maxListIdx)
                        val previewCh = displayChapters[previewPos]
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "⚡ 滑条速选：第 ${previewCh.index + 1}/${chapters.size} 章 · ${previewCh.title}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = PrimaryBlue,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Slider(
                                value = sliderValue.coerceIn(0f, maxListIdx.toFloat()),
                                onValueChange = { v ->
                                    isDraggingSlider = true
                                    sliderValue = v
                                    val targetPos = v.roundToInt().coerceIn(0, maxListIdx)
                                    scope.launch { listState.scrollToItem(targetPos) }
                                },
                                onValueChangeFinished = { isDraggingSlider = false },
                                valueRange = 0f..maxListIdx.toFloat(),
                                modifier = Modifier.fillMaxWidth().height(28.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    HorizontalDivider()

                    // 5. 章节列表
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        items(displayChapters, key = { "${it.index}_${it.chapterId}" }) { ch ->
                            val isCurrent = ch.index == currentChapterIndex
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        if (isCurrent) PrimaryBlue.copy(alpha = 0.12f)
                                        else MaterialTheme.colorScheme.surface
                                    )
                                    .clickable { onSelectChapterIndex(ch.index) }
                                    .padding(vertical = 9.dp, horizontal = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${ch.index + 1}. ${ch.title}",
                                    fontSize = 13.sp,
                                    fontWeight = if (isCurrent) FontWeight.ExtraBold else FontWeight.Normal,
                                    color = if (isCurrent) StatusOkGreen else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = if (isCurrent) "当前阅读" else "跳读",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isCurrent) StatusOkGreen else PrimaryBlue
                                )
                            }
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
            }
        }
    }
}
