package com.ysc.helper.audio

import com.ysc.helper.model.AudioPlayableItem
import com.ysc.helper.model.LyricLine
import com.ysc.helper.model.LyricsPayload
import com.ysc.helper.network.ProbeHttpClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * V5.1 多源级联歌词获取、标准 LRC 解析、双语翻译对齐与标准 .lrc 导出引擎：
 * 1. 通道一：酷我原生 `m.kuwo.cn/newh5/singles/songinfoandlrc` 逐行秒级浮点时间戳解析
 * 2. 通道二：GDStudio 云音乐 `types=lyric` 标准 `[mm:ss.xxx]` 双语（原文 + 译文 `tlyric`）获取与跨源歌名匹配回退
 * 3. 通道三：LRCLIB (`lrclib.net/api/search`) 全球与华语曲库同步歌词兜底
 * 4. 支持用户手动粘贴/导入自定义 LRC 文本并实时同步滚动
 */
object MusicLyricsEngine {

    private const val CHROME_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 Chrome/128.0.0.0 Mobile Safari/537.36"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val lrcTimeTagRegex = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val offsetTagRegex = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
    private val metaTagOnlyRegex = Regex("""^\[(ti|ar|al|by|offset):.*]$""", RegexOption.IGNORE_CASE)

    private val memoryCache = ConcurrentHashMap<String, LyricsPayload>()

    fun clearCacheForTrack(trackId: String) {
        memoryCache.remove(trackId)
    }

    fun putCustomLrc(
        trackId: String,
        rawLrcText: String,
        sourceLabel: String = "手动加载LRC"
    ): LyricsPayload {
        val parsed = parseLrcText(rawLrcText, trackId = trackId, sourceLabel = sourceLabel)
        memoryCache[trackId] = parsed
        return parsed
    }

    suspend fun fetchLyrics(
        track: AudioPlayableItem,
        httpClient: ProbeHttpClient
    ): LyricsPayload? {
        memoryCache[track.id]?.let { return it }

        // 1. 酷我直连原生时间轴歌词
        if (track.providerId == AudioMediaEngine.PROVIDER_KUWO) {
            fetchKuwoNativeLyrics(track, httpClient)?.takeIf { it.lines.isNotEmpty() }?.let {
                if (memoryCache.size > 120) memoryCache.clear()
                memoryCache[track.id] = it
                return it
            }
        }

        // 2. GDStudio 云音乐直取（若当前本身是云音聚合）
        if (track.providerId == AudioMediaEngine.PROVIDER_GDSTUDIO) {
            fetchGdStudioLyricsById(track.id, track.sourceId, httpClient)?.takeIf { it.lines.isNotEmpty() }?.let {
                if (memoryCache.size > 120) memoryCache.clear()
                memoryCache[track.id] = it
                return it
            }
        }

        // 3. 跨源按「歌名 + 歌手」从云音乐歌词库检索匹配
        val cleanTitle = track.title
            .substringBefore("(")
            .substringBefore("（")
            .trim()
            .ifBlank { track.title }
        val query = listOf(cleanTitle, track.artistOrAuthor.substringBefore("/").trim())
            .filter { it.isNotBlank() }
            .joinToString(" ")

        if (query.isNotBlank()) {
            fetchGdStudioLyricsByQuery(track.id, query, httpClient)?.takeIf { it.lines.isNotEmpty() }?.let {
                if (memoryCache.size > 120) memoryCache.clear()
                memoryCache[track.id] = it
                return it
            }

            // 4. LRCLIB 同步歌词兜底
            fetchLrclibByQuery(track.id, query, httpClient)?.takeIf { it.lines.isNotEmpty() }?.let {
                if (memoryCache.size > 120) memoryCache.clear()
                memoryCache[track.id] = it
                return it
            }
        }

        return null
    }

