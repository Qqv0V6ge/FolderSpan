package com.folderspan.ui.screen.plugin

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.border
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.nucleusframework.mediaplayer.VideoPlayerState
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import strings.AppStrings

/** 由当前桌面窗口提供。进入全屏时返回该窗口的还原操作。 */
val LocalVideoFullscreen = staticCompositionLocalOf<(() -> (() -> Unit))?> { null }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun DesktopVideoPlayer(
    player: VideoPlayerState,
    title: String?,
    chinese: Boolean,
    expanded: Boolean,
    close: () -> Unit,
    toggleSize: () -> Unit,
    enterFullscreen: () -> (() -> Unit),
    modifier: Modifier,
    video: @Composable () -> Unit,
) {
    if (expanded) {
        DisposableEffect(enterFullscreen) {
            val restore = enterFullscreen()
            onDispose { restore() }
        }
    }
    val activity = remember { Channel<Unit>(Channel.CONFLATED) }
    var idle by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val panelFocus = remember { FocusRequester() }
    val canHide = player.isPlaying && !player.userDragging && !menu
    fun wake() {
        idle = false
        activity.trySend(Unit)
    }
    LaunchedEffect(canHide, expanded) {
        idle = false
        while (canHide) {
            if (withTimeoutOrNull(2600) { activity.receive() } == null) {
                panelFocus.requestFocus()
                idle = true
                activity.receive()
            }
        }
    }
    var lastVolume by remember { mutableStateOf(1f) }
    val muted = player.volume <= 0f
    fun mute() {
        if (!muted) lastVolume = player.volume
        player.volume = if (muted) lastVolume else 0f
    }
    val shortcuts = Modifier.onPreviewKeyEvent { e ->
        if (e.key == Key.Spacebar && player.hasMedia && !menu && !e.isCtrlPressed && !e.isAltPressed && !e.isMetaPressed) {
            wake()
            if (e.type == KeyEventType.KeyUp) player.togglePreviewPlayback()
            true
        } else false
    }.onKeyEvent { e ->
        wake()
        if (!player.hasMedia || e.isAltPressed || e.isCtrlPressed || e.isMetaPressed || e.isShiftPressed) false
        else when {
            e.key == Key.F && e.type == KeyEventType.KeyUp -> { toggleSize(); true }
            e.key == Key.M && e.type == KeyEventType.KeyUp -> { mute(); true }
            e.type != KeyEventType.KeyDown -> false
            e.key == Key.DirectionLeft -> player.seekPreviewBy(-5)
            e.key == Key.DirectionRight -> player.seekPreviewBy(5)
            e.key == Key.DirectionUp -> { player.volume = (player.volume + .05f).coerceAtMost(1f); true }
            e.key == Key.DirectionDown -> { player.volume = (player.volume - .05f).coerceAtLeast(0f); true }
            else -> false
        }
    }
    val size = if (expanded) Modifier.fillMaxSize() else Modifier.fillMaxWidth(.94f)
    val accent = MaterialTheme.colorScheme.let { if (it.background.luminance() < .5f) it.primary else it.inversePrimary }
    val foreground = if (accent.luminance() > .18f) Color.Black else Color.White
    val palette = darkColorScheme(primary = accent, onPrimary = foreground)
    MaterialExpressiveTheme(colorScheme = palette, typography = MaterialTheme.typography) {
        Surface(
            modifier.then(size).then(shortcuts).focusRequester(panelFocus).focusable().testTag("plugin-video-preview")
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Press ||
                                event.type == PointerEventType.Move && event.changes.any { it.position != it.previousPosition }
                            ) wake()
                        }
                    }
                },
            shape = if (expanded) RectangleShape else RoundedCornerShape(16.dp),
            color = Color.Black, contentColor = Color.White,
        ) {
            BoxWithConstraints {
                val ratio = player.aspectRatio.takeIf { it.isFinite() && it > 0f } ?: (16f / 9f)
                val height = if (expanded) maxHeight else (maxWidth / ratio).coerceIn(minOf(220.dp, maxHeight), maxHeight)
                Box(Modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) {
                    video()
                    val currentToggle by rememberUpdatedState(toggleSize)
                    Box(Modifier.matchParentSize().testTag("video-gesture-area").pointerInput(player) {
                        detectTapGestures(
                            onDoubleTap = { if (player.hasMedia) currentToggle() },
                            onTap = { if (player.hasMedia) player.togglePreviewPlayback() },
                        )
                    })
                    if (!player.hasMedia || player.isLoading) {
                        val loading = if (player.hasMedia) {
                            if (chinese) "正在缓冲…" else "Buffering…"
                        } else if (chinese) "正在打开视频…" else "Opening video…"
                        Text(loading, Modifier.background(Color.Black.copy(.72f), RoundedCornerShape(12.dp))
                            .padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    val visible = !idle || !canHide
                    AnimatedVisibility(visible, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
                        PlayerHeader(title, close)
                    }
                    AnimatedVisibility(
                        player.hasMedia && visible, Modifier.align(Alignment.BottomCenter),
                        enter = fadeIn(), exit = fadeOut(),
                    ) {
                        PlayerDock(
                            player, chinese, expanded, toggleSize, ::mute,
                            onMenu = { menu = it },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerHeader(title: String?, close: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        // 商城只有通用标题；文件预览保留可辨识的文件名。
        if (title != null) {
            Text(
                title, Modifier.padding(end = 52.dp)
                    .background(Color.Black.copy(.65f), CircleShape).padding(horizontal = 14.dp, vertical = 7.dp),
                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
            )
        }
        IconButton(close, Modifier.align(Alignment.CenterEnd).testTag("plugin-video-close")) {
            Box(Modifier.size(34.dp).background(Color.Black.copy(.68f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Close, AppStrings.ui_close, Modifier.size(20.dp))
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PlayerDock(
    player: VideoPlayerState,
    chinese: Boolean,
    expanded: Boolean,
    toggleSize: () -> Unit,
    mute: () -> Unit,
    onMenu: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(26.dp)
    DisposableEffect(Unit) { onDispose { onMenu(false) } }
    BoxWithConstraints(
        Modifier.widthIn(max = 820.dp).fillMaxWidth()
            .padding(horizontal = if (expanded) 20.dp else 12.dp, vertical = if (expanded) 24.dp else 12.dp)
            .background(colors.surfaceContainerLow.copy(alpha = .95f), shape)
            .border(1.dp, colors.onSurface.copy(alpha = .13f), shape)
            .padding(horizontal = 10.dp).testTag("video-controls"),
    ) {
        val showVolume = maxWidth >= 490.dp
        val showSkip = maxWidth >= 404.dp
        val showSpeed = maxWidth >= 264.dp
        Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
            PlayerTimeline(player, chinese)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(mute) {
                        if (player.volume <= 0f) Icon(Icons.Default.VolumeOff, if (chinese) "取消静音" else "Unmute")
                        else Icon(Icons.Default.VolumeUp, if (chinese) "静音" else "Mute")
                    }
                    if (showVolume) {
                        VideoSlider(player.volume, { player.volume = it }, {}, if (chinese) "音量" else "Volume",
                            Modifier.width(104.dp))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (showSkip) {
                        IconButton({ player.seekPreviewBy(-5) }) {
                            Icon(Icons.Default.Replay5, if (chinese) "后退 5 秒" else "Rewind 5 seconds")
                        }
                    }
                    val radius by animateDpAsState(if (player.isPlaying) 18.dp else 28.dp)
                    FilledIconButton(
                        onClick = { player.togglePreviewPlayback() },
                        modifier = Modifier.size(64.dp, 48.dp).testTag("video-play-toggle"),
                        shape = RoundedCornerShape(radius),
                    ) {
                        if (player.isPlaying) Icon(Icons.Default.Pause, if (chinese) "暂停" else "Pause", Modifier.size(28.dp))
                        else Icon(Icons.Default.PlayArrow, if (chinese) "播放" else "Play", Modifier.size(30.dp))
                    }
                    if (showSkip) {
                        IconButton({ player.seekPreviewBy(5) }) {
                            Icon(Icons.Default.Forward5, if (chinese) "前进 5 秒" else "Forward 5 seconds")
                        }
                    }
                }
                Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
                    if (showSpeed) PreviewSpeedControl(player.playbackSpeed, { player.playbackSpeed = it }, true, chinese, onMenu)
                    IconButton(toggleSize) {
                        if (expanded) Icon(Icons.Default.FullscreenExit, if (chinese) "退出全屏" else "Exit fullscreen")
                        else Icon(Icons.Default.Fullscreen, if (chinese) "全屏" else "Fullscreen")
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerTimeline(player: VideoPlayerState, chinese: Boolean) {
    val duration = player.duration
    val seekable = duration.isFinite() && duration > 0
    val progress = (player.sliderPos / 1000f).coerceIn(0f, 1f)
    val elapsed = if (player.userDragging && seekable) previewTime(progress * duration) else player.positionText
    val type = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.Medium)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(elapsed, style = type, maxLines = 1)
        var hover by remember { mutableStateOf<Float?>(null) }
        BoxWithConstraints(Modifier.weight(1f)) {
            VideoSlider(
                progress, { player.seekStart(it * 1000f) }, player::seekFinished,
                if (chinese) "播放进度" else "Playback position",
                Modifier.fillMaxWidth().semantics { stateDescription = elapsed }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                when (event.type) {
                                    PointerEventType.Move -> {
                                        val x = event.changes.firstOrNull()?.position?.x ?: continue
                                        hover = (x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    }
                                    PointerEventType.Exit -> hover = null
                                }
                            }
                        }
                    },
                enabled = seekable,
            )
            val preview = if (player.userDragging) progress else hover
            if (preview != null && seekable) {
                val labelWidth = if (duration >= 3600) 90.dp else 66.dp
                val x = maxWidth * preview - labelWidth / 2
                Text(
                    previewTime(preview * duration),
                    Modifier.offset(x = x, y = (-25).dp).width(labelWidth)
                        .background(MaterialTheme.colorScheme.primary, CircleShape).padding(vertical = 4.dp)
                        .testTag("video-seek-time"),
                    textAlign = TextAlign.Center, style = type, color = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
        Text(player.durationText, style = type, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun VideoSlider(
    value: Float,
    change: (Float) -> Unit,
    finish: () -> Unit,
    label: String,
    modifier: Modifier,
    enabled: Boolean = true,
) {
    Slider(
        value = value.coerceIn(0f, 1f),
        onValueChange = change,
        onValueChangeFinished = finish,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp).semantics { contentDescription = label },
    )
}
