package com.ysc.helper.data.repository

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ysc.helper.data.local.ScanHistoryDao
import com.ysc.helper.data.local.ScanHistoryEntity
import com.ysc.helper.engine.MultiThreadProbeEngine
import com.ysc.helper.model.AudioSourceKind
import com.ysc.helper.model.AudioSourceSnapshot
import com.ysc.helper.model.ComicScanSnapshot
import com.ysc.helper.model.ComicSourceOrigin
import com.ysc.helper.model.DanmuSourceItem
import com.ysc.helper.model.ExportedUrlsConfig
import com.ysc.helper.model.LiveScanSnapshot
import com.ysc.helper.model.NovelScanSnapshot
import com.ysc.helper.model.ProbeSettings
import com.ysc.helper.model.RepoNode
import com.ysc.helper.model.ScanStatistics
import com.ysc.helper.model.SeedLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

private val Context.dataStore by preferencesDataStore(name = "ysc_settings")

class RepoScanRepository(
    private val appContext: Context,
    private val historyDao: ScanHistoryDao
) {
    companion object {
        private const val MAX_HISTORY_KEEP = 80
        private val KEY_CONCURRENCY = intPreferencesKey("max_concurrency")
        private val KEY_SAMPLES = intPreferencesKey("speed_samples")
        private val KEY_HTTPS_ONLY = booleanPreferencesKey("https_only")
        private val KEY_LIVE_MODE = stringPreferencesKey("live_probe_mode")
        private val KEY_SKIP_IPV6 = booleanPreferencesKey("skip_unreachable_ipv6")
        private val KEY_CUSTOM_SEEDS = stringPreferencesKey("custom_seeds_json")
        private val KEY_BATCH_INPUT = stringPreferencesKey("batch_input_text")
        private val KEY_DISCOVERED_LIVES = stringPreferencesKey("discovered_lives_json")
    }

    @Serializable
    data class PersistedSnapshot(
        val roots: List<RepoNode>,
        val exportedConfig: ExportedUrlsConfig,
        val statistics: ScanStatistics
    )

    private val snapshotJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val prettyExportJson = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    private val snapshotsDir: File by lazy {
        File(appContext.filesDir, "snapshots").apply { mkdirs() }
    }

    val historyFlow: Flow<List<ScanHistoryEntity>> = historyDao.observeAll()

    val settingsFlow: Flow<ProbeSettings> = appContext.dataStore.data.map { prefs ->
        val modeStr = prefs[KEY_LIVE_MODE]
        val mode = runCatching {
            if (modeStr != null) com.ysc.helper.model.LiveProbeMode.valueOf(modeStr)
            else com.ysc.helper.model.LiveProbeMode.FAST_TURBO
        }.getOrDefault(com.ysc.helper.model.LiveProbeMode.FAST_TURBO)

        ProbeSettings(
            maxConcurrency = (prefs[KEY_CONCURRENCY] ?: 24).coerceIn(4, 64),
            speedSamples = (prefs[KEY_SAMPLES] ?: 1).coerceIn(1, 3),
            httpsOnly = prefs[KEY_HTTPS_ONLY] ?: false,
            liveProbeMode = mode,
            skipUnreachableIpv6 = prefs[KEY_SKIP_IPV6] ?: true
        )
    }

    val customSeedsFlow: Flow<List<SeedLine>> = appContext.dataStore.data.map { prefs ->
        val raw = prefs[KEY_CUSTOM_SEEDS].orEmpty()
        if (raw.isBlank()) emptyList()
        else runCatching { snapshotJson.decodeFromString<List<SeedLine>>(raw) }.getOrDefault(emptyList())
    }

    val batchInputTextFlow: Flow<String> = appContext.dataStore.data.map { prefs ->
        prefs[KEY_BATCH_INPUT].orEmpty()
    }

    val discoveredLiveUrlsFlow: Flow<List<String>> = appContext.dataStore.data.map { prefs ->
        val raw = prefs[KEY_DISCOVERED_LIVES].orEmpty()
        if (raw.isBlank()) emptyList()
        else runCatching { snapshotJson.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
    }

    suspend fun updateSettings(settings: ProbeSettings) {
        appContext.dataStore.edit { prefs ->
            prefs[KEY_CONCURRENCY] = settings.maxConcurrency.coerceIn(4, 64)
            prefs[KEY_SAMPLES] = settings.speedSamples.coerceIn(1, 3)
            prefs[KEY_HTTPS_ONLY] = settings.httpsOnly
            prefs[KEY_LIVE_MODE] = settings.liveProbeMode.name
            prefs[KEY_SKIP_IPV6] = settings.skipUnreachableIpv6
        }
    }

    suspend fun saveBatchInputText(text: String) {
        appContext.dataStore.edit { prefs ->
            prefs[KEY_BATCH_INPUT] = text
        }
    }

    suspend fun addCustomSeed(seed: SeedLine) {
        val current = customSeedsFlow.first().toMutableList()
        current.removeAll { it.url.trim().equals(seed.url.trim(), ignoreCase = true) }
        current.add(0, seed.copy(isCustom = true))
        appContext.dataStore.edit { prefs ->
            prefs[KEY_CUSTOM_SEEDS] = snapshotJson.encodeToString(current)
        }
    }

    suspend fun removeCustomSeed(url: String) {
        val current = customSeedsFlow.first().filterNot { it.url == url }
        appContext.dataStore.edit { prefs ->
            prefs[KEY_CUSTOM_SEEDS] = snapshotJson.encodeToString(current)
        }
    }

    /**
     * 持久化影视源（REPO_SCAN）扫描快照（含中途停止的部分结果）
     */
    suspend fun saveScanOutput(output: MultiThreadProbeEngine.PipelineOutput): Long = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val fileName = "scan_${now}.json.gz"
        val targetFile = File(snapshotsDir, fileName)

        val payload = PersistedSnapshot(
            roots = output.roots,
            exportedConfig = output.exportedConfig,
            statistics = output.statistics
        )
        writeGzipJson(targetFile, snapshotJson.encodeToString(payload))

        if (output.discoveredLiveUrls.isNotEmpty()) {
            val mergedLives = (output.discoveredLiveUrls + discoveredLiveUrlsFlow.first())
                .distinct()
                .take(30)
            appContext.dataStore.edit { prefs ->
                prefs[KEY_DISCOVERED_LIVES] = snapshotJson.encodeToString(mergedLives)
            }
        }

        val entity = ScanHistoryEntity(
            recordType = ScanHistoryEntity.TYPE_REPO,
            timestamp = now,
            durationMs = output.durationMs,
            topLevelTotal = output.statistics.topLevelTotal,
            totalNodesScanned = output.statistics.totalNodesScanned,
            availableTotal = output.statistics.availableTotal,
            availableSingles = output.statistics.availableSingles,
            availableMultis = output.statistics.availableMultis,
            exportableUniqueCount = output.statistics.exportableUniqueCount,
            avgLatencyMs = output.statistics.avgLatencyMs,
            cancelled = output.cancelled,
            snapshotFileName = fileName
        )
        val id = historyDao.insert(entity)
        pruneOverflowRecords()
        id
    }

    /**
     * 持久化直播源（LIVE_SCAN）扫描快照
     */
    suspend fun saveLiveSnapshot(snapshot: LiveScanSnapshot, cancelled: Boolean = false): Long =
        withContext(Dispatchers.IO) {
            val now = snapshot.timestamp
            val fileName = "live_${now}.json.gz"
            val targetFile = File(snapshotsDir, fileName)

            writeGzipJson(targetFile, snapshotJson.encodeToString(snapshot))

            val entity = ScanHistoryEntity(
                recordType = ScanHistoryEntity.TYPE_LIVE,
                timestamp = now,
                durationMs = snapshot.durationMs,
                topLevelTotal = snapshot.groups.size,
                totalNodesScanned = snapshot.probedCount,
                availableTotal = snapshot.availableCount,
                listsOk = snapshot.listsOk,
                listsTotal = snapshot.listsTotal,
                cctvAvailable = snapshot.cctvAvailableCount,
                cancelled = cancelled || snapshot.incompleteCount > 0,
                snapshotFileName = fileName
            )
            val id = historyDao.insert(entity)
            pruneOverflowRecords()
            id
        }

    suspend fun loadLatestSnapshot(): Pair<ScanHistoryEntity, PersistedSnapshot>? = withContext(Dispatchers.IO) {
        val latest = historyDao.getLatestByType(ScanHistoryEntity.TYPE_REPO) ?: return@withContext null
        val snap = readSnapshotFile<PersistedSnapshot>(latest.snapshotFileName) ?: return@withContext null
        latest to snap
    }

    suspend fun loadLatestLiveSnapshot(): Pair<ScanHistoryEntity, LiveScanSnapshot>? = withContext(Dispatchers.IO) {
        val latest = historyDao.getLatestByType(ScanHistoryEntity.TYPE_LIVE) ?: return@withContext null
        val snap = readSnapshotFile<LiveScanSnapshot>(latest.snapshotFileName) ?: return@withContext null
        latest to snap
    }

    suspend fun loadSnapshotById(id: Long): Pair<ScanHistoryEntity, PersistedSnapshot>? = withContext(Dispatchers.IO) {
        val entity = historyDao.getById(id) ?: return@withContext null
        val snap = readSnapshotFile<PersistedSnapshot>(entity.snapshotFileName) ?: return@withContext null
        entity to snap
    }

    suspend fun loadLiveSnapshotById(id: Long): Pair<ScanHistoryEntity, LiveScanSnapshot>? =
        withContext(Dispatchers.IO) {
            val entity = historyDao.getById(id) ?: return@withContext null
            val snap = readSnapshotFile<LiveScanSnapshot>(entity.snapshotFileName) ?: return@withContext null
            entity to snap
        }

    /**
     * 持久化漫画源（COMIC_SCAN）扫描快照（含异次元与开源阅读双格式计数）
     */
    suspend fun saveComicSnapshot(snapshot: ComicScanSnapshot, cancelled: Boolean = false): Long =
        withContext(Dispatchers.IO) {
            val now = snapshot.timestamp.takeIf { it > 0L } ?: System.currentTimeMillis()
            val fileName = "comic_${now}.json.gz"
            writeGzipJson(File(snapshotsDir, fileName), snapshotJson.encodeToString(snapshot))
            val yiciOk = snapshot.items.count { it.available && it.origin == ComicSourceOrigin.YICIYUAN }
            val legOk = snapshot.items.count { it.available && it.origin == ComicSourceOrigin.LEGADO }
            val avgLat = snapshot.items.filter { it.available && it.latencyMs > 0L }
                .map { it.latencyMs }
                .takeIf { it.isNotEmpty() }
                ?.average()?.toLong()
            val entity = ScanHistoryEntity(
                recordType = ScanHistoryEntity.TYPE_COMIC,
                timestamp = now,
                durationMs = snapshot.durationMs,
                topLevelTotal = snapshot.totalDiscovered,
                totalNodesScanned = snapshot.items.size,
                availableTotal = snapshot.availableCount,
                availableSingles = yiciOk,
                availableMultis = legOk,
                exportableUniqueCount = snapshot.availableCount,
                avgLatencyMs = avgLat,
                cancelled = cancelled,
                snapshotFileName = fileName
            )
            val id = historyDao.insert(entity)
            pruneOverflowRecords()
            id
        }

    /**
     * 持久化小说源（NOVEL_SCAN）扫描快照（含成人书源专组独立统计）
     */
    suspend fun saveNovelSnapshot(snapshot: NovelScanSnapshot, cancelled: Boolean = false): Long =
        withContext(Dispatchers.IO) {
            val now = snapshot.timestamp.takeIf { it > 0L } ?: System.currentTimeMillis()
            val fileName = "novel_${now}.json.gz"
            writeGzipJson(File(snapshotsDir, fileName), snapshotJson.encodeToString(snapshot))
            val avgLat = snapshot.items.filter { it.available && it.latencyMs > 0L }
                .map { it.latencyMs }
                .takeIf { it.isNotEmpty() }
                ?.average()?.toLong()
            val entity = ScanHistoryEntity(
                recordType = ScanHistoryEntity.TYPE_NOVEL,
                timestamp = now,
                durationMs = snapshot.durationMs,
                topLevelTotal = snapshot.totalDiscovered,
                totalNodesScanned = snapshot.items.size,
                availableTotal = snapshot.availableCount,
                availableSingles = snapshot.items.count { it.available && !it.isAdultGroup },
                availableMultis = snapshot.items.count { it.available && it.isAdultGroup },
                exportableUniqueCount = snapshot.availableCount,
                avgLatencyMs = avgLat,
                cancelled = cancelled,
                snapshotFileName = fileName
            )
            val id = historyDao.insert(entity)
            pruneOverflowRecords()
            id
        }

    /**
     * 持久化音乐源（MUSIC_SCAN）或听书源（AUDIOBOOK_SCAN）扫描快照
     */
    suspend fun saveAudioSnapshot(
        kind: AudioSourceKind,
        snapshot: AudioSourceSnapshot,
        cancelled: Boolean = false
    ): Long = withContext(Dispatchers.IO) {
        val now = snapshot.timestamp.takeIf { it > 0L } ?: System.currentTimeMillis()
        val prefix = if (kind == AudioSourceKind.MUSIC) "music" else "audiobook"
        val recType = if (kind == AudioSourceKind.MUSIC) ScanHistoryEntity.TYPE_MUSIC else ScanHistoryEntity.TYPE_AUDIOBOOK
        val fileName = "${prefix}_${now}.json.gz"
        writeGzipJson(File(snapshotsDir, fileName), snapshotJson.encodeToString(snapshot))
        val avgLat = snapshot.items.filter { it.available && it.latencyMs > 0L }
            .map { it.latencyMs }
            .takeIf { it.isNotEmpty() }
            ?.average()?.toLong()
        val entity = ScanHistoryEntity(
            recordType = recType,
            timestamp = now,
            durationMs = snapshot.durationMs,
            topLevelTotal = snapshot.totalCount,
            totalNodesScanned = snapshot.items.size,
            availableTotal = snapshot.availableCount,
            exportableUniqueCount = snapshot.availableCount,
            avgLatencyMs = avgLat,
            cancelled = cancelled,
            snapshotFileName = fileName
        )
        val id = historyDao.insert(entity)
        pruneOverflowRecords()
        id
    }

    /**
     * 持久化弹幕源（DANMU_SCAN）扫描快照
     */
    suspend fun saveDanmuSnapshot(
        items: List<DanmuSourceItem>,
        durationMs: Long = 0L
    ): Long = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val fileName = "danmu_${now}.json.gz"
        writeGzipJson(File(snapshotsDir, fileName), snapshotJson.encodeToString(items))
        val okCnt = items.count { it.available }
        val avgLat = items.filter { it.available && it.latencyMs > 0L }
            .map { it.latencyMs }
            .takeIf { it.isNotEmpty() }
            ?.average()?.toLong()
        val entity = ScanHistoryEntity(
            recordType = ScanHistoryEntity.TYPE_DANMU,
            timestamp = now,
            durationMs = durationMs,
            topLevelTotal = items.size,
            totalNodesScanned = items.size,
            availableTotal = okCnt,
            exportableUniqueCount = okCnt,
            avgLatencyMs = avgLat,
            cancelled = false,
            snapshotFileName = fileName
        )
        val id = historyDao.insert(entity)
        pruneOverflowRecords()
        id
    }

    suspend fun loadLatestComicSnapshot(): ComicScanSnapshot? = withContext(Dispatchers.IO) {
        val latest = historyDao.getLatestByType(ScanHistoryEntity.TYPE_COMIC) ?: return@withContext null
        readSnapshotFile<ComicScanSnapshot>(latest.snapshotFileName)
    }

    suspend fun loadComicSnapshotById(id: Long): ComicScanSnapshot? = withContext(Dispatchers.IO) {
        val entity = historyDao.getById(id) ?: return@withContext null
        readSnapshotFile<ComicScanSnapshot>(entity.snapshotFileName)
    }

    suspend fun loadLatestNovelSnapshot(): NovelScanSnapshot? = withContext(Dispatchers.IO) {
        val latest = historyDao.getLatestByType(ScanHistoryEntity.TYPE_NOVEL) ?: return@withContext null
        readSnapshotFile<NovelScanSnapshot>(latest.snapshotFileName)
    }

    suspend fun loadNovelSnapshotById(id: Long): NovelScanSnapshot? = withContext(Dispatchers.IO) {
        val entity = historyDao.getById(id) ?: return@withContext null
        readSnapshotFile<NovelScanSnapshot>(entity.snapshotFileName)
    }

    suspend fun loadLatestAudioSnapshot(kind: AudioSourceKind): AudioSourceSnapshot? = withContext(Dispatchers.IO) {
        val recType = if (kind == AudioSourceKind.MUSIC) ScanHistoryEntity.TYPE_MUSIC else ScanHistoryEntity.TYPE_AUDIOBOOK
        val latest = historyDao.getLatestByType(recType) ?: return@withContext null
        readSnapshotFile<AudioSourceSnapshot>(latest.snapshotFileName)
    }

    suspend fun loadAudioSnapshotById(id: Long): AudioSourceSnapshot? = withContext(Dispatchers.IO) {
        val entity = historyDao.getById(id) ?: return@withContext null
        readSnapshotFile<AudioSourceSnapshot>(entity.snapshotFileName)
    }

    suspend fun loadLatestDanmuSnapshot(): List<DanmuSourceItem>? = withContext(Dispatchers.IO) {
        val latest = historyDao.getLatestByType(ScanHistoryEntity.TYPE_DANMU) ?: return@withContext null
        readSnapshotFile<List<DanmuSourceItem>>(latest.snapshotFileName)
    }

    suspend fun loadDanmuSnapshotById(id: Long): List<DanmuSourceItem>? = withContext(Dispatchers.IO) {
        val entity = historyDao.getById(id) ?: return@withContext null
        readSnapshotFile<List<DanmuSourceItem>>(entity.snapshotFileName)
    }

    /**
     * 解压并提取任意历史快照的完整明细条目：(标题与分组, URL与延迟说明, 是否可用)
     */
    suspend fun inspectSnapshotItems(
        entity: ScanHistoryEntity
    ): List<Triple<String, String, Boolean>> = withContext(Dispatchers.IO) {
        when (entity.recordType) {
            ScanHistoryEntity.TYPE_REPO -> {
                val snap = readSnapshotFile<PersistedSnapshot>(entity.snapshotFileName) ?: return@withContext emptyList()
                val out = ArrayList<Triple<String, String, Boolean>>()
                fun walk(nodes: List<RepoNode>, depth: Int) {
                    for (n in nodes) {
                        val prefix = if (depth > 0) "└ ".repeat(depth.coerceAtMost(2)) else ""
                        val lat = n.totalMs?.let { "${it}ms" } ?: "-"
                        out.add(Triple("$prefix${n.name} [${n.kind.label}]", "${n.url} ($lat)", n.available))
                        if (n.children.isNotEmpty()) walk(n.children, depth + 1)
                    }
                }
                walk(snap.roots, 0)
                out
            }
            ScanHistoryEntity.TYPE_LIVE -> {
                val snap = readSnapshotFile<LiveScanSnapshot>(entity.snapshotFileName) ?: return@withContext emptyList()
                snap.groups.flatMap { grp ->
                    grp.items.map { ch ->
                        val lat = if (ch.ttfbMs > 0) "${ch.ttfbMs}ms" else "-"
                        Triple("[${grp.name}] ${ch.name}", "${ch.url} ($lat)", ch.ok)
                    }
                }
            }
            ScanHistoryEntity.TYPE_COMIC -> {
                val snap = readSnapshotFile<ComicScanSnapshot>(entity.snapshotFileName) ?: return@withContext emptyList()
                snap.items.map { c ->
                    Triple("[${c.origin.label}] ${c.name}", "${c.url} (${c.latencyMs}ms)", c.available)
                }
            }
            ScanHistoryEntity.TYPE_NOVEL -> {
                val snap = readSnapshotFile<NovelScanSnapshot>(entity.snapshotFileName) ?: return@withContext emptyList()
                snap.items.map { n ->
                    Triple("[${n.group}] ${n.name}", "${n.url} (${n.latencyMs}ms)", n.available)
                }
            }
            ScanHistoryEntity.TYPE_MUSIC, ScanHistoryEntity.TYPE_AUDIOBOOK -> {
                val snap = readSnapshotFile<AudioSourceSnapshot>(entity.snapshotFileName) ?: return@withContext emptyList()
                snap.items.map { a ->
                    Triple(a.name, "${a.url} (${a.latencyMs}ms)", a.available)
                }
            }
            ScanHistoryEntity.TYPE_DANMU -> {
                val list = readSnapshotFile<List<DanmuSourceItem>>(entity.snapshotFileName) ?: return@withContext emptyList()
                list.map { d ->
                    Triple(d.name, "${d.url} (${d.latencyMs}ms)", d.available)
                }
            }
            else -> emptyList()
        }
    }

    suspend fun deleteHistoryById(id: Long) = withContext(Dispatchers.IO) {
        val entity = historyDao.getById(id)
        if (entity != null) {
            File(snapshotsDir, entity.snapshotFileName).delete()
            historyDao.deleteById(id)
        }
    }

    suspend fun clearAllHistory() = withContext(Dispatchers.IO) {
        snapshotsDir.listFiles()?.forEach { it.delete() }
        historyDao.deleteAll()
    }

    fun formatExportConfigJson(config: ExportedUrlsConfig): String {
        return prettyExportJson.encodeToString(config)
    }

    private suspend fun pruneOverflowRecords() {
        val overflows = historyDao.getOverflowRecords(MAX_HISTORY_KEEP)
        overflows.forEach { old ->
            File(snapshotsDir, old.snapshotFileName).delete()
            historyDao.deleteById(old.id)
        }
    }

    private fun writeGzipJson(file: File, jsonText: String) {
        val rawBytes = jsonText.toByteArray(Charsets.UTF_8)
        GZIPOutputStream(file.outputStream().buffered()).use { gzip ->
            gzip.write(rawBytes)
        }
    }

    private inline fun <reified T> readSnapshotFile(fileName: String): T? {
        val file = File(snapshotsDir, fileName)
        if (!file.exists()) return null
        return runCatching {
            val jsonText = GZIPInputStream(file.inputStream().buffered()).bufferedReader(Charsets.UTF_8).use {
                it.readText()
            }
            snapshotJson.decodeFromString<T>(jsonText)
        }.getOrNull()
    }
}
