package com.ysc.helper.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * V3.0 统一历史记录实体（同时承载「影视源扫描 REPO_SCAN」与「直播源检测 LIVE_SCAN」）：
 * 大体积结果树与频道列表采用 GZIP 压缩写入内部存储 filesDir/snapshots/，
 * 既突破 WebView localStorage 5MB 配额限制，又规避 SQLite CursorWindow 2MB 单行上限。
 */
@Entity(
    tableName = "scan_history",
    indices = [Index(value = ["timestamp"]), Index(value = ["recordType"])]
)
data class ScanHistoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val recordType: String = TYPE_REPO,
    val timestamp: Long,
    val durationMs: Long,
    val topLevelTotal: Int,
    val totalNodesScanned: Int,
    val availableTotal: Int,
    val availableSingles: Int = 0,
    val availableMultis: Int = 0,
    val exportableUniqueCount: Int = 0,
    val avgLatencyMs: Long? = null,
    val listsOk: Int = 0,
    val listsTotal: Int = 0,
    val cctvAvailable: Int = 0,
    val cancelled: Boolean = false,
    val snapshotFileName: String
) {
    companion object {
        const val TYPE_REPO = "REPO_SCAN"
        const val TYPE_LIVE = "LIVE_SCAN"
        const val TYPE_COMIC = "COMIC_SCAN"
        const val TYPE_NOVEL = "NOVEL_SCAN"
        const val TYPE_MUSIC = "MUSIC_SCAN"
        const val TYPE_AUDIOBOOK = "AUDIOBOOK_SCAN"
        const val TYPE_DANMU = "DANMU_SCAN"
    }
}
