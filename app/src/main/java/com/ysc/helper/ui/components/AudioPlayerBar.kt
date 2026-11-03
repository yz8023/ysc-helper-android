package com.ysc.helper.ui.components

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.ysc.helper.audio.MusicLyricsEngine
import com.ysc.helper.model.AudioPlaybackSession
import com.ysc.helper.model.AudioSourceKind
import com.ysc.helper.model.AudioPlayableItem
import com.ysc.helper.model.MusicPlayMode
import com.ysc.helper.ui.theme.PrimaryBlue
import com.ysc.helper.ui.theme.StatusOkGreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.io.File

/**
 * V5.1 全局音频/音乐播放与同步 LRC 歌词中心（Requirement 8）：
 * 1. 支持在线 HTTP 直链与本地已下载 MP3/M4A 离线播放无缝共享同一 ExoPlayer 实例；
 * 2. 迷你底栏实时滚动显示当前正在唱的那句 LRC 歌词，点击展开全屏黑胶级歌词播放页；
 * 3. 全屏页支持双语 LRC 高亮逐行同步滚动、点击任意歌词直接跳转对应秒数、进度条拖拽 Seek；
 * 4. 支持一键下载音乐文件（自动附带保存 .lrc 歌词）、导出音频/歌词文件到手机公共目录、手动粘贴或导入本地 .lrc 歌词文件、列表循环/单曲循环/随机播放与播放列表快切。
 */
