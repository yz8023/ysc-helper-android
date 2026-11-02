package com.ysc.helper.duanju

import com.ysc.helper.engine.ThreadPoolManager
import com.ysc.helper.model.BiecuileExportConfig
import com.ysc.helper.model.BiecuileSourceEntry
import com.ysc.helper.model.DramaEpisode
import com.ysc.helper.model.DramaExportRepoItem
import com.ysc.helper.model.DramaItem
import com.ysc.helper.model.DramaProviderHealth
import com.ysc.helper.network.ProbeHttpClient
import com.ysc.helper.parser.TvBoxPayloadParser
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * V4.0 绿色短剧 / 漫剧双模引擎：
 *
 * 模式 A（App 内多线程聚合搜看 & ExoPlayer 直连秒播）：
 *   - 芽果 (星芽短剧)：自动匿名设备令牌 + 热播榜/漫改分类/搜索 + 直链 MP4 剧集连播
 *   - 猫果 (七猫短剧)：原生 qm-params 置换 Base64 + MD5 签名 + 热播/搜索 + CDN 直链剧集连播
 *   - 红果 (红果漫剧 / 真人剧 / AI漫剧)：官方漫剧专栏解析 + 搜索 + ttEncrypt 协议流解析 + 跨源同名智能兜底
 *   - 星果 (星星短剧)：精品短剧目录 + 搜索 + 分集直链播放
 *   （严格遵循绿色合规要求，剔除全部成人/擦边站点）
 *
 * 模式 B（影视仓 TVBox .json 与 别催了 .bcl 短剧/漫剧专线测速导出）：
 *   - 多线程并发实测内置短剧/漫剧接口仓，一键复制或导出 .json / .bcl 或局域网直连订阅。
 */
