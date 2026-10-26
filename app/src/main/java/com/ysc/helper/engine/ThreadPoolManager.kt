package com.ysc.helper.engine

import com.ysc.helper.model.ThreadPoolTelemetry
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.io.Closeable
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * 原生多线程池调度管理器：
 * 彻底替代旧版 WebView 单线程 JS 事件循环，采用三层物理隔离线程池：
 * 1. scrapeExecutor   — 聚合页并发爬虫线程池
 * 2. probeIoExecutor  — 线路探测与测速并发协调线程池（支持运行时动态调整并发线程数 4~32）
 * 3. cpuParseExecutor — CPU 密集型解析池（专职处理词法注释剥离、Base64/图片隐写提取、AES-128 解密与正则匹配）
 * 4. networkDispatcherExecutor — OkHttp 底层异步 Socket 读写线程池
 */
class ThreadPoolManager(initialConcurrency: Int = 16) : Closeable {

    private val activeScrapeCount = AtomicInteger(0)
    private val activeProbeIoCount = AtomicInteger(0)
    private val activeCpuCount = AtomicInteger(0)
    private val completedTotalCount = AtomicLong(0L)

    @Volatile
    var configuredConcurrency: Int = initialConcurrency.coerceIn(4, 32)
        private set

    private val cpuCores: Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)

    /** 1. 聚合页抓取专用线程池 */
    val scrapeExecutor: ThreadPoolExecutor = InstrumentedThreadPoolExecutor(
        corePoolSize = 6,
        maxPoolSize = 12,
        keepAliveSeconds = 30L,
        workQueue = LinkedBlockingQueue(),
        threadPrefix = "ysc-scrape",
        activeCounter = activeScrapeCount,
        completedCounter = completedTotalCount
    )

    /** 2. 线路递归探测与测速工作线程池（支持动态扩缩容，协程挂起时不阻塞底层 OS 线程） */
    val probeIoExecutor: ThreadPoolExecutor = InstrumentedThreadPoolExecutor(
        corePoolSize = configuredConcurrency,
        maxPoolSize = 32,
        keepAliveSeconds = 45L,
        workQueue = LinkedBlockingQueue(),
        threadPrefix = "ysc-probe-io",
        activeCounter = activeProbeIoCount,
        completedCounter = completedTotalCount
    )

    /** 3. CPU 密集型 JSON/AES/Stego/Regex 解析线程池（严格绑定 CPU 核心数避免上下文切换抖动） */
    val cpuParseExecutor: ThreadPoolExecutor = InstrumentedThreadPoolExecutor(
        corePoolSize = cpuCores,
        maxPoolSize = cpuCores,
        keepAliveSeconds = 60L,
        workQueue = LinkedBlockingQueue(),
        threadPrefix = "ysc-cpu-parse",
        activeCounter = activeCpuCount,
        completedCounter = completedTotalCount
    )

    /** 4. OkHttp 异步网络 I/O 分发池 */
    val networkDispatcherExecutor: ExecutorService = ThreadPoolExecutor(
        4,
        64,
        60L,
        TimeUnit.SECONDS,
        SynchronousQueue(),
        namedThreadFactory("ysc-okhttp-net")
    )

    val scrapeDispatcher: CoroutineDispatcher = scrapeExecutor.asCoroutineDispatcher()
    val probeIoDispatcher: CoroutineDispatcher = probeIoExecutor.asCoroutineDispatcher()
    val cpuParseDispatcher: CoroutineDispatcher = cpuParseExecutor.asCoroutineDispatcher()

    /**
     * 运行时动态调整探测并发度（注意：JDK ThreadPoolExecutor 要求调大时先调 maximumPoolSize 再调 corePoolSize）
     */
    @Synchronized
    fun updateConcurrency(newConcurrency: Int) {
        val target = newConcurrency.coerceIn(4, 32)
        configuredConcurrency = target
        if (target > probeIoExecutor.maximumPoolSize) {
            probeIoExecutor.maximumPoolSize = target
            probeIoExecutor.corePoolSize = target
        } else {
            probeIoExecutor.corePoolSize = target
        }
    }

    fun snapshotTelemetry(
        inFlightHttpCalls: Int,
        singleFlightCacheHits: Int
    ): ThreadPoolTelemetry {
        return ThreadPoolTelemetry(
            configuredConcurrency = configuredConcurrency,
            activeScrapeThreads = activeScrapeCount.get(),
            activeProbeIoThreads = activeProbeIoCount.get(),
            probePoolSize = probeIoExecutor.poolSize,
            activeCpuParseThreads = activeCpuCount.get(),
            cpuPoolSize = cpuParseExecutor.poolSize,
            inFlightHttpCalls = inFlightHttpCalls,
            queuedTasks = scrapeExecutor.queue.size + probeIoExecutor.queue.size + cpuParseExecutor.queue.size,
            completedTasks = completedTotalCount.get(),
            singleFlightCacheHits = singleFlightCacheHits
        )
    }

    override fun close() {
        scrapeExecutor.shutdownNow()
        probeIoExecutor.shutdownNow()
        cpuParseExecutor.shutdownNow()
        networkDispatcherExecutor.shutdownNow()
    }

    private class InstrumentedThreadPoolExecutor(
        corePoolSize: Int,
        maxPoolSize: Int,
        keepAliveSeconds: Long,
        workQueue: LinkedBlockingQueue<Runnable>,
        threadPrefix: String,
        private val activeCounter: AtomicInteger,
        private val completedCounter: AtomicLong
    ) : ThreadPoolExecutor(
        corePoolSize,
        maxPoolSize,
        keepAliveSeconds,
        TimeUnit.SECONDS,
        workQueue,
        namedThreadFactory(threadPrefix),
        CallerRunsPolicy()
    ) {
        init {
            allowCoreThreadTimeOut(true)
        }

        override fun beforeExecute(t: Thread?, r: Runnable?) {
            super.beforeExecute(t, r)
            activeCounter.incrementAndGet()
        }

        override fun afterExecute(r: Runnable?, t: Throwable?) {
            try {
                activeCounter.decrementAndGet()
                completedCounter.incrementAndGet()
            } finally {
                super.afterExecute(r, t)
            }
        }
    }

    companion object {
        private fun namedThreadFactory(prefix: String): ThreadFactory {
            val seq = AtomicInteger(1)
            return ThreadFactory { runnable ->
                Thread(runnable, "$prefix-${seq.getAndIncrement()}").apply {
                    isDaemon = true
                    priority = (Thread.NORM_PRIORITY - 1).coerceAtLeast(Thread.MIN_PRIORITY)
                }
            }
        }
    }
}
