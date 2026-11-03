package com.ysc.helper.audio

import com.ysc.helper.comic.ComicSourceEngine
import com.ysc.helper.engine.ThreadPoolManager
import com.ysc.helper.model.AudioPlayableItem
import com.ysc.helper.model.AudioSourceItem
import com.ysc.helper.model.AudioSourceKind
import com.ysc.helper.model.AudioSourceSnapshot
import com.ysc.helper.model.DanmuSourceItem
import com.ysc.helper.model.LyricsPayload
import com.ysc.helper.model.MusicDownloadProgress
import com.ysc.helper.model.OfflineMusicRecord
import com.ysc.helper.model.ProbeSettings
import com.ysc.helper.model.ScanProgress
import com.ysc.helper.model.ScanStage
import com.ysc.helper.network.ProbeHttpClient
import com.ysc.helper.security.UrlSecurityValidator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * V5.0 音乐源 / 听书源 / 悟道者弹幕库 独立抓取引擎 + 内置在线听书与听歌流媒体引擎：
 *
 * 1. 独立抓取与独立统计：
 *    - 音乐源 (executeMusicSourceScan)：拉取 x.wudaozhe.net/cy/音源.json + 开源洛雪 .js 音源（≥20路），逐路验证 JS 脚本有效性
 *    - 听书源 (executeAudiobookSourceScan)：拉取悟道者 49 路有声书源 + 我的听书插件订阅（≥49路），逐路并发测速并过滤违规内容
 *    - 弹幕源 (probeDanmuSources)：并发测速悟道者 12 路弹幕 API 延迟与可用性
 * 2. 内置全能在线试听播放：
 *    - 博看数字有声图书馆 (bookan.com.cn)：11 大正版有声分类 + 搜索 + 专辑多集 M4A 秒播
 *    - 酷我无损直链引擎 (search.kuwo.cn + antiserver.kuwo.cn)：全网华语流行音乐与有声评书直出 MP3 流
 *    - GDStudio 聚合曲库 + Apple Music 华语高品质试听双保险兜底
 */
