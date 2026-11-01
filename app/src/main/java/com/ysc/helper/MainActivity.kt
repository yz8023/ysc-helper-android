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
import com.ysc.helper.ui.screens.MainScreen
import com.ysc.helper.ui.theme.YscHelperTheme
import com.ysc.helper.viewmodel.MainViewModel

/**
 * 纯原生 Jetpack Compose 主入口 Activity（V3.0 正式版：零 WebView、零 JSBridge）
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
                    if (targetUri != null) {
                        mainViewModel.writeExportConfigToUri(targetUri)
                    }
                }

                val saveM3uLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("audio/x-mpegurl")
                ) { targetUri ->
                    if (targetUri != null) {
                        mainViewModel.writeExportM3uToUri(targetUri)
                    }
                }

                MainScreen(
                    viewModel = mainViewModel,
                    onRequestCreateDocument = {
                        saveJsonLauncher.launch("ysc_config_${System.currentTimeMillis() / 1000}.json")
                    },
                    onRequestCreateM3uDocument = {
                        saveM3uLauncher.launch("ysc_live_${System.currentTimeMillis() / 1000}.m3u")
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
