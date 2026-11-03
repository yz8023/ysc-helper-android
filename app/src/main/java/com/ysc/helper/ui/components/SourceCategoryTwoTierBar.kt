package com.ysc.helper.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusOkGreen

data class TierOptionItem(
    val id: String,
    val label: String,
    val isAccent: Boolean = false
)

/**
 * V5.1 全局统一「上排选源 · 下排分类分组」严格双层隔离选择器（Requirement 4）：
 * 无论影视、短剧、直播、漫画、小说、音乐、听书还是源中心，
 * 严格保证第 1 排仅放置【源】，第 2 排仅放置【分类/分组】，绝不混排在同一行！
 */
@Composable
fun SourceCategoryTwoTierBar(
    sourceRowTitle: String = "源",
    sourceOptions: List<TierOptionItem>,
    selectedSourceId: String,
    onSelectSource: (String) -> Unit,
    categoryRowTitle: String = "分类",
    categoryOptions: List<TierOptionItem>,
    selectedCategoryId: String,
    onSelectCategory: (String) -> Unit,
    modifier: Modifier = Modifier,
    trailingSourceAction: (@Composable () -> Unit)? = null
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 1.dp,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            // 第一排：严格仅放「源」
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .background(PrimaryBlue.copy(alpha = 0.15f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = sourceRowTitle,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = PrimaryBlue
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                LazyRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    items(sourceOptions, key = { "src_${it.id}" }) { opt ->
                        val selected = opt.id == selectedSourceId
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectSource(opt.id) },
                            label = {
                                Text(
                                    text = opt.label,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (selected || opt.isAccent) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            colors = if (opt.isAccent) {
                                FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = StatusOkGreen.copy(alpha = 0.22f),
                                    selectedLabelColor = StatusOkGreen
                                )
                            } else {
                                FilterChipDefaults.filterChipColors()
                            },
                            modifier = Modifier.height(30.dp)
                        )
                    }
                }
                if (trailingSourceAction != null) {
                    Spacer(modifier = Modifier.width(4.dp))
                    trailingSourceAction()
                }
            }

            // 第二排：严格仅放「分类 / 分组」（与源彻底上下分行，绝不混排；切换源时自动滚回该源首个分类）
            if (categoryOptions.isNotEmpty()) {
                val categoryRowState = rememberLazyListState()
                LaunchedEffect(selectedSourceId) {
                    runCatching { categoryRowState.scrollToItem(0) }
                }
                Spacer(modifier = Modifier.height(4.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .background(StatusOkGreen.copy(alpha = 0.15f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = categoryRowTitle,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = StatusOkGreen
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    LazyRow(
                        state = categoryRowState,
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        items(categoryOptions, key = { "cat_${it.id}" }) { cat ->
                            val selected = cat.id == selectedCategoryId
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectCategory(cat.id) },
                                label = {
                                    Text(
                                        text = cat.label,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (cat.isAccent && !selected) Color(0xFFDC2626) else Color.Unspecified
                                    )
                                },
                                modifier = Modifier.height(29.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