    /**
     * 解析标准 LRC 文本（支持双语 `translationLrc` 自动按时间戳对齐合并，以及纯文本无时间轴歌词回退）
     */
    fun parseLrcText(
        rawLrc: String,
        translationLrc: String = "",
        trackId: String = "",
        sourceLabel: String = "LRC"
    ): LyricsPayload {
        val normalized = rawLrc.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (normalized.isEmpty()) {
            return LyricsPayload(trackId = trackId, sourceLabel = sourceLabel, synced = false)
        }

        val offsetMs = offsetTagRegex.find(normalized)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
        val timedEntries = parseTimedMap(normalized, offsetMs)

        if (timedEntries.isNotEmpty()) {
            val transEntries = if (translationLrc.isNotBlank()) {
                parseTimedMap(translationLrc.replace("\r\n", "\n"), 0L)
            } else emptyList()

            val merged = timedEntries.map { (tMs, txt) ->
                val trans = transEntries.minByOrNull { abs(it.first - tMs) }
                    ?.takeIf { abs(it.first - tMs) <= 450L && it.second != txt && !it.second.startsWith("//") }
                    ?.second
                    .orEmpty()
                LyricLine(timeMs = tMs, text = txt, translationText = trans)
            }
            return LyricsPayload(
                trackId = trackId,
                sourceLabel = sourceLabel,
                synced = true,
                lines = merged,
                rawLrc = normalized
            )
        }

        // 无时间轴纯文本歌词回退
        val plainLines = normalized.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !metaTagOnlyRegex.matches(it) }
            .mapIndexed { idx, txt -> LyricLine(timeMs = idx * 4000L, text = txt) }

