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
import kotlinx.coroutines.CancellationException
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
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * V4.1 全量绿色漫剧 / 短剧多引擎聚合与影视仓 MacCMS 实时网关：
 *
 * 严格遵循绿色合规准则（已审计 Xanerix/guoapp 等仓库并剔除全部成人/擦边站点，仅白名单接入纯净漫剧/短剧分类）：
 * 1. 暴风漫短剧 (bfzyapi.com)：AI漫剧(1.6万+部) / 短剧大全 / 反转爽文 / 国产动漫，HLS 直连秒播
 * 2. 量子漫短剧 (cj.lziapi.com)：AI漫剧(1.4万+部) / 精品短剧 / 国产动漫，lzm3u8 直连秒播
 * 3. 芽果短剧 (app.whjzjx.cn)：星芽/红果同源热播短剧，匿名令牌直出无水印 MP4 全集连播
 * 4. 河果剧场 (www.kuaikaw.cn)：河马剧场热播短剧，__NEXT_DATA__ 解析 720P MP4 全集连播
 * 5. 猫果短剧 (api-store.qmplaylet.com)：七猫精品短剧，原生签名直出 CDN MP4 全集连播
 * 6. 非凡短剧 (cj.ffzyapi.com)：60~100集独立拆分精品短剧(1.9万+部) + 国产动漫，ffm3u8 直连秒播
 * 7. 360爽文漫剧 (360zy.com)：爽文短剧/AI漫剧(2.6万+部) + 国产动漫，HLS 直连秒播
 * 8. 星果短剧 (read.api.duodutek.com)：多读精选短剧，免登录 MP4 分集直连
 * 9. 红果漫剧片单 (hongguoduanju.com)：官方漫剧/AI漫剧/真人剧实时片单 + 全网 8 源同名无缝跨源秒播
 */
