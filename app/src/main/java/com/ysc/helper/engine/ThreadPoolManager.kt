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
 * V3.1 高吞吐四层物理隔离线程池调度管理器：
 * 1. scrapeExecutor   — 聚合页与直播订阅列表并发拉取线程池（支持 16 路并发拉取）
 * 2. probeIoExecutor  — 线路探测与直播流测速协调线程池（支持运行时动态调整并发线程数 4~64）
 * 3. cpuParseExecutor — CPU 密集型解析池（词法剥离、M3U/TXT 百万字符解析、图片隐写与 AES 解密）
 * 4. networkDispatcherExecutor — OkHttp 高并发异步 Socket 读写池（最高 256 线程 + CallerRuns 兜底防拒绝）
 */
class ThreadPoolManager(initialConcurrency: Int = 24) : Closeable {

    private val activeScrapeCount = AtomicInteger(0)
    private val activeProbeIoCount = AtomicInteger(0)
    private val activeCpuCount = AtomicInteger(0)
    private val completedTotalCount = AtomicLong(0L)

    @Volatile
    var configuredConcurrency: Int = initialConcurrency.coerceIn(4, 64)
        private set

    private val cpuCores: Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)

    /** 1. 聚合页与直播源列表并发抓取池 */
    val scrapeExecutor: ThreadPoolExecutor = InstrumentedThreadPoolExecutor(
        corePoolSize = 10,
        maxPoolSize = 16,
        keepAliveSeconds = 30L,
        workQueue = LinkedBlockingQueue(),
        threadPrefix = "ysc-scrape",
        activeCounter = activeScrapeCount,
        completedCounter = completedTotalCount
    )

    /** 2. 线路递归探测与直播流高并发测速池（解锁上限至 64 线程） */
    val probeIoExecutor: ThreadPoolExecutor = InstrumentedThreadPoolExecutor(
        corePoolSize = configuredConcurrency,
        maxPoolSize = 64,
        keepAliveSeconds = 45L,
        workQueue = LinkedBlockingQueue(),
        threadPrefix = "ysc-probe-io",
        activeCounter = activeProbeIoCount,
        completedCounter = completedTotalCount
    )

    /** 3. CPU 密集型解析池 */
    val cpuParseExecutor: ThreadPoolExecutor = InstrumentedThreadPoolExecutor(
        corePoolSize = cpuCores,
        maxPoolSize = cpuCores,
        keepAliveSeconds = 60L,
        workQueue = LinkedBlockingQueue(),
        threadPrefix = "ysc-cpu-parse",
        activeCounter = activeCpuCount,
        completedCounter = completedTotalCount
    )

    /** 4. OkHttp 异步网络 I/O 分发池（扩容至 256 线程并附带 CallerRunsPolicy，杜绝高并发直播流采样时触发拒绝异常） */
    val networkDispatcherExecutor: ExecutorService = ThreadPoolExecutor(
        8,
        256,
        60L,
        TimeUnit.SECONDS,
        SynchronousQueue(),
        namedThreadFactory("ysc-okhttp-net"),
        ThreadPoolExecutor.CallerRunsPolicy()
    )

    val scrapeDispatcher: CoroutineDispatcher = scrapeExecutor.asCoroutineDispatcher()
    val probeIoDispatcher: CoroutineDispatcher = probeIoExecutor.asCoroutineDispatcher()
    val cpuParseDispatcher: CoroutineDispatcher = cpuParseExecutor.asCoroutineDispatcher()

    @Synchronized
    fun updateConcurrency(newConcurrency: Int) {
        val target = newConcurrency.coerceIn(4, 64)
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
