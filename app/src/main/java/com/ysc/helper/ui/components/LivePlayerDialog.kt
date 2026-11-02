package com.ysc.helper.ui.components

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SyncAlt
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.ysc.helper.YscApplication
import com.ysc.helper.model.LiveChannelGroup
import com.ysc.helper.model.LiveChannelItem
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusBadRed
import com.ysc.helper.ui.theme.StatusOkGreen
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 画面比例与缩放模式
 */
@OptIn(UnstableApi::class)
private enum class VideoScaleMode(val label: String, val resizeMode: Int) {
    FIT("适应比例", AspectRatioFrameLayout.RESIZE_MODE_FIT),
    ZOOM("铺满裁剪", AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
    FILL("拉伸全屏", AspectRatioFrameLayout.RESIZE_MODE_FILL);

    fun next(): VideoScaleMode = entries[(ordinal + 1) % entries.size]
}

/**
 * 显示色彩增强与护眼滤镜
 */
private enum class DisplayToneMode(val label: String) {
    ORIGINAL("原画直出"),
    CINEMA("影院深邃"),
    EYE_CARE("夜间护眼");

    fun next(): DisplayToneMode = entries[(ordinal + 1) % entries.size]
}

/**
 * V3.2 影院级全窗口原生直播引擎（替代旧版受限的浮动 Dialog）：
 *
 * 核心升级：
 * 1. 真全屏沉浸渲染：直接挂载于 Activity 根窗口（配合 configChanges 零重建横竖屏切换），
 *    全屏时自动隐藏状态栏与导航栏、延伸至刘海区域边缘，彻底消除浮动弹窗黑边与闪退重连；
 * 2. 低延迟秒开硬解优化：定制 650ms 首帧起播缓冲 + 非标准 MPEG-TS 非 IDR 关键帧容错 + 解码器自动回退 + 换台保帧防白闪；
 * 3. 影院级显示与手势交互：移除原生点播进度条遮挡，配备 3.5 秒自动隐藏渐变 OSD、
 *    三档画面比例（适应/铺满裁剪/拉伸全屏）、三档画面风格（原画/影院/夜间护眼）、
 *    全屏左滑调亮度 / 右滑调音量实时浮层；
 * 4. 故障自动换源 + 竖屏边看边换台抽屉：当前源失效自动秒切同台备用线路，竖屏下半屏直接浏览并点选任意可用频道。
 */
@OptIn(UnstableApi::class)
@Composable
fun LivePlayerDialog(
    currentItem: LiveChannelItem,
    sameChannelBackups: List<LiveChannelItem>,
    allGroups: List<LiveChannelGroup>,
    isSelectedForExport: Boolean,
    onSwitchStream: (LiveChannelItem) -> Unit,
    onPrevChannel: () -> Unit,
    onNextChannel: () -> Unit,
    onToggleSelectForExport: () -> Unit,
    onCopyUrl: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val configuration = LocalConfiguration.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = context as? Activity

    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    var forcedLandscape by rememberSaveable { mutableStateOf(false) }
    val isLandscapeConfig = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val isFullscreen = forcedLandscape || isLandscapeConfig

    var isBuffering by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(true) }
    var isMuted by rememberSaveable { mutableStateOf(false) }
    var autoFailover by rememberSaveable { mutableStateOf(true) }
    var playbackError by remember { mutableStateOf<String?>(null) }
    var failoverNotice by remember { mutableStateOf<String?>(null) }

    var decodedResolution by remember { mutableStateOf("") }
    var decodedCodecInfo by remember { mutableStateOf("") }

    var scaleModeOrdinal by rememberSaveable { mutableIntStateOf(0) }
    val scaleMode = VideoScaleMode.entries[scaleModeOrdinal.coerceIn(0, VideoScaleMode.entries.lastIndex)]

    var toneModeOrdinal by rememberSaveable { mutableIntStateOf(0) }
    val toneMode = DisplayToneMode.entries[toneModeOrdinal.coerceIn(0, DisplayToneMode.entries.lastIndex)]

    // OSD 显隐与交互时间戳（3.5s 无操作自动隐藏）
    var osdVisible by remember { mutableStateOf(true) }
    var lastInteractionTick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var clockText by remember { mutableStateOf("") }