class ShortDramaEngine(
    private val threadPoolManager: ThreadPoolManager,
    private val httpClient: ProbeHttpClient
) {
    companion object {
        const val PROVIDER_YAGUO = "yaguo"
        const val PROVIDER_MAOGUO = "maoguo"
        const val PROVIDER_HONGGUO = "hongguo"
        const val PROVIDER_XINGGUO = "xingguo"

        const val CATEGORY_MANJU = "漫剧"
        const val CATEGORY_HOT = "热播短剧"
        const val CATEGORY_AI = "AI漫剧"
        const val CATEGORY_ALL = "精选推荐"

        private const val YAGUO_LOGIN_URL = "https://u.shytkjgs.com/user/v1/account/login"
        private const val YAGUO_BASE_URL = "https://app.whjzjx.cn"
        private const val MAOGUO_BASE_URL = "https://api-store.qmplaylet.com"
        private const val MAOGUO_READ_URL = "https://api-read.qmplaylet.com"
        private const val MAOGUO_KEY = "d3dGiJc651gSQ8w1"
        private const val MAOGUO_TRACK_ID = "ec1280db127955061754851657967"
        private const val HONGGUO_WEB_URL = "https://hongguoduanju.com"
        private const val XINGGUO_BASE_URL = "http://read.api.duodutek.com"
        private const val XINGGUO_RESOURCE_ID = "ec92877029674712961270843d413792"

        private const val HONGGUO_LAZY_PREFIX = "hongguo://"

        private val MAOGUO_CHAR_MAP: Map<Char, Char> = mapOf(
            '+' to 'P', '/' to 'X', '0' to 'M', '1' to 'U', '2' to 'l', '3' to 'E', '4' to 'r', '5' to 'Y', '6' to 'W', '7' to 'b', '8' to 'd', '9' to 'J',
            'A' to '9', 'B' to 's', 'C' to 'a', 'D' to 'I', 'E' to '0', 'F' to 'o', 'G' to 'y', 'H' to '_', 'I' to 'H', 'J' to 'G', 'K' to 'i', 'L' to 't',
            'M' to 'g', 'N' to 'N', 'O' to 'A', 'P' to '8', 'Q' to 'F', 'R' to 'k', 'S' to '3', 'T' to 'h', 'U' to 'f', 'V' to 'R', 'W' to 'q', 'X' to 'C',
            'Y' to '4', 'Z' to 'p', 'a' to 'm', 'b' to 'B', 'c' to 'O', 'd' to 'u', 'e' to 'c', 'f' to '6', 'g' to 'K', 'h' to 'x', 'i' to '5', 'j' to 'T',
            'k' to '-', 'l' to '2', 'm' to 'z', 'n' to 'S', 'o' to 'Z', 'p' to '1', 'q' to 'V', 'r' to 'v', 's' to 'j', 't' to 'Q', 'u' to '7', 'v' to 'D',
            'w' to 'w', 'x' to 'n', 'y' to 'L', 'z' to 'e'
        )

        private val BLOCKED_KEYWORDS = listOf(
            "18禁", "伦理", "情色", "成人", "福利姬", "无码", "有码", "里番", "麻豆", "皇家华人"
        )

        /**
         * 内置含短剧/漫剧专区的绿色主流 TVBox / 别催了 接口仓种子（供导出到电视/盒子端使用）
         */
        val DEFAULT_DRAMA_EXPORT_SEEDS: List<Pair<String, String>> = listOf(
            "恒星多仓(含短剧动漫)" to "http://恒星.net/ZC.json",
            "动漫城漫剧专线" to "https://www.yingm.cc/dm/dm.json",
            "高天流云短剧JS仓" to "https://ghfast.top/https://raw.githubusercontent.com/gaotianliuyun/gao/master/js.json",
            "潇洒短剧影视专线" to "https://cnb.cool/fish2018/xs/-/git/raw/main/api.json",
            "王二小含短剧主线" to "https://9280.kstore.vip/newwex.json",
            "小盒子4K短剧单仓" to "http://xhztv.top/4k.json",
            "南风短剧综合专线" to "https://ghfast.top/https://raw.githubusercontent.com/yoursmile66/TVBox/main/XC.json",
            "嗷呜精品含短剧仓" to "https://9763.kstore.vip/aowu.json",
            "天微短剧聚合多仓" to "http://tvkj.top/DC.txt",
            "欧歌短剧聚合多仓" to "http://tv.nxog.top"
        )

        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            prettyPrint = true
            encodeDefaults = true
        }

        private val compactJson = Json {
            ignoreUnknownKeys = true
            isLenient = true
            prettyPrint = false
        }

        fun md5Hex(input: String): String {
            val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(StandardCharsets.UTF_8))
            val sb = StringBuilder(32)
            for (b in digest) {
                sb.append(String.format("%02x", b.toInt() and 0xFF))
            }
            return sb.toString()
        }

        fun buildMaoguoHeaders(sessionMillis: Long = System.currentTimeMillis()): Map<String, String> {
            val payload = buildJsonObject {
                put("static_score", "0.8")
                put("uuid", "00000000-7fc7-08dc-0000-000000000000")
                put("device-id", "20250220125449b9b8cac84c2dd3d035c9052a2572f7dd0122edde3cc42a70")
                put("mac", "")
                put("sourceuid", "aa7de295aad621a6")
                put("refresh-type", "0")
                put("model", "22021211RC")
                put("wlb-imei", "")
                put("client-id", "aa7de295aad621a6")
                put("brand", "Redmi")
                put("oaid", "")
                put("oaid-no-cache", "")
                put("sys-ver", "12")
                put("trusted-id", "")
                put("phone-level", "H")
                put("imei", "")
                put("wlb-uid", "aa7de295aad621a6")
                put("session-id", sessionMillis.toString())
            }
            val encodedJson = compactJson.encodeToString(JsonObject.serializer(), payload)
            val stdB64 = Base64.getEncoder().encodeToString(encodedJson.toByteArray(StandardCharsets.UTF_8))
            val qmParams = buildString(stdB64.length) {
                for (ch in stdB64) {
                    append(MAOGUO_CHAR_MAP[ch] ?: ch)
                }
            }
            val sign = md5Hex(
                "AUTHORIZATION=" +
                    "app-version=10001" +
                    "application-id=com.duoduo.read" +
                    "channel=unknown" +
                    "is-white=" +
                    "net-env=5" +
                    "platform=android" +
                    "qm-params=$qmParams" +
                    "reg=$MAOGUO_KEY"
            )
            return mapOf(
                "net-env" to "5",
                "reg" to "",
                "channel" to "unknown",
                "is-white" to "",
                "platform" to "android",
                "application-id" to "com.duoduo.read",
                "authorization" to "",
                "app-version" to "10001",
                "User-Agent" to "webviewversion/0",
                "qm-params" to qmParams,
                "sign" to sign,
                "Accept" to "application/json",
                "X-Requested-With" to "com.duoduo.read",
                "Referer" to "$MAOGUO_BASE_URL/"
            )
        }

        private fun isGreenItem(title: String, category: String): Boolean {
            if (title.isBlank()) return false
            val low = "$title $category".lowercase(Locale.ROOT)
            return BLOCKED_KEYWORDS.none { low.contains(it) }
        }
    }

    private val tokenMutex = Mutex()
    private var cachedYaguoToken: String = ""
    private var yaguoTokenExpireMs: Long = 0L

    private val hongguoMutex = Mutex()
    private var cachedHongguoDeviceId: String = ""
    private var cachedHongguoInstallId: String = ""

    /**
     * 多线程并发体检全部 4 大内置绿色漫剧/短剧直连源 + 10 条 TVBox/别催了 短剧导出仓
     */
    suspend fun probeProvidersAndExportRepos(
        httpsOnly: Boolean = false
    ): Pair<List<DramaProviderHealth>, List<DramaExportRepoItem>> = coroutineScope {
        val providersDeferred = async(threadPoolManager.probeIoDispatcher) {
            probeBuiltinProviders()
        }
        val reposDeferred = async(threadPoolManager.probeIoDispatcher) {
            probeExportRepos(httpsOnly)
        }
        providersDeferred.await() to reposDeferred.await()
    }

    suspend fun probeBuiltinProviders(): List<DramaProviderHealth> = coroutineScope {
        val defs = listOf(
            Triple(PROVIDER_HONGGUO, "红果漫剧/短剧", "官方漫剧·真人剧·AI剧"),
            Triple(PROVIDER_YAGUO, "芽果(星芽短剧)", "全网热播·MP4直连秒播"),
            Triple(PROVIDER_MAOGUO, "猫果(七猫短剧)", "精品剧场·CDN直连秒播"),
            Triple(PROVIDER_XINGGUO, "星果(星星短剧)", "精选短剧·免登直连")
        )
        defs.map { (id, name, tag) ->
            async(threadPoolManager.probeIoDispatcher) {
                val t0 = System.currentTimeMillis()
                try {
                    val sample = when (id) {
                        PROVIDER_YAGUO -> fetchYaguoCatalog(page = 1)
                        PROVIDER_MAOGUO -> fetchMaoguoCatalog(page = 1)
                        PROVIDER_HONGGUO -> fetchHongguoCategory(CATEGORY_MANJU, page = 1)
                        PROVIDER_XINGGUO -> fetchXingguoCatalog()
                        else -> emptyList()
                    }
                    val cost = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                    if (sample.isNotEmpty()) {
                        DramaProviderHealth(
                            providerId = id,
                            name = name,
                            tag = tag,
                            available = true,
                            latencyMs = cost,
                            sampleCount = sample.size,
                            note = "在线可用 (${sample.size}部)"
                        )
                    } else {
                        DramaProviderHealth(
                            providerId = id,
                            name = name,
                            tag = tag,
                            available = false,
                            latencyMs = cost,
                            note = "返回空目录"
                        )
                    }
                } catch (e: Exception) {
                    DramaProviderHealth(
                        providerId = id,
                        name = name,
                        tag = tag,
                        available = false,
                        latencyMs = System.currentTimeMillis() - t0,
                        note = e.message?.take(32) ?: "连接超时"
                    )
                }
            }
        }.awaitAll()
    }

    suspend fun probeExportRepos(httpsOnly: Boolean = false): List<DramaExportRepoItem> = coroutineScope {
        val sem = Semaphore(8)
        DEFAULT_DRAMA_EXPORT_SEEDS.map { (name, url) ->
            async(threadPoolManager.probeIoDispatcher) {
                sem.withPermit {
                    val resp = httpClient.fetch(
                        rawUrl = url,
                        connectTimeoutMs = 4000L,
                        readTimeoutMs = 5000L,
                        httpsOnly = httpsOnly
                    )
                    if (!resp.ok || resp.bodyBytes.isEmpty()) {
                        return@withPermit DramaExportRepoItem(
                            name = name,
                            url = url,
                            available = false,
                            latencyMs = resp.ttfbMs ?: 0L,
                            note = resp.error.ifBlank { "不可达" }
                        )
                    }
                    val parsed = TvBoxPayloadParser.parsePayload(resp.bodyBytes)
                    if (parsed != null) {
                        val cnt = if (parsed.siteCount > 0) parsed.siteCount else parsed.subEntries.size
                        DramaExportRepoItem(
                            name = name,
                            url = url,
                            available = true,
                            latencyMs = (resp.totalMs ?: 1L).coerceAtLeast(1L),
                            siteCount = cnt,
                            note = "${parsed.kind.label} · $cnt 项"
                        )
                    } else {
                        DramaExportRepoItem(
                            name = name,
                            url = url,
                            available = false,
                            latencyMs = resp.totalMs ?: 0L,
                            note = "非标准接口响应"
                        )
                    }
                }
            }
        }.awaitAll().sortedWith(
            Comparator { a, b ->
                if (a.available != b.available) {
                    if (a.available) -1 else 1
                } else {
                    a.latencyMs.compareTo(b.latencyMs)
                }
            }
        )
    }

    /**
     * 按分类与来源聚合浏览漫剧/短剧列表
     */
    suspend fun browseDramas(
        category: String,
        providerFilter: String = "all"
    ): List<DramaItem> = coroutineScope {
        val tasks = ArrayList<kotlinx.coroutines.Deferred<List<DramaItem>>>()

        fun want(pid: String): Boolean = providerFilter == "all" || providerFilter == pid

        if (category == CATEGORY_MANJU || category == CATEGORY_AI) {
            if (want(PROVIDER_HONGGUO)) {
                tasks.add(async(threadPoolManager.probeIoDispatcher) {
                    runCatching { fetchHongguoCategory(category, page = 1) }.getOrDefault(emptyList())
                })
            }
            if (want(PROVIDER_YAGUO)) {
                tasks.add(async(threadPoolManager.probeIoDispatcher) {
                    runCatching {
                        if (category == CATEGORY_MANJU) {
                            searchYaguo("动漫").ifEmpty { fetchYaguoCatalog(page = 1).take(12) }
                        } else {
                            fetchYaguoCatalog(page = 1).take(12)
                        }
                    }.getOrDefault(emptyList())
                })
            }
            if (want(PROVIDER_MAOGUO)) {
                tasks.add(async(threadPoolManager.probeIoDispatcher) {
                    runCatching {
                        if (category == CATEGORY_MANJU) {
                            searchMaoguo("漫").ifEmpty { fetchMaoguoCatalog(page = 1).take(12) }
                        } else {
                            fetchMaoguoCatalog(page = 1).take(12)
                        }
                    }.getOrDefault(emptyList())
                })
            }
        } else {
            // 热播短剧 / 精选推荐：优先直连秒播率 100% 的芽果、猫果，同时融合红果真人剧与星果
            if (want(PROVIDER_YAGUO)) {
                tasks.add(async(threadPoolManager.probeIoDispatcher) {
                    runCatching { fetchYaguoCatalog(page = 1) }.getOrDefault(emptyList())
                })
            }
            if (want(PROVIDER_MAOGUO)) {
                tasks.add(async(threadPoolManager.probeIoDispatcher) {
                    runCatching { fetchMaoguoCatalog(page = 1) }.getOrDefault(emptyList())
                })
            }
            if (want(PROVIDER_HONGGUO)) {
                tasks.add(async(threadPoolManager.probeIoDispatcher) {
                    runCatching { fetchHongguoCategory(CATEGORY_HOT, page = 1) }.getOrDefault(emptyList())
                })
            }
            if (want(PROVIDER_XINGGUO)) {
                tasks.add(async(threadPoolManager.probeIoDispatcher) {
                    runCatching { fetchXingguoCatalog() }.getOrDefault(emptyList())
                })
            }
        }

        val lists = tasks.awaitAll()
        interleaveLists(lists)
    }

    /**
     * 多源并发聚合搜索短剧 / 漫剧
     */
    suspend fun searchDramas(
        keyword: String,
        providerFilter: String = "all"
    ): List<DramaItem> = coroutineScope {
        val kw = keyword.trim()
        if (kw.isEmpty()) return@coroutineScope browseDramas(CATEGORY_HOT, providerFilter)

        fun want(pid: String): Boolean = providerFilter == "all" || providerFilter == pid

        val jobs = ArrayList<kotlinx.coroutines.Deferred<List<DramaItem>>>()
        if (want(PROVIDER_YAGUO)) {
            jobs.add(async(threadPoolManager.probeIoDispatcher) {
                runCatching { searchYaguo(kw) }.getOrDefault(emptyList())
            })
        }
        if (want(PROVIDER_MAOGUO)) {
            jobs.add(async(threadPoolManager.probeIoDispatcher) {
                runCatching { searchMaoguo(kw) }.getOrDefault(emptyList())
            })
        }
        if (want(PROVIDER_HONGGUO)) {
            jobs.add(async(threadPoolManager.probeIoDispatcher) {
                runCatching { searchHongguo(kw) }.getOrDefault(emptyList())
            })
        }
        if (want(PROVIDER_XINGGUO)) {
            jobs.add(async(threadPoolManager.probeIoDispatcher) {
                runCatching { searchXingguo(kw) }.getOrDefault(emptyList())
            })
        }

        interleaveLists(jobs.awaitAll())
    }

    /**
     * 拉取某部短剧/漫剧的全部分集列表
     */
    suspend fun loadEpisodes(drama: DramaItem): List<DramaEpisode> = withContext(threadPoolManager.probeIoDispatcher) {
        when (drama.providerId) {
            PROVIDER_YAGUO -> fetchYaguoEpisodes(drama.sourceId)
            PROVIDER_MAOGUO -> fetchMaoguoEpisodes(drama.sourceId)
            PROVIDER_XINGGUO -> fetchXingguoEpisodes(drama.sourceId)
            PROVIDER_HONGGUO -> fetchHongguoEpisodes(drama)
            else -> emptyList()
        }
    }

    /**
     * 将分集解析为可直接送入 ExoPlayer 的最终视频流 URL（对直链源零延迟返回；对红果源按需动态换取签名播放流，并支持同名跨源兜底）
     */
    suspend fun resolvePlayableEpisode(
        drama: DramaItem,
        episode: DramaEpisode
    ): DramaEpisode = withContext(threadPoolManager.probeIoDispatcher) {
        val raw = episode.playTokenOrUrl
        if (!raw.startsWith(HONGGUO_LAZY_PREFIX)) {
            return@withContext episode
        }
        val vid = raw.removePrefix(HONGGUO_LAZY_PREFIX).substringBefore('|')

        // 1. 优先请求红果官方移动端 multi_video_model/v1/ 接口（国内家庭宽带与移动网络直出高码率 MP4）
        resolveHongguoDirectStream(vid)?.let { resolved ->
            return@withContext episode.copy(
                playTokenOrUrl = resolved.first,
                referer = "https://novel.snssdk.com/",
                userAgent = "com.phoenix.read/68132 (Linux; U; Android 13; zh_CN; Pixel 7; Build/TD1A.220804.031; Cronet/TTNetVersion:069b7522)"
            )
        }

        // 2. 若当前处于海外节点或受地域策略限制，自动跨源检索芽果/猫果同名剧集对应集数无缝衔接播放
        val cleanTitle = drama.title.replace(Regex("""[《》【】\[\]\s]+"""), "").take(12)
        if (cleanTitle.isNotEmpty()) {
            val crossYaguo = runCatching { searchYaguo(cleanTitle) }.getOrDefault(emptyList())
                .firstOrNull { it.title.contains(cleanTitle.take(4)) || cleanTitle.contains(it.title.take(4)) }
            if (crossYaguo != null) {
                val eps = runCatching { fetchYaguoEpisodes(crossYaguo.sourceId) }.getOrDefault(emptyList())
                val matched = eps.firstOrNull { it.index == episode.index } ?: eps.getOrNull(episode.index - 1)
                if (matched != null) return@withContext matched
            }

            val crossMaoguo = runCatching { searchMaoguo(cleanTitle) }.getOrDefault(emptyList())
                .firstOrNull { it.title.contains(cleanTitle.take(4)) || cleanTitle.contains(it.title.take(4)) }
            if (crossMaoguo != null) {
                val eps = runCatching { fetchMaoguoEpisodes(crossMaoguo.sourceId) }.getOrDefault(emptyList())
                val matched = eps.firstOrNull { it.index == episode.index } ?: eps.getOrNull(episode.index - 1)
                if (matched != null) return@withContext matched
            }
        }

        throw IllegalStateException("红果官方流仅限中国大陆网络直连，可切换至「芽果/猫果」源直接秒播")
    }

    /**
     * 导出已测速可用的短剧/漫剧接口仓为 TVBox 多仓 JSON
     */
    fun buildTvBoxExportJson(repos: List<DramaExportRepoItem>): String {
        val okList = repos.filter { it.available }
        val payload = buildJsonObject {
            put(
                "urls",
                buildJsonArray {
                    okList.forEach { repo ->
                        add(
                            buildJsonObject {
                                put("url", repo.url)
                                put("name", "🎬 ${repo.name}")
                            }
                        )
                    }
                }
            )
        }
        return json.encodeToString(JsonObject.serializer(), payload)
    }

    /**
     * 导出已测速可用的短剧/漫剧接口仓为 别催了 (.bcl) 专属格式
     */
    fun buildBiecuileExportJson(repos: List<DramaExportRepoItem>): String {
        val nowMs = System.currentTimeMillis()
        val okList = repos.filter { it.available }
        val entries = okList.mapIndexed { idx, repo ->
            BiecuileSourceEntry(
                id = "${nowMs * 1000L + idx}",
                type = "tvbox",
                name = repo.name,
                url = repo.url,
                latencyMs = repo.latencyMs.toInt().coerceAtLeast(0),
                movieCount = repo.siteCount,
                checkedAt = nowMs
            )
        }
        val exportedAt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'000'", Locale.US)
            .format(java.util.Date(nowMs))
        return json.encodeToString(
            BiecuileExportConfig(
                app = "langhuan",
                version = 1,
                sources = entries,
                exportedAt = exportedAt
            )
        )
    }

    /* ==================== 1. 芽果 (星芽短剧) 实现 ==================== */

    private suspend fun getYaguoToken(): String {
        val now = System.currentTimeMillis()
        tokenMutex.withLock {
            if (cachedYaguoToken.isNotBlank() && now < yaguoTokenExpireMs) {
                return cachedYaguoToken
            }
        }
        val bodyBytes = """{"device":"24250683a3bdb3f118dff25ba4b1cba1a"}""".toByteArray(StandardCharsets.UTF_8)
        val resp = httpClient.fetch(
            rawUrl = YAGUO_LOGIN_URL,
            connectTimeoutMs = 4500L,
            readTimeoutMs = 5500L,
            headers = mapOf("platform" to "1"),
            method = "POST",
            postBodyBytes = bodyBytes
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) {
            throw IllegalStateException("芽果令牌获取失败 (${resp.error})")
        }
        val root = compactJson.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        val token = root?.obj("data")?.str("token").orEmpty().ifBlank { root?.str("token").orEmpty() }
        if (token.isBlank()) throw IllegalStateException("芽果未返回有效令牌")

        tokenMutex.withLock {
            cachedYaguoToken = token
            yaguoTokenExpireMs = now + 4 * 3600_000L
        }
        return token
    }

    private suspend fun fetchYaguoCatalog(page: Int = 1): List<DramaItem> {
        val token = getYaguoToken()
        val url = "$YAGUO_BASE_URL/cloud/v2/theater/home_page?theater_class_id=1&type=1&class2_ids=0&page_num=$page&page_size=24"
        val resp = httpClient.fetch(
            rawUrl = url,
            headers = mapOf(
                "authorization" to token,
                "platform" to "1",
                "version_name" to "3.8.3.1",
                "Referer" to "$YAGUO_BASE_URL/"
            )
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = compactJson.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
            ?: return emptyList()
        val rows = root.obj("data")?.arr("list").orEmpty()
        return parseYaguoRows(rows)
    }

    private suspend fun searchYaguo(keyword: String): List<DramaItem> {
        val token = getYaguoToken()
        val body = buildJsonObject { put("text", keyword) }
        val resp = httpClient.fetch(
            rawUrl = "$YAGUO_BASE_URL/v3/search",
            headers = mapOf(
                "authorization" to token,
                "platform" to "1",
                "version_name" to "3.8.3.1",
                "Referer" to "$YAGUO_BASE_URL/"
            ),
            method = "POST",
            postBodyBytes = compactJson.encodeToString(JsonObject.serializer(), body).toByteArray(StandardCharsets.UTF_8)
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = compactJson.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
            ?: return emptyList()
        val dataObj = root.obj("data")
        val rows = dataObj?.arr("list")
            ?: dataObj?.obj("theater")?.arr("search_data")
            ?: emptyList()
        return parseYaguoRows(rows)
    }

    private fun parseYaguoRows(rows: List<JsonElement>): List<DramaItem> {
        val out = ArrayList<DramaItem>()
        for (el in rows) {
            val rawNode = el as? JsonObject ?: continue
            val node = rawNode.obj("theater") ?: rawNode
            val sid = node.str("id", "theater_id", "theater_parent_id")
            val title = node.str("title", "name")
            if (sid.isBlank() || !isGreenItem(title, "")) continue
            val cover = node.str("cover_url", "son_cover_url", "cover")
            val total = node.num("total", "total_num", "current_num")
            val intro = node.str("descrip", "introduction", "desc")
            out.add(
                DramaItem(
                    id = "$PROVIDER_YAGUO:$sid",
                    providerId = PROVIDER_YAGUO,
                    providerName = "芽果短剧",
                    sourceId = sid,
                    title = title,
                    coverUrl = cover,
                    category = "热播短剧",
                    episodeCount = total,
                    remark = if (total > 0) "共${total}集" else "热播",
                    intro = intro
                )
            )
        }
        return out
    }

    private suspend fun fetchYaguoEpisodes(sourceId: String): List<DramaEpisode> {
        val token = getYaguoToken()
        val url = "$YAGUO_BASE_URL/v2/theater_parent/detail?theater_parent_id=${URLEncoder.encode(sourceId, "UTF-8")}"
        val resp = httpClient.fetch(
            rawUrl = url,
            headers = mapOf(
                "authorization" to token,
                "platform" to "1",
                "version_name" to "3.8.3.1",
                "Referer" to "$YAGUO_BASE_URL/"
            )
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = compactJson.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
            ?: return emptyList()
        val theaters = root.obj("data")?.arr("theaters").orEmpty()
        val episodes = ArrayList<DramaEpisode>(theaters.size)
        for ((idx, el) in theaters.withIndex()) {
            val node = el as? JsonObject ?: continue
            val videoUrl = node.str("son_video_url", "video_url")
            if (videoUrl.isBlank()) continue
            val epNum = node.num("num", "episode_num").let { if (it > 0) it else idx + 1 }
            val epTitle = node.str("son_title", "title").ifBlank { "第${epNum}集" }
            episodes.add(
                DramaEpisode(
                    index = epNum,
                    title = if (epTitle.startsWith("第")) epTitle else "第${epNum}集",
                    playTokenOrUrl = videoUrl,
                    referer = "$YAGUO_BASE_URL/"
                )
            )
        }
        return episodes.sortedBy { it.index }
    }

    /* ==================== 2. 猫果 (七猫短剧) 实现 ==================== */

    private suspend fun fetchMaoguoCatalog(page: Int = 1): List<DramaItem> {
        val headers = buildMaoguoHeaders()
        val sign = md5Hex("operation=1playlet_privacy=1tag_id=0$MAOGUO_KEY")
        val url = "$MAOGUO_BASE_URL/api/v1/playlet/index?tag_id=0&playlet_privacy=1&operation=1&sign=$sign"
        val resp = httpClient.fetch(rawUrl = url, headers = headers)
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = compactJson.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
            ?: return emptyList()
        return parseMaoguoRows(root.obj("data")?.arr("list").orEmpty())
    }

    private suspend fun searchMaoguo(keyword: String): List<DramaItem> {
        val headers = buildMaoguoHeaders()
        val sign = md5Hex("extend=page=1read_preference=0track_id=${MAOGUO_TRACK_ID}wd=${keyword}${MAOGUO_KEY}")
        val encodedKw = URLEncoder.encode(keyword, "UTF-8")
        val url = "$MAOGUO_BASE_URL/api/v1/playlet/search?extend=&page=1&wd=$encodedKw&read_preference=0&track_id=$MAOGUO_TRACK_ID&sign=$sign"
        val resp = httpClient.fetch(rawUrl = url, headers = headers)
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = compactJson.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
            ?: return emptyList()
        return parseMaoguoRows(root.obj("data")?.arr("list").orEmpty())
    }

    private fun parseMaoguoRows(rows: List<JsonElement>): List<DramaItem> {
        val out = ArrayList<DramaItem>()
        for (el in rows) {
            val node = el as? JsonObject ?: continue
            val sid = node.str("playlet_id", "playletId", "id")
            val title = node.str("title", "playlet_name", "name")
            if (sid.isBlank() || !isGreenItem(title, "")) continue
            val total = node.num("total_episode_num", "totalEpisodeNum", "total")
            val cover = node.str("image_link", "imageLink", "cover", "cover_url")
            val intro = node.str("intro", "description", "desc")
            out.add(
                DramaItem(
                    id = "$PROVIDER_MAOGUO:$sid",
                    providerId = PROVIDER_MAOGUO,
                    providerName = "猫果短剧",
                    sourceId = sid,
                    title = title,
                    coverUrl = cover,
                    category = "精品短剧",
                    episodeCount = total,
                    remark = if (total > 0) "全${total}集" else "精品",
                    intro = intro
                )
            )
        }
        return out
    }

    private suspend fun fetchMaoguoEpisodes(sourceId: String): List<DramaEpisode> {
        val headers = buildMaoguoHeaders()
        val sign = md5Hex("playlet_id=${sourceId}${MAOGUO_KEY}")
        val url = "$MAOGUO_READ_URL/player/api/v1/playlet/info?playlet_id=${URLEncoder.encode(sourceId, "UTF-8")}&sign=$sign"
        val resp = httpClient.fetch(rawUrl = url, headers = headers)
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = compactJson.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
            ?: return emptyList()
        val playList = root.obj("data")?.arr("play_list").orEmpty()
        val episodes = ArrayList<DramaEpisode>(playList.size)
        for ((idx, el) in playList.withIndex()) {
            val node = el as? JsonObject ?: continue
            val videoUrl = node.str("video_url", "videoUrl", "url")
            if (videoUrl.isBlank()) continue
            val epNum = node.num("sort", "episode", "index").let { if (it > 0) it else idx + 1 }
            episodes.add(
                DramaEpisode(
                    index = epNum,
                    title = "第${epNum}集",
                    playTokenOrUrl = videoUrl,
                    referer = "$MAOGUO_BASE_URL/"
                )
            )
        }
        return episodes.sortedBy { it.index }
    }

    /* ==================== 3. 红果漫剧 / 真人剧 / AI漫剧 实现 ==================== */

    private suspend fun fetchHongguoCategory(category: String, page: Int = 1): List<DramaItem> {
        val slug = when (category) {
            CATEGORY_MANJU -> "comic-drama"
            CATEGORY_AI -> "ai-drama"
            else -> "real-drama"
        }
        val resp = httpClient.fetch(
            rawUrl = "$HONGGUO_WEB_URL/category/$slug?page=$page",
            headers = mapOf(
                "User-Agent" to "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36",
                "Accept" to "text/html,application/xhtml+xml"
            )
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val html = String(resp.bodyBytes, StandardCharsets.UTF_8)
        val routerObj = extractWindowRouterData(html) ?: return emptyList()
        val loaderData = routerObj.obj("loaderData") ?: return emptyList()

        val out = ArrayList<DramaItem>()
        for ((_, pageVal) in loaderData) {
            val pageObj = pageVal as? JsonObject ?: continue
            val listArr = pageObj.arr("seriesList")
                ?: pageObj.obj("categoryData")?.arr("seriesList")
                ?: pageObj.arr("list")
                ?: continue
            for (itemEl in listArr) {
                val node = itemEl as? JsonObject ?: continue
                val sid = node.str("series_id", "seriesId", "book_id", "id")
                val title = node.str("series_name", "title", "book_name", "name")
                if (sid.isBlank() || !isGreenItem(title, category)) continue
                val cover = node.str("cover", "thumb_url", "cover_url")
                val epCnt = node.num("episode_cnt", "total_episode", "serial_count")
                val intro = node.str("abstract", "intro", "desc")
                val tagLabel = when (slug) {
                    "comic-drama" -> "漫剧"
                    "ai-drama" -> "AI漫剧"
                    else -> "真人短剧"
                }
                out.add(
                    DramaItem(
                        id = "$PROVIDER_HONGGUO:$sid",
                        providerId = PROVIDER_HONGGUO,
                        providerName = "红果$tagLabel",
                        sourceId = sid,
                        title = title,
                        coverUrl = cover,
                        category = tagLabel,
                        episodeCount = epCnt,
                        remark = if (epCnt > 0) "${tagLabel}·${epCnt}集" else tagLabel,
                        intro = intro
                    )
                )
            }
        }
        return out
    }

    private suspend fun searchHongguo(keyword: String): List<DramaItem> {
        val encodedKw = URLEncoder.encode(keyword, "UTF-8")
        val url = "$HONGGUO_WEB_URL/api/search/result?aid=8662&query=$encodedKw&page=1"
        val resp = httpClient.fetch(
            rawUrl = url,
            headers = mapOf(
                "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36",
                "Referer" to "$HONGGUO_WEB_URL/"
            )
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = compactJson.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
            ?: return emptyList()
        val list = root.arr("searchList") ?: root.obj("data")?.arr("searchList") ?: return emptyList()

        val out = ArrayList<DramaItem>()
        for (el in list) {
            val node = el as? JsonObject ?: continue
            val videoData = node.obj("video_data") ?: node
            val sid = videoData.str("series_id", "book_id", "id").ifBlank { node.str("id") }
            val title = node.str("name", "title").ifBlank { videoData.str("series_name", "book_name") }
                .replace("<em>", "")
                .replace("</em>", "")
            if (sid.isBlank() || !isGreenItem(title, "")) continue
            val cover = node.str("cover", "thumb_url").ifBlank { videoData.str("cover", "thumb_url") }
            val epCnt = videoData.num("serial_count", "episode_cnt", "total")
            val subType = videoData.str("category", "sub_title")
            out.add(
                DramaItem(
                    id = "$PROVIDER_HONGGUO:$sid",
                    providerId = PROVIDER_HONGGUO,
                    providerName = "红果漫短剧",
                    sourceId = sid,
                    title = title,
                    coverUrl = cover,
                    category = subType.ifBlank { "漫剧/短剧" },
                    episodeCount = epCnt,
                    remark = if (epCnt > 0) "共${epCnt}集" else "红果",
                    intro = videoData.str("abstract", "intro")
                )
            )
        }
        return out
    }

    private suspend fun fetchHongguoEpisodes(drama: DramaItem): List<DramaEpisode> {
        val url = "$HONGGUO_WEB_URL/detail?series_id=${URLEncoder.encode(drama.sourceId, "UTF-8")}"
        val resp = httpClient.fetch(
            rawUrl = url,
            headers = mapOf(
                "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
            )
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val html = String(resp.bodyBytes, StandardCharsets.UTF_8)
        val routerObj = extractWindowRouterData(html) ?: return emptyList()
        val loaderData = routerObj.obj("loaderData") ?: return emptyList()

        val episodes = ArrayList<DramaEpisode>()
        for ((_, pageVal) in loaderData) {
            val pageObj = pageVal as? JsonObject ?: continue
            val detail = pageObj.obj("seriesDetail") ?: pageObj
            val vidList = detail.arr("vid_list") ?: detail.arr("episode_list") ?: continue
            for ((idx, vEl) in vidList.withIndex()) {
                val vObj = vEl as? JsonObject ?: continue
                val vid = vObj.str("vid", "video_id", "item_id", "id")
                if (vid.isBlank()) continue
                val epNum = vObj.num("index", "seq", "order").let { if (it > 0) it else idx + 1 }
                episodes.add(
                    DramaEpisode(
                        index = epNum,
                        title = "第${epNum}集",
                        playTokenOrUrl = "$HONGGUO_LAZY_PREFIX$vid|${drama.sourceId}"
                    )
                )
            }
        }
        return episodes.sortedBy { it.index }
    }

    private suspend fun ensureHongguoDeviceRegistered(): Pair<String, String>? {
        hongguoMutex.withLock {
            if (cachedHongguoDeviceId.isNotBlank() && cachedHongguoInstallId.isNotBlank()) {
                return cachedHongguoDeviceId to cachedHongguoInstallId
            }
        }
        val openUdid = "a9f8e7d6c5b4a392"
        val cdid = "71234567-89ab-4cde-8f01-23456789abcd"
        val headerObj = buildJsonObject {
            put("aid", 512994)
            put("app_name", "novel_short_video")
            put("version_code", 68132)
            put("version_name", "6.8.1.32")
            put("channel", "official")
            put("package", "com.phoenix.read")
            put("os", "Android")
            put("os_version", "13")
            put("os_api", 33)
            put("device_model", "Pixel 7")
            put("device_brand", "google")
            put("openudid", openUdid)
            put("cdid", cdid)
        }
        val regPayload = buildJsonObject {
            put("magic_tag", "ss_app_log")
            put("header", headerObj)
            put("_gen_time", System.currentTimeMillis())
        }
        val plainBytes = compactJson.encodeToString(JsonObject.serializer(), regPayload)
            .toByteArray(StandardCharsets.UTF_8)
        val encrypted = ttEncrypt(gzipCompress(plainBytes))
        val regUrl = "https://log5-applog-lf.fqnovel.com/service/2/device_register/?aid=512994&version_code=68132&app_name=novel_short_video&device_platform=android&tt_data=a"
        val resp = httpClient.fetch(
            rawUrl = regUrl,
            headers = mapOf(
                "User-Agent" to "com.phoenix.read/68132 (Linux; U; Android 13; zh_CN; Pixel 7)",
                "Content-Encoding" to "tt-data"
            ),
            method = "POST",
            postBodyBytes = encrypted,
            postContentType = "application/octet-stream;tt-data=a"
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return null
        val root = runCatching {
            compactJson.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return null
        val did = root.str("device_id_str", "device_id")
        val iid = root.str("install_id_str", "install_id")
        if (did.isBlank() || did == "0") return null
        hongguoMutex.withLock {
            cachedHongguoDeviceId = did
            cachedHongguoInstallId = iid
        }
        return did to iid
    }

    private suspend fun resolveHongguoDirectStream(vid: String): Pair<String, String>? {
        val dev = runCatching { ensureHongguoDeviceRegistered() }.getOrNull()
        val didQuery = if (dev != null) "&device_id=${dev.first}&iid=${dev.second}" else ""
        val apiUrl = "https://api5-normal-sinfonlineb.fqnovel.com/novel/player/multi_video_model/v1/?aid=512994&version_code=68132&app_name=novel_short_video&device_platform=android$didQuery"
        val reqBody = buildJsonObject {
            put("bit_rate_type", 1)
            put("need_all_video_definition", true)
            put("vids", vid)
        }
        val resp = httpClient.fetch(
            rawUrl = apiUrl,
            headers = mapOf(
                "User-Agent" to "com.phoenix.read/68132 (Linux; U; Android 13; zh_CN; Pixel 7; Build/TD1A.220804.031)",
                "Referer" to "https://novel.snssdk.com/"
            ),
            method = "POST",
            postBodyBytes = compactJson.encodeToString(JsonObject.serializer(), reqBody).toByteArray(StandardCharsets.UTF_8)
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return null
        val root = runCatching {
            compactJson.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return null

        val dataMap = root.obj("data") ?: return null
        val entryObj = dataMap.obj(vid) ?: dataMap.values.firstOrNull { it is JsonObject } as? JsonObject ?: return null
        val rawModelStr = entryObj.str("video_model")
        val modelObj = if (rawModelStr.startsWith("{")) {
            runCatching { compactJson.parseToJsonElement(rawModelStr) as? JsonObject }.getOrNull()
        } else {
            entryObj.obj("video_model")
        } ?: return null

        val videoList = modelObj.obj("video_list") ?: return null
        for ((_, vVal) in videoList) {
            val vNode = vVal as? JsonObject ?: continue
            val codec = vNode.str("codec_type").lowercase(Locale.ROOT)
            if (codec.contains("bytevc2")) continue
            val mainB64 = vNode.str("main_url", "backup_url_1")
            if (mainB64.isBlank()) continue
            val decodedUrl = if (mainB64.startsWith("http")) {
                mainB64
            } else {
                runCatching { String(Base64.getDecoder().decode(mainB64), StandardCharsets.UTF_8) }.getOrNull().orEmpty()
            }
            if (decodedUrl.startsWith("http")) {
                return decodedUrl to codec
            }
        }
        return null
    }

    private fun extractWindowRouterData(html: String): JsonObject? {
        val marker = "_ROUTER_DATA"
        val mIdx = html.indexOf(marker)
        if (mIdx < 0) return null
        val startBrace = html.indexOf('{', mIdx)
        if (startBrace < 0) return null
        var depth = 0
        var inStr = false
        var esc = false
        for (i in startBrace until html.length) {
            val c = html[i]
            if (inStr) {
                if (esc) {
                    esc = false
                } else if (c == '\\') {
                    esc = true
                } else if (c == '"') {
                    inStr = false
                }
            } else {
                if (c == '"') {
                    inStr = true
                } else if (c == '{') {
                    depth++
                } else if (c == '}') {
                    depth--
                    if (depth == 0) {
                        val jsonSlice = html.substring(startBrace, i + 1)
                        return runCatching { compactJson.parseToJsonElement(jsonSlice) as? JsonObject }.getOrNull()
                    }
                }
            }
        }
        return null
    }

    private fun gzipCompress(data: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream(data.size)
        GZIPOutputStream(bos).use { it.write(data) }
        return bos.toByteArray()
    }

    /**
     * ByteDance AppLog ttEncrypt 标准封装（6字节头 0x74 0x63 0x05 0x10 0x00 0x00 + 32字节随机种子 + PBKDF2-HMAC-SHA1 AES-128-CBC）
     */
    private fun ttEncrypt(plainBytes: ByteArray): ByteArray {
        val rand = ByteArray(32)
        SecureRandom().nextBytes(rand)
        val salt = "746305100000".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val hexChars = "0123456789abcdef".toCharArray()
        val passwordChars = CharArray(64)
        for (i in rand.indices) {
            val v = rand[i].toInt() and 0xFF
            passwordChars[i * 2] = hexChars[v ushr 4]
            passwordChars[i * 2 + 1] = hexChars[v and 0x0F]
        }
        val keyFactory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
        val derived = keyFactory.generateSecret(PBEKeySpec(passwordChars, salt, 1, 256)).encoded
        val aesKey = SecretKeySpec(derived.copyOfRange(0, 16), "AES")
        val iv = IvParameterSpec(derived.copyOfRange(16, 32))

        val shaHash = MessageDigest.getInstance("SHA-256").digest(plainBytes)
        val bodyToEncrypt = ByteArray(32 + plainBytes.size)
        System.arraycopy(shaHash, 0, bodyToEncrypt, 0, 32)
        System.arraycopy(plainBytes, 0, bodyToEncrypt, 32, plainBytes.size)

        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, aesKey, iv)
        val cipherBytes = cipher.doFinal(bodyToEncrypt)

        val out = ByteArray(6 + 32 + cipherBytes.size)
        System.arraycopy(salt, 0, out, 0, 6)
        System.arraycopy(rand, 0, out, 6, 32)
        System.arraycopy(cipherBytes, 0, out, 38, cipherBytes.size)
        return out
    }

    /* ==================== 4. 星果 (星星短剧) 实现 ==================== */

    private suspend fun fetchXingguoCatalog(): List<DramaItem> {
        val url = "$XINGGUO_BASE_URL/novel-api/app/pageModel/getResourceById?resourceId=$XINGGUO_RESOURCE_ID"
        val resp = httpClient.fetch(rawUrl = url)
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = compactJson.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
            ?: return emptyList()
        val out = ArrayList<DramaItem>()
        collectXingguoBooksRecursive(root, out)
        return out.distinctBy { it.sourceId }
    }

    private suspend fun searchXingguo(keyword: String): List<DramaItem> {
        val encoded = URLEncoder.encode(keyword, "UTF-8")
        val url = "$XINGGUO_BASE_URL/novel-api/basedata/book/searchBook?keyWord=$encoded&pageNum=1&pageSize=20"
        val resp = httpClient.fetch(rawUrl = url)
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = compactJson.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
            ?: return emptyList()
        val out = ArrayList<DramaItem>()
        collectXingguoBooksRecursive(root, out)
        return out.distinctBy { it.sourceId }
    }

    private fun collectXingguoBooksRecursive(el: JsonElement, out: MutableList<DramaItem>) {
        when (el) {
            is JsonObject -> {
                val shortList = el["shortPlayList"] as? JsonArray
                if (shortList != null) {
                    for (item in shortList) {
                        val b = item as? JsonObject ?: continue
                        parseXingguoNode(b)?.let { out.add(it) }
                    }
                }
                if (el.containsKey("bookId") && (el.containsKey("bookName") || el.containsKey("shortPlayList") || el.str("bookType") == "2")) {
                    parseXingguoNode(el)?.let { out.add(it) }
                }
                for ((_, child) in el) {
                    collectXingguoBooksRecursive(child, out)
                }
            }
            is JsonArray -> {
                for (child in el) collectXingguoBooksRecursive(child, out)
            }
            else -> Unit
        }
    }

    private fun parseXingguoNode(node: JsonObject): DramaItem? {
        val sid = node.str("bookId", "id")
        val title = node.str("bookName", "title", "name")
        if (sid.isBlank() || !isGreenItem(title, "")) return null
        val cover = node.str("bookUrl", "coverUrl", "imgUrl", "cover")
        val total = node.num("chapterCount", "totalChapterNum", "episodeCount")
        return DramaItem(
            id = "$PROVIDER_XINGGUO:$sid",
            providerId = PROVIDER_XINGGUO,
            providerName = "星果短剧",
            sourceId = sid,
            title = title,
            coverUrl = cover,
            category = "精选短剧",
            episodeCount = total,
            remark = if (total > 0) "共${total}集" else "精选",
            intro = node.str("introduction", "desc", "bookDesc")
        )
    }

    private suspend fun fetchXingguoEpisodes(sourceId: String): List<DramaEpisode> {
        val url = "$XINGGUO_BASE_URL/novel-api/basedata/book/getChapterList?bookId=${URLEncoder.encode(sourceId, "UTF-8")}"
        val resp = httpClient.fetch(rawUrl = url)
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = compactJson.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
            ?: return emptyList()
        val list = root.obj("data")?.arr("chapterList")
            ?: (root["data"] as? JsonArray)
            ?: emptyList()
        val out = ArrayList<DramaEpisode>()
        for ((idx, el) in list.withIndex()) {
            val node = el as? JsonObject ?: continue
            val videoUrl = node.str("videoUrl", "mp4Url", "playUrl", "chapterUrl", "url")
            if (!videoUrl.startsWith("http")) continue
            val epNum = node.num("chapterIndex", "sort", "orderNum").let { if (it > 0) it else idx + 1 }
            out.add(
                DramaEpisode(
                    index = epNum,
                    title = "第${epNum}集",
                    playTokenOrUrl = videoUrl
                )
            )
        }
        return out.sortedBy { it.index }
    }

    /* ==================== JSON 辅助工具 ==================== */

    private fun interleaveLists(lists: List<List<DramaItem>>): List<DramaItem> {
        val out = ArrayList<DramaItem>()
        val seenTitles = HashSet<String>()
        val maxLen = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until maxLen) {
            for (list in lists) {
                if (i < list.size) {
                    val item = list[i]
                    val dedupKey = "${item.providerId}|${item.sourceId}"
                    if (seenTitles.add(dedupKey)) {
                        out.add(item)
                    }
                }
            }
        }
        return out
    }

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

    private fun JsonObject.str(vararg keys: String): String {
        for (k in keys) {
            val v = (this[k] as? JsonPrimitive)?.content?.trim()
            if (!v.isNullOrEmpty() && v != "null") return v
        }
        return ""
    }

    private fun JsonObject.num(vararg keys: String): Int {
        for (k in keys) {
            val p = this[k] as? JsonPrimitive ?: continue
            p.intOrNull?.let { if (it > 0) return it }
            p.content.trim().toIntOrNull()?.let { if (it > 0) return it }
        }
        return 0
    }
}
