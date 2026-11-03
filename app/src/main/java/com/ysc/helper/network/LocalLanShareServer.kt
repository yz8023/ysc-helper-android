package com.ysc.helper.network

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * V4.1 全生态本机(127.0.0.1) + 局域网(LAN) 一键订阅与影视仓 MacCMS 实时网关微服务：
 *
 * 新增影视仓直通车核心路由（支持同手机无 Wi-Fi 移动流量下走 127.0.0.1:9898 及电视端走局域网 IP:9898）：
 * - GET /ysc_duo.json                   -> 影视仓全聚合多仓（置顶内置漫短剧+直播直连总仓 + 全部已测速影视单仓）
 * - GET /ysc_direct.json                -> 影视仓免插件直连单仓（全果系网关 + 4大AI漫剧直连站 + 防试音直播）
 * - GET /api/cms/{provider}?ac=...      -> 芽果/河果/猫果/星果 实时转换为标准 MacCMS JSON VOD (type: 1)
 * - GET /api/play/{provider}/{id}/{ep}  -> 动态解析并返回 HTTP 302 跳转至真实高清 .mp4 / .m3u8 流
 *
 * 原有全生态订阅路由完整保留：
 * - GET /vod.json / /vod.bcl / /localpack.zip / /live.m3u / /live.txt / /duanju.json / /duanju.bcl
 * - GET /comic_yiciyuan.json / /comic_legado.json
 */
