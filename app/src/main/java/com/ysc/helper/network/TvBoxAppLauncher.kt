package com.ysc.helper.network

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import java.util.Locale

/**
 * V4.1 影视仓 / TVBox / OK影视 / 宝盒 本机客户端智能识别与一键唤起工具
 */
object TvBoxAppLauncher {

    data class InstalledTvBoxApp(
        val packageName: String,
        val appLabel: String
    )

    /** 主流影视仓、TVBox、OK影视、宝盒、FongMi 客户端包名白名单（按手机端常见度优先排序） */
    val KNOWN_TVBOX_PACKAGES: List<Pair<String, String>> = listOf(
        "com.mygithub0.tvbox0.osdX" to "影视仓",
        "com.mygithub0.tvbox0.oscX" to "影视仓",
        "com.github.tvbox.osc" to "TVBox / 影视仓",
        "com.github.tvbox.osc.tk" to "TVBox Takagen99",
        "com.github.tvbox.osc.bh" to "宝盒 / 影视仓",
        "com.fongmi.android.tv" to "OK影视 / 蜂蜜影视",
        "com.fongmi.android.mobile" to "OK影视手机版",
        "com.ok.tv.mobile" to "OK影视",
        "com.ok.tv" to "OK影视TV",
        "top.cyixlq.tvbox" to "TVBox",
        "com.tvbox.osc" to "影视仓",
        "com.宝盒.osc" to "宝盒"
    )

    private val LABEL_KEYWORDS = listOf("影视仓", "tvbox", "ok影视", "蜂蜜影视", "宝盒")

    fun detectInstalledTvBoxApp(context: Context): InstalledTvBoxApp? {
        val pm = context.packageManager

        // 1. 优先精确匹配已知影视仓/TVBox/OK影视包名
        for ((pkg, fallbackLabel) in KNOWN_TVBOX_PACKAGES) {
            val launchIntent = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull()
            if (launchIntent != null) {
                val realLabel = runCatching {
                    val ai = pm.getApplicationInfo(pkg, 0)
                    pm.getApplicationLabel(ai).toString()
                }.getOrDefault(fallbackLabel)
                return InstalledTvBoxApp(packageName = pkg, appLabel = realLabel)
            }
        }

        // 2. 兜底扫描桌面可启动应用名称（适配各类改包名版影视仓/OK影视）
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = runCatching {
            pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)
        }.getOrDefault(emptyList())

        for (ri in activities) {
            val pkg = ri.activityInfo?.packageName.orEmpty()
            if (pkg.isBlank() || pkg == context.packageName) continue
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault("")
            val low = "$label $pkg".lowercase(Locale.ROOT)
            if (LABEL_KEYWORDS.any { low.contains(it) }) {
                return InstalledTvBoxApp(packageName = pkg, appLabel = label.ifBlank { pkg })
            }
        }

        return null
    }

    fun launchTvBoxApp(context: Context, packageName: String): Boolean {
        val launchIntent = runCatching {
            context.packageManager.getLaunchIntentForPackage(packageName)
        }.getOrNull() ?: return false
        return runCatching {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
            true
        }.getOrDefault(false)
    }
}