    // 全屏手势 HUD（亮度 / 音量）
    var gestureHudText by remember { mutableStateOf<String?>(null) }
    var gestureHudIsBrightness by remember { mutableStateOf(true) }
    var gestureHudTick by remember { mutableLongStateOf(0L) }
    var viewportWidthPx by remember { mutableIntStateOf(1) }

    var brightnessFraction by remember {
        val cur = activity?.window?.attributes?.screenBrightness ?: -1f
        mutableFloatStateOf(if (cur in 0f..1f) cur else 0.6f)
    }

    // 记录同一标准频道已经尝试失败过的备用 URL，防止死循环
    val failedUrlsInCurrentChannel = remember(currentItem.canonicalKey, currentItem.name) {
        LinkedHashSet<String>()
    }

    // 竖屏快速换台分组标签
    var selectedQuickGroup by rememberSaveable(currentItem.groupName) {
        mutableStateOf(currentItem.groupName)
    }

    fun bumpOsd() {
        osdVisible = true
        lastInteractionTick = System.currentTimeMillis()
    }

    // 定制低延迟高兼容 ExoPlayer 实例（支持按频道/剧集动态切换专属 User-Agent 与 Referer）
    val app = remember(context) { context.applicationContext as YscApplication }
    val dataSourceFactory = remember(context) {
        val okClient = app.probeHttpClient.createExoPlayerOkHttpClient()
        OkHttpDataSource.Factory(okClient)
            .setUserAgent(app.probeHttpClient.defaultTvBoxUserAgent())
    }
    val extractorsFactory = remember {
        val tsFlags = DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
            DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
        DefaultExtractorsFactory().setTsExtractorFlags(tsFlags)
    }

