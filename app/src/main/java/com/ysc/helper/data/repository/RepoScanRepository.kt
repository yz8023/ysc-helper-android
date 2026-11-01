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
import com.ysc.helper.model.ExportedUrlsConfig
import com.ysc.helper.model.LiveScanSnapshot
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
        private const val MAX_HISTORY_KEEP = 30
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
