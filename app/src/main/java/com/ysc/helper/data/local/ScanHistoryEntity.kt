package com.ysc.helper.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Room 扫描历史轻量元数据实体：
 * 大体积结果树采用 GZIP 压缩写入内部存储 filesDir/snapshots/，
 * 既彻底告别 WebView localStorage 5MB 配额限制，又规避了 Android SQLite CursorWindow 2MB 单行上限崩溃！
 */
@Entity(
    tableName = "scan_history",
    indices = [Index(value = ["timestamp"])]
)
data class ScanHistoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val timestamp: Long,
    val durationMs: Long,
    val topLevelTotal: Int,
    val totalNodesScanned: Int,
    val availableTotal: Int,
    val availableSingles: Int,
    val availableMultis: Int,
    val exportableUniqueCount: Int,
    val avgLatencyMs: Long?,
    val snapshotFileName: String
)
