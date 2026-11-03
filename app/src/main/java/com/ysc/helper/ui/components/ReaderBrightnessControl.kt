package com.ysc.helper.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.BrightnessLow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun Context.findHostActivity(): Activity? {
    var cur: Context? = this
    while (cur is ContextWrapper) {
        if (cur is Activity) return cur
        cur = cur.baseContext
    }
    return null
}

/**
 * 绑定阅读器窗口级硬件屏幕背光调节（退出阅读器时自动恢复系统默认亮度），并提供超暗夜间软件滤镜叠层
 */
@Composable
fun ApplyReaderWindowBrightness(
    followSystem: Boolean,
    brightness: Float
) {
    val context = LocalContext.current
    val activity = context.findHostActivity()

    LaunchedEffect(activity, followSystem, brightness) {
        val window = activity?.window ?: return@LaunchedEffect
        val lp = window.attributes
        lp.screenBrightness = if (followSystem) {
            WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        } else {
            brightness.coerceIn(0.03f, 1.0f)
        }
        window.attributes = lp
    }

    DisposableEffect(activity) {
        onDispose {
            val window = activity?.window ?: return@onDispose
            val lp = window.attributes
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            window.attributes = lp
        }
    }
}

@Composable
fun ReaderSoftwareDimVeil(
    followSystem: Boolean,
    brightness: Float
) {
    if (!followSystem && brightness < 0.22f) {
        val dimAlpha = (((0.22f - brightness) / 0.22f) * 0.58f).coerceIn(0f, 0.58f)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = dimAlpha))
        )
    }
}

@Composable
fun ReaderBrightnessBar(
    followSystem: Boolean,
    brightness: Float,
    tintColor: Color,
    onToggleFollowSystem: (Boolean) -> Unit,
    onBrightnessChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = Icons.Default.BrightnessLow,
            contentDescription = "低亮度",
            tint = tintColor.copy(alpha = 0.78f),
            modifier = Modifier.size(17.dp)
        )
        Slider(
            value = brightness.coerceIn(0.02f, 1.0f),
            onValueChange = { v ->
                if (followSystem) onToggleFollowSystem(false)
                onBrightnessChange(v)
            },
            valueRange = 0.02f..1.0f,
            modifier = Modifier.weight(1f)
        )
        Icon(
            imageVector = Icons.Default.BrightnessHigh,
            contentDescription = "高亮度",
            tint = tintColor,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(2.dp))
        FilterChip(
            selected = followSystem,
            onClick = { onToggleFollowSystem(!followSystem) },
            label = {
                Text(
                    text = if (followSystem) "系统亮度" else "${(brightness * 100).toInt()}%",
                    fontSize = 10.5.sp
                )
            }
        )
    }
}
