package com.ysc.helper.ui.components

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import java.util.Locale
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenLockPortrait
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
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
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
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
import com.ysc.helper.model.DramaEpisode
import com.ysc.helper.model.DramaPlaybackSession
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusOkGreen
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
private enum class DramaScaleMode(val label: String, val resizeMode: Int) {
    FIT("适应完整", AspectRatioFrameLayout.RESIZE_MODE_FIT),
    ZOOM("全屏铺满", AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
    FILL("画面拉伸", AspectRatioFrameLayout.RESIZE_MODE_FILL);

    fun next(): DramaScaleMode = entries[(ordinal + 1) % entries.size]
}

/**
 * V4.1 漫剧 / 竖屏短剧专属沉浸连播引擎：
 *
 * 1. 默认 9:16 竖屏沉浸全屏（专为竖屏短剧/漫剧定制），支持一键「竖屏 / 横屏」无损切换（适配 16:9 横屏漫剧与动漫）；
 * 2. 单剧 100% 可靠自动连播：采用 rememberUpdatedState 实时捕获最新分集列表与集数，单集播完自动无缝切入本剧下一集；
 * 3. 内建浮动选集抽屉（按 1-30 / 31-60 分组快速跳集）+ 上一集/下一集 + 点播进度条拖拽 + 0.75x~2.0x 倍速；
 * 4. 顶栏一键「⭐ 收藏追剧」+ 自动保存观看集数与毫秒级断点进度。
 */
@kotlin.OptIn(ExperimentalLayoutApi::class)
@OptIn(UnstableApi::class)
@Composable
fun ShortDramaPlayerOverlay(
    session: DramaPlaybackSession,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onSelectEpisode: (DramaEpisode) -> Unit,
    onSaveProgress: (episodeIndex: Int, episodeTitle: String, positionMs: Long) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = context as? Activity

    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    // 默认竖屏全屏（true=竖屏 9:16 沉浸，false=横屏 16:9 影院）
    var isPortraitMode by rememberSaveable { mutableStateOf(true) }
    var autoContinuousPlay by rememberSaveable { mutableStateOf(true) }
    var showEpisodeSheet by remember { mutableStateOf(false) }

    var scaleModeOrdinal by rememberSaveable { mutableIntStateOf(0) }
    val scaleMode = DramaScaleMode.entries[scaleModeOrdinal.coerceIn(0, DramaScaleMode.entries.lastIndex)]

    val speedOptions = remember { listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f) }
    var speedIndex by rememberSaveable { mutableIntStateOf(1) }
    val playbackSpeed = speedOptions[speedIndex.coerceIn(0, speedOptions.lastIndex)]

