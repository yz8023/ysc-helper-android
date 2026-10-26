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
        private const val MAX_HISTORY_KEEP = 20
        private val KEY_CONCURRENCY = intPreferencesKey("max_concurrency")
        private val KEY_SAMPLES = intPreferencesKey("speed_samples")
        private val KEY_HTTPS_ONLY = booleanPreferencesKey("https_only")
        private val KEY_CUSTOM_SEEDS = stringPreferencesKey("custom_seeds_json")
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
        ProbeSettings(
            maxConcurrency = (prefs[KEY_CONCURRENCY] ?: 16).coerceIn(4, 32),
            speedSamples = (prefs[KEY_SAMPLES] ?: 1).coerceIn(1, 3),
            httpsOnly = prefs[KEY_HTTPS_ONLY] ?: false
        )
    }

    val customSeedsFlow: Flow<List<SeedLine>> = appContext.dataStore.data.map { prefs ->
        val raw = prefs[KEY_CUSTOM_SEEDS].orEmpty()
        if (raw.isBlank()) emptyList()
        else runCatching { snapshotJson.decodeFromString<List<SeedLine>>(raw) }.getOrDefault(emptyList())
    }

    suspend fun updateSettings(settings: ProbeSettings) {
        appContext.dataStore.edit { prefs ->
            prefs[KEY_CONCURRENCY] = settings.maxConcurrency.coerceIn(4, 32)
            prefs[KEY_SAMPLES] = settings.speedSamples.coerceIn(1, 3)
            prefs[KEY_HTTPS_ONLY] = settings.httpsOnly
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
     * 异步 GZIP 压缩持久化完整结果树 + Room 索引元数据，自动清理超出上限的旧快照文件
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
        val rawBytes = snapshotJson.encodeToString(payload).toByteArray(Charsets.UTF_8)
        GZIPOutputStream(targetFile.outputStream().buffered()).use { gzip ->
            gzip.write(rawBytes)
        }

        val entity = ScanHistoryEntity(
            timestamp = now,
            durationMs = output.durationMs,
            topLevelTotal = output.statistics.topLevelTotal,
            totalNodesScanned = output.statistics.totalNodesScanned,
            availableTotal = output.statistics.availableTotal,
            availableSingles = output.statistics.availableSingles,
            availableMultis = output.statistics.availableMultis,
            exportableUniqueCount = output.statistics.exportableUniqueCount,
            avgLatencyMs = output.statistics.avgLatencyMs,
            snapshotFileName = fileName
        )
        val id = historyDao.insert(entity)

        // 自动淘汰超过 20 条的历史快照，连同磁盘 GZIP 文件一并回收
        val overflows = historyDao.getOverflowRecords(MAX_HISTORY_KEEP)
        overflows.forEach { old ->
            File(snapshotsDir, old.snapshotFileName).delete()
            historyDao.deleteById(old.id)
        }
        id
    }

    suspend fun loadLatestSnapshot(): Pair<ScanHistoryEntity, PersistedSnapshot>? = withContext(Dispatchers.IO) {
        val latest = historyDao.getLatest() ?: return@withContext null
        val snap = readSnapshotFile(latest.snapshotFileName) ?: return@withContext null
        latest to snap
    }

    suspend fun loadSnapshotById(id: Long): Pair<ScanHistoryEntity, PersistedSnapshot>? = withContext(Dispatchers.IO) {
        val entity = historyDao.getById(id) ?: return@withContext null
        val snap = readSnapshotFile(entity.snapshotFileName) ?: return@withContext null
        entity to snap
    }

    suspend fun deleteHistoryById(id: Long) = withContext(Dispatchers.IO) {
        val entity = historyDao.getById(id)
        if (entity != null) {
            File(snapshotsDir, entity.snapshotFileName).delete()
            historyDao.deleteById(id)
        }
    }

    fun formatExportConfigJson(config: ExportedUrlsConfig): String {
        return prettyExportJson.encodeToString(config)
    }

    private fun readSnapshotFile(fileName: String): PersistedSnapshot? {
        val file = File(snapshotsDir, fileName)
        if (!file.exists()) return null
        return runCatching {
            val jsonText = GZIPInputStream(file.inputStream().buffered()).bufferedReader(Charsets.UTF_8).use {
                it.readText()
            }
            snapshotJson.decodeFromString<PersistedSnapshot>(jsonText)
        }.getOrNull()
    }
}
