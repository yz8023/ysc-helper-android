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
 * 局域网一键推送电视/盒子订阅 HTTP 微服务（零外部依赖，仅在用户主动开启期间运行）：
 * 手机测速优选后，客厅电视盒子的「影视仓 / TVBox」直接输入短地址即可秒速同步点播多仓与直播源，彻底免去 U 盘拷贝！
 * - GET /vod.json  -> 已测速去重并按延迟升序排列的多仓 JSON
 * - GET /live.m3u  -> 直播源 M3U（含 EPG 节目单与台标；若未手动勾选则自动推送全组最优源）
 * - GET /live.txt  -> 影视仓传统 #genre# TXT 直播列表
 */
class LocalLanShareServer(
    private val vodJsonProvider: () -> String,
    private val vodBclProvider: () -> String = { """{"app":"langhuan","version":1,"sources":[],"exportedAt":""}""" },
    private val liveM3uProvider: () -> String,
    private val liveTxtProvider: () -> String,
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
                sock.soTimeout = 2500
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.US_ASCII))
                val reqLine = reader.readLine().orEmpty()
                val path = reqLine.split(' ').getOrNull(1)?.substringBefore('?').orEmpty()

                var extraHeader = ""
                val (contentType, bodyText) = when (path) {
                    "/vod.json", "/config.json" ->
                        "application/json; charset=utf-8" to vodJsonProvider()

                    "/vod.bcl", "/biecuile.bcl" -> {
                        extraHeader = "Content-Disposition: attachment; filename=\"ysc_biecuile.bcl\"\r\n"
                        "application/octet-stream" to vodBclProvider()
                    }

                    "/live.m3u", "/iptv.m3u" ->
                        "audio/x-mpegurl; charset=utf-8" to liveM3uProvider()

                    "/live.txt", "/iptv.txt" ->
                        "text/plain; charset=utf-8" to liveTxtProvider()

                    else -> "text/html; charset=utf-8" to """
                        <!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
                        <title>影视仓接口助手 · 局域网订阅服务</title>
                        <style>body{font-family:sans-serif;padding:20px;background:#0f172a;color:#f8fafc}a{color:#38bdf8;display:block;margin:12px 0;font-size:16px}</style></head>
                        <body><h3>影视仓接口助手 V3.3 · 局域网订阅已就绪</h3>
                        <a href="/vod.json">1. 影视源多仓配置 (/vod.json)</a>
                        <a href="/vod.bcl">2. Biecuile 别催了导入包 (/vod.bcl)</a>
                        <a href="/live.m3u">3. 优选直播源 M3U (/live.m3u)</a>
                        <a href="/live.txt">4. 优选直播源 TXT (/live.txt)</a>
                        </body></html>
                    """.trimIndent()
                }

                val bodyBytes = bodyText.toByteArray(StandardCharsets.UTF_8)
                val out = sock.getOutputStream()
                val header = buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: ").append(contentType).append("\r\n")
                    append("Content-Length: ").append(bodyBytes.size).append("\r\n")
                    if (extraHeader.isNotEmpty()) append(extraHeader)
                    append("Access-Control-Allow-Origin: *\r\n")
                    append("Cache-Control: no-cache\r\n")
                    append("Connection: close\r\n\r\n")
                }
                if (path == "/vod.json" || path == "/vod.bcl" || path == "/live.m3u" || path == "/live.txt") {
                    onRequestServed(servedCount.incrementAndGet())
                }

                out.write(header.toByteArray(StandardCharsets.US_ASCII))
                out.write(bodyBytes)
                out.flush()
            }
        }
    }
}
