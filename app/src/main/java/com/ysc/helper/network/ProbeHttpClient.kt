package com.ysc.helper.network

import com.ysc.helper.engine.ThreadPoolManager
import com.ysc.helper.security.UrlSecurityValidator
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

class ProbeHttpClient(
    private val threadPoolManager: ThreadPoolManager,
    private val httpsOnlyProvider: () -> Boolean
) {
    companion object {
        /** 单次响应最大解压读取上限：4 MB，彻底杜绝超大文件与 Gzip 炸弹导致的 OOM */
        const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024
        private const val BUFFER_SIZE = 8 * 1024
        private const val TVBOX_USER_AGENT = "okhttp/3.15"

        /**
         * 严格清洗 HTTP Header 名称（仅保留 RFC 7230 可见 ASCII Token 字符 0x21..0x7E 且排除冒号），
         * 防止第三方书源/图源携带非法字符导致 OkHttp 抛出 IllegalArgumentException。
         */
        fun sanitizeHeaderName(raw: String): String {
            if (raw.isEmpty()) return ""
            val sb = StringBuilder(raw.length)
            for (ch in raw.trim()) {
                if (ch.code in 0x21..0x7E && ch != ':') {
                    sb.append(ch)
                }
            }
            return sb.toString()
        }

        /**
         * 严格清洗 HTTP Header 值（剥离 \r / \n 控制字符与非 ASCII 字符，将换行与制表符折叠为空格），
         * 彻底根治 @js: 多行脚本或中文备注塞入 User-Agent 触发的 `Unexpected char 0x0a` 崩溃。
         */
        fun sanitizeHeaderValue(raw: String): String {
            if (raw.isEmpty()) return ""
            val sb = StringBuilder(raw.length)
            var lastWasSpace = false
            for (ch in raw) {
                when {
                    ch == '\r' || ch == '\n' || ch == '\t' || ch == ' ' -> {
                        if (!lastWasSpace && sb.isNotEmpty()) {
                            sb.append(' ')
                            lastWasSpace = true
                        }
                    }
                    ch.code in 0x21..0x7E -> {
                        sb.append(ch)
                        lastWasSpace = false
                    }
                }
            }
            return sb.toString().trim().take(512)
        }
    }

    data class HttpFetchOutcome(
        val ok: Boolean,
        val statusCode: Int = 0,
        val bodyBytes: ByteArray = ByteArray(0),
        val ttfbMs: Long? = null,
        val totalMs: Long? = null,
        val sizeKb: Double? = null,
        val finalUrl: String = "",
        val isHttps: Boolean = false,
        val error: String = ""
    )

    private val sharedDns = SafeSsrfDns()
    private val sharedConnectionPool = ConnectionPool(64, 2, TimeUnit.MINUTES)

    private val okHttpDispatcher = Dispatcher(threadPoolManager.networkDispatcherExecutor).apply {
        maxRequests = 160
        maxRequestsPerHost = 24
    }

    private val client: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(okHttpDispatcher)
        .connectionPool(sharedConnectionPool)
        .dns(sharedDns)
        .addNetworkInterceptor(SafeRedirectInterceptor(httpsOnlyProvider))
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(false)
        .connectTimeout(5000, TimeUnit.MILLISECONDS)
        .readTimeout(6000, TimeUnit.MILLISECONDS)
        .callTimeout(8500, TimeUnit.MILLISECONDS)
        .build()

    // 按 (connectTimeoutMs, readTimeoutMs) 复用轻量派生 Client，消除每张漫画图重复构建 OkHttpClient 的开销
    private val timeoutClientCache = java.util.concurrent.ConcurrentHashMap<Long, OkHttpClient>()

    private fun obtainClient(connectTimeoutMs: Long, readTimeoutMs: Long): OkHttpClient {
        val key = (connectTimeoutMs shl 32) xor (readTimeoutMs and 0xFFFFFFFFL)
        return timeoutClientCache.getOrPut(key) {
            if (timeoutClientCache.size > 32) timeoutClientCache.clear()
            client.newBuilder()
                .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
                .callTimeout(connectTimeoutMs + readTimeoutMs + 1500L, TimeUnit.MILLISECONDS)
                .build()
        }
    }

    /**
     * 为内置 Media3 ExoPlayer 直播播放器创建共享连接池与防 SSRF 的流媒体 OkHttpClient（callTimeout = 0 允许无限持续观看）
     */
    fun createExoPlayerOkHttpClient(): OkHttpClient {
        return OkHttpClient.Builder()
            .connectionPool(sharedConnectionPool)
            .dns(sharedDns)
            .addNetworkInterceptor(SafeRedirectInterceptor(httpsOnlyProvider))
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .connectTimeout(7000, TimeUnit.MILLISECONDS)
            .readTimeout(12000, TimeUnit.MILLISECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }

    fun defaultTvBoxUserAgent(): String = TVBOX_USER_AGENT

    fun inFlightCallCount(): Int = okHttpDispatcher.runningCallsCount() + okHttpDispatcher.queuedCallsCount()

    fun cancelAllCalls() {
        okHttpDispatcher.cancelAll()
    }

    /**
     * 协程可取消的异步流式抓取：
     * - 支持动态超时时间、自定义请求头、POST 请求体与按需字节上限（如本地包下载 spider JAR）
     * - 精确测量 TTFB（首字节响应头到达耗时）与总下载耗时
     * - 协程取消时立即调用 Call.cancel() 释放底层 Socket
     */
    suspend fun fetch(
        rawUrl: String,
        connectTimeoutMs: Long = 4500L,
        readTimeoutMs: Long = 5500L,
        httpsOnly: Boolean = false,
        headers: Map<String, String> = emptyMap(),
        method: String = "GET",
        postBodyBytes: ByteArray? = null,
        postContentType: String = "application/json; charset=UTF-8",
        maxResponseBytes: Int = MAX_RESPONSE_BYTES
    ): HttpFetchOutcome {
        val validation = UrlSecurityValidator.validateAndPrepareUrl(rawUrl, httpsOnly = httpsOnly)
        if (validation is UrlSecurityValidator.ValidationResult.Invalid) {
            return HttpFetchOutcome(ok = false, error = validation.reason)
        }
        val valid = validation as UrlSecurityValidator.ValidationResult.Valid

        val callClient = obtainClient(connectTimeoutMs, readTimeoutMs)

        val reqBuilder = Request.Builder()
            .url(valid.asciiUrl)
            .header("User-Agent", TVBOX_USER_AGENT)
            .header("Accept", "application/json, text/plain, */*")

        for ((k, v) in headers) {
            val safeName = sanitizeHeaderName(k)
            if (safeName.isBlank()) continue
            val safeVal = sanitizeHeaderValue(v)
            // 允许显式传入空值 Header（如七猫签名必需携带 `AUTHORIZATION: ` 与 `qm-params: `，丢弃会导致 HTTP 401）
            if (safeVal.isEmpty() &&
                (safeName.equals("User-Agent", ignoreCase = true) || safeName.equals("Accept", ignoreCase = true))
            ) {
                continue
            }
            reqBuilder.header(safeName, safeVal)
        }

        if (method.equals("POST", ignoreCase = true)) {
            val mediaType = okhttp3.MediaType.run { postContentType.toMediaTypeOrNull() }
            val body = okhttp3.RequestBody.run { (postBodyBytes ?: ByteArray(0)).toRequestBody(mediaType) }
            reqBuilder.post(body)
        } else {
            reqBuilder.get()
        }
        val request = try {
            reqBuilder.build()
        } catch (e: Exception) {
            return HttpFetchOutcome(ok = false, error = "请求构建异常: ${e.message ?: e.javaClass.simpleName}")
        }

        val startNs = System.nanoTime()

        return suspendCancellableCoroutine { cont ->
            val call = callClient.newCall(request)
            cont.invokeOnCancellation {
                call.cancel()
            }

            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!cont.isActive) return
                    val msg = when {
                        call.isCanceled() -> "已取消"
                        e is java.net.SocketTimeoutException ||
                            e.message?.contains("timeout", ignoreCase = true) == true -> "连接/读取超时"
                        else -> e.message ?: e.javaClass.simpleName
                    }
                    cont.resume(HttpFetchOutcome(ok = false, error = msg))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        val ttfbMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                        val code = resp.code
                        val finalIsHttps = resp.request.isHttps

                        // 修复原版 verifyNode 忽略 HTTP 4xx/5xx 的严重漏洞
                        if (code !in 200..299) {
                            if (cont.isActive) {
                                cont.resume(
                                    HttpFetchOutcome(
                                        ok = false,
                                        statusCode = code,
                                        ttfbMs = ttfbMs,
                                        totalMs = ttfbMs,
                                        finalUrl = resp.request.url.toString(),
                                        isHttps = finalIsHttps,
                                        error = "HTTP $code"
                                    )
                                )
                            }
                            return
                        }

                        val body = resp.body
                        if (body == null) {
                            if (cont.isActive) {
                                cont.resume(HttpFetchOutcome(ok = false, statusCode = code, error = "空响应体"))
                            }
                            return
                        }

                        // 若 Content-Length 已知且超过上限，直接断流拒绝下载
                        val declaredLength = body.contentLength()
                        if (declaredLength > maxResponseBytes) {
                            if (cont.isActive) {
                                cont.resume(
                                    HttpFetchOutcome(
                                        ok = false,
                                        statusCode = code,
                                        error = "响应体积超限 (${declaredLength / 1024}KB > ${maxResponseBytes / 1024}KB)"
                                    )
                                )
                            }
                            return
                        }

                        try {
                            val input = body.byteStream()
                            val out = ByteArrayOutputStream(
                                if (declaredLength in 1..65536) declaredLength.toInt() else 16384
                            )
                            val buf = ByteArray(BUFFER_SIZE)
                            var totalRead = 0
                            while (true) {
                                if (!cont.isActive) return
                                val r = input.read(buf)
                                if (r == -1) break
                                totalRead += r
                                if (totalRead > maxResponseBytes) {
                                    cont.resume(
                                        HttpFetchOutcome(
                                            ok = false,
                                            statusCode = code,
                                            error = "流式下载超限 (>${maxResponseBytes / (1024 * 1024)}MB)，已阻断防止内存溢出"
                                        )
                                    )
                                    return
                                }
                                out.write(buf, 0, r)
                            }

                            val totalMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(ttfbMs)
                            val bytes = out.toByteArray()
                            val sizeKb = bytes.size / 1024.0
                            if (cont.isActive) {
                                cont.resume(
                                    HttpFetchOutcome(
                                        ok = true,
                                        statusCode = code,
                                        bodyBytes = bytes,
                                        ttfbMs = ttfbMs,
                                        totalMs = totalMs,
                                        sizeKb = sizeKb,
                                        finalUrl = resp.request.url.toString(),
                                        isHttps = finalIsHttps
                                    )
                                )
                            }
                        } catch (e: Exception) {
                            if (cont.isActive) {
                                cont.resume(
                                    HttpFetchOutcome(
                                        ok = false,
                                        statusCode = code,
                                        ttfbMs = ttfbMs,
                                        error = "读取中断: ${e.message ?: e.javaClass.simpleName}"
                                    )
                                )
                            }
                        }
                    }
                }
            })
        }
    }

    data class StreamPrefixOutcome(
        val ok: Boolean,
        val statusCode: Int = 0,
        val contentType: String = "",
        val prefixBytes: ByteArray = ByteArray(0),
        val ttfbMs: Long = 0L,
        val transferMs: Long = 0L,
        val finalUrl: String = "",
        val isHttps: Boolean = false,
        val error: String = ""
    )

    /**
     * V3.0 直播流专用前缀采样器（支持无限长 HTTP-FLV / MPEG-TS / HLS m3u8 流）：
     * 最多读取前 maxBytes（默认 48KB）后立即主动断开流，精确返回首包延迟 TTFB 与分片传输耗时，绝不挂死在无限直播流上。
     */
    suspend fun probeStreamPrefix(
        rawUrl: String,
        maxBytes: Int = 48 * 1024,
        connectTimeoutMs: Long = 3200L,
        readTimeoutMs: Long = 3500L,
        httpsOnly: Boolean = false,
        useRangeHeader: Boolean = false,
        customUserAgent: String = ""
    ): StreamPrefixOutcome {
        val validation = UrlSecurityValidator.validateAndPrepareUrl(rawUrl, httpsOnly = httpsOnly)
        if (validation is UrlSecurityValidator.ValidationResult.Invalid) {
            return StreamPrefixOutcome(ok = false, error = validation.reason)
        }
        val valid = validation as UrlSecurityValidator.ValidationResult.Valid

        val callClient = client.newBuilder()
            .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(connectTimeoutMs + readTimeoutMs + 800L, TimeUnit.MILLISECONDS)
            .build()

        val safeUa = sanitizeHeaderValue(customUserAgent).ifBlank { TVBOX_USER_AGENT }
        val reqBuilder = Request.Builder()
            .url(valid.asciiUrl)
            .header("User-Agent", safeUa)
            .header("Accept", "*/*")
        if (useRangeHeader && maxBytes > 0) {
            reqBuilder.header("Range", "bytes=0-${maxBytes - 1}")
        }
        val request = try {
            reqBuilder.get().build()
        } catch (e: Exception) {
            return StreamPrefixOutcome(ok = false, error = "流请求构建异常: ${e.message ?: e.javaClass.simpleName}")
        }

        val startNs = System.nanoTime()

        return suspendCancellableCoroutine { cont ->
            val call = callClient.newCall(request)
            cont.invokeOnCancellation { call.cancel() }

            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!cont.isActive) return
                    val msg = when {
                        call.isCanceled() -> "已取消"
                        e is java.net.SocketTimeoutException ||
                            e.message?.contains("timeout", ignoreCase = true) == true -> "连接超时"
                        else -> e.message ?: e.javaClass.simpleName
                    }
                    cont.resume(StreamPrefixOutcome(ok = false, error = msg))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        val headerNs = System.nanoTime()
                        val ttfbMs = ((headerNs - startNs) / 1_000_000L).coerceAtLeast(1L)
                        val code = resp.code
                        val cType = resp.header("Content-Type").orEmpty()
                        val finalUrl = resp.request.url.toString()
                        val isHttps = resp.request.isHttps

                        if (code !in 200..299) {
                            if (cont.isActive) {
                                cont.resume(
                                    StreamPrefixOutcome(
                                        ok = false,
                                        statusCode = code,
                                        ttfbMs = ttfbMs,
                                        finalUrl = finalUrl,
                                        isHttps = isHttps,
                                        error = "HTTP $code"
                                    )
                                )
                            }
                            return
                        }

                        val body = resp.body
                        if (body == null) {
                            if (cont.isActive) {
                                cont.resume(StreamPrefixOutcome(ok = false, statusCode = code, error = "空流"))
                            }
                            return
                        }

                        try {
                            val input = body.byteStream()
                            val out = ByteArrayOutputStream(maxBytes.coerceAtMost(65536))
                            val buf = ByteArray(4096)
                            var remaining = maxBytes
                            while (remaining > 0 && cont.isActive) {
                                val r = input.read(buf, 0, minOf(buf.size, remaining))
                                if (r == -1) break
                                out.write(buf, 0, r)
                                remaining -= r
                            }
                            val transferMs = ((System.nanoTime() - headerNs) / 1_000_000L).coerceAtLeast(1L)
                            val data = out.toByteArray()
                            if (cont.isActive) {
                                cont.resume(
                                    StreamPrefixOutcome(
                                        ok = data.isNotEmpty(),
                                        statusCode = code,
                                        contentType = cType,
                                        prefixBytes = data,
                                        ttfbMs = ttfbMs,
                                        transferMs = transferMs,
                                        finalUrl = finalUrl,
                                        isHttps = isHttps,
                                        error = if (data.isEmpty()) "无视频流数据" else ""
                                    )
                                )
                            }
                        } catch (e: Exception) {
                            // 若在读取无限流期间已读到有效前缀字节后超时，仍视为成功获取采样前缀
                            if (cont.isActive) {
                                cont.resume(
                                    StreamPrefixOutcome(
                                        ok = false,
                                        statusCode = code,
                                        ttfbMs = ttfbMs,
                                        error = "流中断: ${e.message ?: e.javaClass.simpleName}"
                                    )
                                )
                            }
                        }
                    }
                }
            })
        }
    }
}
