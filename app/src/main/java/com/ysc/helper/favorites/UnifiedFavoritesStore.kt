package com.ysc.helper.favorites

import com.ysc.helper.model.DramaItem
import com.ysc.helper.model.FavoriteCategory
import com.ysc.helper.model.GlobalFavoriteItem
import com.ysc.helper.model.GlobalFavoritesStatistics
import com.ysc.helper.model.NovelExactProgress
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * V5.0 全局统一收藏中心与阅读/收听进度持久化仓库：
 * - 统一管理「影视短剧 · 漫画 · 小说 · 听书 · 音乐」五大类收藏
 * - 支持实时输出总收藏数与各分类独立计数统计（GlobalFavoritesStatistics）
 * - 支持平滑迁移 V4.1 短剧收藏夹数据，支持导出 JSON 备份
 */
class UnifiedFavoritesStore(
    private val storageFile: File
) {
    @Serializable
    data class ReadingProgressRecord(
        val index: Int = 0,
        val title: String = ""
    )

    @Serializable
    data class PersistedGlobalFavorites(
        val version: Int = 6,
        val items: List<GlobalFavoriteItem> = emptyList(),
        val progressMap: Map<String, ReadingProgressRecord> = emptyMap(),
        val novelExactProgressMap: Map<String, NovelExactProgress> = emptyMap()
    )

    companion object {
        private const val MAX_GLOBAL_FAVORITES = 1000

        private val prettyJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            prettyPrint = true
        }

        private val compactJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            prettyPrint = false
        }
    }

    private val lock = Any()
    private var payload: PersistedGlobalFavorites = loadFromDisk()

    private fun loadFromDisk(): PersistedGlobalFavorites {
        if (!storageFile.exists()) return PersistedGlobalFavorites()
        return runCatching {
            val raw = storageFile.readText(StandardCharsets.UTF_8)
            if (raw.isBlank()) PersistedGlobalFavorites()
            else compactJson.decodeFromString(PersistedGlobalFavorites.serializer(), raw)
        }.getOrDefault(PersistedGlobalFavorites())
    }

    private fun flushLocked() {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
            val text = compactJson.encodeToString(payload)
            tmp.writeText(text, StandardCharsets.UTF_8)
            if (!tmp.renameTo(storageFile)) {
                storageFile.writeText(text, StandardCharsets.UTF_8)
                tmp.delete()
            }
        }
    }

    /**
     * 启动时平滑合并 V4.1 短剧旧版收藏，不重复添加已有收藏
     */
    fun migrateLegacyDramas(legacyDramas: List<DramaItem>, nowMs: Long = System.currentTimeMillis()) {
        if (legacyDramas.isEmpty()) return
        synchronized(lock) {
            val existingIds = payload.items.mapTo(HashSet()) { it.id }
            val additions = legacyDramas.mapNotNull { drama ->
                if (drama.id in existingIds) null
                else GlobalFavoriteItem(
                    id = drama.id,
                    category = FavoriteCategory.DRAMA_VOD,
                    providerId = drama.providerId,
                    providerName = drama.providerName,
                    sourceId = drama.sourceId,
                    title = drama.title,
                    subtitle = drama.remark.ifBlank { drama.category },
                    coverUrl = drama.coverUrl,
                    extraTag = drama.category,
                    addedAtMs = nowMs
                )
            }
            if (additions.isNotEmpty()) {
                payload = payload.copy(items = (payload.items + additions).take(MAX_GLOBAL_FAVORITES))
                flushLocked()
            }
        }
    }

    fun getAllFavorites(): List<GlobalFavoriteItem> = synchronized(lock) {
        payload.items
    }

    fun getByCategory(category: FavoriteCategory): List<GlobalFavoriteItem> = synchronized(lock) {
        payload.items.filter { it.category == category }
    }

    fun isFavorite(id: String): Boolean = synchronized(lock) {
        payload.items.any { it.id == id }
    }

    fun toggleFavorite(item: GlobalFavoriteItem): Boolean = synchronized(lock) {
        val exists = payload.items.any { it.id == item.id }
        val next = if (exists) {
            payload.items.filterNot { it.id == item.id }
        } else {
            val savedProg = payload.progressMap[item.id]
            val enriched = if (savedProg != null && item.lastProgressTitle.isBlank()) {
                item.copy(lastProgressIndex = savedProg.index, lastProgressTitle = savedProg.title)
            } else {
                item
            }
            (listOf(enriched) + payload.items.filterNot { it.id == item.id }).take(MAX_GLOBAL_FAVORITES)
        }
        payload = payload.copy(items = next)
        flushLocked()
        !exists
    }

    fun upsertFavorite(item: GlobalFavoriteItem) = synchronized(lock) {
        val savedProg = payload.progressMap[item.id]
        val enriched = if (savedProg != null && item.lastProgressTitle.isBlank()) {
            item.copy(lastProgressIndex = savedProg.index, lastProgressTitle = savedProg.title)
        } else {
            item
        }
        payload = payload.copy(
            items = (listOf(enriched) + payload.items.filterNot { it.id == item.id }).take(MAX_GLOBAL_FAVORITES)
        )
        flushLocked()
    }

    fun removeFavorite(id: String) = synchronized(lock) {
        payload = payload.copy(items = payload.items.filterNot { it.id == id })
        flushLocked()
    }

    fun clearAll() = synchronized(lock) {
        payload = payload.copy(items = emptyList())
        flushLocked()
    }

    fun saveProgress(id: String, index: Int, title: String) = synchronized(lock) {
        val newProgMap = LinkedHashMap(payload.progressMap).apply {
            put(id, ReadingProgressRecord(index = index, title = title))
        }
        val updatedItems = payload.items.map { fav ->
            if (fav.id == id) fav.copy(lastProgressIndex = index, lastProgressTitle = title) else fav
        }
        payload = payload.copy(items = updatedItems, progressMap = newProgMap)
        flushLocked()
    }

    fun getProgress(id: String): Pair<Int, String>? = synchronized(lock) {
        payload.progressMap[id]?.let { it.index to it.title }
    }

    fun saveNovelExactProgress(bookId: String, exact: NovelExactProgress) = synchronized(lock) {
        val newProgMap = LinkedHashMap(payload.progressMap).apply {
            put(bookId, ReadingProgressRecord(index = exact.chapterIndex, title = exact.chapterTitle))
        }
        val newExactMap = LinkedHashMap(payload.novelExactProgressMap).apply {
            put(bookId, exact)
            if (size > 800) {
                val oldestKey = entries.minByOrNull { it.value.updatedAtMs }?.key
                if (oldestKey != null && oldestKey != bookId) remove(oldestKey)
            }
        }
        val updatedItems = payload.items.map { fav ->
            if (fav.id == bookId) {
                fav.copy(
                    lastProgressIndex = exact.chapterIndex,
                    lastProgressTitle = exact.chapterTitle
                )
            } else fav
        }
        payload = payload.copy(
            items = updatedItems,
            progressMap = newProgMap,
            novelExactProgressMap = newExactMap
        )
        flushLocked()
    }

    fun getNovelExactProgress(bookId: String): NovelExactProgress? = synchronized(lock) {
        payload.novelExactProgressMap[bookId]
            ?: payload.progressMap[bookId]?.let {
                NovelExactProgress(chapterIndex = it.index, chapterTitle = it.title)
            }
    }

    fun computeStatistics(): GlobalFavoritesStatistics = synchronized(lock) {
        val list = payload.items
        var dramaCnt = 0
        var comicCnt = 0
        var novelCnt = 0
        var audiobookCnt = 0
        var musicCnt = 0
        for (item in list) {
            when (item.category) {
                FavoriteCategory.DRAMA_VOD -> dramaCnt++
                FavoriteCategory.COMIC -> comicCnt++
                FavoriteCategory.NOVEL -> novelCnt++
                FavoriteCategory.AUDIOBOOK -> audiobookCnt++
                FavoriteCategory.MUSIC -> musicCnt++
            }
        }
        GlobalFavoritesStatistics(
            totalCount = list.size,
            dramaVodCount = dramaCnt,
            comicCount = comicCnt,
            novelCount = novelCnt,
            audiobookCount = audiobookCnt,
            musicCount = musicCnt
        )
    }

    fun exportBackupJson(): String = synchronized(lock) {
        prettyJson.encodeToString(payload)
    }

    fun exportRawPayload(): PersistedGlobalFavorites = synchronized(lock) {
        payload
    }

    /**
     * 从扫描备份包恢复或智能合并全局收藏与精确阅读进度
     */
    fun restoreFromBackupPayload(incoming: PersistedGlobalFavorites, mergeMode: Boolean): Int = synchronized(lock) {
        if (!mergeMode) {
            payload = incoming.copy(
                version = 6,
                items = incoming.items.distinctBy { it.id }.take(MAX_GLOBAL_FAVORITES)
            )
            flushLocked()
            return@synchronized payload.items.size
        }

        val mergedItemsMap = LinkedHashMap<String, GlobalFavoriteItem>()
        for (item in (incoming.items + payload.items).sortedByDescending { it.addedAtMs }) {
            if (!mergedItemsMap.containsKey(item.id)) {
                mergedItemsMap[item.id] = item
            }
        }
        val mergedProg = HashMap(payload.progressMap)
        incoming.progressMap.forEach { (k, v) ->
            val cur = mergedProg[k]
            if (cur == null || v.index > cur.index) mergedProg[k] = v
        }
        val mergedExact = HashMap(payload.novelExactProgressMap)
        incoming.novelExactProgressMap.forEach { (k, v) ->
            val cur = mergedExact[k]
            if (cur == null || v.updatedAtMs >= cur.updatedAtMs) mergedExact[k] = v
        }
        payload = PersistedGlobalFavorites(
            version = 6,
            items = mergedItemsMap.values.take(MAX_GLOBAL_FAVORITES),
            progressMap = mergedProg,
            novelExactProgressMap = mergedExact
        )
        flushLocked()
        payload.items.size
    }
}