        return LyricsPayload(
            trackId = trackId,
            sourceLabel = "$sourceLabel·纯文本",
            synced = false,
            lines = plainLines,
            rawLrc = normalized
        )
    }

    /**
     * 根据当前播放毫秒进度查找高亮歌词下标（O(log N) 二分查找）
     */
    fun findActiveLineIndex(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var low = 0
        var high = lines.lastIndex
        var ans = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].timeMs <= positionMs + 120L) {
                ans = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return ans
    }

    /**
     * 将结构化歌词导出为标准 `.lrc` 文件文本（便于随下载的 MP3 一同保存）
     */
    fun formatToStandardLrc(payload: LyricsPayload, title: String, artist: String): String {
        if (payload.rawLrc.contains("[0")) return payload.rawLrc
        val sb = StringBuilder()
        if (title.isNotBlank()) sb.appendLine("[ti:$title]")
        if (artist.isNotBlank()) sb.appendLine("[ar:$artist]")
        for (line in payload.lines) {
            val totalCentis = (line.timeMs.coerceAtLeast(0L) / 10L)
            val mm = (totalCentis / 6000L)
            val ss = (totalCentis % 6000L) / 100L
            val cc = totalCentis % 100L
            sb.appendLine(String.format("[%02d:%02d.%02d]%s", mm, ss, cc, line.text))
        }
        return sb.toString()
    }

    private fun parseTimedMap(text: String, offsetMs: Long): List<Pair<Long, String>> {
        val list = ArrayList<Pair<Long, String>>()
        for (rawLine in text.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue
            val matches = lrcTimeTagRegex.findAll(trimmed).toList()
            if (matches.isEmpty()) continue
            val lyricBody = trimmed.substring(matches.last().range.last + 1).trim()
            if (lyricBody.isEmpty()) continue
            for (m in matches) {
                val min = m.groupValues[1].toLongOrNull() ?: 0L
                val sec = m.groupValues[2].toLongOrNull() ?: 0L
                val fracRaw = m.groupValues[3]
                val msPart = when (fracRaw.length) {
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    3 -> fracRaw.toLongOrNull() ?: 0L
                    else -> 0L
                }
                val finalMs = (min * 60_000L + sec * 1_000L + msPart - offsetMs).coerceAtLeast(0L)
                list.add(finalMs to lyricBody)
            }
        }
        return list.sortedBy { it.first }
    }

    private suspend fun fetchKuwoNativeLyrics(
        track: AudioPlayableItem,
        httpClient: ProbeHttpClient
    ): LyricsPayload? {
        val rid = track.sourceId.removePrefix("MUSIC_").trim()
        if (rid.isBlank()) return null
        val resp = httpClient.fetch(
            rawUrl = "http://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=$rid",
            connectTimeoutMs = 4000L,
            readTimeoutMs = 5000L,
            headers = mapOf("User-Agent" to CHROME_UA, "Referer" to "http://m.kuwo.cn/")
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return null
        val root = runCatching {
            json.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return null
        val lrcArr = (root["data"] as? JsonObject)?.get("lrclist") as? JsonArray ?: return null
        if (lrcArr.isEmpty()) return null

        val lines = ArrayList<LyricLine>(lrcArr.size)
        for (el in lrcArr) {
            val obj = el as? JsonObject ?: continue
            val txt = obj.str("lineLyric")
            val secDouble = obj.str("time").toDoubleOrNull() ?: continue
            if (txt.isBlank()) continue
            lines.add(LyricLine(timeMs = (secDouble * 1000.0).toLong().coerceAtLeast(0L), text = txt))
        }
        if (lines.isEmpty()) return null
        val payload = LyricsPayload(
            trackId = track.id,
            sourceLabel = "酷我原生轴",
            synced = true,
            lines = lines.sortedBy { it.timeMs }
        )
        return payload.copy(rawLrc = formatToStandardLrc(payload, track.title, track.artistOrAuthor))
    }

    private suspend fun fetchGdStudioLyricsById(
        trackId: String,
        lyricId: String,
        httpClient: ProbeHttpClient
    ): LyricsPayload? {
        if (lyricId.isBlank()) return null
        val resp = httpClient.fetch(
            rawUrl = "https://music-api.gdstudio.xyz/api.php?types=lyric&source=netease&id=$lyricId",
            connectTimeoutMs = 4000L,
            readTimeoutMs = 5000L,
            headers = mapOf("User-Agent" to CHROME_UA)
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return null
        val obj = runCatching {
            json.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return null
        val lrc = obj.str("lyric")
        val tlrc = obj.str("tlyric")
        if (lrc.isBlank()) return null
        return parseLrcText(lrc, tlrc, trackId = trackId, sourceLabel = "云音双语轴")
    }

    private suspend fun fetchGdStudioLyricsByQuery(
        trackId: String,
        query: String,
        httpClient: ProbeHttpClient
    ): LyricsPayload? {
        val enc = URLEncoder.encode(query, "UTF-8")
        val sResp = httpClient.fetch(
            rawUrl = "https://music-api.gdstudio.xyz/api.php?types=search&source=netease&name=$enc&count=3&pages=1",
            connectTimeoutMs = 4000L,
            readTimeoutMs = 5000L,
            headers = mapOf("User-Agent" to CHROME_UA)
        )
        if (!sResp.ok || sResp.bodyBytes.isEmpty()) return null
        val arr = runCatching {
            json.parseToJsonElement(String(sResp.bodyBytes, StandardCharsets.UTF_8)) as? JsonArray
        }.getOrNull() ?: return null
        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val lid = obj.str("lyric_id").ifBlank { obj.str("id") }
            if (lid.isNotBlank()) {
                fetchGdStudioLyricsById(trackId, lid, httpClient)?.takeIf { it.lines.isNotEmpty() }?.let { return it }
            }
        }
        return null
    }

    private suspend fun fetchLrclibByQuery(
        trackId: String,
        query: String,
        httpClient: ProbeHttpClient
    ): LyricsPayload? {
        val enc = URLEncoder.encode(query, "UTF-8")
        val resp = httpClient.fetch(
            rawUrl = "https://lrclib.net/api/search?q=$enc",
            connectTimeoutMs = 4500L,
            readTimeoutMs = 5500L,
            headers = mapOf("User-Agent" to "YscHelper/5.1")
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return null
        val arr = runCatching {
            json.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonArray
        }.getOrNull() ?: return null
        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val synced = obj.str("syncedLyrics")
            if (synced.isNotBlank()) {
                return parseLrcText(synced, trackId = trackId, sourceLabel = "LRCLIB同步轴")
            }
        }
        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val plain = obj.str("plainLyrics")
            if (plain.isNotBlank()) {
                return parseLrcText(plain, trackId = trackId, sourceLabel = "LRCLIB歌词")
            }
        }
        return null
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.content?.trim()?.takeIf { it != "null" }.orEmpty()
}
