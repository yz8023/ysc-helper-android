package com.ysc.helper.network

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * V4.0 全生态局域网一键订阅 HTTP 微服务（零外部依赖，仅在用户主动开启期间运行）：
 * - GET /vod.json             -> 已测速去重的多仓 JSON（TVBox / 影视仓）
 * - GET /vod.bcl              -> Biecuile 别催了导入包 (.bcl)
 * - GET /localpack.zip        -> 完整离线本地包 ZIP（含解密JSON + JAR插件 + 本地直播）
 * - GET /live.m3u             -> 优选直播源 M3U（含 EPG 节目单与专属 UA）
 * - GET /live.txt             -> 影视仓传统 #genre# TXT 直播列表
 * - GET /duanju.json          -> 短剧/漫剧专线多仓 JSON
 * - GET /duanju.bcl           -> 短剧/漫剧专线别催了 (.bcl)
 * - GET /comic_yiciyuan.json  -> 异次元漫画可用图源（支持「网络导入」直填）
 * - GET /comic_legado.json    -> 开源阅读 Legado 漫画可用书源（支持「网络导入」直填）
 */
class LocalLanShareServer(
    private val vodJsonProvider: () -> String,
    private val vodBclProvider: () -> String = { """{"app":"langhuan","version":1,"sources":[],"exportedAt":""}""" },
    private val localPackZipProvider: () -> ByteArray? = { null },
    private val liveM3uProvider: () -> String,
    private val liveTxtProvider: () -> String,
    private val duanjuJsonProvider: () -> String = { """{"urls":[]}""" },
    private val duanjuBclProvider: () -> String = { """{"app":"langhuan","version":1,"sources":[],"exportedAt":""}""" },
    private val comicYiciyuanProvider: () -> String = { "[]" },
    private val comicLegadoProvider: () -> String = { "[]" },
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

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            runCatching {
                sock.soTimeout = 4000
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.US_ASCII))
                val reqLine = reader.readLine().orEmpty()
                val path = reqLine.split(' ').getOrNull(1)?.substringBefore('?').orEmpty()

                var statusLine = "HTTP/1.1 200 OK\r\n"
                var extraHeader = ""
                var isSubscriptionHit = true

                val (contentType, bodyBytes) = when (path) {
                    "/vod.json", "/config.json" ->
                        "application/json; charset=utf-8" to vodJsonProvider().toByteArray(StandardCharsets.UTF_8)

                    "/vod.bcl", "/biecuile.bcl" -> {
                        extraHeader = "Content-Disposition: attachment; filename=\"ysc_biecuile.bcl\"\r\n"
                        "application/octet-stream" to vodBclProvider().toByteArray(StandardCharsets.UTF_8)
                    }

                    "/localpack.zip" -> {
                        val zipBytes = localPackZipProvider()
                        if (zipBytes != null && zipBytes.isNotEmpty()) {
                            extraHeader = "Content-Disposition: attachment; filename=\"TVBox_LocalPack.zip\"\r\n"
                            "application/zip" to zipBytes
                        } else {
                            statusLine = "HTTP/1.1 404 Not Found\r\n"
                            isSubscriptionHit = false
                            "text/plain; charset=utf-8" to "请先在「影视源」页点击一次「打包离线本地包(.zip)」生成缓存后再下载".toByteArray(StandardCharsets.UTF_8)
                        }
                    }

                    "/live.m3u", "/iptv.m3u" ->
                        "audio/x-mpegurl; charset=utf-8" to liveM3uProvider().toByteArray(StandardCharsets.UTF_8)

                    "/live.txt", "/iptv.txt" ->
                        "text/plain; charset=utf-8" to liveTxtProvider().toByteArray(StandardCharsets.UTF_8)

                    "/duanju.json" ->
                        "application/json; charset=utf-8" to duanjuJsonProvider().toByteArray(StandardCharsets.UTF_8)

                    "/duanju.bcl" -> {
                        extraHeader = "Content-Disposition: attachment; filename=\"ysc_duanju.bcl\"\r\n"
                        "application/octet-stream" to duanjuBclProvider().toByteArray(StandardCharsets.UTF_8)
                    }

                    "/comic_yiciyuan.json" ->
                        "application/json; charset=utf-8" to comicYiciyuanProvider().toByteArray(StandardCharsets.UTF_8)

                    "/comic_legado.json" ->
                        "application/json; charset=utf-8" to comicLegadoProvider().toByteArray(StandardCharsets.UTF_8)

                    else -> {
                        isSubscriptionHit = false
                        "text/html; charset=utf-8" to """
                            <!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
                            <title>影视仓接口助手 V4.0 · 全能局域网订阅中心</title>
                            <style>body{font-family:sans-serif;padding:20px;background:#0f172a;color:#f8fafc}a{color:#38bdf8;display:block;margin:10px 0;font-size:15px}</style></head>
                            <body><h3>影视仓接口助手 V4.0 · 全能局域网订阅已就绪</h3>
                            <a href="/vod.json">1. 影视源多仓配置 (/vod.json)</a>
                            <a href="/vod.bcl">2. Biecuile 别催了导入包 (/vod.bcl)</a>
                            <a href="/localpack.zip">3. TVBox 完整离线本地包 (/localpack.zip)</a>
                            <a href="/live.m3u">4. 优选防试音直播源 M3U (/live.m3u)</a>
                            <a href="/live.txt">5. 优选防试音直播源 TXT (/live.txt)</a>
                            <a href="/duanju.json">6. 漫剧/短剧专线配置 (/duanju.json)</a>
                            <a href="/duanju.bcl">7. 漫剧/短剧别催了配置 (/duanju.bcl)</a>
                            <a href="/comic_yiciyuan.json">8. 异次元漫画可用图源 (/comic_yiciyuan.json)</a>
                            <a href="/comic_legado.json">9. 开源阅读 Legado 漫画书源 (/comic_legado.json)</a>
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
