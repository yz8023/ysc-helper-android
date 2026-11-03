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
 * V5.0 全能媒体工作站：4栏源用分离 + 漫短剧&爱看机器人 + 看漫画 + 小说阅读&整本TXT下载 + 听书音乐 + 整体收藏统计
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

                val saveFavoritesBackupLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("application/json")
                ) { targetUri ->
                    if (targetUri != null) mainViewModel.writeGlobalFavoritesBackupToUri(targetUri)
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
                    onRequestCreateFavoritesBackupDocument = {
                        saveFavoritesBackupLauncher.launch("ysc_global_favorites_${System.currentTimeMillis() / 1000}.json")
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
