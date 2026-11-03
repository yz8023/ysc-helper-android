package com.ysc.helper

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ysc.helper.model.ComicSourceOrigin
import com.ysc.helper.ui.screens.MainScreen
import com.ysc.helper.ui.theme.YscHelperTheme
import com.ysc.helper.viewmodel.MainViewModel

/**
 * 纯原生 Jetpack Compose 主入口 Activity
 * V5.1 全能媒体工作站：8项核心升级全面落地（漫画提前预载&亮度、小说左右/自动翻页&精准偏移记忆&成人源专组、
 * 7类全量扫描历史&多源搜书、源在上分类在下双层规范、源中心上滑收拢、万章滑条跳章、离线小说广告&涉黄网址检测、音乐下载&同步LRC歌词）
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            YscHelperTheme {
                val mainViewModel: MainViewModel = viewModel()

                val saveJsonLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("application/json")
                ) { targetUri ->
                    if (targetUri != null) mainViewModel.writeExportConfigToUri(targetUri)
                }

                val saveBclLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("application/octet-stream")
                ) { targetUri ->
                    if (targetUri != null) mainViewModel.writeExportBclToUri(targetUri)
                }

                val saveLocalPackZipLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("application/zip")
                ) { targetUri ->
                    if (targetUri != null) mainViewModel.writeLocalPackZipToUri(targetUri)
                }

                val saveM3uLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("audio/x-mpegurl")
                ) { targetUri ->
                    if (targetUri != null) mainViewModel.writeExportM3uToUri(targetUri)
                }

                val saveDramaJsonLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("application/json")
                ) { targetUri ->
                    if (targetUri != null) mainViewModel.writeExportDramaJsonToUri(targetUri)
                }

                val saveDramaBclLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("application/octet-stream")
                ) { targetUri ->
                    if (targetUri != null) mainViewModel.writeExportDramaBclToUri(targetUri)
                }

                val saveDirectSingleJsonLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("application/json")
                ) { targetUri ->
                    if (targetUri != null) mainViewModel.writeStandaloneTvBoxDirectSingleToUri(targetUri)
                }

                val saveYiciyuanComicLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("application/json")
                ) { targetUri ->
                    if (targetUri != null) mainViewModel.writeExportComicJsonToUri(targetUri, ComicSourceOrigin.YICIYUAN)
                }

                val saveLegadoComicLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("application/json")
                ) { targetUri ->
                    if (targetUri != null) mainViewModel.writeExportComicJsonToUri(targetUri, ComicSourceOrigin.LEGADO)
                }

                val saveNovelLegadoLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("application/json")
                ) { targetUri ->
                    if (targetUri != null) mainViewModel.writeExportNovelLegadoJsonToUri(targetUri)
                }

                val saveMusicSourcesLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("application/json")
                ) { targetUri ->
                    if (targetUri != null) mainViewModel.writeExportMusicSourcesToUri(targetUri)
                }

                val saveAudiobookSourcesLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("application/json")
                ) { targetUri ->
                    if (targetUri != null) mainViewModel.writeExportAudiobookSourcesToUri(targetUri)
                }

                val saveOfflineNovelTxtLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("text/plain")
                ) { targetUri ->
                    if (targetUri != null) mainViewModel.writePendingOfflineNovelTxtToUri(targetUri)
                }

                val saveOfflineMusicLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("audio/*")
                ) { targetUri ->
                    if (targetUri != null) mainViewModel.writePendingOfflineMusicToUri(targetUri)
                }

                val openLocalLrcLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { sourceUri ->
                    if (sourceUri != null) mainViewModel.importCustomLrcFromUri(sourceUri)
                }

                val saveFavoritesBackupLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("application/json")
                ) { targetUri ->
                    if (targetUri != null) mainViewModel.writeGlobalFavoritesBackupToUri(targetUri)
                }

                val saveScanBackupLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("application/json")
                ) { targetUri ->
                    if (targetUri != null) mainViewModel.writeScanDataBackupToUri(targetUri)
                }

                val openScanBackupLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { sourceUri ->
                    if (sourceUri != null) mainViewModel.importScanDataBackupFromUri(sourceUri)
                }

                MainScreen(
                    viewModel = mainViewModel,
                    onRequestCreateDocument = {
                        saveJsonLauncher.launch("ysc_config_${System.currentTimeMillis() / 1000}.json")
                    },
                    onRequestCreateBclDocument = {
                        saveBclLauncher.launch("ysc_biecuile_${System.currentTimeMillis() / 1000}.bcl")
                    },
                    onRequestCreateLocalPackZip = {
                        saveLocalPackZipLauncher.launch("TVBox_LocalPack_${System.currentTimeMillis() / 1000}.zip")
                    },
                    onRequestCreateM3uDocument = {
                        saveM3uLauncher.launch("ysc_live_${System.currentTimeMillis() / 1000}.m3u")
                    },
                    onRequestCreateDramaJsonDocument = {
                        saveDramaJsonLauncher.launch("ysc_duanju_${System.currentTimeMillis() / 1000}.json")
                    },
                    onRequestCreateDramaBclDocument = {
                        saveDramaBclLauncher.launch("ysc_duanju_${System.currentTimeMillis() / 1000}.bcl")
                    },
                    onRequestCreateDirectSingleJsonDocument = {
                        saveDirectSingleJsonLauncher.launch("ysc_tvbox_direct_manju_${System.currentTimeMillis() / 1000}.json")
                    },
                    onRequestCreateYiciyuanComicDocument = {
                        saveYiciyuanComicLauncher.launch("ysc_comic_yiciyuan_${System.currentTimeMillis() / 1000}.json")
                    },
                    onRequestCreateLegadoComicDocument = {
                        saveLegadoComicLauncher.launch("ysc_comic_legado_${System.currentTimeMillis() / 1000}.json")
                    },
                    onRequestCreateNovelLegadoDocument = {
                        saveNovelLegadoLauncher.launch("ysc_novel_legado_${System.currentTimeMillis() / 1000}.json")
                    },
                    onRequestCreateMusicSourcesDocument = {
                        saveMusicSourcesLauncher.launch("ysc_music_lx_${System.currentTimeMillis() / 1000}.json")
                    },
                    onRequestCreateAudiobookSourcesDocument = {
                        saveAudiobookSourcesLauncher.launch("ysc_tingshu_${System.currentTimeMillis() / 1000}.json")
                    },
                    onRequestCreateOfflineNovelTxtDocument = { defaultName ->
                        saveOfflineNovelTxtLauncher.launch(defaultName)
                    },
                    onRequestCreateOfflineMusicDocument = { defaultName ->
                        saveOfflineMusicLauncher.launch(defaultName)
                    },
                    onRequestOpenLocalLrcFile = {
                        openLocalLrcLauncher.launch(arrayOf("*/*"))
                    },
                    onRequestCreateFavoritesBackupDocument = {
                        saveFavoritesBackupLauncher.launch("ysc_global_favorites_${System.currentTimeMillis() / 1000}.json")
                    },
                    onRequestCreateScanBackupDocument = {
                        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.CHINA)
                            .format(java.util.Date())
                        saveScanBackupLauncher.launch("YscHelper_ScanBackup_$stamp.json")
                    },
                    onRequestOpenScanBackupFile = { mergeMode ->
                        mainViewModel.prepareScanRestoreMode(mergeMode)
                        openScanBackupLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*"))
                    },
                    onCopyToClipboard = { label, text ->
                        copyTextToClipboard(label, text)
                    }
                )
            }
        }
    }

    private fun copyTextToClipboard(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, "已复制到剪贴板", Toast.LENGTH_SHORT).show()
    }
}