class ShortDramaEngine(
    private val threadPoolManager: ThreadPoolManager,
    private val httpClient: ProbeHttpClient
) {
    companion object {
        const val PROVIDER_BAOFENG = "baofeng"
        const val PROVIDER_LIANGZI = "liangzi"
        const val PROVIDER_YAGUO = "yaguo"
        const val PROVIDER_HEGUO = "heguo"
        const val PROVIDER_MAOGUO = "maoguo"
        const val PROVIDER_FEIFAN = "feifan"
        const val PROVIDER_ZY360 = "zy360"
        const val PROVIDER_XINGGUO = "xingguo"
        const val PROVIDER_HONGGUO = "hongguo"
        const val PROVIDER_IKANBOT = "ikanbot"

        const val CATEGORY_MANJU = "漫剧"
        const val CATEGORY_AI = "AI漫剧"
        const val CATEGORY_HOT = "热播短剧"
        const val CATEGORY_ALL = "精选推荐"
        const val CATEGORY_DONGMAN = "国产动漫"
        const val CATEGORY_FILM = "电影热剧"
        const val CATEGORY_FAVORITES = "⭐收藏"
        const val CATEGORY_HISTORY = "🕒历史"

        private const val IKANBOT_BASE_URL = "https://www1.ikanbot.com"
        private const val DESKTOP_CHROME_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

        private const val BAOFENG_CMS_URL = "https://bfzyapi.com/api.php/provide/vod/"
        private const val LIANGZI_CMS_URL = "https://cj.lziapi.com/api.php/provide/vod/"
        private const val FEIFAN_CMS_URL = "https://cj.ffzyapi.com/api.php/provide/vod/"
        private const val ZY360_CMS_URL = "https://360zy.com/api.php/provide/vod/"

        private const val YAGUO_LOGIN_URL = "https://u.shytkjgs.com/user/v1/account/login"
        private const val YAGUO_BASE_URL = "https://app.whjzjx.cn"
        private const val HEGUO_BASE_URL = "https://www.kuaikaw.cn"
        private const val MAOGUO_BASE_URL = "https://api-store.qmplaylet.com"
        private const val MAOGUO_READ_URL = "https://api-read.qmplaylet.com"
        private const val MAOGUO_KEY = "d3dGiJc651gSQ8w1"
        private const val MAOGUO_TRACK_ID = "ec1280db127955061754851657967"
        private const val HONGGUO_WEB_URL = "https://hongguoduanju.com"
        private const val XINGGUO_BASE_URL = "http://read.api.duodutek.com"
        private const val XINGGUO_RESOURCE_ID = "ec92877029674712961270843d413792"

        private const val HONGGUO_LAZY_PREFIX = "hongguo://"
        private const val HEGUO_LAZY_PREFIX = "heguo://"

        private const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"

        /** MacCMS 各站点严格绿色分类 ID 白名单（彻底阻断任何非漫剧/短剧/动漫杂项分类） */
        private val BAOFENG_GREEN_TYPES = setOf(40, 41, 58, 62, 68)
        private val LIANGZI_GREEN_TYPES = setOf(29, 30, 46, 52)
        private val FEIFAN_GREEN_TYPES = setOf(29, 30, 36)
        private val ZY360_GREEN_TYPES = setOf(38, 40, 46)

        private val MAOGUO_CHAR_MAP: Map<Char, Char> = mapOf(
            '+' to 'P', '/' to 'X', '0' to 'M', '1' to 'U', '2' to 'l', '3' to 'E', '4' to 'r', '5' to 'Y', '6' to 'W', '7' to 'b', '8' to 'd', '9' to 'J',
            'A' to '9', 'B' to 's', 'C' to 'a', 'D' to 'I', 'E' to '0', 'F' to 'o', 'G' to 'y', 'H' to '_', 'I' to 'H', 'J' to 'G', 'K' to 'i', 'L' to 't',
            'M' to 'g', 'N' to 'N', 'O' to 'A', 'P' to '8', 'Q' to 'F', 'R' to 'k', 'S' to '3', 'T' to 'h', 'U' to 'f', 'V' to 'R', 'W' to 'q', 'X' to 'C',
            'Y' to '4', 'Z' to 'p', 'a' to 'm', 'b' to 'B', 'c' to 'O', 'd' to 'u', 'e' to 'c', 'f' to '6', 'g' to 'K', 'h' to 'x', 'i' to '5', 'j' to 'T',
            'k' to '-', 'l' to '2', 'm' to 'z', 'n' to 'S', 'o' to 'Z', 'p' to '1', 'q' to 'V', 'r' to 'v', 's' to 'j', 't' to 'Q', 'u' to '7', 'v' to 'D',
            'w' to 'w', 'x' to 'n', 'y' to 'L', 'z' to 'e'
        )

        private val BLOCKED_KEYWORDS = listOf(
            "18禁", "伦理", "情色", "成人", "福利姬", "无码", "有码", "里番", "麻豆",
            "皇家华人", "擦边", "肉蒲团", "少年阿宾", "金瓶梅", "蜜桃传媒", "果冻传媒"
        )

        private val NEXT_DATA_REGEX = Regex(
            """<script[^>]*id=["']__NEXT_DATA__["'][^>]*>(.*?)</script>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        private val DIRECT_MEDIA_URL_REGEX = Regex(
            """https?://[^\s"'<>\\]+?\.(?:mp4|m3u8)[^\s"'<>\\]*""",
            RegexOption.IGNORE_CASE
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

        /**
         * 逆向移植自《真果鉴_0.2.171.apk》(libduanju_core.so / provider_ikanbot.go) 的爱看机器人播放令牌偏移签名算法：
         * 取影片数字 ID 末尾 4 位，逐位计算 offset += (digit % 3) + 1，截取 e_token 对应 8 字节片段拼接为 32 位签名 token。
         */
        fun computeIkanbotToken(videoId: String, seed: String): String? {
            val trimmedId = videoId.trim()
            if (trimmedId.length !in 4..12 || !trimmedId.all { it.isDigit() }) return null
            val sb = StringBuilder(32)
            var offset = 0
            for (ch in trimmedId.takeLast(4)) {
                val digit = ch - '0'
                offset += (digit % 3) + 1
                if (offset + 8 > seed.length) return null
                sb.append(seed.substring(offset, offset + 8))
                offset += 8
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

        fun isGreenItem(title: String, category: String): Boolean {
            if (title.isBlank()) return false
            val low = "$title $category".lowercase(Locale.ROOT)
            return BLOCKED_KEYWORDS.none { low.contains(it) }
        }

        /**
         * 从 MacCMS 多播放源组（vod_play_from / vod_play_url 以 $$$ 分隔）中优先挑选直链 .m3u8 / .mp4 分集组
         */
        fun parseMacCmsEpisodes(vodPlayFrom: String, vodPlayUrl: String): List<DramaEpisode> {
            if (vodPlayUrl.isBlank()) return emptyList()
            val groups = vodPlayUrl.split("$$$").filter { it.isNotBlank() }
            if (groups.isEmpty()) return emptyList()
            val fromNames = vodPlayFrom.split("$$$")

            // 优先选择名称含 m3u8 或链接含 .m3u8/.mp4 的分组（跳过网页 share 中转页）
            val chosenGroup = groups.withIndex().maxByOrNull { (i, grp) ->
                val fname = fromNames.getOrNull(i).orEmpty().lowercase(Locale.ROOT)
                val lowGrp = grp.lowercase(Locale.ROOT)
                var score = 0
                if (fname.contains("m3u8")) score += 50
                if (lowGrp.contains(".m3u8") || lowGrp.contains(".mp4")) score += 100
                score
            }?.value ?: groups.first()

            val rawItems = chosenGroup.split('#').map { it.trim() }.filter { it.isNotEmpty() }
            val out = ArrayList<DramaEpisode>(rawItems.size)
            for ((idx, entry) in rawItems.withIndex()) {
                val epTitle: String
                val epUrl: String
                if (entry.contains('$')) {
                    epTitle = entry.substringBefore('$').trim()
                    epUrl = entry.substringAfter('$').trim()
                } else {
                    epTitle = "第${idx + 1}集"
                    epUrl = entry
                }
                if (!epUrl.startsWith("http://", ignoreCase = true) &&
                    !epUrl.startsWith("https://", ignoreCase = true)
                ) {
                    continue
                }
                out.add(
                    DramaEpisode(
                        index = idx + 1,
                        title = epTitle.ifBlank { "第${idx + 1}集" },
                        playTokenOrUrl = epUrl
                    )
                )
            }
            return out
        }
    }

    private val tokenMutex = Mutex()
    private var cachedYaguoToken: String = ""
    private var yaguoTokenExpireMs: Long = 0L

    private val hongguoMutex = Mutex()
    private var cachedHongguoDeviceId: String = ""
    private var cachedHongguoInstallId: String = ""

    /** 缓存各源最近拉取到的剧集与 MacCMS 分集，加速分集打开与影视仓本机网关响应 */
    private val dramaMetaCache = ConcurrentHashMap<String, DramaItem>()
    private val episodeListCache = ConcurrentHashMap<String, List<DramaEpisode>>()

    private fun cacheDramas(items: List<DramaItem>): List<DramaItem> {
        for (d in items) {
            dramaMetaCache[d.id] = d
            if (dramaMetaCache.size > 1500) {
                dramaMetaCache.keys.firstOrNull()?.let { dramaMetaCache.remove(it) }
            }
        }
        return items
    }

    /**
     * 多线程并发体检全部内置绿色漫剧/短剧直连源 + 10 条 TVBox/别催了 短剧导出仓
     */
    suspend fun probeProvidersAndExportRepos(
        httpsOnly: Boolean = false
    ): Pair<List<DramaProviderHealth>, List<DramaExportRepoItem>> = coroutineScope {
        val providersDeferred = async(threadPoolManager.probeIoDispatcher) {
            probeBuiltinProviders(httpsOnly)
        }
        val reposDeferred = async(threadPoolManager.probeIoDispatcher) {
            probeExportRepos(httpsOnly)
        }
        providersDeferred.await() to reposDeferred.await()
    }

    suspend fun probeBuiltinProviders(httpsOnly: Boolean = false): List<DramaProviderHealth> = coroutineScope {
        val defs = buildList {
            add(Triple(PROVIDER_BAOFENG, "暴风漫短剧", "1.6万AI漫剧·短剧·HLS秒播"))
            add(Triple(PROVIDER_LIANGZI, "量子漫短剧", "1.4万AI漫剧·短剧·HLS秒播"))
            add(Triple(PROVIDER_YAGUO, "芽果(星芽)", "红果同源·MP4全集秒播"))
            add(Triple(PROVIDER_HEGUO, "河果(河马)", "河马剧场·720P全集秒播"))
            add(Triple(PROVIDER_MAOGUO, "猫果(七猫)", "七猫精品·CDN全集秒播"))
            add(Triple(PROVIDER_FEIFAN, "非凡分集短剧", "60-100集独立分集·秒播"))
            add(Triple(PROVIDER_ZY360, "360爽文漫剧", "2.6万爽文AI漫剧·秒播"))
            if (!httpsOnly) {
                add(Triple(PROVIDER_XINGGUO, "星果(星星)", "多读精选·免登直连"))
            }
            add(Triple(PROVIDER_HONGGUO, "红果漫剧片单", "官方漫剧·跨源无缝播"))
            add(Triple(PROVIDER_IKANBOT, "爱看机器人", "真果鉴绿色影视·28路M3U8直连"))
        }
        defs.map { (id, name, tag) ->
            async(threadPoolManager.probeIoDispatcher) {
                val t0 = System.currentTimeMillis()
                try {
                    val sample = when (id) {
                        PROVIDER_BAOFENG -> fetchMacCmsCatalog(PROVIDER_BAOFENG, BAOFENG_CMS_URL, typeId = 68, page = 1)
                        PROVIDER_LIANGZI -> fetchMacCmsCatalog(PROVIDER_LIANGZI, LIANGZI_CMS_URL, typeId = 52, page = 1)
                        PROVIDER_YAGUO -> fetchYaguoCatalog(page = 1)
                        PROVIDER_HEGUO -> fetchHeguoCatalog(page = 1)
                        PROVIDER_MAOGUO -> fetchMaoguoCatalog(page = 1)
                        PROVIDER_FEIFAN -> fetchMacCmsCatalog(PROVIDER_FEIFAN, FEIFAN_CMS_URL, typeId = 36, page = 1)
                        PROVIDER_ZY360 -> fetchMacCmsCatalog(PROVIDER_ZY360, ZY360_CMS_URL, typeId = 46, page = 1)
                        PROVIDER_XINGGUO -> fetchXingguoCatalog()
                        PROVIDER_HONGGUO -> fetchHongguoCategory(CATEGORY_MANJU, page = 1)
                        PROVIDER_IKANBOT -> fetchIkanbotCatalog("movie-热门", page = 1)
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
                            note = "在线 (${sample.size}部)"
                        )
                    } else {
                        DramaProviderHealth(
                            providerId = id,
                            name = name,
                            tag = tag,
                            available = false,
                            latencyMs = cost,
                            note = "空目录"
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    DramaProviderHealth(
                        providerId = id,
                        name = name,
                        tag = tag,
                        available = false,
                        latencyMs = System.currentTimeMillis() - t0,
                        note = e.message?.take(28) ?: "连接超时"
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
     * 按分类与来源聚合浏览漫剧/短剧/国漫列表
     */
    suspend fun browseDramas(
        category: String,
        providerFilter: String = "all"
    ): List<DramaItem> = coroutineScope {
        val tasks = ArrayList<kotlinx.coroutines.Deferred<List<DramaItem>>>()
        fun want(pid: String): Boolean = providerFilter == "all" || providerFilter == pid

        when (category) {
            CATEGORY_MANJU, CATEGORY_AI -> {
                if (want(PROVIDER_BAOFENG)) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchMacCmsCatalog(PROVIDER_BAOFENG, BAOFENG_CMS_URL, typeId = 68, page = 1) }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_LIANGZI)) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchMacCmsCatalog(PROVIDER_LIANGZI, LIANGZI_CMS_URL, typeId = 52, page = 1) }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_ZY360)) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchMacCmsCatalog(PROVIDER_ZY360, ZY360_CMS_URL, typeId = 46, page = 1) }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_HONGGUO)) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchHongguoCategory(category, page = 1) }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_YAGUO)) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { searchYaguo("动漫").ifEmpty { fetchYaguoCatalog(page = 1).take(10) } }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_HEGUO) && providerFilter == PROVIDER_HEGUO) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchHeguoCatalog(page = 1) }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_MAOGUO) && providerFilter == PROVIDER_MAOGUO) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { searchMaoguo("漫").ifEmpty { fetchMaoguoCatalog(page = 1) } }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_FEIFAN) && providerFilter == PROVIDER_FEIFAN) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchMacCmsCatalog(PROVIDER_FEIFAN, FEIFAN_CMS_URL, typeId = 29, page = 1) }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_XINGGUO) && providerFilter == PROVIDER_XINGGUO) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchXingguoCatalog() }.getOrDefault(emptyList())
                    })
                }
            }

            CATEGORY_DONGMAN -> {
                if (want(PROVIDER_BAOFENG)) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchMacCmsCatalog(PROVIDER_BAOFENG, BAOFENG_CMS_URL, typeId = 40, page = 1) }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_LIANGZI)) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchMacCmsCatalog(PROVIDER_LIANGZI, LIANGZI_CMS_URL, typeId = 29, page = 1) }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_FEIFAN)) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchMacCmsCatalog(PROVIDER_FEIFAN, FEIFAN_CMS_URL, typeId = 29, page = 1) }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_ZY360)) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchMacCmsCatalog(PROVIDER_ZY360, ZY360_CMS_URL, typeId = 38, page = 1) }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_IKANBOT)) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchIkanbotCatalog("tv-日本动画", page = 1) }.getOrDefault(emptyList())
                    })
                }
            }

            CATEGORY_FILM -> {
                if (want(PROVIDER_IKANBOT)) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchIkanbotCatalog("movie-热门", page = 1) }.getOrDefault(emptyList())
                    })
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchIkanbotCatalog("tv-热门", page = 1) }.getOrDefault(emptyList())
                    })
                }
            }

            else -> {
                // 热播短剧 / 精选推荐：优先 60~100 集独立分集竖屏短剧引擎（芽果、河果、猫果、非凡、星果）+ 暴风/量子/360
                if (want(PROVIDER_IKANBOT) && providerFilter == PROVIDER_IKANBOT) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchIkanbotCatalog("tv-热门", page = 1) }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_YAGUO)) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchYaguoCatalog(page = 1) }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_HEGUO)) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchHeguoCatalog(page = 1) }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_MAOGUO)) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchMaoguoCatalog(page = 1) }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_FEIFAN)) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchMacCmsCatalog(PROVIDER_FEIFAN, FEIFAN_CMS_URL, typeId = 36, page = 1) }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_BAOFENG)) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchMacCmsCatalog(PROVIDER_BAOFENG, BAOFENG_CMS_URL, typeId = 58, page = 1) }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_LIANGZI)) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchMacCmsCatalog(PROVIDER_LIANGZI, LIANGZI_CMS_URL, typeId = 46, page = 1) }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_ZY360)) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchMacCmsCatalog(PROVIDER_ZY360, ZY360_CMS_URL, typeId = 46, page = 1) }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_XINGGUO)) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchXingguoCatalog() }.getOrDefault(emptyList())
                    })
                }
                if (want(PROVIDER_HONGGUO) && providerFilter == PROVIDER_HONGGUO) {
                    tasks.add(async(threadPoolManager.probeIoDispatcher) {
                        runCatching { fetchHongguoCategory(CATEGORY_HOT, page = 1) }.getOrDefault(emptyList())
                    })
                }
            }
        }

        val lists = tasks.awaitAll()
        cacheDramas(interleaveLists(lists))
    }

    /**
     * 多源并发聚合搜索短剧 / 漫剧 / 国漫
     */
    suspend fun searchDramas(
        keyword: String,
        providerFilter: String = "all"
    ): List<DramaItem> = coroutineScope {
        val kw = keyword.trim()
        if (kw.isEmpty()) return@coroutineScope browseDramas(CATEGORY_MANJU, providerFilter)

        fun want(pid: String): Boolean = providerFilter == "all" || providerFilter == pid
        val jobs = ArrayList<kotlinx.coroutines.Deferred<List<DramaItem>>>()

        if (want(PROVIDER_BAOFENG)) {
            jobs.add(async(threadPoolManager.probeIoDispatcher) {
                runCatching { searchMacCms(PROVIDER_BAOFENG, BAOFENG_CMS_URL, BAOFENG_GREEN_TYPES, kw) }.getOrDefault(emptyList())
            })
        }
        if (want(PROVIDER_LIANGZI)) {
            jobs.add(async(threadPoolManager.probeIoDispatcher) {
                runCatching { searchMacCms(PROVIDER_LIANGZI, LIANGZI_CMS_URL, LIANGZI_GREEN_TYPES, kw) }.getOrDefault(emptyList())
            })
        }
        if (want(PROVIDER_YAGUO)) {
            jobs.add(async(threadPoolManager.probeIoDispatcher) {
                runCatching { searchYaguo(kw) }.getOrDefault(emptyList())
            })
        }
        if (want(PROVIDER_HEGUO)) {
            jobs.add(async(threadPoolManager.probeIoDispatcher) {
                runCatching { searchHeguo(kw) }.getOrDefault(emptyList())
            })
        }
        if (want(PROVIDER_MAOGUO)) {
            jobs.add(async(threadPoolManager.probeIoDispatcher) {
                runCatching { searchMaoguo(kw) }.getOrDefault(emptyList())
            })
        }
        if (want(PROVIDER_FEIFAN)) {
            jobs.add(async(threadPoolManager.probeIoDispatcher) {
                runCatching { searchMacCms(PROVIDER_FEIFAN, FEIFAN_CMS_URL, FEIFAN_GREEN_TYPES, kw) }.getOrDefault(emptyList())
            })
        }
        if (want(PROVIDER_ZY360)) {
            jobs.add(async(threadPoolManager.probeIoDispatcher) {
                runCatching { searchMacCms(PROVIDER_ZY360, ZY360_CMS_URL, ZY360_GREEN_TYPES, kw) }.getOrDefault(emptyList())
            })
        }
        if (want(PROVIDER_XINGGUO)) {
            jobs.add(async(threadPoolManager.probeIoDispatcher) {
                runCatching { searchXingguo(kw) }.getOrDefault(emptyList())
            })
        }
        if (want(PROVIDER_HONGGUO)) {
            jobs.add(async(threadPoolManager.probeIoDispatcher) {
                runCatching { searchHongguo(kw) }.getOrDefault(emptyList())
            })
        }
        if (want(PROVIDER_IKANBOT)) {
            jobs.add(async(threadPoolManager.probeIoDispatcher) {
                runCatching { searchIkanbot(kw) }.getOrDefault(emptyList())
            })
        }

        cacheDramas(interleaveLists(jobs.awaitAll()))
    }

    /**
     * 拉取某部短剧/漫剧的全部分集列表
     */
    suspend fun loadEpisodes(drama: DramaItem): List<DramaEpisode> = withContext(threadPoolManager.probeIoDispatcher) {
        episodeListCache[drama.id]?.takeIf { it.isNotEmpty() }?.let { return@withContext it }

        val loaded = when (drama.providerId) {
            PROVIDER_BAOFENG -> fetchMacCmsEpisodes(PROVIDER_BAOFENG, BAOFENG_CMS_URL, drama.sourceId)
            PROVIDER_LIANGZI -> fetchMacCmsEpisodes(PROVIDER_LIANGZI, LIANGZI_CMS_URL, drama.sourceId)
            PROVIDER_FEIFAN -> fetchMacCmsEpisodes(PROVIDER_FEIFAN, FEIFAN_CMS_URL, drama.sourceId)
            PROVIDER_ZY360 -> fetchMacCmsEpisodes(PROVIDER_ZY360, ZY360_CMS_URL, drama.sourceId)
            PROVIDER_YAGUO -> fetchYaguoEpisodes(drama.sourceId)
            PROVIDER_HEGUO -> fetchHeguoEpisodes(drama.sourceId)
            PROVIDER_MAOGUO -> fetchMaoguoEpisodes(drama.sourceId)
            PROVIDER_XINGGUO -> fetchXingguoEpisodes(drama.sourceId)
            PROVIDER_HONGGUO -> fetchHongguoEpisodes(drama)
            PROVIDER_IKANBOT -> fetchIkanbotEpisodes(drama.sourceId)
            else -> emptyList()
        }
        if (loaded.isNotEmpty()) {
            episodeListCache[drama.id] = loaded
        }
        loaded
    }

    /**
     * 将分集解析为可直接送入 ExoPlayer 的最终视频流 URL：
     * - 对 MacCMS (.m3u8) / 芽果 (.mp4) / 猫果 (.mp4) / 星果 (.mp4) 零延迟直接返回；
     * - 对河果 (heguo://) 动态提取章节页 720p MP4 直链；
     * - 对红果 (hongguo://) 优先请求官方流，若遇 DRM/地域限制则并发跨 7 大直连源同名精准匹配衔接播放。
     */
    suspend fun resolvePlayableEpisode(
        drama: DramaItem,
        episode: DramaEpisode
    ): DramaEpisode = withContext(threadPoolManager.probeIoDispatcher) {
        val raw = episode.playTokenOrUrl
        if (raw.startsWith(HEGUO_LAZY_PREFIX)) {
            val pageUrl = raw.removePrefix(HEGUO_LAZY_PREFIX)
            val mp4 = resolveHeguoEpisodeStream(pageUrl)
                ?: throw IllegalStateException("河果该集视频流解析失败，请重试或切换其他源")
            return@withContext episode.copy(
                playTokenOrUrl = mp4,
                referer = pageUrl,
                userAgent = MOBILE_UA
            )
        }

        if (!raw.startsWith(HONGGUO_LAZY_PREFIX)) {
            return@withContext episode
        }

        val vid = raw.removePrefix(HONGGUO_LAZY_PREFIX).substringBefore('|')

        // 1. 尝试红果移动端 multi_video_model/v1/ 直连
        resolveHongguoDirectStream(vid)?.let { resolved ->
            return@withContext episode.copy(
                playTokenOrUrl = resolved.first,
                referer = "https://novel.snssdk.com/",
                userAgent = "com.phoenix.read/68132 (Linux; U; Android 13; zh_CN; Pixel 7; Build/TD1A.220804.031; Cronet/TTNetVersion:069b7522)"
            )
        }

        // 2. 并发跨 7 大无加密直连源检索同名剧集对应集数无缝衔接
        val cleanTitle = drama.title
            .replace(Regex("""[《》【】\[\]()（）:：·\s]+"""), "")
            .take(10)
        if (cleanTitle.length >= 2) {
            val crossCandidates = coroutineScope {
                listOf(
                    async { runCatching { searchYaguo(cleanTitle) }.getOrDefault(emptyList()) },
                    async { runCatching { searchHeguo(cleanTitle) }.getOrDefault(emptyList()) },
                    async { runCatching { searchMaoguo(cleanTitle) }.getOrDefault(emptyList()) },
                    async { runCatching { searchMacCms(PROVIDER_BAOFENG, BAOFENG_CMS_URL, BAOFENG_GREEN_TYPES, cleanTitle) }.getOrDefault(emptyList()) },
                    async { runCatching { searchMacCms(PROVIDER_LIANGZI, LIANGZI_CMS_URL, LIANGZI_GREEN_TYPES, cleanTitle) }.getOrDefault(emptyList()) },
                    async { runCatching { searchMacCms(PROVIDER_FEIFAN, FEIFAN_CMS_URL, FEIFAN_GREEN_TYPES, cleanTitle) }.getOrDefault(emptyList()) },
                    async { runCatching { searchMacCms(PROVIDER_ZY360, ZY360_CMS_URL, ZY360_GREEN_TYPES, cleanTitle) }.getOrDefault(emptyList()) }
                ).awaitAll().flatten()
            }
            val keyPrefix = cleanTitle.take(4)
            val bestMatch = crossCandidates.firstOrNull { cand ->
                cand.title.contains(keyPrefix) || cleanTitle.contains(cand.title.take(4))
            }
            if (bestMatch != null) {
                val eps = runCatching { loadEpisodes(bestMatch) }.getOrDefault(emptyList())
                val targetEp = eps.firstOrNull { it.index == episode.index }
                    ?: eps.getOrNull((episode.index - 1).coerceAtLeast(0))
                    ?: eps.firstOrNull()
                if (targetEp != null) {
                    return@withContext resolvePlayableEpisode(bestMatch, targetEp)
                }
            }
        }

        throw IllegalStateException("该红果剧集启用了版权 DRM 保护，建议切至「暴风/量子/芽果/河果」源秒播")
    }

    /* ==================== 影视仓 (TVBox) 原生直连配置与 MacCMS 本机网关构建 ==================== */

    /**
     * 方案 A：生成零依赖、免 JAR 插件、永久独立可用的「影视仓原生漫剧/短剧直连单仓 JSON」
     * 原理：采用全部影视仓/TVBox/OK影视 100% 原生支持的 MacCMS JSON API (type: 1) + 绿色分类白名单，
     * 即使彻底关闭本助手，保存至手机/电视依然可永久直连搜看 7 万+ 部 AI漫剧、爽文短剧与国漫！
     */
    fun buildStandaloneTvBoxSingleRepoJson(liveTxtUrl: String = ""): String {
        val sites = buildJsonArray {
            add(
                buildJsonObject {
                    put("key", "ysc_direct_baofeng_manju")
                    put("name", "🎬 暴风｜AI漫剧·短剧直连")
                    put("type", 1)
                    put("api", BAOFENG_CMS_URL)
                    put("searchable", 1)
                    put("quickSearch", 1)
                    put("filterable", 1)
                    put("categories", buildJsonArray {
                        add(JsonPrimitive("AI漫剧"))
                        add(JsonPrimitive("短剧大全"))
                        add(JsonPrimitive("反转爽文"))
                        add(JsonPrimitive("国产动漫"))
                        add(JsonPrimitive("日韩动漫"))
                    })
                }
            )
            add(
                buildJsonObject {
                    put("key", "ysc_direct_liangzi_manju")
                    put("name", "⚡ 量子｜AI漫剧·短剧直连")
                    put("type", 1)
                    put("api", LIANGZI_CMS_URL)
                    put("playUrl", "")
                    put("searchable", 1)
                    put("quickSearch", 1)
                    put("filterable", 1)
                    put("categories", buildJsonArray {
                        add(JsonPrimitive("AI漫剧"))
                        add(JsonPrimitive("短剧"))
                        add(JsonPrimitive("国产动漫"))
                        add(JsonPrimitive("日韩动漫"))
                    })
                }
            )
            add(
                buildJsonObject {
                    put("key", "ysc_direct_feifan_duanju")
                    put("name", "🔥 非凡｜分集短剧·国漫直连")
                    put("type", 1)
                    put("api", FEIFAN_CMS_URL)
                    put("playUrl", "")
                    put("searchable", 1)
                    put("quickSearch", 1)
                    put("filterable", 1)
                    put("categories", buildJsonArray {
                        add(JsonPrimitive("短剧"))
                        add(JsonPrimitive("国产动漫"))
                        add(JsonPrimitive("日韩动漫"))
                    })
                }
            )
            add(
                buildJsonObject {
                    put("key", "ysc_direct_360_duanju")
                    put("name", "💎 360｜爽文漫剧·国漫直连")
                    put("type", 1)
                    put("api", ZY360_CMS_URL)
                    put("searchable", 1)
                    put("quickSearch", 1)
                    put("filterable", 1)
                    put("categories", buildJsonArray {
                        add(JsonPrimitive("爽文短剧"))
                        add(JsonPrimitive("国产动漫"))
                        add(JsonPrimitive("日韩动漫"))
                    })
                }
            )
        }

        val root = buildJsonObject {
            put("spider", "")
            put("wallpaper", "https://picsum.photos/1280/720/?blur=2")
            put("sites", sites)
            if (liveTxtUrl.isNotBlank()) {
                put(
                    "lives",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("name", "📺 助手优选防试音直播")
                                put("type", 0)
                                put("url", liveTxtUrl)
                                put("epg", "https://epg.112114.xyz/?ch={name}&date={date}")
                            }
                        )
                    }
                )
            }
        }
        return json.encodeToString(JsonObject.serializer(), root)
    }

    /**
     * 方案 B：生成挂载于本机 127.0.0.1:9898 或局域网 IP:9898 的「全果系+AI漫剧+优选直播 超级直连单仓」(/ysc_direct.json)
     * 把原本需要专有协议签名的「芽果、河果、猫果、星果」实时转换为影视仓原生可读的 MacCMS JSON (type: 1) 接口！
     */
    fun buildGatewayTvBoxSingleRepoJson(baseOrigin: String): String {
        val cleanBase = baseOrigin.trimEnd('/')
        val sites = buildJsonArray {
            add(
                buildJsonObject {
                    put("key", "ysc_gw_baofeng")
                    put("name", "🎬 暴风｜AI漫剧·短剧(免插件直连)")
                    put("type", 1)
                    put("api", BAOFENG_CMS_URL)
                    put("searchable", 1)
                    put("quickSearch", 1)
                    put("categories", buildJsonArray {
                        add(JsonPrimitive("AI漫剧"))
                        add(JsonPrimitive("短剧大全"))
                        add(JsonPrimitive("反转爽文"))
                        add(JsonPrimitive("国产动漫"))
                    })
                }
            )
            add(
                buildJsonObject {
                    put("key", "ysc_gw_yaguo")
                    put("name", "🌱 芽果｜星芽热播短剧(助手实时网关)")
                    put("type", 1)
                    put("api", "$cleanBase/api/cms/$PROVIDER_YAGUO")
                    put("searchable", 1)
                    put("quickSearch", 1)
                }
            )
            add(
                buildJsonObject {
                    put("key", "ysc_gw_heguo")
                    put("name", "🌊 河果｜河马720P短剧(助手实时网关)")
                    put("type", 1)
                    put("api", "$cleanBase/api/cms/$PROVIDER_HEGUO")
                    put("searchable", 1)
                    put("quickSearch", 1)
                }
            )
            add(
                buildJsonObject {
                    put("key", "ysc_gw_maoguo")
                    put("name", "🐱 猫果｜七猫精品短剧(助手实时网关)")
                    put("type", 1)
                    put("api", "$cleanBase/api/cms/$PROVIDER_MAOGUO")
                    put("searchable", 1)
                    put("quickSearch", 1)
                }
            )
            add(
                buildJsonObject {
                    put("key", "ysc_gw_liangzi")
                    put("name", "⚡ 量子｜AI漫剧·短剧(免插件直连)")
                    put("type", 1)
                    put("api", LIANGZI_CMS_URL)
                    put("searchable", 1)
                    put("quickSearch", 1)
                    put("categories", buildJsonArray {
                        add(JsonPrimitive("AI漫剧"))
                        add(JsonPrimitive("短剧"))
                        add(JsonPrimitive("国产动漫"))
                    })
                }
            )
            add(
                buildJsonObject {
                    put("key", "ysc_gw_feifan")
                    put("name", "🔥 非凡｜独立分集短剧(免插件直连)")
                    put("type", 1)
                    put("api", FEIFAN_CMS_URL)
                    put("searchable", 1)
                    put("quickSearch", 1)
                    put("categories", buildJsonArray {
                        add(JsonPrimitive("短剧"))
                        add(JsonPrimitive("国产动漫"))
                    })
                }
            )
            add(
                buildJsonObject {
                    put("key", "ysc_gw_360")
                    put("name", "💎 360｜爽文AI漫剧(免插件直连)")
                    put("type", 1)
                    put("api", ZY360_CMS_URL)
                    put("searchable", 1)
                    put("quickSearch", 1)
                    put("categories", buildJsonArray {
                        add(JsonPrimitive("爽文短剧"))
                        add(JsonPrimitive("国产动漫"))
                    })
                }
            )
            add(
                buildJsonObject {
                    put("key", "ysc_gw_xingguo")
                    put("name", "⭐ 星果｜多读精选短剧(助手实时网关)")
                    put("type", 1)
                    put("api", "$cleanBase/api/cms/$PROVIDER_XINGGUO")
                    put("searchable", 1)
                    put("quickSearch", 1)
                }
            )
            add(
                buildJsonObject {
                    put("key", "ysc_gw_ikanbot")
                    put("name", "🤖 爱看机器人｜真果鉴绿色影视(助手网关)")
                    put("type", 1)
                    put("api", "$cleanBase/api/cms/$PROVIDER_IKANBOT")
                    put("searchable", 1)
                    put("quickSearch", 1)
                }
            )
        }

        val payload = buildJsonObject {
            put("spider", "")
            put("sites", sites)
            put(
                "lives",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("name", "📺 助手实测防试音直播源")
                            put("type", 0)
                            put("url", "$cleanBase/live.txt")
                            put("epg", "https://epg.112114.xyz/?ch={name}&date={date}")
                        }
                    )
                }
            )
        }
        return json.encodeToString(JsonObject.serializer(), payload)
    }

    /**
     * 处理来自影视仓 / TVBox 的标准 MacCMS V10 JSON 请求 (/api/cms/{provider}?ac=...&pg=...&wd=...&ids=...)
     */
    suspend fun serveMacCmsGatewayJson(
        providerId: String,
        queryParams: Map<String, String>,
        baseOrigin: String
    ): String {
        val cleanBase = baseOrigin.trimEnd('/')
        val ac = queryParams["ac"].orEmpty().lowercase(Locale.ROOT)
        val wd = queryParams["wd"].orEmpty().trim()
        val pg = queryParams["pg"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val idsRaw = queryParams["ids"].orEmpty().trim()
        val typeId = queryParams["t"].orEmpty().trim()

        // 1. 详情/播放列表查询 (?ac=detail&ids=... 或 ?ac=videolist&ids=...)
        if (idsRaw.isNotEmpty()) {
            val idList = idsRaw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val detailJsonList = buildJsonArray {
                for (rawId in idList) {
                    val sourceId = rawId.substringAfter(':')
                    val fullId = "$providerId:$sourceId"
                    val cachedDrama = dramaMetaCache[fullId] ?: DramaItem(
                        id = fullId,
                        providerId = providerId,
                        providerName = providerDisplayName(providerId),
                        sourceId = sourceId,
                        title = "短剧 $sourceId",
                        category = "热播短剧"
                    )
                    val eps = runCatching { loadEpisodes(cachedDrama) }.getOrDefault(emptyList())
                    val playUrlJoined = eps.joinToString("#") { ep ->
                        val streamUrl = if (ep.playTokenOrUrl.startsWith("http://", ignoreCase = true) ||
                            ep.playTokenOrUrl.startsWith("https://", ignoreCase = true)
                        ) {
                            ep.playTokenOrUrl
                        } else {
                            "$cleanBase/api/play/$providerId/${URLEncoder.encode(sourceId, "UTF-8")}/${ep.index}"
                        }
                        val cleanTitle = ep.title.replace("#", " ").replace("$", " ")
                        "$cleanTitle$$streamUrl"
                    }
                    add(
                        buildJsonObject {
                            put("vod_id", sourceId)
                            put("vod_name", cachedDrama.title)
                            put("vod_pic", cachedDrama.coverUrl)
                            put("type_name", cachedDrama.category)
                            put("vod_remarks", cachedDrama.remark.ifBlank { "共${eps.size}集" })
                            put("vod_content", cachedDrama.intro.ifBlank { "${cachedDrama.providerName} · 高清全集自动连播" })
                            put("vod_play_from", "${providerDisplayName(providerId)}直连")
                            put("vod_play_url", playUrlJoined)
                        }
                    )
                }
            }
            val resp = buildJsonObject {
                put("code", 1)
                put("msg", "数据列表")
                put("page", 1)
                put("pagecount", 1)
                put("limit", "20")
                put("total", detailJsonList.size)
                put("list", detailJsonList)
            }
            return compactJson.encodeToString(JsonObject.serializer(), resp)
        }

        // 2. 目录或搜索查询
        val dramas = runCatching {
            when {
                wd.isNotEmpty() -> when (providerId) {
                    PROVIDER_YAGUO -> searchYaguo(wd)
                    PROVIDER_HEGUO -> searchHeguo(wd)
                    PROVIDER_MAOGUO -> searchMaoguo(wd)
                    PROVIDER_XINGGUO -> searchXingguo(wd)
                    PROVIDER_IKANBOT -> searchIkanbot(wd)
                    else -> searchDramas(wd, providerId)
                }
                typeId == "2" && providerId == PROVIDER_YAGUO -> searchYaguo("漫").ifEmpty { fetchYaguoCatalog(pg) }
                else -> when (providerId) {
                    PROVIDER_YAGUO -> fetchYaguoCatalog(pg)
                    PROVIDER_HEGUO -> fetchHeguoCatalog(pg)
                    PROVIDER_MAOGUO -> fetchMaoguoCatalog(pg)
                    PROVIDER_XINGGUO -> fetchXingguoCatalog()
                    PROVIDER_IKANBOT -> fetchIkanbotCatalog("tv-热门", pg)
                    else -> browseDramas(CATEGORY_HOT, providerId)
                }
            }
        }.getOrDefault(emptyList())
        cacheDramas(dramas)

        val classArr = buildJsonArray {
            add(buildJsonObject { put("type_id", 1); put("type_name", "热播短剧") })
            add(buildJsonObject { put("type_id", 2); put("type_name", "漫剧精选") })
        }

        val listArr = buildJsonArray {
            for (d in dramas) {
                add(
                    buildJsonObject {
                        put("vod_id", d.sourceId)
                        put("vod_name", d.title)
                        put("vod_pic", d.coverUrl)
                        put("type_id", 1)
                        put("type_name", d.category)
                        put("vod_remarks", d.remark)
                        if (ac == "videolist") {
                            put("vod_play_from", "${providerDisplayName(providerId)}直连")
                            put("vod_play_url", "点击选集$$cleanBase/api/play/$providerId/${URLEncoder.encode(d.sourceId, "UTF-8")}/1")
                        }
                    }
                )
            }
        }

        val root = buildJsonObject {
            put("code", 1)
            put("msg", "数据列表")
            put("page", pg)
            put("pagecount", 20)
            put("limit", "24")
            put("total", (dramas.size * 10).coerceAtLeast(dramas.size))
            put("class", classArr)
            put("list", listArr)
        }
        return compactJson.encodeToString(JsonObject.serializer(), root)
    }

    /**
     * 为影视仓网关 /api/play/{provider}/{sourceId}/{epIndex} 动态解析 302 跳转真实视频流地址
     */
    suspend fun resolveGatewayRedirectUrl(
        providerId: String,
        sourceId: String,
        episodeIndex: Int
    ): String? {
        val fullId = "$providerId:$sourceId"
        val drama = dramaMetaCache[fullId] ?: DramaItem(
            id = fullId,
            providerId = providerId,
            providerName = providerDisplayName(providerId),
            sourceId = sourceId,
            title = sourceId
        )
        val eps = runCatching { loadEpisodes(drama) }.getOrDefault(emptyList())
        val ep = eps.firstOrNull { it.index == episodeIndex }
            ?: eps.getOrNull((episodeIndex - 1).coerceAtLeast(0))
            ?: eps.firstOrNull()
            ?: return null
        val resolved = runCatching { resolvePlayableEpisode(drama, ep) }.getOrNull() ?: return null
        return resolved.playTokenOrUrl.takeIf { it.startsWith("http", ignoreCase = true) }
    }

    private fun providerDisplayName(providerId: String): String = when (providerId) {
        PROVIDER_BAOFENG -> "暴风漫短剧"
        PROVIDER_LIANGZI -> "量子漫短剧"
        PROVIDER_YAGUO -> "芽果短剧"
        PROVIDER_HEGUO -> "河果剧场"
        PROVIDER_MAOGUO -> "猫果短剧"
        PROVIDER_FEIFAN -> "非凡短剧"
        PROVIDER_ZY360 -> "360漫短剧"
        PROVIDER_XINGGUO -> "星果短剧"
        PROVIDER_HONGGUO -> "红果漫剧"
        PROVIDER_IKANBOT -> "爱看机器人"
        else -> "短剧"
    }

    /**
     * 导出已测速可用的短剧/漫剧接口仓为 TVBox 多仓 JSON（首条自动内置免插件直连单仓提示或在线精品仓）
     */
    fun buildTvBoxExportJson(repos: List<DramaExportRepoItem>, gatewayUrl: String = ""): String {
        val okList = repos.filter { it.available }
        val payload = buildJsonObject {
            put(
                "urls",
                buildJsonArray {
                    if (gatewayUrl.isNotBlank()) {
                        add(
                            buildJsonObject {
                                put("url", gatewayUrl)
                                put("name", "🚀 助手漫剧短剧全聚合直连仓")
                            }
                        )
                    }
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

    /* ==================== 0. 标准绿色 MacCMS V10 (暴风 / 量子 / 非凡 / 360) 漫剧与短剧实现 ==================== */

    private suspend fun fetchMacCmsCatalog(
        providerId: String,
        cmsBaseUrl: String,
        typeId: Int,
        page: Int = 1
    ): List<DramaItem> {
        val url = "${cmsBaseUrl}?ac=videolist&t=$typeId&pg=$page"
        val resp = httpClient.fetch(
            rawUrl = url,
            connectTimeoutMs = 4500L,
            readTimeoutMs = 6000L,
            headers = mapOf("User-Agent" to MOBILE_UA)
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = runCatching {
            compactJson.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return emptyList()
        return parseMacCmsList(providerId, root.arr("list").orEmpty(), allowedTypes = null)
    }

    private suspend fun searchMacCms(
        providerId: String,
        cmsBaseUrl: String,
        allowedTypes: Set<Int>,
        keyword: String
    ): List<DramaItem> {
        val encoded = URLEncoder.encode(keyword, "UTF-8")
        val url = "${cmsBaseUrl}?ac=videolist&wd=$encoded&pg=1"
        val resp = httpClient.fetch(
            rawUrl = url,
            connectTimeoutMs = 4500L,
            readTimeoutMs = 6000L,
            headers = mapOf("User-Agent" to MOBILE_UA)
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = runCatching {
            compactJson.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return emptyList()
        return parseMacCmsList(providerId, root.arr("list").orEmpty(), allowedTypes = allowedTypes)
    }

    private suspend fun fetchMacCmsEpisodes(
        providerId: String,
        cmsBaseUrl: String,
        sourceId: String
    ): List<DramaEpisode> {
        episodeListCache["$providerId:$sourceId"]?.takeIf { it.isNotEmpty() }?.let { return it }
        val url = "${cmsBaseUrl}?ac=videolist&ids=${URLEncoder.encode(sourceId, "UTF-8")}"
        val resp = httpClient.fetch(
            rawUrl = url,
            connectTimeoutMs = 4500L,
            readTimeoutMs = 6000L,
            headers = mapOf("User-Agent" to MOBILE_UA)
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = runCatching {
            compactJson.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return emptyList()
        val node = root.arr("list")?.firstOrNull() as? JsonObject ?: return emptyList()
        val eps = parseMacCmsEpisodes(
            vodPlayFrom = node.str("vod_play_from"),
            vodPlayUrl = node.str("vod_play_url")
        )
        if (eps.isNotEmpty()) {
            episodeListCache["$providerId:$sourceId"] = eps
        }
        return eps
    }

    private fun parseMacCmsList(
        providerId: String,
        rows: List<JsonElement>,
        allowedTypes: Set<Int>?
    ): List<DramaItem> {
        val out = ArrayList<DramaItem>(rows.size)
        val provLabel = providerDisplayName(providerId)
        for (el in rows) {
            val node = el as? JsonObject ?: continue
            val tid = node.num("type_id")
            if (allowedTypes != null && tid !in allowedTypes) continue
            val sid = node.str("vod_id")
            val title = node.str("vod_name").trim()
            val catName = node.str("type_name").ifBlank { "漫剧/短剧" }
            if (sid.isBlank() || !isGreenItem(title, catName)) continue

            val eps = parseMacCmsEpisodes(node.str("vod_play_from"), node.str("vod_play_url"))
            if (eps.isNotEmpty()) {
                episodeListCache["$providerId:$sid"] = eps
            }
            val cover = node.str("vod_pic")
            val remarks = node.str("vod_remarks").ifBlank {
                if (eps.size > 1) "共${eps.size}集" else "全集直连"
            }
            val intro = node.str("vod_content", "vod_blurb")
                .replace(Regex("""<[^>]+>"""), "")
                .trim()

            out.add(
                DramaItem(
                    id = "$providerId:$sid",
                    providerId = providerId,
                    providerName = provLabel,
                    sourceId = sid,
                    title = title,
                    coverUrl = cover,
                    category = catName,
                    episodeCount = eps.size.coerceAtLeast(1),
                    remark = remarks,
                    intro = intro
                )
            )
        }
        return out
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

    /* ==================== 2. 河果 (河马剧场 kuaikaw.cn，源自 guoapp) 实现 ==================== */

    private suspend fun fetchHeguoCatalog(page: Int = 1): List<DramaItem> {
        val url = if (page <= 1) "$HEGUO_BASE_URL/" else "$HEGUO_BASE_URL/browse/0/$page"
        val resp = httpClient.fetch(
            rawUrl = url,
            headers = mapOf(
                "User-Agent" to MOBILE_UA,
                "Referer" to "$HEGUO_BASE_URL/"
            )
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val html = String(resp.bodyBytes, StandardCharsets.UTF_8)
        val pageProps = extractNextDataPageProps(html) ?: return emptyList()
        val out = ArrayList<DramaItem>()
        val seen = HashSet<String>()
        collectHeguoBooksRecursive(pageProps, out, seen)
        return out
    }

    private suspend fun searchHeguo(keyword: String): List<DramaItem> {
        val body = buildJsonObject {
            put("sourceType", 1)
            put("keyword", keyword)
            put("index", 1)
        }
        val resp = httpClient.fetch(
            rawUrl = "$HEGUO_BASE_URL/seo/video/6007",
            headers = mapOf(
                "User-Agent" to MOBILE_UA,
                "Referer" to "$HEGUO_BASE_URL/",
                "pname" to "www.kuaikaw.cn"
            ),
            method = "POST",
            postBodyBytes = compactJson.encodeToString(JsonObject.serializer(), body).toByteArray(StandardCharsets.UTF_8)
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = runCatching {
            compactJson.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return emptyList()
        val out = ArrayList<DramaItem>()
        val seen = HashSet<String>()
        collectHeguoBooksRecursive(root, out, seen)
        return out
    }

    private fun collectHeguoBooksRecursive(
        el: JsonElement,
        out: MutableList<DramaItem>,
        seen: MutableSet<String>
    ) {
        when (el) {
            is JsonObject -> {
                val bid = el.str("bookId", "book_id")
                val name = el.str("bookName", "title", "book_name")
                if (bid.isNotBlank() && name.isNotBlank() && isGreenItem(name, "") && seen.add(bid)) {
                    val cover = el.str("coverWap", "cover", "bookPic", "thumbUrl")
                    val total = el.num("totalChapterNum", "chapterCount", "episodeCount", "lastChapterNum")
                    val status = el.str("statusDesc", "writeStatus")
                    val intro = el.str("introduction", "desc", "bookDesc")
                    out.add(
                        DramaItem(
                            id = "$PROVIDER_HEGUO:$bid",
                            providerId = PROVIDER_HEGUO,
                            providerName = "河果剧场",
                            sourceId = bid,
                            title = name,
                            coverUrl = cover,
                            category = "河马短剧",
                            episodeCount = total,
                            remark = when {
                                total > 0 -> "共${total}集"
                                status.isNotBlank() -> status
                                else -> "720P直连"
                            },
                            intro = intro
                        )
                    )
                }
                for ((_, child) in el) {
                    collectHeguoBooksRecursive(child, out, seen)
                }
            }
            is JsonArray -> {
                for (child in el) collectHeguoBooksRecursive(child, out, seen)
            }
            else -> Unit
        }
    }

    private suspend fun fetchHeguoEpisodes(sourceId: String): List<DramaEpisode> {
        val dramaUrl = "$HEGUO_BASE_URL/drama/${URLEncoder.encode(sourceId, "UTF-8")}"
        val resp = httpClient.fetch(
            rawUrl = dramaUrl,
            headers = mapOf(
                "User-Agent" to MOBILE_UA,
                "Referer" to "$HEGUO_BASE_URL/"
            )
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val html = String(resp.bodyBytes, StandardCharsets.UTF_8)
        val pageProps = extractNextDataPageProps(html) ?: return emptyList()

        // 预先提取详情页内已内联的章节直链 MP4（前 15 集通常直接包含在详情页 HTML 中，实现 0 延迟起播）
        val inlineMp4s = DIRECT_MEDIA_URL_REGEX.findAll(html.replace("\\/", "/"))
            .map { it.value }
            .distinct()
            .toList()

        val chapters = pageProps.arr("chapterList").orEmpty()
        val episodes = ArrayList<DramaEpisode>(chapters.size)
        for ((idx, el) in chapters.withIndex()) {
            val ch = el as? JsonObject ?: continue
            val cid = ch.str("chapterId", "chapter_id", "id")
            if (cid.isBlank()) continue
            val num = ch.num("chapterNum", "sort", "index").let { if (it > 0) it else idx + 1 }
            val matchedInline = inlineMp4s.firstOrNull { it.contains("/${cid}_") || it.contains("/$cid.") }
            val epPageUrl = "$HEGUO_BASE_URL/episode/$sourceId/$cid"
            episodes.add(
                DramaEpisode(
                    index = num,
                    title = "第${num}集",
                    playTokenOrUrl = matchedInline ?: "$HEGUO_LAZY_PREFIX$epPageUrl",
                    referer = "$HEGUO_BASE_URL/",
                    userAgent = MOBILE_UA
                )
            )
        }
        return episodes.sortedBy { it.index }
    }

    private suspend fun resolveHeguoEpisodeStream(episodePageUrl: String): String? {
        val cid = episodePageUrl.trimEnd('/').substringAfterLast('/')
        val resp = httpClient.fetch(
            rawUrl = episodePageUrl,
            headers = mapOf(
                "User-Agent" to MOBILE_UA,
                "Referer" to "$HEGUO_BASE_URL/"
            )
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return null
        val html = String(resp.bodyBytes, StandardCharsets.UTF_8)

        extractNextDataPageProps(html)?.let { props ->
            val videoVo = props.obj("chapterInfo")?.obj("chapterVideoVo")
            if (videoVo != null) {
                val direct = videoVo.str("mp4", "mp4720p", "vodMp4Url")
                if (direct.startsWith("http", ignoreCase = true)) return direct
            }
        }

        val allMedia = DIRECT_MEDIA_URL_REGEX.findAll(html.replace("\\/", "/"))
            .map { it.value }
            .distinct()
            .toList()
        return allMedia.firstOrNull { cid.isNotBlank() && (it.contains("/${cid}_") || it.contains("/$cid.")) }
            ?: allMedia.firstOrNull()
    }

    private fun extractNextDataPageProps(html: String): JsonObject? {
        val rawJson = NEXT_DATA_REGEX.find(html)?.groupValues?.getOrNull(1) ?: return null
        val root = runCatching { compactJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        return root.obj("props")?.obj("pageProps") ?: root
    }

    /* ==================== 3. 猫果 (七猫短剧) 实现 ==================== */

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

    /* ==================== 4. 红果漫剧 / 真人剧 / AI漫剧 (对齐 2026 recommendList 结构) ==================== */

    private suspend fun fetchHongguoCategory(category: String, page: Int = 1): List<DramaItem> {
        val slug = when (category) {
            CATEGORY_MANJU -> "comic-drama"
            CATEGORY_AI -> "ai-drama"
            CATEGORY_DONGMAN -> "comic"
            else -> "real-drama"
        }
        val resp = httpClient.fetch(
            rawUrl = "$HONGGUO_WEB_URL/category/$slug?page=$page",
            headers = mapOf(
                "User-Agent" to MOBILE_UA,
                "Referer" to "$HONGGUO_WEB_URL/",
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
            val listArr = pageObj.arr("recommendList")
                ?: pageObj.arr("seriesList")
                ?: pageObj.obj("categoryData")?.arr("seriesList")
                ?: pageObj.arr("list")
                ?: continue
            for (itemEl in listArr) {
                val rawNode = itemEl as? JsonObject ?: continue
                val node = rawNode.obj("video_data") ?: rawNode
                val sid = node.str("series_id_str", "series_id", "seriesId", "book_id", "id")
                    .ifBlank { rawNode.str("series_id_str", "series_id", "id") }
                val title = node.str("series_title", "series_name", "title", "book_name", "name")
                    .ifBlank { rawNode.str("series_name", "name", "title") }
                if (sid.isBlank() || !isGreenItem(title, category)) continue
                val cover = node.str("series_cover", "cover", "thumb_url", "cover_url")
                    .ifBlank { rawNode.str("series_cover", "cover") }
                val epCnt = node.num("episode_cnt", "total_episode", "serial_count")
                val intro = node.str("series_intro", "video_desc", "abstract", "intro", "desc")
                    .ifBlank { rawNode.str("series_intro", "intro") }
                val tagLabel = when (slug) {
                    "comic-drama" -> "漫剧"
                    "ai-drama" -> "AI漫剧"
                    "comic" -> "动漫"
                    else -> "真人短剧"
                }

                // 若目录项已携带 vid_list（字符串数组），顺带预热分集缓存
                val inlineVids = rawNode.arr("vid_list") ?: node.arr("vid_list")
                if (inlineVids != null && inlineVids.isNotEmpty()) {
                    val prebuilt = ArrayList<DramaEpisode>(inlineVids.size)
                    for ((idx, vEl) in inlineVids.withIndex()) {
                        val vid = (vEl as? JsonPrimitive)?.content?.trim()
                            ?: (vEl as? JsonObject)?.str("vid", "video_id", "id")
                            ?: ""
                        if (vid.isNotBlank() && vid != "null") {
                            prebuilt.add(
                                DramaEpisode(
                                    index = idx + 1,
                                    title = "第${idx + 1}集",
                                    playTokenOrUrl = "$HONGGUO_LAZY_PREFIX$vid|$sid"
                                )
                            )
                        }
                    }
                    if (prebuilt.isNotEmpty()) {
                        episodeListCache["$PROVIDER_HONGGUO:$sid"] = prebuilt
                    }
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
                "User-Agent" to MOBILE_UA,
                "Referer" to "$HONGGUO_WEB_URL/"
            )
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val root = runCatching {
            compactJson.parseToJsonElement(String(resp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return emptyList()
        val list = root.arr("searchList") ?: root.obj("data")?.arr("searchList") ?: return emptyList()

        val out = ArrayList<DramaItem>()
        for (el in list) {
            val node = el as? JsonObject ?: continue
            val videoData = node.obj("video_data") ?: node
            val sid = videoData.str("series_id_str", "series_id", "book_id", "id").ifBlank { node.str("id") }
            val title = node.str("name", "title").ifBlank { videoData.str("series_name", "series_title", "book_name") }
                .replace("<em>", "")
                .replace("</em>", "")
            if (sid.isBlank() || !isGreenItem(title, "")) continue
            val cover = node.str("cover", "thumb_url").ifBlank { videoData.str("series_cover", "cover", "thumb_url") }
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
                    intro = videoData.str("series_intro", "abstract", "intro")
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
                "User-Agent" to MOBILE_UA,
                "Referer" to "$HONGGUO_WEB_URL/"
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
                val vid: String
                val epNum: Int
                when (vEl) {
                    is JsonPrimitive -> {
                        vid = vEl.content.trim()
                        epNum = idx + 1
                    }
                    is JsonObject -> {
                        vid = vEl.str("vid", "video_id", "item_id", "id")
                        epNum = vEl.num("index", "seq", "order").let { if (it > 0) it else idx + 1 }
                    }
                    else -> continue
                }
                if (vid.isBlank() || vid == "null") continue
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

    /* ==================== 5. 星果 (星星短剧) 实现 ==================== */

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

    /* ==================== V5.0 新增：真果鉴 0.2.171 逆向移植「爱看机器人」(ikanbot) 绿色多线路引擎 ==================== */

    private val ikanbotCardRegex = Regex(
        """<a[^>]+href=["']/play/(\d{4,12})["'][^>]*>([\s\S]{0,900}?)</a>""",
        RegexOption.IGNORE_CASE
    )
    private val ikanbotSearchBlockRegex = Regex(
        """<div[^>]+class=["'][^"']*media[^"']*["'][^>]*>([\s\S]{0,1600}?)</div>\s*</div>""",
        RegexOption.IGNORE_CASE
    )
    private val ikanbotImgAltRegex = Regex("""alt=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val ikanbotDataSrcRegex = Regex("""(?:data-src|src)=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val ikanbotTitleTextRegex = Regex("""class=["'][^"']*title-text[^"']*["'][^>]*>([^<]+)<""", RegexOption.IGNORE_CASE)
    private val ikanbotPTagRegex = Regex("""<p[^>]*>([^<]+)</p>""", RegexOption.IGNORE_CASE)
    private val ikanbotETokenRegex = Regex("""id=["']e_token["'][^>]*value=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val ikanbotMTypeRegex = Regex("""id=["']mtype["'][^>]*value=["']([12])["']""", RegexOption.IGNORE_CASE)

    private suspend fun fetchIkanbotCatalog(tag: String = "movie-热门", page: Int = 1): List<DramaItem> {
        val parts = tag.split('-', limit = 2)
        val prefix = parts.getOrNull(0).orEmpty().ifBlank { "movie" }
        val encodedLabel = URLEncoder.encode(parts.getOrNull(1).orEmpty().ifBlank { "热门" }, "UTF-8")
        val path = if (page > 1) {
            "/hot/index-$prefix-$encodedLabel-p-$page.html"
        } else {
            "/hot/index-$prefix-$encodedLabel.html"
        }
        val resp = httpClient.fetch(
            rawUrl = "$IKANBOT_BASE_URL$path",
            connectTimeoutMs = 5000L,
            readTimeoutMs = 6500L,
            headers = mapOf(
                "User-Agent" to DESKTOP_CHROME_UA,
                "Referer" to "$IKANBOT_BASE_URL/"
            )
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val html = String(resp.bodyBytes, StandardCharsets.UTF_8)
        return parseIkanbotHtmlItems(html, if (prefix == "movie") "电影热剧" else "热播剧集", isSearch = false)
    }

    private suspend fun searchIkanbot(keyword: String): List<DramaItem> {
        val encoded = URLEncoder.encode(keyword.trim(), "UTF-8")
        val resp = httpClient.fetch(
            rawUrl = "$IKANBOT_BASE_URL/search?q=$encoded",
            connectTimeoutMs = 5000L,
            readTimeoutMs = 6500L,
            headers = mapOf(
                "User-Agent" to DESKTOP_CHROME_UA,
                "Referer" to "$IKANBOT_BASE_URL/"
            )
        )
        if (!resp.ok || resp.bodyBytes.isEmpty()) return emptyList()
        val html = String(resp.bodyBytes, StandardCharsets.UTF_8)
        return parseIkanbotHtmlItems(html, "电影热剧", isSearch = true)
    }

    private fun parseIkanbotHtmlItems(html: String, defaultCategory: String, isSearch: Boolean): List<DramaItem> {
        val out = ArrayList<DramaItem>()
        val seen = HashSet<String>()
        if (isSearch) {
            for (m in ikanbotSearchBlockRegex.findAll(html)) {
                val block = m.groupValues[1]
                val vid = Regex("""href=["']/play/(\d{4,12})["']""").find(block)?.groupValues?.getOrNull(1) ?: continue
                if (!seen.add(vid)) continue
                val title = (ikanbotTitleTextRegex.find(block)?.groupValues?.getOrNull(1)
                    ?: ikanbotImgAltRegex.find(block)?.groupValues?.getOrNull(1)).orEmpty().trim()
                if (title.isBlank() || BLOCKED_KEYWORDS.any { title.contains(it, ignoreCase = true) }) continue
                val rawCover = ikanbotDataSrcRegex.find(block)?.groupValues?.getOrNull(1).orEmpty().trim()
                val cover = normalizeIkanbotCover(rawCover)
                out.add(
                    DramaItem(
                        id = "$PROVIDER_IKANBOT:$vid",
                        providerId = PROVIDER_IKANBOT,
                        providerName = "爱看机器人",
                        sourceId = vid,
                        title = title,
                        coverUrl = cover,
                        category = defaultCategory,
                        remark = "多线路M3U8"
                    )
                )
            }
        }
        if (out.isEmpty()) {
            for (m in ikanbotCardRegex.findAll(html)) {
                val vid = m.groupValues[1]
                val inner = m.groupValues[2]
                if (!seen.add(vid)) continue
                val title = (ikanbotImgAltRegex.find(inner)?.groupValues?.getOrNull(1)
                    ?: ikanbotPTagRegex.find(inner)?.groupValues?.getOrNull(1)
                    ?: ikanbotTitleTextRegex.find(inner)?.groupValues?.getOrNull(1)).orEmpty().trim()
                if (title.isBlank() || BLOCKED_KEYWORDS.any { title.contains(it, ignoreCase = true) }) continue
                val rawCover = ikanbotDataSrcRegex.find(inner)?.groupValues?.getOrNull(1).orEmpty().trim()
                out.add(
                    DramaItem(
                        id = "$PROVIDER_IKANBOT:$vid",
                        providerId = PROVIDER_IKANBOT,
                        providerName = "爱看机器人",
                        sourceId = vid,
                        title = title,
                        coverUrl = normalizeIkanbotCover(rawCover),
                        category = defaultCategory,
                        remark = "高清直连"
                    )
                )
            }
        }
        return out
    }

    private fun normalizeIkanbotCover(raw: String): String {
        if (raw.isBlank()) return ""
        return when {
            raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true) -> raw
            raw.startsWith("//") -> "https:$raw"
            raw.startsWith("/") -> "$IKANBOT_BASE_URL$raw"
            else -> raw
        }
    }

    private suspend fun fetchIkanbotEpisodes(videoId: String): List<DramaEpisode> {
        val cleanId = videoId.trim()
        val playPageUrl = "$IKANBOT_BASE_URL/play/$cleanId"
        val pageResp = httpClient.fetch(
            rawUrl = playPageUrl,
            connectTimeoutMs = 5000L,
            readTimeoutMs = 6500L,
            headers = mapOf(
                "User-Agent" to DESKTOP_CHROME_UA,
                "Referer" to "$IKANBOT_BASE_URL/"
            )
        )
        if (!pageResp.ok || pageResp.bodyBytes.isEmpty()) return emptyList()
        val html = String(pageResp.bodyBytes, StandardCharsets.UTF_8)
        val eToken = ikanbotETokenRegex.find(html)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val mType = ikanbotMTypeRegex.find(html)?.groupValues?.getOrNull(1)?.trim().orEmpty().ifBlank { "2" }
        val signedToken = computeIkanbotToken(cleanId, eToken) ?: return emptyList()

        val apiResp = httpClient.fetch(
            rawUrl = "$IKANBOT_BASE_URL/api/getResN?videoId=$cleanId&mtype=$mType&token=$signedToken",
            connectTimeoutMs = 5000L,
            readTimeoutMs = 6500L,
            headers = mapOf(
                "User-Agent" to DESKTOP_CHROME_UA,
                "Referer" to playPageUrl
            )
        )
        if (!apiResp.ok || apiResp.bodyBytes.isEmpty()) return emptyList()
        val root = runCatching {
            compactJson.parseToJsonElement(String(apiResp.bodyBytes, StandardCharsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return emptyList()
        val listArr = root.obj("data")?.arr("list") ?: root.arr("list") ?: return emptyList()

        // 选择包含最多有效 m3u8/mp4 分集的最优线路
        var bestEpisodes: List<DramaEpisode> = emptyList()
        for (item in listArr) {
            val itemObj = item as? JsonObject ?: continue
            val resDataStr = itemObj.str("resData")
            if (resDataStr.isBlank()) continue
            val resArr = runCatching {
                compactJson.parseToJsonElement(resDataStr) as? JsonArray
            }.getOrNull() ?: continue
            for (resEl in resArr) {
                val resObj = resEl as? JsonObject ?: continue
                val rawUrlStr = resObj.str("url")
                if (rawUrlStr.isBlank()) continue
                val parsedLine = ArrayList<DramaEpisode>()
                val pairs = rawUrlStr.split('#')
                for ((idx, pair) in pairs.withIndex()) {
                    val trimmedPair = pair.trim()
                    if (trimmedPair.isEmpty()) continue
                    val epTitle = if (trimmedPair.contains('$')) trimmedPair.substringBefore('$').trim() else "第${idx + 1}集"
                    val addr = if (trimmedPair.contains('$')) {
                        trimmedPair.substringAfter('$').substringBefore('$').trim()
                    } else {
                        trimmedPair
                    }
                    if (addr.startsWith("http://", ignoreCase = true) || addr.startsWith("https://", ignoreCase = true)) {
                        parsedLine.add(
                            DramaEpisode(
                                index = parsedLine.size + 1,
                                title = epTitle.ifBlank { "第${parsedLine.size + 1}集" },
                                playTokenOrUrl = addr,
                                referer = "$IKANBOT_BASE_URL/",
                                userAgent = DESKTOP_CHROME_UA
                            )
                        )
                    }
                }
                if (parsedLine.size > bestEpisodes.size) {
                    bestEpisodes = parsedLine
                }
            }
        }
        return bestEpisodes
    }

    /* ==================== JSON 辅助工具 ==================== */

    private fun interleaveLists(lists: List<List<DramaItem>>): List<DramaItem> {
        val out = ArrayList<DramaItem>()
        val seenKeys = HashSet<String>()
        val maxLen = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until maxLen) {
            for (list in lists) {
                if (i < list.size) {
                    val item = list[i]
                    val dedupKey = "${item.providerId}|${item.sourceId}"
                    if (seenKeys.add(dedupKey)) {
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