    val exoPlayer = remember(context) {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                6_000,   // minBufferMs
                24_000,  // maxBufferMs
                650,     // bufferForPlaybackMs (默认 2500ms -> 提速近 4 倍)
                1_400    // bufferForPlaybackAfterRebufferMs
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val renderersFactory = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)

        ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory))
            .setLoadControl(loadControl)
            .setVideoScalingMode(C.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            .build()
            .apply {
                playWhenReady = true
            }
    }

    LaunchedEffect(isMuted) {
        exoPlayer.volume = if (isMuted) 0f else 1f
    }

    // 切换频道或短剧分集时平滑装填媒体流（动态注入专属 UA/Referer，自动区分直播流与点播分集）
    LaunchedEffect(currentItem.url, currentItem.userAgent, currentItem.referer) {
        isBuffering = true
        playbackError = null
        decodedResolution = ""
        decodedCodecInfo = ""
        bumpOsd()

        dataSourceFactory.setUserAgent(
            currentItem.userAgent.ifBlank { app.probeHttpClient.defaultTvBoxUserAgent() }
        )
        val reqProps = HashMap<String, String>()
        if (currentItem.referer.isNotBlank()) {
            reqProps["Referer"] = currentItem.referer
        }
        dataSourceFactory.setDefaultRequestProperties(reqProps)

        val isVodClip = currentItem.url.substringBefore('?').endsWith(".mp4", ignoreCase = true) ||
            currentItem.groupName.contains("短剧") ||
            currentItem.groupName.contains("漫剧")

        val itemBuilder = MediaItem.Builder().setUri(currentItem.url)
        if (!isVodClip) {
            val liveConfig = MediaItem.LiveConfiguration.Builder()
                .setTargetOffsetMs(2_500L)
                .setMinPlaybackSpeed(0.97f)
                .setMaxPlaybackSpeed(1.04f)
                .build()
            itemBuilder.setLiveConfiguration(liveConfig)
        }

        exoPlayer.setMediaItem(itemBuilder.build())
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    // 实时时钟更新 + OSD 3.5 秒自动隐藏
    LaunchedEffect(osdVisible, lastInteractionTick, isPlaying, isBuffering, playbackError) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        clockText = fmt.format(Date())
        if (osdVisible && isPlaying && !isBuffering && playbackError == null) {
            delay(3_500L)
            if (System.currentTimeMillis() - lastInteractionTick >= 3_400L) {
                osdVisible = false
            }
        }
    }

    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            clockText = fmt.format(Date())
            delay(15_000L)
        }
    }

    // 手势浮层 900ms 自动消隐
    LaunchedEffect(gestureHudTick) {
        if (gestureHudTick > 0L) {
            delay(900L)
            if (System.currentTimeMillis() - gestureHudTick >= 850L) {
                gestureHudText = null
            }
        }
    }

    // 自动换源提示 2.5s 自动消隐
    LaunchedEffect(failoverNotice) {
        if (failoverNotice != null) {
            delay(2_500L)
            failoverNotice = null
        }
    }

    // 全屏沉浸式系统栏（状态栏 + 导航栏 + 刘海区延伸）动态接管与还原
    DisposableEffect(isFullscreen, activity, view) {
        val window = activity?.window
        val insetsController = if (window != null) {
            WindowCompat.getInsetsController(window, view)
        } else {
            null
        }
        val prevCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && window != null) {
            window.attributes.layoutInDisplayCutoutMode
        } else {
            0
        }

        if (isFullscreen && window != null && insetsController != null) {
            insetsController.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val lp = window.attributes
                lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                window.attributes = lp
            }
        } else if (window != null && insetsController != null) {
            insetsController.show(WindowInsetsCompat.Type.systemBars())
        }

        onDispose {
            if (window != null && insetsController != null) {
                insetsController.show(WindowInsetsCompat.Type.systemBars())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val lp = window.attributes
                    lp.layoutInDisplayCutoutMode = prevCutoutMode
                    window.attributes = lp
                }
            }
        }
    }

    // 播放器状态、分辨率/编码/帧率提取与故障自动换源监听
    DisposableEffect(exoPlayer, lifecycleOwner, currentItem.url, sameChannelBackups, autoFailover) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    playbackError = null
                } else if (playbackState == Player.STATE_ENDED) {
                    // 短剧/漫剧分集播完自动无缝连播下一集
                    if (currentItem.groupName.contains("短剧") || currentItem.groupName.contains("漫剧")) {
                        onNextChannel()
                    }
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val tag = when {
                        videoSize.height >= 2160 || videoSize.width >= 3840 -> "4K "
                        videoSize.height >= 1080 || videoSize.width >= 1920 -> "FHD "
                        videoSize.height >= 720 || videoSize.width >= 1280 -> "HD "
                        else -> ""
                    }
                    decodedResolution = "$tag${videoSize.width}×${videoSize.height}"
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                for (group in tracks.groups) {
                    if (group.type == C.TRACK_TYPE_VIDEO && group.isSelected) {
                        for (i in 0 until group.length) {
                            if (group.isTrackSelected(i)) {
                                val fmt: Format = group.getTrackFormat(i)
                                val codec = when (fmt.sampleMimeType) {
                                    MimeTypes.VIDEO_H265 -> "HEVC"
                                    MimeTypes.VIDEO_H264 -> "H.264"
                                    MimeTypes.VIDEO_AV1 -> "AV1"
                                    MimeTypes.VIDEO_MPEG2 -> "MPEG2"
                                    else -> fmt.sampleMimeType?.substringAfter('/')?.uppercase(Locale.ROOT).orEmpty()
                                }
                                val fps = if (fmt.frameRate > 0f) "${fmt.frameRate.roundToInt()}fps" else ""
                                decodedCodecInfo = listOf(codec, fps).filter { it.isNotBlank() }.joinToString(" · ")
                                break
                            }
                        }
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                failedUrlsInCurrentChannel.add(currentItem.url)

                if (autoFailover && sameChannelBackups.size > 1) {
                    val nextCandidate = sameChannelBackups.firstOrNull {
                        it.url != currentItem.url && it.url !in failedUrlsInCurrentChannel
                    }
                    if (nextCandidate != null) {
                        val nextIndex = sameChannelBackups.indexOf(nextCandidate) + 1
                        failoverNotice = "当前源连接受阻，已自动切至备用线路 $nextIndex"
                        onSwitchStream(nextCandidate)
                        return
                    }
                }
                osdVisible = true
                playbackError = "播放受阻 (${error.errorCodeName})：可点重连、切换线路或调用外部播放器"
            }
        }
        exoPlayer.addListener(listener)

        val lifecycleObserver = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> exoPlayer.pause()
                Lifecycle.Event.ON_START -> if (playbackError == null) exoPlayer.play()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            exoPlayer.removeListener(listener)
        }
    }

    // 组件彻底卸载时安全释放解码器、恢复屏幕方向与系统默认亮度
    DisposableEffect(Unit) {
        val prevBrightness = activity?.window?.attributes?.screenBrightness ?: -1f
        onDispose {
            exoPlayer.release()
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            activity?.window?.let { win ->
                val lp = win.attributes
                lp.screenBrightness = prevBrightness
                win.attributes = lp
            }
        }
    }

    fun enterFullscreen() {
        forcedLandscape = true
        bumpOsd()
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    fun exitFullscreen() {
        forcedLandscape = false
        bumpOsd()
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        // 短暂切回竖屏后释放重力锁至默认，避免锁死用户正常竖屏握持
    }

    fun toggleFullscreen() {
        if (isFullscreen) exitFullscreen() else enterFullscreen()
    }

    fun retryCurrentStream() {
        playbackError = null
        isBuffering = true
        bumpOsd()
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    fun openExternalPlayer() {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(currentItem.url), "video/*")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "选择外部播放器打开 ${currentItem.name}"))
        }
    }

    // 系统返回键拦截：全屏态先退回竖屏窗口，竖屏态再关闭播放器
    BackHandler(enabled = true) {
        if (isFullscreen) {
            exitFullscreen()
        } else {
            onDismiss()
        }
    }

    // 计算竖屏底部快速换台频道列表
    val availableGroups = remember(allGroups) {
        allGroups.filter { grp -> grp.items.any { it.ok } }
    }
    val quickChannelList = remember(availableGroups, selectedQuickGroup, currentItem.groupName) {
        val matchedGroup = availableGroups.firstOrNull { it.name == selectedQuickGroup }
            ?: availableGroups.firstOrNull { it.name == currentItem.groupName }
            ?: availableGroups.firstOrNull()
        matchedGroup?.items?.filter { it.ok }.orEmpty()
    }

    // 根全屏容器
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (isFullscreen) Color.Black else MaterialTheme.colorScheme.background)
            .then(if (!isFullscreen) Modifier.statusBarsPadding().navigationBarsPadding() else Modifier)
    ) {
        // ==================== 1. 核心视频渲染舞台（全屏占满 100% / 竖屏 16:9 影院视口） ====================
        Box(
            modifier = (if (isFullscreen) {
                Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            } else {
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Color.Black)
            })
                .onSizeChanged { sz ->
                    viewportWidthPx = sz.width.coerceAtLeast(1)
                }
                .pointerInput(isFullscreen) {
                    detectTapGestures(
                        onTap = {
                            if (osdVisible) {
                                osdVisible = false
                            } else {
                                bumpOsd()
                            }
                        },
                        onDoubleTap = {
                            val nextPlay = !exoPlayer.isPlaying
                            exoPlayer.playWhenReady = nextPlay
                            bumpOsd()
                        }
                    )
                }
                .then(
                    if (isFullscreen) {
                        Modifier.pointerInput(Unit) {
                            var startX = 0f
                            var accumRatio = 0f
                            var startVolume = 0
                            var maxVolume = 15
                            detectVerticalDragGestures(
                                onDragStart = { offset ->
                                    startX = offset.x
                                    accumRatio = 0f
                                    maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                    startVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                },
                                onVerticalDrag = { change, dragAmount ->
                                    change.consume()
                                    val heightPx = size.height.coerceAtLeast(1).toFloat()
                                    val delta = -dragAmount / (heightPx * 0.8f)
                                    if (startX < viewportWidthPx * 0.5f) {
                                        // 左半屏上下滑动：无级调节窗口亮度
                                        val nextBri = (brightnessFraction + delta).coerceIn(0.03f, 1.0f)
                                        brightnessFraction = nextBri
                                        activity?.window?.let { win ->
                                            val lp = win.attributes
                                            lp.screenBrightness = nextBri
                                            win.attributes = lp
                                        }
                                        gestureHudIsBrightness = true
                                        gestureHudText = "屏幕亮度 ${(nextBri * 100).roundToInt()}%"
                                        gestureHudTick = System.currentTimeMillis()
                                    } else {
                                        // 右半屏上下滑动：调节媒体音量
                                        accumRatio += delta
                                        val targetVol = (startVolume + (accumRatio * maxVolume).roundToInt())
                                            .coerceIn(0, maxVolume)
                                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                                        if (targetVol > 0 && isMuted) isMuted = false
                                        val pct = ((targetVol.toFloat() / maxVolume) * 100).roundToInt()
                                        gestureHudIsBrightness = false
                                        gestureHudText = "媒体音量 $pct%"
                                        gestureHudTick = System.currentTimeMillis()
                                    }
                                }
                            )
                        }
                    } else {
                        Modifier
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            // 原生硬解视频层（彻底关闭自带 VOD 控制器，开启保帧防闪烁）
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = false
                        keepScreenOn = true
                        resizeMode = scaleMode.resizeMode
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                        setKeepContentOnPlayerReset(true)
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    }
                },
                update = { pv ->
                    if (pv.player !== exoPlayer) {
                        pv.player = exoPlayer
                    }
                    if (pv.resizeMode != scaleMode.resizeMode) {
                        pv.resizeMode = scaleMode.resizeMode
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            // 画面显示风格增强层（影院暗角氛围 / 夜间防蓝光暖色护眼）
            when (toneMode) {
                DisplayToneMode.ORIGINAL -> Unit
                DisplayToneMode.CINEMA -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color.Black.copy(alpha = 0.24f)
                                    )
                                )
                            )
                    )
                }
                DisplayToneMode.EYE_CARE -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0x24FF9E2C))
                    )
                }
            }

            // 缓冲加载指示器
            if (isBuffering && playbackError == null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Black.copy(alpha = 0.62f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            color = PrimaryBlue,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "正在连接直播流 ${currentItem.name}...",
                            color = Color.White,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            // 自动换源轻提示胶囊
            androidx.compose.animation.AnimatedVisibility(
                visible = failoverNotice != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = if (isFullscreen) 56.dp else 44.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = PrimaryBlue.copy(alpha = 0.90f)
                ) {
                    Text(
                        text = failoverNotice.orEmpty(),
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }

            // 亮度/音量手势实时 HUD
            androidx.compose.animation.AnimatedVisibility(
                visible = gestureHudText != null,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Black.copy(alpha = 0.72f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (gestureHudIsBrightness) {
                                Icons.Default.BrightnessMedium
                            } else {
                                Icons.AutoMirrored.Filled.VolumeUp
                            },
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = gestureHudText.orEmpty(),
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            // 故障恢复面板
            if (playbackError != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.82f))
                        .padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = playbackError!!,
                        color = Color(0xFFF87171),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = ::retryCurrentStream,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("立即重连", fontSize = 12.sp)
                        }
                        if (sameChannelBackups.size > 1) {
                            Button(
                                onClick = {
                                    val curIdx = sameChannelBackups.indexOfFirst { it.url == currentItem.url }
                                    val nextBackup = sameChannelBackups[(curIdx + 1) % sameChannelBackups.size]
                                    onSwitchStream(nextBackup)
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Default.SyncAlt, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("切换备用源", fontSize = 12.sp)
                            }
                        }
                        OutlinedButton(
                            onClick = ::openExternalPlayer,
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("外部播放", fontSize = 12.sp, color = Color.White)
                        }
                    }
                }
            }

            // 影院级渐变 OSD 悬浮控制层（单击显隐，播放稳定 3.5s 自动隐去）
            androidx.compose.animation.AnimatedVisibility(
                visible = osdVisible || playbackError != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    // 顶部渐变信息栏
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Black.copy(alpha = 0.80f),
                                        Color.Transparent
                                    )
                                )
                            )
                            .padding(
                                horizontal = if (isFullscreen) 18.dp else 8.dp,
                                vertical = if (isFullscreen) 12.dp else 6.dp
                            ),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                if (isFullscreen) exitFullscreen() else onDismiss()
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "返回",
                                tint = Color.White
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = StatusBadRed
                                ) {
                                    Text(
                                        text = "● LIVE",
                                        color = Color.White,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                                Text(
                                    text = currentItem.name,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = if (isFullscreen) 16.sp else 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (decodedResolution.isNotBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = StatusOkGreen.copy(alpha = 0.28f)
                                    ) {
                                        Text(
                                            text = decodedResolution,
                                            color = Color(0xFF4ADE80),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                                if (decodedCodecInfo.isNotBlank() && isFullscreen) {
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = Color.White.copy(alpha = 0.16f)
                                    ) {
                                        Text(
                                            text = decodedCodecInfo,
                                            color = Color.White.copy(alpha = 0.9f),
                                            fontSize = 10.sp,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = buildString {
                                    append(currentItem.groupName)
                                    if (currentItem.bitrateKbps > 0) append(" · ${currentItem.bitrateKbps}Kbps")
                                    if (currentItem.ttfbMs > 0) append(" · 首包${currentItem.ttfbMs}ms")
                                    if (decodedCodecInfo.isNotBlank() && !isFullscreen) append(" · $decodedCodecInfo")
                                },
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (isFullscreen && clockText.isNotBlank()) {
                            Text(
                                text = clockText,
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(end = 8.dp)
                            )
                        }

                        // 画面比例快捷按钮
                        OsdPillButton(
                            icon = Icons.Default.AspectRatio,
                            text = scaleMode.label,
                            onClick = {
                                scaleModeOrdinal = scaleMode.next().ordinal
                                bumpOsd()
                            }
                        )

                        Spacer(modifier = Modifier.width(6.dp))

                        // 画面风格切换按钮（全屏下展示文字，竖屏精简图标）
                        if (isFullscreen) {
                            OsdPillButton(
                                icon = Icons.Default.AutoAwesome,
                                text = toneMode.label,
                                onClick = {
                                    toneModeOrdinal = toneMode.next().ordinal
                                    bumpOsd()
                                }
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }

                        IconButton(
                            onClick = {
                                isMuted = !isMuted
                                bumpOsd()
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = "静音切换",
                                tint = Color.White,
                                modifier = Modifier.size(19.dp)
                            )
                        }

                        if (!isFullscreen) {
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "关闭播放器",
                                    tint = Color.White,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }

                    // 底部渐变控制栏（全屏拥有完整换台 + 同台切源，竖屏保留精简全屏入口）
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color.Black.copy(alpha = 0.85f)
                                    )
                                )
                            )
                            .padding(
                                horizontal = if (isFullscreen) 18.dp else 10.dp,
                                vertical = if (isFullscreen) 12.dp else 6.dp
                            ),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // 全屏模式下直接内置同台备用源秒切条，无需退出全屏即可切源
                        if (isFullscreen && sameChannelBackups.size > 1) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "同台多源：",
                                    color = Color.White.copy(alpha = 0.78f),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                sameChannelBackups.forEachIndexed { idx, backup ->
                                    val selected = backup.url == currentItem.url
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (selected) PrimaryBlue else Color.White.copy(alpha = 0.16f),
                                        modifier = Modifier.clickable {
                                            bumpOsd()
                                            onSwitchStream(backup)
                                        }
                                    ) {
                                        val label = buildString {
                                            append("线路${idx + 1}")
                                            if (backup.quality.isNotBlank()) append("·${backup.quality}")
                                            if (backup.ttfbMs > 0) append(" ${backup.ttfbMs}ms")
                                        }
                                        Text(
                                            text = label,
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            IconButton(
                                onClick = {
                                    exoPlayer.playWhenReady = !isPlaying
                                    bumpOsd()
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (isPlaying) "暂停" else "播放",
                                    tint = Color.White
                                )
                            }

                            if (isFullscreen) {
                                OsdPillButton(
                                    icon = Icons.Default.SkipPrevious,
                                    text = "上一台",
                                    onClick = {
                                        bumpOsd()
                                        onPrevChannel()
                                    }
                                )
                                OsdPillButton(
                                    icon = Icons.Default.SkipNext,
                                    text = "下一台",
                                    onClick = {
                                        bumpOsd()
                                        onNextChannel()
                                    }
                                )
                                OsdPillButton(
                                    icon = Icons.Default.Refresh,
                                    text = "重连",
                                    onClick = ::retryCurrentStream
                                )
                            } else {
                                OsdPillButton(
                                    icon = Icons.Default.AutoAwesome,
                                    text = toneMode.label,
                                    onClick = {
                                        toneModeOrdinal = toneMode.next().ordinal
                                        bumpOsd()
                                    }
                                )
                            }

                            Spacer(modifier = Modifier.weight(1f))

                            if (isFullscreen) {
                                OsdPillButton(
                                    icon = Icons.AutoMirrored.Filled.OpenInNew,
                                    text = "外部播放",
                                    onClick = ::openExternalPlayer
                                )
                            }

                            OsdPillButton(
                                icon = if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                text = if (isFullscreen) "退出全屏" else "全屏播放",
                                highlight = !isFullscreen,
                                onClick = ::toggleFullscreen
                            )
                        }
                    }
                }
            }
        }

        // ==================== 2. 竖屏专属操控面板 + 底部边看边选快速换台抽屉 ====================
        if (!isFullscreen) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 同台多源秒切胶囊栏
                if (sameChannelBackups.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "同台源(${sameChannelBackups.size})：",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                        )
                        sameChannelBackups.forEachIndexed { idx, backup ->
                            val selected = backup.url == currentItem.url
                            FilterChip(
                                selected = selected,
                                onClick = { onSwitchStream(backup) },
                                label = {
                                    val meta = buildString {
                                        append("线路${idx + 1}")
                                        if (backup.quality.isNotBlank()) append("·${backup.quality}")
                                        if (backup.ttfbMs > 0) append(" ${backup.ttfbMs}ms")
                                    }
                                    Text(meta, fontSize = 11.sp)
                                }
                            )
                        }
                    }
                }

                // 快捷操控行：上下台 / 重连 / 自动换源开关 / 复制 / 外部播放 / 加入导出
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onPrevChannel,
                        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = null, modifier = Modifier.size(15.dp))
                        Text("上一台", fontSize = 11.sp)
                    }

                    OutlinedButton(
                        onClick = onNextChannel,
                        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp)
                    ) {
                        Text("下一台", fontSize = 11.sp)
                        Icon(Icons.Default.SkipNext, contentDescription = null, modifier = Modifier.size(15.dp))
                    }

                    FilterChip(
                        selected = autoFailover,
                        onClick = { autoFailover = !autoFailover },
                        label = { Text("失败自动换源", fontSize = 11.sp) }
                    )

                    IconButton(
                        onClick = ::retryCurrentStream,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "重新连接", modifier = Modifier.size(17.dp))
                    }

                    IconButton(
                        onClick = { onCopyUrl(currentItem.url) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "复制流地址", modifier = Modifier.size(16.dp))
                    }

                    IconButton(
                        onClick = ::openExternalPlayer,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "外部播放器", modifier = Modifier.size(16.dp))
                    }

                    Button(
                        onClick = onToggleSelectForExport,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        if (isSelectedForExport) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("已选导出", fontSize = 11.sp)
                        } else {
                            Text("+ 加入导出", fontSize = 11.sp, color = Color.White)
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))

            // 竖屏下半屏：快速换台列表（边看电视边切频道）
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
            ) {
                if (availableGroups.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        availableGroups.forEach { grp ->
                            val okCnt = grp.items.count { it.ok }
                            FilterChip(
                                selected = grp.name == selectedQuickGroup,
                                onClick = { selectedQuickGroup = grp.name },
                                label = { Text("${grp.name}($okCnt)", fontSize = 11.sp) }
                            )
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(
                        items = quickChannelList,
                        key = { "${it.groupName}|${it.url}" }
                    ) { item ->
                        val isCurrent = item.url == currentItem.url
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isCurrent) {
                                PrimaryBlue.copy(alpha = 0.14f)
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                            border = if (isCurrent) {
                                BorderStroke(1.dp, PrimaryBlue.copy(alpha = 0.55f))
                            } else {
                                null
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSwitchStream(item) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .background(
                                            if (isCurrent) PrimaryBlue else StatusOkGreen,
                                            shape = CircleShape
                                        )
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = item.name,
                                    fontWeight = if (isCurrent) FontWeight.ExtraBold else FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    color = if (isCurrent) PrimaryBlue else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (item.quality.isNotBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = StatusOkGreen.copy(alpha = 0.16f)
                                    ) {
                                        Text(
                                            text = item.quality,
                                            color = StatusOkGreen,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                }
                                if (item.ttfbMs > 0) {
                                    Text(
                                        text = "${item.ttfbMs}ms",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OsdPillButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    highlight: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (highlight) PrimaryBlue.copy(alpha = 0.90f) else Color.White.copy(alpha = 0.18f),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = text,
                tint = Color.White,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = text,
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
