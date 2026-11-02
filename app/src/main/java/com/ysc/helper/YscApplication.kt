package com.ysc.helper

import android.app.Application
import com.ysc.helper.comic.ComicSourceEngine
import com.ysc.helper.data.local.AppDatabase
import com.ysc.helper.data.repository.RepoScanRepository
import com.ysc.helper.duanju.ShortDramaEngine
import com.ysc.helper.duanju.ShortDramaLibraryStore
import com.ysc.helper.engine.MultiThreadProbeEngine
import com.ysc.helper.engine.ThreadPoolManager
import com.ysc.helper.live.LiveStreamProbeEngine
import com.ysc.helper.localpack.TvBoxLocalPackager
import com.ysc.helper.network.ProbeHttpClient
import java.io.File

class YscApplication : Application() {

    lateinit var threadPoolManager: ThreadPoolManager
        private set

    lateinit var probeHttpClient: ProbeHttpClient
        private set

    lateinit var probeEngine: MultiThreadProbeEngine
        private set

    lateinit var liveProbeEngine: LiveStreamProbeEngine
        private set

    lateinit var localPackager: TvBoxLocalPackager
        private set

    lateinit var comicEngine: ComicSourceEngine
        private set

    lateinit var shortDramaEngine: ShortDramaEngine
        private set

    lateinit var dramaLibraryStore: ShortDramaLibraryStore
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
        localPackager = TvBoxLocalPackager(
            threadPoolManager = threadPoolManager,
            httpClient = probeHttpClient
        )
        comicEngine = ComicSourceEngine(
            threadPoolManager = threadPoolManager,
            httpClient = probeHttpClient
        )
        shortDramaEngine = ShortDramaEngine(
            threadPoolManager = threadPoolManager,
            httpClient = probeHttpClient
        )
        dramaLibraryStore = ShortDramaLibraryStore(
            storageFile = File(filesDir, "drama_library_v41.json")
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