@Composable
fun AudioPlayerBar(
    session: AudioPlaybackSession,
    isFavorite: Boolean,
    isDownloadedOffline: Boolean,
    downloadingTrack: Boolean,
    fetchImageBytes: suspend (url: String, referer: String, ua: String) -> ByteArray?,
    onToggleFavorite: () -> Unit,
    onPrevTrack: () -> Unit,
    onNextTrack: () -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onCyclePlayMode: () -> Unit,
    onSetShowFullPlayer: (Boolean) -> Unit,
    onDownloadCurrentTrack: () -> Unit,
    onExportOfflineMusicFile: () -> Unit,
    onApplyCustomLrcText: (String) -> Unit,
    onRequestPickLocalLrcFile: () -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val latestOnNext by rememberUpdatedState(onNextTrack)
    val latestPlayMode by rememberUpdatedState(session.playMode)

    var isPlaying by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var playError by remember { mutableStateOf("") }

    var showQueueSheet by remember { mutableStateOf(false) }
    var showPasteLrcDialog by remember { mutableStateOf(false) }

    val exoPlayer = remember(context) {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent("Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 Chrome/128.0.0.0 Mobile Safari/537.36")
        val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                buffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    durationMs = exoPlayer.duration.coerceAtLeast(0L)
                } else if (playbackState == Player.STATE_ENDED) {
                    if (latestPlayMode == MusicPlayMode.REPEAT_ONE) {
                        exoPlayer.seekTo(0L)
                        exoPlayer.play()
                    } else {
                        latestOnNext()
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                playError = "音频流加载失败 (${error.errorCodeName})"
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    LaunchedEffect(session.resolvedStreamUrl, session.currentTrack.id) {
        playError = ""
        positionMs = 0L
        durationMs = 0L
        val url = session.resolvedStreamUrl
        if (url.isNotBlank()) {
            val uri = if (url.startsWith("/")) Uri.fromFile(File(url)) else Uri.parse(url)
            exoPlayer.setMediaItem(MediaItem.fromUri(uri))
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
        } else {
            exoPlayer.stop()
        }
    }

    // 160ms 高刷时钟，驱动毫秒级 LRC 歌词同步高亮
    LaunchedEffect(exoPlayer, isPlaying) {
        while (isActive && isPlaying) {
            positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            durationMs = exoPlayer.duration.coerceAtLeast(0L)
            delay(160L)
        }
    }

    val lyricLines = session.lyrics?.lines.orEmpty()
    val activeLyricIdx = remember(lyricLines, positionMs) {
        MusicLyricsEngine.findActiveLineIndex(lyricLines, positionMs)
    }
    val activeLyricText = lyricLines.getOrNull(activeLyricIdx)?.text.orEmpty()

    // 底部常驻迷你播放条（点击左侧信息区即可打开全屏歌词播放器）
    Surface(
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            val progressFraction = if (durationMs > 0L) {
                (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            } else 0f

            if (session.resolving || buffering) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.5.dp))
            } else {
                LinearProgressIndicator(
                    progress = { progressFraction },
                    modifier = Modifier.fillMaxWidth().height(2.5.dp),
                    color = StatusOkGreen
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSetShowFullPlayer(true) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(PrimaryBlue.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (session.currentTrack.coverUrl.isNotBlank()) {
                        AsyncRefererImage(
                            imageUrl = session.currentTrack.coverUrl,
                            referer = "",
                            userAgent = "Mozilla/5.0",
                            fetchBytes = fetchImageBytes,
                            modifier = Modifier.fillMaxSize(),
                            maxDecodeWidthPx = 180
                        )
                    } else {
                        Icon(
                            imageVector = if (session.currentTrack.kind == AudioSourceKind.AUDIOBOOK) {
                                Icons.Default.Headphones
                            } else {
                                Icons.Default.MusicNote
                            },
                            contentDescription = null,
                            tint = PrimaryBlue,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = session.currentTrack.title,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isDownloadedOffline) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("已缓存", fontSize = 9.5.sp, color = StatusOkGreen, fontWeight = FontWeight.Bold)
                        }
                    }
                    val sub = when {
                        session.error.isNotBlank() -> session.error
                        playError.isNotBlank() -> playError
                        session.resolving -> "正在解析高清直链音频流..."
                        activeLyricText.isNotBlank() -> "♪ $activeLyricText"
                        else -> {
                            val timeStr = if (durationMs > 0L) {
                                "${formatAudioSec(positionMs / 1000)} / ${formatAudioSec(durationMs / 1000)}"
                            } else "点击展开歌词页"
                            "${session.currentTrack.providerName} · ${session.currentTrack.artistOrAuthor.ifBlank { "在线畅听" }} · $timeStr"
                        }
                    }
                    Text(
                        text = sub,
                        fontSize = 10.5.sp,
                        color = if (activeLyricText.isNotBlank()) PrimaryBlue else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        fontWeight = if (activeLyricText.isNotBlank()) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(0.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { onSetShowFullPlayer(true) }, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Default.Lyrics,
                            contentDescription = "展开歌词",
                            tint = if (lyricLines.isNotEmpty()) StatusOkGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    if (session.currentTrack.kind == AudioSourceKind.MUSIC) {
                        IconButton(
                            onClick = onDownloadCurrentTrack,
                            enabled = !downloadingTrack,
                            modifier = Modifier.size(32.dp)
                        ) {
                            if (downloadingTrack) {
                                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(
                                    imageVector = if (isDownloadedOffline) Icons.Default.CheckCircle else Icons.Default.Download,
                                    contentDescription = "下载歌曲",
                                    tint = if (isDownloadedOffline) StatusOkGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() },
                        modifier = Modifier.size(34.dp)
                    ) {
                        if (session.resolving || buffering) {
                            CircularProgressIndicator(modifier = Modifier.size(17.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (isPlaying) "暂停" else "播放",
                                tint = PrimaryBlue,
                                modifier = Modifier.size(23.dp)
                            )
                        }
                    }
                    IconButton(onClick = onNextTrack, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.SkipNext, contentDescription = "下一首", modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "关闭音频", modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
    }

    // 全屏沉浸式音乐播放 + 同步滚动 LRC 歌词页
    if (session.expandedPlayer) {
        Dialog(
            onDismissRequest = { onSetShowFullPlayer(false) },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            BackHandler { onSetShowFullPlayer(false) }

            val lyricListState = rememberLazyListState()
            LaunchedEffect(activeLyricIdx, lyricLines.size) {
                if (activeLyricIdx >= 0 && lyricLines.isNotEmpty()) {
                    val scrollTarget = (activeLyricIdx - 2).coerceAtLeast(0)
                    runCatching { lyricListState.animateScrollToItem(scrollTarget) }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF0F172A), Color(0xFF1E1B4B), Color(0xFF090D16))
                        )
                    )
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    // 顶部导航 + 歌词导入/下载菜单
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { onSetShowFullPlayer(false) }) {
                            Icon(
                                Icons.Default.KeyboardArrowDown,
                                contentDescription = "收起播放器",
                                tint = Color.White,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = session.currentTrack.title,
                                color = Color.White,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = buildString {
                                    append(session.currentTrack.artistOrAuthor.ifBlank { "未知歌手" })
                                    if (session.currentTrack.remark.isNotBlank()) {
                                        append(" · ${session.currentTrack.remark}")
                                    }
                                    append(" (${session.currentTrack.providerName})")
                                },
                                color = Color.White.copy(alpha = 0.68f),
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = onToggleFavorite) {
                            Icon(
                                imageVector = if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                                contentDescription = "收藏",
                                tint = if (isFavorite) Color(0xFFFBBF24) else Color.White
                            )
                        }
                    }

                    // 封面小卡片 + 歌词与下载工具条
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.White.copy(alpha = 0.08f)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (session.currentTrack.coverUrl.isNotBlank()) {
                                    AsyncRefererImage(
                                        imageUrl = session.currentTrack.coverUrl,
                                        referer = "",
                                        userAgent = "Mozilla/5.0",
                                        fetchBytes = fetchImageBytes,
                                        modifier = Modifier.fillMaxSize(),
                                        maxDecodeWidthPx = 280
                                    )
                                } else {
                                    Icon(Icons.Default.MusicNote, contentDescription = null, tint = StatusOkGreen)
                                }
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                val lrcStatus = when {
                                    session.loadingLyrics -> "正在检索同步 LRC 歌词..."
                                    lyricLines.isNotEmpty() -> "LRC 歌词：${session.lyrics?.sourceLabel ?: "已加载"}（共 ${lyricLines.size} 行）"
                                    else -> "暂无在线歌词，支持导入本地 .lrc"
                                }
                                Text(lrcStatus, color = StatusOkGreen, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = if (isDownloadedOffline) "✅ 已离线缓存至本地（含 .lrc 歌词）" else "点击右侧按钮可下载 MP3/M4A + LRC 歌词",
                                    color = Color.White.copy(alpha = 0.62f),
                                    fontSize = 10.5.sp
                                )
                            }
                        }
                    }

                    // 歌词操作与音频下载快捷排
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = isDownloadedOffline,
                            onClick = onDownloadCurrentTrack,
                            enabled = !downloadingTrack,
                            leadingIcon = {
                                if (downloadingTrack) {
                                    CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 1.8.dp)
                                } else {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(14.dp))
                                }
                            },
                            label = {
                                Text(
                                    text = when {
                                        downloadingTrack -> "下载中..."
                                        isDownloadedOffline -> "已下载(重下)"
                                        else -> "下载歌曲+歌词"
                                    },
                                    fontSize = 11.sp,
                                    color = Color.White
                                )
                            }
                        )
                        if (isDownloadedOffline) {
                            FilterChip(
                                selected = false,
                                onClick = onExportOfflineMusicFile,
                                leadingIcon = {
                                    Icon(Icons.Default.IosShare, contentDescription = null, modifier = Modifier.size(14.dp), tint = StatusOkGreen)
                                },
                                label = { Text("导出到本地", fontSize = 11.sp, color = Color.White) }
                            )
                        }
                        FilterChip(
                            selected = false,
                            onClick = onRequestPickLocalLrcFile,
                            leadingIcon = {
                                Icon(Icons.Default.FileOpen, contentDescription = null, modifier = Modifier.size(14.dp), tint = Color.White)
                            },
                            label = { Text("导入.lrc", fontSize = 11.sp, color = Color.White) }
                        )
                        FilterChip(
                            selected = false,
                            onClick = { showPasteLrcDialog = true },
                            leadingIcon = {
                                Icon(Icons.Default.EditNote, contentDescription = null, modifier = Modifier.size(14.dp), tint = Color.White)
                            },
                            label = { Text("粘贴歌词", fontSize = 11.sp, color = Color.White) }
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // 核心同步滚动 LRC 歌词舞台（点击任意行直接跳转播放进度！）
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White.copy(alpha = 0.04f))
                            .padding(horizontal = 12.dp)
                    ) {
                        when {
                            session.loadingLyrics -> {
                                Column(
                                    modifier = Modifier.align(Alignment.Center),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    CircularProgressIndicator(color = StatusOkGreen, modifier = Modifier.size(26.dp))
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text("正在多通道匹配双语同步 LRC 歌词...", color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp)
                                }
                            }
                            lyricLines.isEmpty() -> {
                                Column(
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Icon(
                                        Icons.Default.Lyrics,
                                        contentDescription = null,
                                        tint = Color.White.copy(alpha = 0.35f),
                                        modifier = Modifier.size(42.dp)
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text(
                                        text = if (session.currentTrack.kind == AudioSourceKind.AUDIOBOOK) {
                                            "当前为有声书章节音频，畅听模式运行中"
                                        } else {
                                            "暂未检索到该曲目在线 LRC 歌词\n可点击上方「导入.lrc」或「粘贴歌词」手动挂载"
                                        },
                                        color = Color.White.copy(alpha = 0.65f),
                                        fontSize = 13.sp,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                            else -> {
                                LazyColumn(
                                    state = lyricListState,
                                    contentPadding = PaddingValues(vertical = 86.dp),
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    itemsIndexed(lyricLines) { idx, line ->
                                        val isCurrent = idx == activeLyricIdx
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable {
                                                    if (durationMs > 0L) {
                                                        val target = line.timeMs.coerceIn(0L, durationMs)
                                                        exoPlayer.seekTo(target)
                                                        positionMs = target
                                                    }
                                                }
                                                .background(
                                                    if (isCurrent) Color.White.copy(alpha = 0.08f) else Color.Transparent
                                                )
                                                .padding(vertical = 10.dp, horizontal = 10.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Text(
                                                text = line.text,
                                                color = if (isCurrent) StatusOkGreen else Color.White.copy(alpha = 0.56f),
                                                fontSize = if (isCurrent) 17.5.sp else 14.sp,
                                                fontWeight = if (isCurrent) FontWeight.ExtraBold else FontWeight.Normal,
                                                textAlign = TextAlign.Center,
                                                lineHeight = if (isCurrent) 24.sp else 20.sp
                                            )
                                            if (line.translationText.isNotBlank()) {
                                                Spacer(modifier = Modifier.height(3.dp))
                                                Text(
                                                    text = line.translationText,
                                                    color = if (isCurrent) Color.White.copy(alpha = 0.9f) else Color.White.copy(alpha = 0.42f),
                                                    fontSize = if (isCurrent) 12.5.sp else 11.5.sp,
                                                    textAlign = TextAlign.Center
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // 可拖拽进度条 + 时间刻度
                    var draggingSeek by remember { mutableStateOf(false) }
                    var dragFraction by remember { mutableFloatStateOf(0f) }
                    val liveFraction = if (durationMs > 0L) {
                        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    } else 0f

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = formatAudioSec(positionMs / 1000),
                            color = Color.White.copy(alpha = 0.75f),
                            fontSize = 11.sp
                        )
                        Slider(
                            value = if (draggingSeek) dragFraction else liveFraction,
                            onValueChange = {
                                draggingSeek = true
                                dragFraction = it
                            },
                            onValueChangeFinished = {
                                if (durationMs > 0L) {
                                    val targetMs = (dragFraction * durationMs).toLong().coerceIn(0L, durationMs)
                                    exoPlayer.seekTo(targetMs)
                                    positionMs = targetMs
                                }
                                draggingSeek = false
                            },
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 8.dp),
                            colors = SliderDefaults.colors(
                                thumbColor = StatusOkGreen,
                                activeTrackColor = StatusOkGreen,
                                inactiveTrackColor = Color.White.copy(alpha = 0.2f)
                            )
                        )
                        Text(
                            text = formatAudioSec(durationMs / 1000),
                            color = Color.White.copy(alpha = 0.75f),
                            fontSize = 11.sp
                        )
                    }

                    // 播放控制主栏：循环模式 | 上一首 | 播放/暂停 | 下一首 | 播放队列
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onCyclePlayMode) {
                            val modeIcon = when (session.playMode) {
                                MusicPlayMode.REPEAT_ONE -> Icons.Default.RepeatOne
                                MusicPlayMode.SHUFFLE -> Icons.Default.Shuffle
                                MusicPlayMode.SEQUENCE -> Icons.Default.Repeat
                            }
                            Icon(
                                imageVector = modeIcon,
                                contentDescription = session.playMode.label,
                                tint = if (session.playMode != MusicPlayMode.SEQUENCE) StatusOkGreen else Color.White.copy(alpha = 0.8f)
                            )
                        }

                        IconButton(onClick = onPrevTrack, modifier = Modifier.size(46.dp)) {
                            Icon(
                                Icons.Default.SkipPrevious,
                                contentDescription = "上一首",
                                tint = Color.White,
                                modifier = Modifier.size(30.dp)
                            )
                        }

                        FilledIconButton(
                            onClick = { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() },
                            shape = CircleShape,
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = StatusOkGreen),
                            modifier = Modifier.size(58.dp)
                        ) {
                            if (session.resolving || buffering) {
                                CircularProgressIndicator(
                                    color = Color(0xFF0F172A),
                                    modifier = Modifier.size(24.dp),
                                    strokeWidth = 2.5.dp
                                )
                            } else {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (isPlaying) "暂停" else "播放",
                                    tint = Color(0xFF0F172A),
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                        }

                        IconButton(onClick = onNextTrack, modifier = Modifier.size(46.dp)) {
                            Icon(
                                Icons.Default.SkipNext,
                                contentDescription = "下一首",
                                tint = Color.White,
                                modifier = Modifier.size(30.dp)
                            )
                        }

                        IconButton(onClick = { showQueueSheet = true }) {
                            Icon(
                                Icons.AutoMirrored.Filled.QueueMusic,
                                contentDescription = "播放列表",
                                tint = Color.White.copy(alpha = 0.85f)
                            )
                        }
                    }

                    Text(
                        text = "当前模式：${session.playMode.label} · 队列共 ${session.queue.size} 首 · 点击任意歌词可直跳对应进度",
                        color = Color.White.copy(alpha = 0.45f),
                        fontSize = 10.5.sp,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }

    // 播放队列弹窗
    if (showQueueSheet) {
        Dialog(onDismissRequest = { showQueueSheet = false }) {
            Card(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 500.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "当前播放队列（共 ${session.queue.size} 首 · ${session.playMode.label}）",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                        itemsIndexed(session.queue) { idx, item: AudioPlayableItem ->
                            val active = item.id == session.currentTrack.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showQueueSheet = false
                                        onSelectQueueIndex(idx)
                                    }
                                    .padding(vertical = 9.dp, horizontal = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${idx + 1}. ${item.title}",
                                        fontWeight = if (active) FontWeight.ExtraBold else FontWeight.Normal,
                                        color = if (active) PrimaryBlue else MaterialTheme.colorScheme.onSurface,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${item.artistOrAuthor.ifBlank { "未知" }} · ${item.providerName}",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (active) {
                                    Text("正在播放", fontSize = 11.sp, color = StatusOkGreen, fontWeight = FontWeight.Bold)
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { showQueueSheet = false }) { Text("关闭") }
                    }
                }
            }
        }
    }

    // 手动粘贴标准 LRC 歌词弹窗
    if (showPasteLrcDialog) {
        var rawText by remember {
            mutableStateOf(session.lyrics?.rawLrc.orEmpty())
        }
        Dialog(onDismissRequest = { showPasteLrcDialog = false }) {
            Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("手动粘贴 / 编辑 LRC 同步歌词", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "支持标准 [00:12.34] 时间轴格式或纯文本歌词，应用后自动同步滚动：",
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = rawText,
                        onValueChange = { rawText = it },
                        placeholder = { Text("[00:00.00] 作词 / 作曲\n[00:15.20] 第一句歌词...") },
                        minLines = 6,
                        maxLines = 10,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { showPasteLrcDialog = false }) { Text("取消") }
                        Spacer(modifier = Modifier.width(6.dp))
                        Button(
                            onClick = {
                                onApplyCustomLrcText(rawText)
                                showPasteLrcDialog = false
                            },
                            enabled = rawText.isNotBlank()
                        ) {
                            Text("应用歌词")
                        }
                    }
                }
            }
        }
    }
}

private fun formatAudioSec(sec: Long): String {
    val s = sec.coerceAtLeast(0L)
    val m = s / 60
    val r = s % 60
    return "%02d:%02d".format(m, r)
}
