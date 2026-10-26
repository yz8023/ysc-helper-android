package com.ysc.helper.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.ysc.helper.YscApplication
import kotlinx.coroutines.flow.first

/**
 * 原生后台巡检 Worker（彻底解决旧版 WebView 切后台即被系统冻结定时器和断网的问题）：
 * 支持通过 WorkManager 在后台或前台服务通知栏持续运行全网多线程搜寻与测速归档。
 */
class BackgroundScanWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        const val WORK_NAME = "ysc_background_full_scan"
        private const val CHANNEL_ID = "ysc_scan_channel"
        private const val NOTIFICATION_ID = 1001
    }

    override suspend fun doWork(): Result {
        val app = applicationContext as? YscApplication ?: return Result.failure()
        ensureNotificationChannel()

        setForegroundAsync(createForegroundInfo("准备启动多线程搜寻..."))

        return try {
            val settings = app.repository.settingsFlow.first()
            val customSeeds = app.repository.customSeedsFlow.first()
            app.currentHttpsOnlyPolicy = settings.httpsOnly

            val output = app.probeEngine.executeFullScan(
                customSeeds = customSeeds,
                includeBuiltInSeeds = true,
                scrapeAggregators = true,
                settings = settings,
                onProgress = { prog ->
                    setProgressAsync(
                        workDataOf(
                            "stage" to prog.stage.title,
                            "percent" to prog.percent,
                            "currentUrl" to prog.currentUrl
                        )
                    )
                }
            )
            val savedId = app.repository.saveScanOutput(output)
            Result.success(
                workDataOf(
                    "historyId" to savedId,
                    "availableCount" to output.statistics.availableTotal
                )
            )
        } catch (e: Exception) {
            Result.failure(workDataOf("error" to (e.message ?: "后台验证异常")))
        }
    }

    private fun createForegroundInfo(progressText: String): ForegroundInfo {
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("影视仓接口助手 · 多线程验证中")
            .setContentText(progressText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureNotificationChannel() {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "线路多线程巡检服务",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "用于在后台持续执行影视仓接口测速验证"
            }
            nm.createNotificationChannel(channel)
        }
    }
}