class AudioMediaEngine(
    private val threadPoolManager: ThreadPoolManager,
    private val httpClient: ProbeHttpClient,
    private val offlineMusicDir: File = File(System.getProperty("java.io.tmpdir"), "ysc_offline_music")
) {
    @Serializable
    private data class OfflineMusicIndexPayload(
        val records: List<OfflineMusicRecord> = emptyList()
    )

    companion object {
        const val PROVIDER_ALL = "all"
        const val PROVIDER_BOOKAN = "bookan"
        const val PROVIDER_KUWO = "kuwo"
        const val PROVIDER_GDSTUDIO = "gdstudio"
        const val PROVIDER_ITUNES = "itunes"

        val AUDIOBOOK_PROVIDERS = listOf(
            PROVIDER_ALL to "聚合全源",
            PROVIDER_BOOKAN to "博看正版馆",
            PROVIDER_KUWO to "酷我有声"
        )

        val MUSIC_PROVIDERS = listOf(
            PROVIDER_ALL to "聚合全源",
            PROVIDER_KUWO to "酷我无损直链",
            PROVIDER_GDSTUDIO to "云音聚合",
            PROVIDER_ITUNES to "AAC高品试听"
        )

        val AUDIOBOOK_CATEGORIES = listOf(
            "经典有声" to "1312",
            "国学经典" to "1320",
            "相声评书" to "1319",
            "故事传奇" to "1303",
            "青春励志" to "1307",
            "心理哲学" to "1310"
        )

        val MUSIC_CATEGORIES = listOf(
            "华语热歌", "周杰伦精选", "经典粤语", "影视原声", "轻音乐纯音", "国风古韵"
        )

        private const val CHROME_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 Chrome/128.0.0.0 Mobile Safari/537.36"

        private val ADULT_AUDIO_KEYWORDS = listOf(
            "18禁", "asmr福利", "有声骚麦", "情色", "伦理", "淫", "成人", "福利姬"
        )

        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            prettyPrint = false
        }

        private val prettyJson = Json {
            ignoreUnknownKeys = true
            prettyPrint = true
        }

        /**
         * 将含空格、括号或中文路径的 URL（如洛雪音源 `FreeListen 1.1.2(原小熊猫).js`）安全编码为合法 ASCII HTTP URL
         */
        fun encodeLooseHttpUrl(rawUrl: String): String {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return ""
            return runCatching {
                val scheme = trimmed.substringBefore("://")
                val rest = trimmed.substringAfter("://")
                val hostPort = rest.substringBefore('/')
                val pathAndQuery = if ('/' in rest) "/" + rest.substringAfter('/') else ""
                val pathPart = pathAndQuery.substringBefore('?')
                val queryPart = if ('?' in pathAndQuery) "?" + pathAndQuery.substringAfter('?') else ""
                val encodedPath = pathPart.split('/').joinToString("/") { seg ->
                    if (seg.isEmpty()) ""
                    else URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
                }
                URI("$scheme://$hostPort$encodedPath$queryPart").toASCIIString()
            }.getOrDefault(trimmed.replace(" ", "%20"))
        }
    }

    private val idSeq = AtomicLong(1L)
    private val offlineMusicLock = Any()
    private val offlineMusicIndexFile get() = File(offlineMusicDir, "offline_music_index.json")

    /* ==================== 1. 音乐源（洛雪 LX .js 等）独立抓取与测速 ==================== */

    suspend fun executeMusicSourceScan(
        settings: ProbeSettings,
        onProgress: (ScanProgress) -> Unit
    ): AudioSourceSnapshot {
        val startMs = System.currentTimeMillis()
        onProgress(ScanProgress(ScanStage.SCRAPING, 0, 1, "正在同步悟道者与洛雪公开音源目录...", 0L))

        val candidates = LinkedHashMap<String, Pair<String, String>>()
        // 1. 动态同步 https://x.wudaozhe.net/cy/音源.json
        val wdzResp = httpClient.fetch(
            rawUrl = encodeLooseHttpUrl(AudioSeedProvider.WUDAOZHE_MUSIC_INDEX_URL),
            connectTimeoutMs = 4500L,
            readTimeoutMs = 6000L,
            httpsOnly = settings.httpsOnly,
            headers = mapOf("User-Agent" to CHROME_UA, "Referer" to "https://x.wudaozhe.net/")
        )
        if (wdzResp.ok && wdzResp.bodyBytes.isNotEmpty()) {
            val root = runCatching {
                json.parseToJsonElement(String(wdzResp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
            }.getOrNull()
            val items = root?.get("items") as? JsonArray
            items?.forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                val nm = obj.str("name")
                val u = encodeLooseHttpUrl(obj.str("url"))
                if (nm.isNotBlank() && u.startsWith("http", ignoreCase = true)) {
                    candidates[u] = nm to u
                }
            }
        }
        // 2. 合并内置精选洛雪音源种子
        for ((nm, rawU) in AudioSeedProvider.DEFAULT_MUSIC_LX_SOURCES) {
            val u = encodeLooseHttpUrl(rawU)
            if (u.isNotBlank() && !candidates.containsKey(u)) {
                candidates[u] = nm to u
            }
        }

        val list = candidates.values.toList()
        val total = list.size
        val done = AtomicInteger(0)
        val sem = Semaphore(settings.maxConcurrency.coerceIn(6, 20))

        val probed = try {
            coroutineScope {
                list.map { (name, encodedUrl) ->
                    async(threadPoolManager.probeIoDispatcher) {
                        currentCoroutineContext().ensureActive()
                        sem.withPermit {
                            val resp = httpClient.fetch(
                                rawUrl = encodedUrl,
                                connectTimeoutMs = 4000L,
                                readTimeoutMs = 5500L,
                                httpsOnly = settings.httpsOnly,
                                headers = mapOf("User-Agent" to CHROME_UA),
                                maxResponseBytes = 3 * 1024 * 1024
                            )
                            val cur = done.incrementAndGet()
                            onProgress(
                                ScanProgress(
                                    stage = ScanStage.PROBING,
                                    completed = cur,
                                    total = total,
                                    currentUrl = "检测音源: $name",
                                    elapsedMs = System.currentTimeMillis() - startMs
                                )
                            )
                            val text = if (resp.ok && resp.bodyBytes.isNotEmpty()) {
                                String(resp.bodyBytes, StandardCharsets.UTF_8)
                            } else ""
                            val looksValidJs = text.length >= 64 &&
                                !text.take(512).contains("<!DOCTYPE html", ignoreCase = true) &&
                                (text.contains("globalThis.lx") || text.contains("EVENT_NAMES") || text.contains("function") || text.contains("@name"))
                            AudioSourceItem(
                                id = "music-src-${idSeq.getAndIncrement()}",
                                name = name,
                                kind = AudioSourceKind.MUSIC,
                                formatTag = "洛雪LX(.js)",
                                url = encodedUrl,
                                normalizedUrl = UrlSecurityValidator.normalizeUrl(encodedUrl),
                                available = resp.ok && looksValidJs,
                                latencyMs = (resp.totalMs ?: resp.ttfbMs ?: 0L).coerceAtLeast(1L),
                                rawContent = if (looksValidJs) text.take(160_000) else "",
                                note = if (resp.ok && looksValidJs) {
                                    "JS有效 (${resp.bodyBytes.size / 1024}KB)"
                                } else {
                                    resp.error.ifBlank { "非有效音源脚本" }
                                }
                            )
                        }
                    }
                }.awaitAll()
            }
        } catch (_: CancellationException) {
            emptyList()
        }

        return withContext(NonCancellable) {
            val sorted = probed.sortedWith(compareByDescending<AudioSourceItem> { it.available }.thenBy { it.latencyMs })
            onProgress(ScanProgress(ScanStage.COMPLETED, sorted.size, sorted.size, "音乐源检测完成", System.currentTimeMillis() - startMs))
            AudioSourceSnapshot(
                timestamp = System.currentTimeMillis(),
                durationMs = System.currentTimeMillis() - startMs,
                totalCount = sorted.size,
                availableCount = sorted.count { it.available },
                items = sorted
            )
        }
    }

    /* ==================== 2. 听书源（开源阅读有声书源 + 我的听书订阅）独立抓取与测速 ==================== */

    suspend fun executeAudiobookSourceScan(
        settings: ProbeSettings,
        onProgress: (ScanProgress) -> Unit
    ): AudioSourceSnapshot {
        val startMs = System.currentTimeMillis()
        val feeds = AudioSeedProvider.DEFAULT_AUDIOBOOK_FEED_URLS

        data class AudioCand(
            val name: String,
            val formatTag: String,
            val probeUrl: String,
            val normKey: String,
            val ua: String,
            val rawJson: String
        )

        val candMap = ConcurrentHashMap<String, AudioCand>()
        try {
            coroutineScope {
                val doneFeeds = AtomicInteger(0)
                feeds.map { feedUrl ->
                    async(threadPoolManager.scrapeDispatcher) {
                        currentCoroutineContext().ensureActive()
                        val resp = httpClient.fetch(
                            rawUrl = feedUrl,
                            connectTimeoutMs = 4500L,
                            readTimeoutMs = 7000L,
                            httpsOnly = settings.httpsOnly,
                            headers = mapOf("User-Agent" to CHROME_UA),
                            maxResponseBytes = 8 * 1024 * 1024
                        )
                        val df = doneFeeds.incrementAndGet()
                        onProgress(ScanProgress(ScanStage.SCRAPING, df, feeds.size, "解析听书源仓库: $feedUrl", System.currentTimeMillis() - startMs))
                        if (!resp.ok || resp.bodyBytes.isEmpty()) return@async

                        val objs = withContext(threadPoolManager.cpuParseDispatcher) {
                            ComicSourceEngine.decodeComicPayloadToObjects(resp.bodyBytes)
                        }
                        for (obj in objs) {
                            val name = obj.str("bookSourceName").ifBlank { obj.str("name") }.ifBlank { obj.str("title") }
                            val rawUrl = obj.str("bookSourceUrl").ifBlank { obj.str("url") }.ifBlank { obj.str("srcUrl") }
                            if (name.isBlank() || rawUrl.isBlank()) continue
                            val low = "$name $rawUrl ${obj.str("bookSourceGroup")}".lowercase(Locale.ROOT)
                            if (ADULT_AUDIO_KEYWORDS.any { low.contains(it) }) continue

                            val probeUrl = ComicSourceEngine.extractProbeableHttpUrl(rawUrl) ?: continue
                            val v = UrlSecurityValidator.validateAndPrepareUrl(probeUrl, settings.httpsOnly)
                            if (v !is UrlSecurityValidator.ValidationResult.Valid) continue
                            val isLegadoAudio = obj.containsKey("bookSourceUrl")
                            val tag = if (isLegadoAudio) "阅读听书源" else "我的听书插件"
                            candMap.putIfAbsent(
                                v.normalizedKey,
                                AudioCand(
                                    name = name,
                                    formatTag = tag,
                                    probeUrl = probeUrl,
                                    normKey = v.normalizedKey,
                                    ua = ComicSourceEngine.extractCleanUserAgent(obj.str("header")),
                                    rawJson = json.encodeToString(JsonObject.serializer(), obj)
                                )
                            )
                        }
                    }
                }.awaitAll()
            }
        } catch (_: CancellationException) {
            // 保留已解析项
        }

        val cands = candMap.values.take(120)
        val sem = Semaphore(settings.maxConcurrency.coerceIn(8, 28))
        val doneProbe = AtomicInteger(0)

        val probed = try {
            coroutineScope {
                cands.map { c ->
                    async(threadPoolManager.probeIoDispatcher) {
                        currentCoroutineContext().ensureActive()
                        sem.withPermit {
                            val resp = httpClient.probeStreamPrefix(
                                rawUrl = c.probeUrl,
                                maxBytes = 8 * 1024,
                                connectTimeoutMs = 3000L,
                                readTimeoutMs = 3500L,
                                httpsOnly = settings.httpsOnly,
                                useRangeHeader = false,
                                customUserAgent = c.ua
                            )
                            val ok = resp.ok || resp.statusCode in listOf(401, 403, 405)
                            val cur = doneProbe.incrementAndGet()
                            onProgress(ScanProgress(ScanStage.PROBING, cur, cands.size, "检测听书源: ${c.name}", System.currentTimeMillis() - startMs))
                            AudioSourceItem(
                                id = "audio-src-${idSeq.getAndIncrement()}",
                                name = c.name,
                                kind = AudioSourceKind.AUDIOBOOK,
                                formatTag = c.formatTag,
                                url = c.probeUrl,
                                normalizedUrl = c.normKey,
                                available = ok,
                                latencyMs = resp.ttfbMs.coerceAtLeast(1L),
                                rawContent = c.rawJson,
                                note = if (ok) "${c.formatTag} · 可达" else resp.error.ifBlank { "不可达" }
                            )
                        }
                    }
                }.awaitAll()
            }
        } catch (_: CancellationException) {
            emptyList()
        }

        return withContext(NonCancellable) {
            val sorted = probed.sortedWith(compareByDescending<AudioSourceItem> { it.available }.thenBy { it.latencyMs })
            onProgress(ScanProgress(ScanStage.COMPLETED, sorted.size, sorted.size, "听书源检测完成", System.currentTimeMillis() - startMs))
            AudioSourceSnapshot(
                timestamp = System.currentTimeMillis(),
                durationMs = System.currentTimeMillis() - startMs,
                totalCount = sorted.size,
                availableCount = sorted.count { it.available },
                items = sorted
            )
        }
    }

    fun buildMusicExportJson(items: List<AudioSourceItem>): String {
        val active = items.filter { it.available }.ifEmpty { items }
        val arr = buildJsonArray {
            for (it in active) {
                add(
                    buildJsonObject {
                        put("name", it.name)
                        put("url", it.url)
                        put("format", it.formatTag)
                        put("latencyMs", it.latencyMs)
                    }
                )
            }
        }
        return prettyJson.encodeToString(JsonArray.serializer(), arr)
    }

    fun buildAudiobookExportJson(items: List<AudioSourceItem>): String {
        val active = items.filter { it.available }.ifEmpty { items }
        val objs = active.mapNotNull {
            runCatching { json.parseToJsonElement(it.rawContent) as? JsonObject }.getOrNull()
        }
        return prettyJson.encodeToString(JsonArray.serializer(), JsonArray(objs))
    }

    /* ==================== 3. 悟道者 12 路弹幕 API 独立测速 ==================== */

    suspend fun probeDanmuSources(httpsOnly: Boolean = false): List<DanmuSourceItem> = coroutineScope {
        val dynamicSeeds = LinkedHashMap<String, DanmuSourceItem>()
        val wdzResp = httpClient.fetch(
            rawUrl = encodeLooseHttpUrl(AudioSeedProvider.WUDAOZHE_DANMU_INDEX_URL),
            connectTimeoutMs = 4000L,
            readTimeoutMs = 5000L,
            httpsOnly = httpsOnly,
            headers = mapOf("User-Agent" to CHROME_UA, "Referer" to "https://x.wudaozhe.net/")
        )
        if (wdzResp.ok && wdzResp.bodyBytes.isNotEmpty()) {
            val root = runCatching {
                json.parseToJsonElement(String(wdzResp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
            }.getOrNull()
            val arr = root?.get("items") as? JsonArray
            arr?.forEachIndexed { idx, el ->
                val obj = el as? JsonObject ?: return@forEachIndexed
                val u = obj.str("url")
                val nm = obj.str("name")
                if (u.startsWith("http", ignoreCase = true) && nm.isNotBlank()) {
                    dynamicSeeds[u] = DanmuSourceItem("dm-wdz-${idx + 1}", "悟道者·$nm", u)
                }
            }
        }
        AudioSeedProvider.DEFAULT_WUDAOZHE_DANMU_APIS.forEach { d ->
            dynamicSeeds.putIfAbsent(d.url, d)
        }

        dynamicSeeds.values.map { item ->
            async(threadPoolManager.probeIoDispatcher) {
                val resp = httpClient.probeStreamPrefix(
                    rawUrl = item.url,
                    maxBytes = 4096,
                    connectTimeoutMs = 2800L,
                    readTimeoutMs = 3200L,
                    httpsOnly = httpsOnly,
                    useRangeHeader = false,
                    customUserAgent = CHROME_UA
                )
                val ok = resp.ok || resp.statusCode in 200..405
                item.copy(
                    available = ok,
                    latencyMs = resp.ttfbMs.coerceAtLeast(1L),
                    note = if (ok) "弹幕节点在线 (${resp.ttfbMs}ms)" else resp.error.ifBlank { "超时" }
                )
            }
        }.awaitAll().sortedWith(compareByDescending<DanmuSourceItem> { it.available }.thenBy { it.latencyMs })
    }

    /* ==================== 4. 内置全能在线听书 & 在线音乐试听播放、歌词与本地下载 ==================== */

    suspend fun browseListenCatalog(
        mode: AudioSourceKind,
        categoryLabel: String,
        providerFilter: String = PROVIDER_ALL
    ): List<AudioPlayableItem> {
        return if (mode == AudioSourceKind.AUDIOBOOK) {
            val catId = AUDIOBOOK_CATEGORIES.firstOrNull { it.first == categoryLabel }?.second ?: "1312"
            when (providerFilter) {
                PROVIDER_BOOKAN -> fetchBookanCategory(catId, page = 1)
                PROVIDER_KUWO -> searchKuwoTracks("有声小说 $categoryLabel", AudioSourceKind.AUDIOBOOK)
                else -> fetchBookanCategory(catId, page = 1).ifEmpty {
                    searchKuwoTracks("有声小说 $categoryLabel", AudioSourceKind.AUDIOBOOK)
                }
            }
        } else {
            val kw = when (categoryLabel) {
                "华语热歌" -> "热门华语"
                "周杰伦精选" -> "周杰伦"
                "经典粤语" -> "粤语经典"
                "影视原声" -> "影视原声"
                "轻音乐纯音" -> "纯音乐"
                "国风古韵" -> "国风"
                else -> categoryLabel
            }
            searchMusicAggregated(kw, providerFilter)
        }
    }

    suspend fun searchListenItems(
        mode: AudioSourceKind,
        keyword: String,
        providerFilter: String = PROVIDER_ALL
    ): List<AudioPlayableItem> = coroutineScope {
        val kw = keyword.trim()
        if (kw.isEmpty()) {
            val defCat = if (mode == AudioSourceKind.AUDIOBOOK) AUDIOBOOK_CATEGORIES.first().first else MUSIC_CATEGORIES.first()
            return@coroutineScope browseListenCatalog(mode, defCat, providerFilter)
        }
        if (mode == AudioSourceKind.AUDIOBOOK) {
            val wantBookan = providerFilter == PROVIDER_ALL || providerFilter == PROVIDER_BOOKAN
            val wantKuwo = providerFilter == PROVIDER_ALL || providerFilter == PROVIDER_KUWO
            val bJob: kotlinx.coroutines.Deferred<List<AudioPlayableItem>>? = if (wantBookan) async(threadPoolManager.probeIoDispatcher) {
                runCatching { searchBookanAlbums(kw) }.getOrDefault(emptyList())
            } else null
            val kJob: kotlinx.coroutines.Deferred<List<AudioPlayableItem>>? = if (wantKuwo) async(threadPoolManager.probeIoDispatcher) {
                runCatching { searchKuwoTracks("$kw 有声", AudioSourceKind.AUDIOBOOK) }.getOrDefault(emptyList())
            } else null
            (bJob?.await().orEmpty() + kJob?.await().orEmpty())
        } else {
            searchMusicAggregated(kw, providerFilter)
        }
    }

    suspend fun loadAudiobookAlbumTracks(album: AudioPlayableItem): List<AudioPlayableItem> =
        withContext(threadPoolManager.probeIoDispatcher) {
            if (album.providerId != PROVIDER_BOOKAN) return@withContext listOf(album)
            val resp = httpClient.fetch(
                rawUrl = "https://api.bookan.com.cn/voice/album/units?album_id=${album.sourceId}&page=1&limit=120&order=1",
                connectTimeoutMs = 4500L,
                readTimeoutMs = 6500L,
                headers = mapOf("User-Agent" to CHROME_UA)
            )
            if (!resp.ok || resp.bodyBytes.isEmpty()) return@withContext emptyList()
            val root = runCatching {
                json.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
            }.getOrNull() ?: return@withContext emptyList()
            val arr = (root["data"] as? JsonObject)?.get("list") as? JsonArray ?: return@withContext emptyList()
            arr.mapIndexedNotNull { idx, el ->
                val obj = el as? JsonObject ?: return@mapIndexedNotNull null
                val fileUrl = obj.str("file")
                if (!fileUrl.startsWith("http", ignoreCase = true)) return@mapIndexedNotNull null
                val unitId = obj.str("id").ifBlank { "${album.sourceId}_${idx + 1}" }
                AudioPlayableItem(
                    id = "$PROVIDER_BOOKAN:track:$unitId",
                    kind = AudioSourceKind.AUDIOBOOK,
                    providerId = PROVIDER_BOOKAN,
                    providerName = "博看听书",
                    sourceId = unitId,
                    albumId = album.sourceId,
                    title = obj.str("title").ifBlank { "${album.title} 第${idx + 1}集" },
                    artistOrAuthor = album.artistOrAuthor,
                    coverUrl = album.coverUrl,
                    streamUrl = fileUrl,
                    durationSec = (obj["duration"] as? JsonPrimitive)?.intOrNull ?: 0,
                    remark = "第${idx + 1}集"
                )
            }
        }

    suspend fun resolvePlayableStreamUrl(item: AudioPlayableItem): String? =
        withContext(threadPoolManager.probeIoDispatcher) {
            // 若本地已下载缓存，直接返回 file:// 本地离线路径（零流量秒播！）
            getOfflineMusicLocalUri(item.id)?.let { return@withContext it }

            if (item.streamUrl.startsWith("http://", ignoreCase = true) ||
                item.streamUrl.startsWith("https://", ignoreCase = true) ||
                item.streamUrl.startsWith("file://", ignoreCase = true)
            ) {
                return@withContext item.streamUrl
            }
            when (item.providerId) {
                PROVIDER_KUWO -> resolveKuwoMp3Url(item.sourceId)
                PROVIDER_GDSTUDIO -> resolveGdStudioUrl(item.sourceId)
                else -> null
            }
        }

    /**
     * 获取当前歌曲/有声书的同步 LRC 歌词（优先读取本地离线伴随 .lrc，否则级联在线查询）
     */
    suspend fun fetchTrackLyrics(track: AudioPlayableItem): LyricsPayload? =
        withContext(threadPoolManager.probeIoDispatcher) {
            if (track.kind == AudioSourceKind.AUDIOBOOK) return@withContext null
            readOfflineLrcPayload(track.id)?.let { return@withContext it }
            MusicLyricsEngine.fetchLyrics(track, httpClient)
        }

    /**
     * 下载单曲音频（MP3/M4A）并自动同步保存标准 `.lrc` 歌词文件至本地音乐库
     */
    suspend fun downloadMusicTrackWithLyrics(
        track: AudioPlayableItem,
        onProgress: (MusicDownloadProgress) -> Unit
    ): OfflineMusicRecord = withContext(threadPoolManager.probeIoDispatcher) {
        onProgress(
            MusicDownloadProgress(
                running = true,
                trackId = track.id,
                trackTitle = track.title,
                statusText = "正在解析《${track.title}》高清直链音频流..."
            )
        )
        val onlineUrl = when {
            track.streamUrl.startsWith("http", ignoreCase = true) -> track.streamUrl
            track.providerId == PROVIDER_KUWO -> resolveKuwoMp3Url(track.sourceId)
            track.providerId == PROVIDER_GDSTUDIO -> resolveGdStudioUrl(track.sourceId)
            else -> null
        } ?: throw IllegalStateException("未能解析《${track.title}》下载直链，请尝试酷我或云音聚合曲目")

        onProgress(
            MusicDownloadProgress(
                running = true,
                trackId = track.id,
                trackTitle = track.title,
                statusText = "正在高速拉取《${track.title}》音频文件与 LRC 歌词..."
            )
        )

        val audioResp = httpClient.fetch(
            rawUrl = onlineUrl,
            connectTimeoutMs = 6000L,
            readTimeoutMs = 25000L,
            headers = mapOf("User-Agent" to CHROME_UA),
            maxResponseBytes = 32 * 1024 * 1024
        )
        if (!audioResp.ok || audioResp.bodyBytes.size < 4096) {
            throw IllegalStateException(audioResp.error.ifBlank { "音频流下载失败或受限于版权防盗链" })
        }

        val ext = when {
            onlineUrl.lowercase(Locale.ROOT).contains(".m4a") || onlineUrl.lowercase(Locale.ROOT).contains(".aac") -> "m4a"
            onlineUrl.lowercase(Locale.ROOT).contains(".flac") -> "flac"
            else -> "mp3"
        }
        val safeStem = track.id.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val audioFileName = "music_${safeStem}.$ext"
        val lrcPayload = runCatching { MusicLyricsEngine.fetchLyrics(track, httpClient) }.getOrNull()
        val lrcFileName = if (lrcPayload != null && lrcPayload.lines.isNotEmpty()) "music_${safeStem}.lrc" else ""

        val record = OfflineMusicRecord(
            track = track,
            audioFileName = audioFileName,
            lrcFileName = lrcFileName,
            sizeBytes = audioResp.bodyBytes.size.toLong(),
            savedAtMs = System.currentTimeMillis()
        )

        synchronized(offlineMusicLock) {
            offlineMusicDir.mkdirs()
            val audioFile = File(offlineMusicDir, audioFileName)
            audioFile.writeBytes(audioResp.bodyBytes)
            if (lrcFileName.isNotEmpty() && lrcPayload != null) {
                val stdLrc = MusicLyricsEngine.formatToStandardLrc(lrcPayload, track.title, track.artistOrAuthor)
                File(offlineMusicDir, lrcFileName).writeText(stdLrc, StandardCharsets.UTF_8)
            }
            val next = listOf(record) + loadOfflineMusicIndexLocked().filterNot { it.track.id == track.id }
            saveOfflineMusicIndexLocked(next)
        }

        onProgress(
            MusicDownloadProgress(
                running = false,
                trackId = track.id,
                trackTitle = track.title,
                downloadedBytes = record.sizeBytes,
                totalBytes = record.sizeBytes,
                statusText = "✅《${track.title}》下载完成 (${record.sizeBytes / 1024}KB${if (lrcFileName.isNotEmpty()) " + 含LRC歌词" else ""})"
            )
        )
        record
    }

    fun getOfflineMusicRecords(): List<OfflineMusicRecord> = synchronized(offlineMusicLock) {
        loadOfflineMusicIndexLocked().filter { File(offlineMusicDir, it.audioFileName).exists() }
    }

    fun isMusicDownloaded(trackId: String): Boolean = synchronized(offlineMusicLock) {
        val rec = loadOfflineMusicIndexLocked().firstOrNull { it.track.id == trackId } ?: return@synchronized false
        File(offlineMusicDir, rec.audioFileName).exists()
    }

    fun getOfflineMusicLocalUri(trackId: String): String? = synchronized(offlineMusicLock) {
        val rec = loadOfflineMusicIndexLocked().firstOrNull { it.track.id == trackId } ?: return@synchronized null
        val file = File(offlineMusicDir, rec.audioFileName)
        if (file.exists()) file.toURI().toString() else null
    }

    fun readOfflineMusicBytes(trackId: String): Pair<ByteArray, String>? = synchronized(offlineMusicLock) {
        val rec = loadOfflineMusicIndexLocked().firstOrNull { it.track.id == trackId } ?: return@synchronized null
        val file = File(offlineMusicDir, rec.audioFileName)
        if (!file.exists()) return@synchronized null
        val ext = rec.audioFileName.substringAfterLast('.', "mp3")
        file.readBytes() to ext
    }

    fun readOfflineLrcText(trackId: String): String? = synchronized(offlineMusicLock) {
        val rec = loadOfflineMusicIndexLocked().firstOrNull { it.track.id == trackId } ?: return@synchronized null
        if (rec.lrcFileName.isBlank()) return@synchronized null
        val f = File(offlineMusicDir, rec.lrcFileName)
        if (f.exists()) f.readText(StandardCharsets.UTF_8) else null
    }

    private fun readOfflineLrcPayload(trackId: String): LyricsPayload? {
        val txt = readOfflineLrcText(trackId) ?: return null
        return MusicLyricsEngine.parseLrcText(txt, trackId = trackId, sourceLabel = "本地离线LRC")
    }

    fun deleteOfflineMusic(trackId: String): List<OfflineMusicRecord> = synchronized(offlineMusicLock) {
        val cur = loadOfflineMusicIndexLocked()
        cur.firstOrNull { it.track.id == trackId }?.let { rec ->
            runCatching { File(offlineMusicDir, rec.audioFileName).delete() }
            if (rec.lrcFileName.isNotBlank()) {
                runCatching { File(offlineMusicDir, rec.lrcFileName).delete() }
            }
        }
        val next = cur.filterNot { it.track.id == trackId }
        saveOfflineMusicIndexLocked(next)
        next
    }

    private fun loadOfflineMusicIndexLocked(): List<OfflineMusicRecord> {
        if (!offlineMusicIndexFile.exists()) return emptyList()
        return runCatching {
            json.decodeFromString(OfflineMusicIndexPayload.serializer(), offlineMusicIndexFile.readText(StandardCharsets.UTF_8)).records
        }.getOrDefault(emptyList())
    }

    private fun saveOfflineMusicIndexLocked(records: List<OfflineMusicRecord>) {
        runCatching {
            offlineMusicDir.mkdirs()
            offlineMusicIndexFile.writeText(prettyJson.encodeToString(OfflineMusicIndexPayload(records)), StandardCharsets.UTF_8)
        }
    }

    /* ---------- 博看有声图书馆实现 ---------- */

    private suspend fun fetchBookanCategory(catId: String, page: Int): List<AudioPlayableItem> {
        val resp = httpClient.fetch(
            rawUrl = "https://api.bookan.com.cn/voice/book/list?instance_id=25304&page=$page&category_id=$catId&num=24",
            connectTimeoutMs = 4500L,
            readTimeoutMs = 6000L,
            headers = mapOf("User-Agent" to CHROME_UA)
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        return parseBookanAlbumList(String(resp.bodyBytes, StandardCharsets.UTF_8))
    }

    private suspend fun searchBookanAlbums(keyword: String): List<AudioPlayableItem> {
        val enc = URLEncoder.encode(keyword, "UTF-8")
        val resp = httpClient.fetch(
            rawUrl = "https://es.bookan.com.cn/api/v3/voice/book?instanceId=25304&keyword=$enc&pageNum=1&limitNum=20",
            connectTimeoutMs = 4500L,
            readTimeoutMs = 6000L,
            headers = mapOf("User-Agent" to CHROME_UA)
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        return parseBookanAlbumList(String(resp.bodyBytes, StandardCharsets.UTF_8))
    }

    private fun parseBookanAlbumList(rawText: String): List<AudioPlayableItem> {
        val root = runCatching { json.parseToJsonElement(rawText) as? JsonObject }.getOrNull() ?: return emptyList()
        val arr = (root["data"] as? JsonObject)?.get("list") as? JsonArray ?: return emptyList()
        val out = ArrayList<AudioPlayableItem>()
        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val aid = obj.str("id")
            val name = obj.str("name").replace(Regex("<[^>]+>"), "")
            if (aid.isBlank() || name.isBlank()) continue
            val author = (obj["extra"] as? JsonObject)?.str("author").orEmpty().ifBlank { obj.str("author") }
            val totalUnits = obj.str("total").ifBlank { obj.str("unit_num") }
            out.add(
                AudioPlayableItem(
                    id = "$PROVIDER_BOOKAN:album:$aid",
                    kind = AudioSourceKind.AUDIOBOOK,
                    providerId = PROVIDER_BOOKAN,
                    providerName = "博看听书",
                    sourceId = aid,
                    albumId = aid,
                    title = name,
                    artistOrAuthor = author.ifBlank { "正版有声馆" },
                    coverUrl = obj.str("cover"),
                    remark = if (totalUnits.isNotBlank()) "共${totalUnits}讲 · 专辑" else "有声专辑"
                )
            )
        }
        return out
    }

    /* ---------- 酷我直链 + GDStudio + iTunes 聚合音乐实现 ---------- */

    private suspend fun searchMusicAggregated(
        keyword: String,
        providerFilter: String = PROVIDER_ALL
    ): List<AudioPlayableItem> = coroutineScope {
        val wantKw = providerFilter == PROVIDER_ALL || providerFilter == PROVIDER_KUWO
        val wantGd = providerFilter == PROVIDER_ALL || providerFilter == PROVIDER_GDSTUDIO
        val wantIt = providerFilter == PROVIDER_ALL || providerFilter == PROVIDER_ITUNES

        val kwJob: kotlinx.coroutines.Deferred<List<AudioPlayableItem>>? = if (wantKw) async(threadPoolManager.probeIoDispatcher) {
            runCatching { searchKuwoTracks(keyword, AudioSourceKind.MUSIC) }.getOrDefault(emptyList())
        } else null
        val gdJob: kotlinx.coroutines.Deferred<List<AudioPlayableItem>>? = if (wantGd) async(threadPoolManager.probeIoDispatcher) {
            runCatching { searchGdStudioTracks(keyword) }.getOrDefault(emptyList())
        } else null
        val itJob: kotlinx.coroutines.Deferred<List<AudioPlayableItem>>? = if (wantIt) async(threadPoolManager.probeIoDispatcher) {
            runCatching { searchItunesTracks(keyword) }.getOrDefault(emptyList())
        } else null

        val combined = ArrayList<AudioPlayableItem>()
        val lists = listOfNotNull(kwJob?.await(), gdJob?.await(), itJob?.await())
        val maxLen = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until maxLen) {
            for (l in lists) {
                if (i < l.size) combined.add(l[i])
            }
        }
        combined
    }

    private suspend fun searchKuwoTracks(keyword: String, kind: AudioSourceKind): List<AudioPlayableItem> {
        val enc = URLEncoder.encode(keyword, "UTF-8")
        val url = "http://search.kuwo.cn/r.s?client=kt&all=$enc&pn=0&rn=18&uid=794762570&ver=kwplayer_ar_9.2.2.1&vipver=1&show_copyright_off=1&newver=1&ft=music&cluster=0&strategy=2012&encoding=utf8&rformat=json&vermerge=1&mobi=1"
        val resp = httpClient.fetch(
            rawUrl = url,
            connectTimeoutMs = 4500L,
            readTimeoutMs = 5500L,
            headers = mapOf("User-Agent" to CHROME_UA)
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val rawStr = String(resp.bodyBytes, StandardCharsets.UTF_8).replace('\'', '"')
        val root = runCatching { json.parseToJsonElement(rawStr) as? JsonObject }.getOrNull() ?: return emptyList()
        val arr = root["abslist"] as? JsonArray ?: return emptyList()
        val out = ArrayList<AudioPlayableItem>()
        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val rid = obj.str("MUSICRID").removePrefix("MUSIC_").ifBlank { obj.str("DC_TARGETID") }
            val songName = obj.str("SONGNAME").ifBlank { obj.str("NAME") }
            if (rid.isBlank() || songName.isBlank()) continue
            val artist = obj.str("ARTIST").replace("&", "/")
            val album = obj.str("ALBUM")
            val dur = obj.str("DURATION").toIntOrNull() ?: 0
            out.add(
                AudioPlayableItem(
                    id = "$PROVIDER_KUWO:$rid",
                    kind = kind,
                    providerId = PROVIDER_KUWO,
                    providerName = if (kind == AudioSourceKind.MUSIC) "酷我音乐" else "酷我听书",
                    sourceId = rid,
                    title = songName,
                    artistOrAuthor = artist,
                    coverUrl = obj.str("hts_MVPIC"),
                    durationSec = dur,
                    remark = album.ifBlank { "全曲MP3直连" }
                )
            )
        }
        return out
    }

    private suspend fun resolveKuwoMp3Url(rid: String): String? {
        val cleanRid = rid.removePrefix("MUSIC_").trim()
        val resp = httpClient.fetch(
            rawUrl = "http://antiserver.kuwo.cn/anti.s?type=convert_url&rid=MUSIC_$cleanRid&format=mp3&response=url",
            connectTimeoutMs = 4000L,
            readTimeoutMs = 5000L,
            headers = mapOf("User-Agent" to CHROME_UA)
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return null
        val text = String(resp.bodyBytes, StandardCharsets.UTF_8).trim()
        return text.takeIf { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
    }

    private suspend fun searchGdStudioTracks(keyword: String): List<AudioPlayableItem> {
        val enc = URLEncoder.encode(keyword, "UTF-8")
        val resp = httpClient.fetch(
            rawUrl = "https://music-api.gdstudio.xyz/api.php?types=search&source=netease&name=$enc&count=12&pages=1",
            connectTimeoutMs = 4500L,
            readTimeoutMs = 5500L,
            headers = mapOf("User-Agent" to CHROME_UA)
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val arr = runCatching {
            json.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonArray
        }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val tid = obj.str("url_id").ifBlank { obj.str("id") }
            val name = obj.str("name")
            if (tid.isBlank() || name.isBlank()) return@mapNotNull null
            val artist = (obj["artist"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.content }
                ?.joinToString("/")
                .orEmpty()
            AudioPlayableItem(
                id = "$PROVIDER_GDSTUDIO:$tid",
                kind = AudioSourceKind.MUSIC,
                providerId = PROVIDER_GDSTUDIO,
                providerName = "云音聚合",
                sourceId = tid,
                title = name,
                artistOrAuthor = artist,
                remark = obj.str("album").ifBlank { "云音乐解析" }
            )
        }
    }

    private suspend fun resolveGdStudioUrl(trackId: String): String? {
        val resp = httpClient.fetch(
            rawUrl = "https://music-api.gdstudio.xyz/api.php?types=url&source=netease&id=$trackId&br=320",
            connectTimeoutMs = 4500L,
            readTimeoutMs = 5500L,
            headers = mapOf("User-Agent" to CHROME_UA)
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return null
        val obj = runCatching {
            json.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return null
        val u = obj.str("url")
        if (u.startsWith("http", ignoreCase = true)) return u
        // 网易外链兜底
        return "https://music.163.com/song/media/outer/url?id=$trackId.mp3"
    }

    private suspend fun searchItunesTracks(keyword: String): List<AudioPlayableItem> {
        val enc = URLEncoder.encode(keyword, "UTF-8")
        val resp = httpClient.fetch(
            rawUrl = "https://itunes.apple.com/search?term=$enc&country=TW&media=music&entity=song&limit=10",
            connectTimeoutMs = 4500L,
            readTimeoutMs = 5500L,
            headers = mapOf("User-Agent" to CHROME_UA)
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = runCatching {
            json.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return emptyList()
        val arr = root["results"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val preview = obj.str("previewUrl")
            val name = obj.str("trackName")
            val tid = obj.str("trackId")
            if (preview.isBlank() || name.isBlank()) return@mapNotNull null
            AudioPlayableItem(
                id = "$PROVIDER_ITUNES:$tid",
                kind = AudioSourceKind.MUSIC,
                providerId = PROVIDER_ITUNES,
                providerName = "AAC高品试听",
                sourceId = tid,
                title = name,
                artistOrAuthor = obj.str("artistName"),
                coverUrl = obj.str("artworkUrl100"),
                streamUrl = preview,
                durationSec = ((obj["trackTimeMillis"] as? JsonPrimitive)?.intOrNull ?: 0) / 1000,
                remark = obj.str("collectionName").ifBlank { "高品试听" }
            )
        }
    }

    private fun JsonObject.str(key: String): String {
        return (this[key] as? JsonPrimitive)?.content?.trim()?.takeIf { it != "null" }.orEmpty()
    }
}