class LocalLanShareServer(
    private val vodJsonProvider: () -> String,
    private val vodBclProvider: () -> String = { """{"app":"langhuan","version":1,"sources":[],"exportedAt":""}""" },
    private val localPackZipProvider: () -> ByteArray? = { null },
    private val liveM3uProvider: () -> String,
    private val liveTxtProvider: () -> String,
    private val duanjuJsonProvider: (baseOrigin: String) -> String = { """{"urls":[]}""" },
    private val duanjuBclProvider: () -> String = { """{"app":"langhuan","version":1,"sources":[],"exportedAt":""}""" },
    private val yscAllInOneMultiProvider: (baseOrigin: String) -> String = { """{"urls":[]}""" },
    private val yscDirectSingleProvider: (baseOrigin: String) -> String = { """{"sites":[]}""" },
    private val cmsGatewayHandler: suspend (providerId: String, query: Map<String, String>, baseOrigin: String) -> String = { _, _, _ -> """{"code":1,"list":[]}""" },
    private val playRedirectResolver: suspend (providerId: String, sourceId: String, epIndex: Int) -> String? = { _, _, _ -> null },
    private val comicYiciyuanProvider: () -> String = { "[]" },
    private val comicLegadoProvider: () -> String = { "[]" },
    private val novelLegadoProvider: () -> String = { "[]" },
    private val musicLxProvider: () -> String = { "[]" },
    private val tingshuProvider: () -> String = { "[]" },
    private val danmuJsonProvider: () -> String = { "[]" },
    private val onRequestServed: (totalCount: Int) -> Unit
) {
    private val running = AtomicBoolean(false)
    private val servedCount = AtomicInteger(0)
    private var serverSocket: ServerSocket? = null
    private val clientPool = Executors.newCachedThreadPool { r ->
        Thread(r, "ysc-lan-http").apply { isDaemon = true }
    }

    var boundPort: Int = 9898
        private set

    fun isRunning(): Boolean = running.get()

    @Synchronized
    fun start(preferredPort: Int = 9898): Result<Int> {
        if (running.get()) return Result.success(boundPort)

        return runCatching {
            val ss = try {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress("0.0.0.0", preferredPort))
                }
            } catch (_: Exception) {
                ServerSocket(0).apply { reuseAddress = true }
            }
            boundPort = ss.localPort
            serverSocket = ss
            running.set(true)

            Thread({
                while (running.get()) {
                    val client = try {
                        ss.accept()
                    } catch (_: Exception) {
                        break
                    }
                    clientPool.execute { handleClient(client) }
                }
            }, "ysc-lan-accept").apply {
                isDaemon = true
                start()
            }

            boundPort
        }
    }

    @Synchronized
    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isBlank()) continue
            val k = pair.substringBefore('=')
            val v = pair.substringAfter('=', "")
            val dk = runCatching { URLDecoder.decode(k, "UTF-8") }.getOrDefault(k)
            val dv = runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
            if (dk.isNotBlank()) out[dk] = dv
        }
        return out
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            runCatching {
                sock.soTimeout = 10_000
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
                val reqLine = reader.readLine().orEmpty()
                val rawTarget = reqLine.split(' ').getOrNull(1).orEmpty()
                val path = rawTarget.substringBefore('?')
                val rawQuery = if (rawTarget.contains('?')) rawTarget.substringAfter('?') else ""

                // 读取请求头以识别客户端实际访问的 Host（自动区分本机 127.0.0.1 与局域网 192.168.x.x）
                var hostHeader = ""
                while (true) {
                    val hLine = reader.readLine() ?: break
                    if (hLine.isEmpty()) break
                    if (hLine.lowercase(Locale.ROOT).startsWith("host:")) {
                        hostHeader = hLine.substringAfter(':').trim()
                    }
                }
                val baseOrigin = if (hostHeader.isNotBlank()) {
                    "http://$hostHeader"
                } else {
                    "http://127.0.0.1:$boundPort"
                }

                // 特殊处理 302 播放流重定向路由：/api/play/{provider}/{sourceId}/{epIndex}
                if (path.startsWith("/api/play/")) {
                    val segs = path.removePrefix("/api/play/").split('/')
                    val providerId = segs.getOrNull(0).orEmpty()
                    val sourceId = segs.getOrNull(1)?.let {
                        runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)
                    }.orEmpty()
                    val epIdx = segs.getOrNull(2)?.toIntOrNull() ?: 1

                    val resolvedUrl = if (providerId.isNotBlank() && sourceId.isNotBlank()) {
                        runBlocking {
                            withTimeoutOrNull(9_500L) {
                                playRedirectResolver(providerId, sourceId, epIdx)
                            }
                        }
                    } else null

                    val out = sock.getOutputStream()
                    if (!resolvedUrl.isNullOrBlank()) {
                        onRequestServed(servedCount.incrementAndGet())
                        val redirectHeaders = buildString {
                            append("HTTP/1.1 302 Found\r\n")
                            append("Location: ").append(resolvedUrl).append("\r\n")
                            append("Cache-Control: no-cache\r\n")
                            append("Connection: close\r\n\r\n")
                        }
                        out.write(redirectHeaders.toByteArray(StandardCharsets.US_ASCII))
                    } else {
                        val msg = "流地址解析超时或暂不可用".toByteArray(StandardCharsets.UTF_8)
                        val nf = "HTTP/1.1 404 Not Found\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${msg.size}\r\nConnection: close\r\n\r\n"
                        out.write(nf.toByteArray(StandardCharsets.US_ASCII))
                        out.write(msg)
                    }
                    out.flush()
                    return@use
                }

                var statusLine = "HTTP/1.1 200 OK\r\n"
                var extraHeader = ""
                var isSubscriptionHit = true

                val (contentType, bodyBytes) = when {
                    path == "/ysc_duo.json" || path == "/all.json" ->
                        "application/json; charset=utf-8" to yscAllInOneMultiProvider(baseOrigin).toByteArray(StandardCharsets.UTF_8)

                    path == "/ysc_direct.json" || path == "/direct.json" ->
                        "application/json; charset=utf-8" to yscDirectSingleProvider(baseOrigin).toByteArray(StandardCharsets.UTF_8)

                    path.startsWith("/api/cms/") -> {
                        val providerId = path.removePrefix("/api/cms/").substringBefore('/').trim()
                        val qMap = parseQueryParams(rawQuery)
                        val cmsJson = runBlocking {
                            withTimeoutOrNull(9_500L) {
                                cmsGatewayHandler(providerId, qMap, baseOrigin)
                            }
                        } ?: """{"code":1,"msg":"timeout","list":[]}"""
                        "application/json; charset=utf-8" to cmsJson.toByteArray(StandardCharsets.UTF_8)
                    }

                    path == "/vod.json" || path == "/config.json" ->
                        "application/json; charset=utf-8" to vodJsonProvider().toByteArray(StandardCharsets.UTF_8)

                    path == "/vod.bcl" || path == "/biecuile.bcl" -> {
                        extraHeader = "Content-Disposition: attachment; filename=\"ysc_biecuile.bcl\"\r\n"
                        "application/octet-stream" to vodBclProvider().toByteArray(StandardCharsets.UTF_8)
                    }

                    path == "/localpack.zip" -> {
                        val zipBytes = localPackZipProvider()
                        if (zipBytes != null && zipBytes.isNotEmpty()) {
                            extraHeader = "Content-Disposition: attachment; filename=\"TVBox_LocalPack.zip\"\r\n"
                            "application/zip" to zipBytes
                        } else {
                            statusLine = "HTTP/1.1 404 Not Found\r\n"
                            isSubscriptionHit = false
                            "text/plain; charset=utf-8" to "请先在「影视源」页点击一次「打包离线ZIP」生成缓存后再下载".toByteArray(StandardCharsets.UTF_8)
                        }
                    }

                    path == "/live.m3u" || path == "/iptv.m3u" ->
                        "audio/x-mpegurl; charset=utf-8" to liveM3uProvider().toByteArray(StandardCharsets.UTF_8)

                    path == "/live.txt" || path == "/iptv.txt" ->
                        "text/plain; charset=utf-8" to liveTxtProvider().toByteArray(StandardCharsets.UTF_8)

                    path == "/duanju.json" ->
                        "application/json; charset=utf-8" to duanjuJsonProvider(baseOrigin).toByteArray(StandardCharsets.UTF_8)

                    path == "/duanju.bcl" -> {
                        extraHeader = "Content-Disposition: attachment; filename=\"ysc_duanju.bcl\"\r\n"
                        "application/octet-stream" to duanjuBclProvider().toByteArray(StandardCharsets.UTF_8)
                    }

                    path == "/comic_yiciyuan.json" ->
                        "application/json; charset=utf-8" to comicYiciyuanProvider().toByteArray(StandardCharsets.UTF_8)

                    path == "/comic_legado.json" ->
                        "application/json; charset=utf-8" to comicLegadoProvider().toByteArray(StandardCharsets.UTF_8)

                    path == "/novel_legado.json" ->
                        "application/json; charset=utf-8" to novelLegadoProvider().toByteArray(StandardCharsets.UTF_8)

                    path == "/music_lx.json" ->
                        "application/json; charset=utf-8" to musicLxProvider().toByteArray(StandardCharsets.UTF_8)

                    path == "/tingshu.json" ->
                        "application/json; charset=utf-8" to tingshuProvider().toByteArray(StandardCharsets.UTF_8)

                    path == "/danmu.json" ->
                        "application/json; charset=utf-8" to danmuJsonProvider().toByteArray(StandardCharsets.UTF_8)

                    else -> {
                        isSubscriptionHit = false
                        "text/html; charset=utf-8" to """
                            <!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
                            <title>影视仓接口助手 V5.0 全能媒体工作站 · 局域网订阅中心</title>
                            <style>body{font-family:sans-serif;padding:20px;background:#0f172a;color:#f8fafc}a{color:#38bdf8;display:block;margin:9px 0;font-size:15px}.hot{color:#4ade80;font-weight:bold}</style></head>
                            <body><h3>影视仓接口助手 V5.0 · 全生态服务已就绪 ($baseOrigin)</h3>
                            <a class="hot" href="/ysc_duo.json">★ 0. 影视仓一键全聚合总多仓 (/ysc_duo.json)</a>
                            <a class="hot" href="/ysc_direct.json">★ 1. 影视仓免插件漫短剧+爱看机器人+直播直连单仓 (/ysc_direct.json)</a>
                            <a href="/vod.json">2. 影视源多仓配置 (/vod.json)</a>
                            <a href="/vod.bcl">3. Biecuile 别催了导入包 (/vod.bcl)</a>
                            <a href="/localpack.zip">4. TVBox 完整离线本地包 (/localpack.zip)</a>
                            <a href="/live.m3u">5. 优选防试音直播源 M3U (/live.m3u)</a>
                            <a href="/live.txt">6. 优选防试音直播源 TXT (/live.txt)</a>
                            <a href="/duanju.json">7. 漫剧/短剧专线配置 (/duanju.json)</a>
                            <a href="/comic_yiciyuan.json">8. 异次元漫画可用图源 (/comic_yiciyuan.json)</a>
                            <a href="/comic_legado.json">9. 开源阅读 Legado 漫画源 (/comic_legado.json)</a>
                            <a href="/novel_legado.json">10. 开源阅读 Legado 小说书源 (/novel_legado.json)</a>
                            <a href="/music_lx.json">11. 洛雪 LX Music 优选音源索引 (/music_lx.json)</a>
                            <a href="/tingshu.json">12. 开源阅读 & 我的听书优选源 (/tingshu.json)</a>
                            <a href="/danmu.json">13. 悟道者优选弹幕库索引 (/danmu.json)</a>
                            </body></html>
                        """.trimIndent().toByteArray(StandardCharsets.UTF_8)
                    }
                }

                if (isSubscriptionHit) {
                    onRequestServed(servedCount.incrementAndGet())
                }

                val out = sock.getOutputStream()
                val header = buildString {
                    append(statusLine)
                    append("Content-Type: ").append(contentType).append("\r\n")
                    append("Content-Length: ").append(bodyBytes.size).append("\r\n")
                    if (extraHeader.isNotEmpty()) append(extraHeader)
                    append("Access-Control-Allow-Origin: *\r\n")
                    append("Cache-Control: no-cache\r\n")
                    append("Connection: close\r\n\r\n")
                }

                out.write(header.toByteArray(StandardCharsets.US_ASCII))
                out.write(bodyBytes)
                out.flush()
            }
        }
    }
}
