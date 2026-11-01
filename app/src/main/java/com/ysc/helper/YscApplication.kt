package com.ysc.helper

import android.app.Application
import com.ysc.helper.data.local.AppDatabase
import com.ysc.helper.data.repository.RepoScanRepository
import com.ysc.helper.engine.MultiThreadProbeEngine
import com.ysc.helper.engine.ThreadPoolManager
import com.ysc.helper.live.LiveStreamProbeEngine
import com.ysc.helper.network.ProbeHttpClient

class YscApplication : Application() {

    lateinit var threadPoolManager: ThreadPoolManager
        private set

    lateinit var probeHttpClient: ProbeHttpClient
        private set

    lateinit var probeEngine: MultiThreadProbeEngine
        private set

    lateinit var liveProbeEngine: LiveStreamProbeEngine
        private set

    lateinit var repository: RepoScanRepository
        private set

    @Volatile
    var currentHttpsOnlyPolicy: Boolean = false

    override fun onCreate() {
        super.onCreate()
        threadPoolManager = ThreadPoolManager(initialConcurrency = 16)
        probeHttpClient = ProbeHttpClient(
            threadPoolManager = threadPoolManager,
            httpsOnlyProvider = { currentHttpsOnlyPolicy }
        )
        probeEngine = MultiThreadProbeEngine(
            threadPoolManager = threadPoolManager,
            httpClient = probeHttpClient
        )
        liveProbeEngine = LiveStreamProbeEngine(
            threadPoolManager = threadPoolManager,
            httpClient = probeHttpClient
        )
        val db = AppDatabase.getInstance(this)
        repository = RepoScanRepository(
            appContext = this,
            historyDao = db.scanHistoryDao()
        )
    }

    override fun onTerminate() {
        super.onTerminate()
        threadPoolManager.close()
    }
}
