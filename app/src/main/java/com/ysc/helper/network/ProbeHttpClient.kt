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

    private val okHttpDispatcher = Dispatcher(threadPoolManager.networkDispatcherExecutor).apply {
        maxRequests = 64
        maxRequestsPerHost = 6
    }

    private val client: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(okHttpDispatcher)
        .connectionPool(ConnectionPool(32, 2, TimeUnit.MINUTES))
        .dns(SafeSsrfDns())
        .addNetworkInterceptor(SafeRedirectInterceptor(httpsOnlyProvider))
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(false)
        .connectTimeout(5000, TimeUnit.MILLISECONDS)
        .readTimeout(6000, TimeUnit.MILLISECONDS)
        .callTimeout(8500, TimeUnit.MILLISECONDS)
        .build()

    fun inFlightCallCount(): Int = okHttpDispatcher.runningCallsCount() + okHttpDispatcher.queuedCallsCount()

    fun cancelAllCalls() {
        okHttpDispatcher.cancelAll()
    }

    /**
     * 协程可取消的异步流式抓取：
     * - 支持动态超时时间
     * - 精确测量 TTFB（首字节响应头到达耗时）与总下载耗时
     * - 严格限制读取字节数 <= 4MB
     * - 协程取消时立即调用 Call.cancel() 释放底层 Socket
     */
    suspend fun fetch(
        rawUrl: String,
        connectTimeoutMs: Long = 4500L,
        readTimeoutMs: Long = 5500L,
        httpsOnly: Boolean = false
    ): HttpFetchOutcome {
        val validation = UrlSecurityValidator.validateAndPrepareUrl(rawUrl, httpsOnly = httpsOnly)
        if (validation is UrlSecurityValidator.ValidationResult.Invalid) {
            return HttpFetchOutcome(ok = false, error = validation.reason)
        }
        val valid = validation as UrlSecurityValidator.ValidationResult.Valid

        val callClient = client.newBuilder()
            .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(connectTimeoutMs + readTimeoutMs + 1500L, TimeUnit.MILLISECONDS)
            .build()

        val request = Request.Builder()
            .url(valid.asciiUrl)
            .header("User-Agent", TVBOX_USER_AGENT)
            .header("Accept", "application/json, text/plain, */*")
            .get()
            .build()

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
                        if (declaredLength > MAX_RESPONSE_BYTES) {
                            if (cont.isActive) {
                                cont.resume(
                                    HttpFetchOutcome(
                                        ok = false,
                                        statusCode = code,
                                        error = "响应体积超限 (${declaredLength / 1024}KB > 4096KB)"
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
                                if (totalRead > MAX_RESPONSE_BYTES) {
                                    cont.resume(
                                        HttpFetchOutcome(
                                            ok = false,
                                            statusCode = code,
                                            error = "流式下载超限 (>4MB)，已阻断防止内存溢出"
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
}
