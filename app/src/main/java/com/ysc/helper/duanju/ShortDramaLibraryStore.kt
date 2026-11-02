package com.ysc.helper.duanju

import com.ysc.helper.model.DramaItem
import com.ysc.helper.model.DramaWatchRecord
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * V4.1 短剧/漫剧本地收藏夹与断点续播历史持久化仓库
 * - 支持收藏/取消收藏任意源的漫剧与短剧
 * - 自动记录每部剧最后观看集数与毫秒级播放进度，支持下次一键续播
 */
class ShortDramaLibraryStore(
    private val storageFile: File
) {
    @Serializable
    data class PersistedLibraryPayload(
        val favorites: List<DramaItem> = emptyList(),
        val history: List<DramaWatchRecord> = emptyList()
    )

    companion object {
        private const val MAX_FAVORITES = 300
        private const val MAX_HISTORY = 200

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            prettyPrint = false
        }
    }

    private val lock = Any()
    private var cachedPayload: PersistedLibraryPayload = loadFromDisk()

    private fun loadFromDisk(): PersistedLibraryPayload {
        if (!storageFile.exists()) return PersistedLibraryPayload()
        return runCatching {
            val raw = storageFile.readText(StandardCharsets.UTF_8)
            if (raw.isBlank()) PersistedLibraryPayload()
            else json.decodeFromString(PersistedLibraryPayload.serializer(), raw)
        }.getOrDefault(PersistedLibraryPayload())
    }

    private fun flushLocked() {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
            tmp.writeText(json.encodeToString(cachedPayload), StandardCharsets.UTF_8)
            if (!tmp.renameTo(storageFile)) {
                storageFile.writeText(json.encodeToString(cachedPayload), StandardCharsets.UTF_8)
                tmp.delete()
            }
        }
    }

    fun getFavorites(): List<DramaItem> = synchronized(lock) {
        cachedPayload.favorites
    }

    fun getHistory(): List<DramaWatchRecord> = synchronized(lock) {
        cachedPayload.history
    }

    fun isFavorite(dramaId: String): Boolean = synchronized(lock) {
        cachedPayload.favorites.any { it.id == dramaId }
    }

    fun getWatchRecord(dramaId: String): DramaWatchRecord? = synchronized(lock) {
        cachedPayload.history.firstOrNull { it.drama.id == dramaId }
    }

    /**
     * 切换收藏状态；返回切换后是否已收藏（true=已加入收藏，false=已取消收藏）
     */
    fun toggleFavorite(drama: DramaItem): Boolean = synchronized(lock) {
        val current = cachedPayload.favorites
        val exists = current.any { it.id == drama.id }
        val nextFavs = if (exists) {
            current.filterNot { it.id == drama.id }
        } else {
            (listOf(drama) + current.filterNot { it.id == drama.id }).take(MAX_FAVORITES)
        }
        cachedPayload = cachedPayload.copy(favorites = nextFavs)
        flushLocked()
        !exists
    }

    /**
     * 记录观看集数与进度（按最近观看时间置顶）
     */
    fun recordWatchProgress(
        drama: DramaItem,
        episodeIndex: Int,
        episodeTitle: String,
        positionMs: Long = 0L,
        nowMs: Long = System.currentTimeMillis()
    ): List<DramaWatchRecord> = synchronized(lock) {
        val entry = DramaWatchRecord(
            drama = drama,
            lastEpisodeIndex = episodeIndex,
            lastEpisodeTitle = episodeTitle,
            lastPositionMs = positionMs.coerceAtLeast(0L),
            updatedAtMs = nowMs
        )
        val nextHistory = (listOf(entry) + cachedPayload.history.filterNot { it.drama.id == drama.id })
            .take(MAX_HISTORY)
        cachedPayload = cachedPayload.copy(history = nextHistory)
        flushLocked()
        nextHistory
    }

    fun clearWatchHistory(): List<DramaWatchRecord> = synchronized(lock) {
        cachedPayload = cachedPayload.copy(history = emptyList())
        flushLocked()
        emptyList()
    }
}