    var isBuffering by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(true) }
    var playbackError by remember { mutableStateOf<String?>(null) }
    var bannerToast by remember { mutableStateOf<String?>(null) }
    var seriesFinished by remember { mutableStateOf(false) }

    var durationMs by remember { mutableLongStateOf(0L) }
    var currentPosMs by remember { mutableLongStateOf(0L) }
    var isDraggingSlider by remember { mutableStateOf(false) }
    var dragSliderPosMs by remember { mutableFloatStateOf(0f) }

    var osdVisible by remember { mutableStateOf(true) }
    var lastInteractionTick by remember { mutableLongStateOf(System.currentTimeMillis()) }

    var gestureHudText by remember { mutableStateOf<String?>(null) }
    var gestureHudIsBrightness by remember { mutableStateOf(true) }
    var gestureHudTick by remember { mutableLongStateOf(0L) }
    var viewportWidthPx by remember { mutableIntStateOf(1) }

    var brightnessFraction by remember {
        val cur = activity?.window?.attributes?.screenBrightness ?: -1f
        mutableFloatStateOf(if (cur in 0f..1f) cur else 0.65f)
    }

    // 关键：使用 rememberUpdatedState 确保 ExoPlayer 回调闭包永远读取最新集数与剧单，彻底修复无法持续连播同一部剧的问题
    val latestSession by rememberUpdatedState(session)
    val latestAutoPlay by rememberUpdatedState(autoContinuousPlay)
    val latestOnSelectEpisode by rememberUpdatedState(onSelectEpisode)
    val latestOnSaveProgress by rememberUpdatedState(onSaveProgress)

    fun bumpOsd() {
        osdVisible = true
        lastInteractionTick = System.currentTimeMillis()
    }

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
            .setBufferDurationsMs(8_000, 36_000, 600, 1_200)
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
                repeatMode = Player.REPEAT_MODE_OFF
                playWhenReady = true
            }
    }

    LaunchedEffect(playbackSpeed) {
        exoPlayer.setPlaybackSpeed(playbackSpeed)
    }

    // 横竖屏方向实时同步（默认锁竖屏，点横屏则切换传感器横屏）
    LaunchedEffect(isPortraitMode, activity) {
        activity?.requestedOrientation = if (isPortraitMode) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    // 每次切换剧集流 URL 时平滑装填并恢复断点进度
    var pendingResumeSeekMs by remember(session.drama.id, session.currentEpisode.index) {
        mutableLongStateOf(session.resumePositionMs)
    }

    LaunchedEffect(session.resolvedStreamUrl, session.currentEpisode.index, session.drama.id) {
        if (session.resolvedStreamUrl.isBlank()) return@LaunchedEffect
        isBuffering = true
        playbackError = null
        seriesFinished = false
        currentPosMs = 0L
        durationMs = 0L
        bumpOsd()

        dataSourceFactory.setUserAgent(
            ProbeHttpClientSafeUa(session.userAgent, app.probeHttpClient.defaultTvBoxUserAgent())
        )
        val reqProps = HashMap<String, String>()
        if (session.referer.isNotBlank()) {
            reqProps["Referer"] = session.referer
        }
        dataSourceFactory.setDefaultRequestProperties(reqProps)

        val mediaItem = MediaItem.Builder()
            .setUri(session.resolvedStreamUrl)
            .build()
        exoPlayer.setMediaItem(mediaItem)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    // 轮询更新播放进度条并每 5 秒持久化一次追剧进度
    LaunchedEffect(exoPlayer) {
        var tickCounter = 0
        while (true) {
            val dur = exoPlayer.duration.takeIf { it > 0 && it != C.TIME_UNSET } ?: 0L
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            durationMs = dur
            if (!isDraggingSlider) {
                currentPosMs = pos
            }
            tickCounter++
            if (tickCounter % 10 == 0 && exoPlayer.isPlaying) {
                val s = latestSession
                latestOnSaveProgress(s.currentEpisode.index, s.currentEpisode.title, pos)
            }
            delay(500L)
        }
    }

    // OSD 4 秒无操作自动隐藏
    LaunchedEffect(osdVisible, lastInteractionTick, isPlaying, isBuffering, playbackError, showEpisodeSheet) {
        if (osdVisible && isPlaying && !isBuffering && playbackError == null && !showEpisodeSheet) {
            delay(4_000L)
            if (System.currentTimeMillis() - lastInteractionTick >= 3_900L) {
                osdVisible = false
            }
        }
    }

    LaunchedEffect(bannerToast) {
        if (bannerToast != null) {
            delay(2_400L)
            bannerToast = null
        }
    }

    LaunchedEffect(gestureHudTick) {
        if (gestureHudTick > 0L) {
            delay(900L)
            if (System.currentTimeMillis() - gestureHudTick >= 850L) {
                gestureHudText = null
            }
        }
    }

    // 沉浸式全屏系统栏管理
    DisposableEffect(activity, view) {
        val window = activity?.window
        val insetsController = if (window != null) WindowCompat.getInsetsController(window, view) else null
        val prevCutout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && window != null) {
            window.attributes.layoutInDisplayCutoutMode
        } else 0

        if (window != null && insetsController != null) {
            insetsController.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val lp = window.attributes
                lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                window.attributes = lp
            }
        }

        onDispose {
            if (window != null && insetsController != null) {
                insetsController.show(WindowInsetsCompat.Type.systemBars())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val lp = window.attributes
                    lp.layoutInDisplayCutoutMode = prevCutout
                    window.attributes = lp
                }
            }
        }
    }

    // 核心播放器状态与单剧自动连播监听（绑定在 exoPlayer 生命周期上，永不丢失最新剧单引用）
    DisposableEffect(exoPlayer, lifecycleOwner) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                when (playbackState) {
                    Player.STATE_READY -> {
                        playbackError = null
                        if (pendingResumeSeekMs > 2_500L) {
                            val totalDur = exoPlayer.duration
                            if (totalDur == C.TIME_UNSET || pendingResumeSeekMs < totalDur - 3_000L) {
                                exoPlayer.seekTo(pendingResumeSeekMs)
                                bannerToast = "已续播至 ${formatMs(pendingResumeSeekMs)}"
                            }
                            pendingResumeSeekMs = 0L
                        }
                    }

                    Player.STATE_ENDED -> {
                        val s = latestSession
                        if (s.switchingEpisode) return
                        val eps = s.episodes
                        val curIdx = eps.indexOfFirst { it.index == s.currentEpisode.index }
                        if (latestAutoPlay && curIdx >= 0 && curIdx + 1 < eps.size) {
                            val nextEp = eps[curIdx + 1]
                            latestOnSaveProgress(nextEp.index, nextEp.title, 0L)
                            bannerToast = "▶ 自动连播下一集：${nextEp.title}"
                            latestOnSelectEpisode(nextEp)
                        } else {
                            seriesFinished = true
                            osdVisible = true
                            bannerToast = "🎉 本剧已全部播完（共 ${eps.size} 集）"
                        }
                    }
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                osdVisible = true
                playbackError = "当前分集加载受阻 (${error.errorCodeName})，可点重试、跳下一集或外部播放"
            }
        }
        exoPlayer.addListener(listener)

        val lifecycleObserver = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    val s = latestSession
                    latestOnSaveProgress(s.currentEpisode.index, s.currentEpisode.title, exoPlayer.currentPosition)
                    exoPlayer.pause()
                }
                Lifecycle.Event.ON_START -> if (playbackError == null && !seriesFinished) exoPlayer.play()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

        onDispose {
            val s = latestSession
            latestOnSaveProgress(s.currentEpisode.index, s.currentEpisode.title, exoPlayer.currentPosition)
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            exoPlayer.removeListener(listener)
        }
    }

    // 卸载时释放 ExoPlayer 并恢复系统屏幕方向与默认亮度
    DisposableEffect(Unit) {
        val prevBri = activity?.window?.attributes?.screenBrightness ?: -1f
        onDispose {
            exoPlayer.release()
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            activity?.window?.let { win ->
                val lp = win.attributes
                lp.screenBrightness = prevBri
                win.attributes = lp
            }
        }
    }

    val curListPos = remember(session.episodes, session.currentEpisode.index) {
        session.episodes.indexOfFirst { it.index == session.currentEpisode.index }.coerceAtLeast(0)
    }
    val hasPrev = curListPos > 0
    val hasNext = curListPos + 1 < session.episodes.size

    // 选集面板分组（每 30 集一组）
    val episodeGroupSize = 30
    val totalGroups = ((session.episodes.size + episodeGroupSize - 1) / episodeGroupSize).coerceAtLeast(1)
    var selectedGroupTab by remember(session.drama.id, curListPos / episodeGroupSize) {
        mutableIntStateOf((curListPos / episodeGroupSize).coerceIn(0, totalGroups - 1))
    }

    BackHandler(enabled = true) {
        when {
            showEpisodeSheet -> showEpisodeSheet = false
            !isPortraitMode -> isPortraitMode = true
            else -> onDismiss()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { viewportWidthPx = it.width.coerceAtLeast(1) }
            .pointerInput(showEpisodeSheet) {
                if (!showEpisodeSheet) {
                    detectTapGestures(
                        onTap = {
                            if (osdVisible) osdVisible = false else bumpOsd()
                        },
                        onDoubleTap = {
                            exoPlayer.playWhenReady = !exoPlayer.isPlaying
                            bumpOsd()
                        }
                    )
                }
            }
            .pointerInput(showEpisodeSheet) {
                if (!showEpisodeSheet) {
                    var startX = 0f
                    var accumRatio = 0f
                    var startVol = 0
                    var maxVol = 15
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            startX = offset.x
                            accumRatio = 0f
                            maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                            startVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                        },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            val h = size.height.coerceAtLeast(1).toFloat()
                            val delta = -dragAmount / (h * 0.8f)
                            if (startX < viewportWidthPx * 0.5f) {
                                val nextBri = (brightnessFraction + delta).coerceIn(0.04f, 1.0f)
                                brightnessFraction = nextBri
                                activity?.window?.let { win ->
                                    val lp = win.attributes
                                    lp.screenBrightness = nextBri
                                    win.attributes = lp
                                }
                                gestureHudIsBrightness = true
                                gestureHudText = "亮度 ${(nextBri * 100).roundToInt()}%"
                                gestureHudTick = System.currentTimeMillis()
                            } else {
                                accumRatio += delta
                                val target = (startVol + (accumRatio * maxVol).roundToInt()).coerceIn(0, maxVol)
                                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                                gestureHudIsBrightness = false
                                gestureHudText = "音量 ${((target.toFloat() / maxVol) * 100).roundToInt()}%"
                                gestureHudTick = System.currentTimeMillis()
                            }
                        }
                    )
                }
            },
        contentAlignment = Alignment.Center
    ) {
        // 1. 硬件加速视频渲染层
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
                if (pv.player !== exoPlayer) pv.player = exoPlayer
                if (pv.resizeMode != scaleMode.resizeMode) pv.resizeMode = scaleMode.resizeMode
            },
            modifier = Modifier.fillMaxSize()
        )

        // 2. 切集解析或缓冲指示器
        if ((isBuffering || session.switchingEpisode) && playbackError == null) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color.Black.copy(alpha = 0.68f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        color = PrimaryBlue,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = if (session.switchingEpisode) {
                            "正在无缝切集..."
                        } else {
                            "正在加载 ${session.currentEpisode.title}..."
                        },
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // 3. 顶部连播/续播轻提示胶囊
        AnimatedVisibility(
            visible = bannerToast != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 58.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = PrimaryBlue.copy(alpha = 0.92f)
            ) {
                Text(
                    text = bannerToast.orEmpty(),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
        }

        // 4. 手势亮度/音量 HUD
        AnimatedVisibility(
            visible = gestureHudText != null,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color.Black.copy(alpha = 0.74f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (gestureHudIsBrightness) Icons.Default.BrightnessMedium else Icons.AutoMirrored.Filled.VolumeUp,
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

        // 5. 全剧播完或单集异常恢复卡
        if (playbackError != null || seriesFinished) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color.Black.copy(alpha = 0.85f),
                modifier = Modifier.padding(24.dp)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = playbackError ?: "🎉《${session.drama.title}》全 ${session.episodes.size} 集已播完",
                        color = if (playbackError != null) Color(0xFFF87171) else StatusOkGreen,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (playbackError != null) {
                            Button(
                                onClick = {
                                    playbackError = null
                                    isBuffering = true
                                    exoPlayer.prepare()
                                    exoPlayer.playWhenReady = true
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("重试本集", fontSize = 12.sp)
                            }
                            if (hasNext) {
                                Button(
                                    onClick = { onSelectEpisode(session.episodes[curListPos + 1]) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp)
                                ) {
                                    Text("跳至下一集", fontSize = 12.sp)
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        val intent = Intent(Intent.ACTION_VIEW).apply {
                                            setDataAndType(Uri.parse(session.resolvedStreamUrl), "video/*")
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        context.startActivity(Intent.createChooser(intent, "选择外部播放器"))
                                    }
                                },
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("外部播", fontSize = 12.sp, color = Color.White)
                            }
                        } else if (session.episodes.isNotEmpty()) {
                            Button(onClick = {
                                seriesFinished = false
                                onSelectEpisode(session.episodes.first())
                            }) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("重播第1集", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = onDismiss,
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f))
                            ) {
                                Text("返回剧库", fontSize = 12.sp, color = Color.White)
                            }
                        }
                    }
                }
            }
        }

        // 6. 顶栏与底栏沉浸式 OSD 控制层（含收藏、竖屏/横屏切换、进度条、上下集、自动连播开关、选集按钮）
        AnimatedVisibility(
            visible = osdVisible || playbackError != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // 顶部栏
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Black.copy(alpha = 0.84f), Color.Transparent)
                            )
                        )
                        .statusBarsPadding()
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${session.drama.title} · ${session.currentEpisode.title}",
                            color = Color.White,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${session.drama.providerName} · 第 ${curListPos + 1}/${session.episodes.size.coerceAtLeast(1)} 集" +
                                if (autoContinuousPlay) " · 自动连播开启" else "",
                            color = Color.White.copy(alpha = 0.75f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // 收藏追剧胶囊按钮
                    DramaPillButton(
                        icon = if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                        text = if (isFavorite) "已收藏" else "收藏",
                        highlightColor = if (isFavorite) Color(0xFFF59E0B) else null,
                        onClick = {
                            bumpOsd()
                            onToggleFavorite()
                        }
                    )

                    // 竖屏 / 横屏 一键切换按钮
                    DramaPillButton(
                        icon = if (isPortraitMode) Icons.Default.ScreenLockPortrait else Icons.Default.ScreenRotation,
                        text = if (isPortraitMode) "竖屏" else "横屏",
                        highlightColor = PrimaryBlue,
                        onClick = {
                            isPortraitMode = !isPortraitMode
                            bumpOsd()
                        }
                    )
                }

                // 底部进度条与控制栏
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.88f))
                            )
                        )
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    // VOD 点播可拖拽进度条
                    if (durationMs > 0L) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = formatMs(if (isDraggingSlider) dragSliderPosMs.toLong() else currentPosMs),
                                color = Color.White,
                                fontSize = 11.sp
                            )
                            Slider(
                                value = if (isDraggingSlider) {
                                    dragSliderPosMs.coerceIn(0f, durationMs.toFloat())
                                } else {
                                    currentPosMs.toFloat().coerceIn(0f, durationMs.toFloat())
                                },
                                onValueChange = { v ->
                                    isDraggingSlider = true
                                    dragSliderPosMs = v
                                    bumpOsd()
                                },
                                onValueChangeFinished = {
                                    exoPlayer.seekTo(dragSliderPosMs.toLong())
                                    currentPosMs = dragSliderPosMs.toLong()
                                    isDraggingSlider = false
                                    bumpOsd()
                                },
                                valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f),
                                colors = SliderDefaults.colors(
                                    thumbColor = PrimaryBlue,
                                    activeTrackColor = PrimaryBlue,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.28f)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(26.dp)
                                    .padding(horizontal = 8.dp)
                            )
                            Text(
                                text = formatMs(durationMs),
                                color = Color.White.copy(alpha = 0.78f),
                                fontSize = 11.sp
                            )
                        }
                    }

                    // 操控按钮排：暂停/播放 | 上一集 | 下一集 | 自动连播 | 倍速 | 比例 | 选集(X/N)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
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
                                contentDescription = "播放/暂停",
                                tint = Color.White
                            )
                        }

                        DramaPillButton(
                            icon = Icons.Default.SkipPrevious,
                            text = "上一集",
                            enabled = hasPrev && !session.switchingEpisode,
                            onClick = {
                                bumpOsd()
                                if (hasPrev) onSelectEpisode(session.episodes[curListPos - 1])
                            }
                        )

                        DramaPillButton(
                            icon = Icons.Default.SkipNext,
                            text = "下一集",
                            enabled = hasNext && !session.switchingEpisode,
                            onClick = {
                                bumpOsd()
                                if (hasNext) onSelectEpisode(session.episodes[curListPos + 1])
                            }
                        )

                        // 选集抽屉呼出按钮（最醒目位置）
                        DramaPillButton(
                            icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                            text = "选集(${curListPos + 1}/${session.episodes.size})",
                            highlightColor = PrimaryBlue,
                            onClick = {
                                showEpisodeSheet = true
                                bumpOsd()
                            }
                        )

                        DramaPillButton(
                            icon = Icons.Default.PlayArrow,
                            text = if (autoContinuousPlay) "连播:开" else "连播:关",
                            highlightColor = if (autoContinuousPlay) StatusOkGreen.copy(alpha = 0.85f) else null,
                            onClick = {
                                autoContinuousPlay = !autoContinuousPlay
                                bumpOsd()
                            }
                        )

                        DramaPillButton(
                            icon = Icons.Default.Speed,
                            text = "${playbackSpeed}x",
                            onClick = {
                                speedIndex = (speedIndex + 1) % speedOptions.size
                                bumpOsd()
                            }
                        )

                        DramaPillButton(
                            icon = Icons.Default.AspectRatio,
                            text = scaleMode.label,
                            onClick = {
                                scaleModeOrdinal = scaleMode.next().ordinal
                                bumpOsd()
                            }
                        )
                    }
                }
            }
        }

        // 7. 播放器内建底部半透明选集抽屉（无需退出播放即可快速切集）
        AnimatedVisibility(
            visible = showEpisodeSheet,
            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                color = Color(0xEB0F172A),
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(if (isPortraitMode) 0.56f else 0.72f)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding()
                        .padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "选集 · ${session.drama.title}",
                                color = Color.White,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "共 ${session.episodes.size} 集 · 当前正在播放 ${session.currentEpisode.title}",
                                color = Color.White.copy(alpha = 0.68f),
                                fontSize = 11.sp
                            )
                        }
                        IconButton(onClick = { showEpisodeSheet = false }) {
                            Icon(Icons.Default.Close, contentDescription = "关闭选集", tint = Color.White)
                        }
                    }

                    // 分组区间标签（1-30 / 31-60 / 61-90 ...）
                    if (totalGroups > 1) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            for (g in 0 until totalGroups) {
                                val startNum = g * episodeGroupSize + 1
                                val endNum = minOf((g + 1) * episodeGroupSize, session.episodes.size)
                                FilterChip(
                                    selected = selectedGroupTab == g,
                                    onClick = { selectedGroupTab = g },
                                    label = { Text("$startNum-$endNum", fontSize = 11.sp) }
                                )
                            }
                        }
                    } else {
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    val groupStart = selectedGroupTab * episodeGroupSize
                    val groupEnd = minOf(groupStart + episodeGroupSize, session.episodes.size)
                    val visibleEpisodes = if (groupStart < groupEnd) {
                        session.episodes.subList(groupStart, groupEnd)
                    } else {
                        session.episodes
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                    ) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            visibleEpisodes.forEach { ep ->
                                val isCurrent = ep.index == session.currentEpisode.index
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isCurrent) PrimaryBlue else Color.White.copy(alpha = 0.12f),
                                    border = if (isCurrent) BorderStroke(1.dp, Color.White.copy(alpha = 0.8f)) else null,
                                    modifier = Modifier
                                        .heightIn(min = 38.dp)
                                        .clickable(enabled = !session.switchingEpisode) {
                                            showEpisodeSheet = false
                                            if (!isCurrent) {
                                                onSelectEpisode(ep)
                                            }
                                        }
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
                                    ) {
                                        Text(
                                            text = if (isCurrent) "▶ ${ep.title}" else ep.title,
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = if (isCurrent) FontWeight.ExtraBold else FontWeight.Medium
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
}

private fun ProbeHttpClientSafeUa(raw: String, fallback: String): String {
    val clean = com.ysc.helper.network.ProbeHttpClient.sanitizeHeaderValue(raw)
    return clean.ifBlank { fallback }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%02d:%02d", min, sec)
}

@Composable
private fun DramaPillButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    highlightColor: Color? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val bg = when {
        !enabled -> Color.White.copy(alpha = 0.08f)
        highlightColor != null -> highlightColor
        else -> Color.White.copy(alpha = 0.20f)
    }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bg,
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = text,
                tint = if (enabled) Color.White else Color.White.copy(alpha = 0.4f),
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = text,
                color = if (enabled) Color.White else Color.White.copy(alpha = 0.4f),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
