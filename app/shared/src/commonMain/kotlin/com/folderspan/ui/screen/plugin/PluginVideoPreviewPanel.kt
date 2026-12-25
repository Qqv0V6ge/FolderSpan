package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.nucleusframework.mediaplayer.VideoPlayerState
import strings.AppStrings

internal val PreviewShell @Composable get() = MaterialTheme.colorScheme.surfaceContainer
internal val PreviewInk @Composable get() = MaterialTheme.colorScheme.onSurface
private val PreviewMuted @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
private val PreviewMatte = Color(0xFF24384D)
private val PreviewAccent @Composable get() = MaterialTheme.colorScheme.primary
private val PreviewError @Composable get() = MaterialTheme.colorScheme.error
private val PreviewSpeeds = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f)

@Composable
internal fun PluginVideoPreviewPanel(
    player: VideoPlayerState,
    fileName: String,
    chinese: Boolean,
    failed: Boolean,
    expanded: Boolean,
    onClose: () -> Unit,
    onToggleExpanded: () -> Unit,
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
    video: @Composable () -> Unit,
) {
    val title = if (chinese) "视频预览" else "Video preview"
    val fullscreen = LocalVideoFullscreen.current
    if (fullscreen != null && !failed) {
        DesktopVideoPlayer(player, fileName.ifBlank { title }.takeIf { showTitle }, chinese, expanded, onClose,
            onToggleExpanded, fullscreen, modifier, video)
        return
    }
    val compactFailure = failed && !expanded
    val size = when {
        expanded -> Modifier.fillMaxWidth().fillMaxHeight()
        compactFailure -> Modifier.widthIn(max = 540.dp).fillMaxWidth(.94f)
        else -> Modifier.widthIn(max = 1120.dp).fillMaxWidth(.94f)
    }
    var panelFocused by remember { mutableStateOf(false) }
    val shortcuts = Modifier.onKeyEvent { event ->
        if (failed || !player.hasMedia ||
                event.isAltPressed || event.isCtrlPressed || event.isMetaPressed || event.isShiftPressed
        ) {
            false
        } else {
            // Focused controls and the timeline get first use of the keys they own.
            when {
                event.key == Key.Spacebar && event.type == KeyEventType.KeyUp -> {
                    player.togglePreviewPlayback()
                    true
                }
                event.key == Key.DirectionLeft && event.type == KeyEventType.KeyDown -> player.seekPreviewBy(-10)
                event.key == Key.DirectionRight && event.type == KeyEventType.KeyDown -> player.seekPreviewBy(10)
                event.key == Key.F && event.type == KeyEventType.KeyUp -> {
                    onToggleExpanded()
                    true
                }
                else -> false
            }
        }
    }
    Surface(
        modifier.then(size).then(shortcuts).onFocusChanged { panelFocused = it.isFocused }
            .focusable().testTag("plugin-video-preview"),
        shape = if (expanded) RectangleShape else RoundedCornerShape(18.dp),
        color = PreviewShell,
        contentColor = PreviewInk,
        border = if (panelFocused) BorderStroke(2.dp, PreviewAccent) else null,
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(36.dp).background(PreviewAccent.copy(alpha = .12f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Movie, null, Modifier.size(20.dp), tint = PreviewAccent)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        fileName.ifBlank { title },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (fileName.isNotBlank()) {
                        Text(title, style = MaterialTheme.typography.labelSmall, color = PreviewMuted)
                    }
                }
                IconButton(onClose, modifier = Modifier.testTag("plugin-video-close")) {
                    Icon(Icons.Default.Close, AppStrings.ui_close)
                }
            }
            HorizontalDivider(color = PreviewInk.copy(alpha = .12f))
            if (failed) {
                Column(
                    (if (expanded) Modifier.weight(1f) else Modifier).fillMaxWidth().padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.size(48.dp).background(PreviewError.copy(alpha = .10f), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.Movie, null, tint = PreviewError)
                    }
                    Text(
                        if (chinese) "无法播放这个视频" else "This video can’t play",
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        if (chinese) "试试另一个视频。如果仍无法播放，请检查此设备是否支持该格式。"
                        else "Try another video. If it also fails, check which formats this device supports.",
                        Modifier.widthIn(max = 340.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = PreviewMuted,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                BoxWithConstraints(Modifier.weight(1f, fill = expanded).fillMaxWidth()) {
                    val ratio = player.aspectRatio.takeIf { it.isFinite() && it > 0f } ?: (16f / 9f)
                    val pictureHeight = if (expanded) maxHeight else (maxWidth / ratio).coerceAtMost(maxHeight)
                    Box(Modifier.fillMaxWidth().height(pictureHeight).background(Color.Black)) {
                        video()
                        if (!player.hasMedia) {
                            Box(
                                Modifier.matchParentSize().background(PreviewMatte),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (chinese) "正在打开视频…" else "Opening video…",
                                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White,
                                )
                            }
                        } else if (player.isLoading) {
                            Text(
                                if (chinese) "正在缓冲…" else "Buffering…",
                                Modifier.align(Alignment.TopEnd).padding(12.dp)
                                    .background(PreviewMatte, RoundedCornerShape(6.dp)).padding(8.dp)
                                    .semantics { liveRegion = LiveRegionMode.Polite },
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White,
                            )
                        }
                    }
                }
                if (player.hasMedia) {
                    PluginVideoPreviewControls(player, true, chinese, expanded, onToggleExpanded)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PluginVideoPreviewControls(
    player: VideoPlayerState,
    enabled: Boolean,
    chinese: Boolean,
    expanded: Boolean = false,
    onToggleExpanded: () -> Unit = {},
) {
    PluginMediaControls(
        enabled && player.hasMedia, chinese, expanded, onToggleExpanded, player.isPlaying, player.duration,
        player.sliderPos, player.userDragging, player.positionText, player.durationText, player.volume, player.playbackSpeed,
        player::togglePreviewPlayback, player::seekStart, player::seekFinished, { player.seekPreviewBy(it) },
        { player.volume = it }, { player.playbackSpeed = it },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PluginMediaControls(
    canControl: Boolean, chinese: Boolean, expanded: Boolean, onToggleExpanded: (() -> Unit)?,
    playing: Boolean, duration: Double, slider: Float, dragging: Boolean, positionText: String, durationText: String,
    volume: Float, speed: Float, toggle: () -> Unit, seekStart: (Float) -> Unit, seekFinished: () -> Unit,
    skip: (Int) -> Unit, changeVolume: (Float) -> Unit, changeSpeed: (Float) -> Unit,
) {
    val canSeek = canControl && duration.isFinite() && duration > 0
    var lastAudible by remember { mutableStateOf(1f) }
    val muted = volume <= 0f
    val muteLabel = if (muted) {
        if (chinese) "取消静音" else "Unmute"
    } else {
        if (chinese) "静音" else "Mute"
    }
    fun toggleAudio() {
        if (muted) changeVolume(lastAudible)
        else {
            lastAudible = volume
            changeVolume(0f)
        }
    }
    val setVolume: (Float) -> Unit = {
        if (it > 0f) lastAudible = it
        changeVolume(it)
    }

    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        val inlineVolume = maxWidth >= 510.dp
        val timeStyle = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val elapsed = if (dragging && canSeek) {
                    previewTime(slider.coerceIn(0f, 1000f) / 1000.0 * duration)
                } else positionText
                Text(elapsed, style = timeStyle, color = PreviewInk)
                Slider(
                    value = slider.coerceIn(0f, 1000f),
                    onValueChange = seekStart,
                    onValueChangeFinished = seekFinished,
                    modifier = Modifier.weight(1f).semantics {
                        contentDescription = if (chinese) "播放进度" else "Playback position"
                        stateDescription = elapsed
                    },
                    enabled = canSeek,
                    valueRange = 0f..1000f,
                )
                Text(durationText, style = timeStyle, color = PreviewMuted)
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilledIconButton(
                        onClick = toggle,
                        enabled = canControl,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = PreviewAccent, contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        if (playing) Icon(Icons.Default.Pause, if (chinese) "暂停" else "Pause")
                        else Icon(Icons.Default.PlayArrow, if (chinese) "播放" else "Play")
                    }
                    IconButton({ skip(-10) }, enabled = canSeek) {
                        Icon(Icons.Default.Replay10, if (chinese) "后退 10 秒" else "Rewind 10 seconds")
                    }
                    IconButton({ skip(10) }, enabled = canSeek) {
                        Icon(Icons.Default.Forward10, if (chinese) "前进 10 秒" else "Forward 10 seconds")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val audioIcon = if (muted) Icons.Default.VolumeOff else Icons.Default.VolumeUp
                    var volumeMenu by remember { mutableStateOf(false) }
                    Box {
                        IconButton(
                            onClick = { if (inlineVolume) toggleAudio() else volumeMenu = true },
                            enabled = canControl,
                        ) {
                            Icon(
                                audioIcon,
                                if (inlineVolume) muteLabel else if (chinese) "音量控制" else "Volume controls",
                            )
                        }
                        if (!inlineVolume) {
                            DropdownMenu(volumeMenu, { volumeMenu = false }, containerColor = PreviewShell) {
                                Column(Modifier.width(210.dp).padding(horizontal = 16.dp)) {
                                    PreviewVolumeSlider(volume, setVolume, canControl, chinese, Modifier.fillMaxWidth())
                                }
                                DropdownMenuItem(
                                    text = { Text(muteLabel, color = PreviewInk) },
                                    onClick = { toggleAudio(); volumeMenu = false },
                                )
                            }
                        }
                    }
                    if (inlineVolume) PreviewVolumeSlider(volume, setVolume, canControl, chinese, Modifier.width(92.dp))
                    PreviewSpeedControl(speed, changeSpeed, canControl, chinese)
                    if (onToggleExpanded != null) IconButton(onToggleExpanded, enabled = canControl) {
                        if (expanded) Icon(Icons.Default.FullscreenExit, if (chinese) "还原播放器大小" else "Restore player size")
                        else Icon(Icons.Default.Fullscreen, if (chinese) "铺满窗口" else "Expand player")
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewVolumeSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    enabled: Boolean,
    chinese: Boolean,
    modifier: Modifier,
) {
    Slider(
        value = value.coerceIn(0f, 1f),
        onValueChange = onValueChange,
        modifier = modifier.semantics { contentDescription = if (chinese) "音量" else "Volume" },
        enabled = enabled,
    )
}

@Composable
internal fun PreviewSpeedControl(currentSpeed: Float, change: (Float) -> Unit, enabled: Boolean, chinese: Boolean, onMenu: (Boolean) -> Unit = {}) {
    var showSpeeds by remember { mutableStateOf(false) }
    val label = previewSpeedLabel(currentSpeed)
    Box {
        TextButton(
            onClick = { showSpeeds = true; onMenu(true) },
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp),
            modifier = Modifier.size(48.dp).semantics {
                contentDescription = if (chinese) "播放倍速" else "Playback speed"
                stateDescription = label
            },
            enabled = enabled,
        ) {
            Text(label, color = if (enabled) PreviewAccent else PreviewMuted)
        }
        DropdownMenu(showSpeeds, { showSpeeds = false; onMenu(false) }, containerColor = PreviewShell) {
            PreviewSpeeds.forEach { speed ->
                val current = currentSpeed == speed
                DropdownMenuItem(
                    text = {
                        Text(previewSpeedLabel(speed), color = if (current) PreviewAccent else PreviewInk,
                            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal)
                    },
                    onClick = { change(speed); showSpeeds = false; onMenu(false) },
                    modifier = Modifier.semantics { selected = current },
                )
            }
        }
    }
}

internal fun VideoPlayerState.togglePreviewPlayback() {
    if (isPlaying) pause() else play()
}

internal fun VideoPlayerState.seekPreviewBy(seconds: Int): Boolean {
    if (!duration.isFinite() || duration <= 0 || userDragging) return false
    seekTo((sliderPos + (seconds / duration * 1000).toFloat()).coerceIn(0f, 1000f))
    return true
}

private fun previewSpeedLabel(speed: Float) = speed.toString().removeSuffix(".0") + "×"

internal fun previewTime(seconds: Double): String {
    val time = seconds.toLong()
    val minutes = (time / 60 % 60).toString().padStart(2, '0')
    val remainder = (time % 60).toString().padStart(2, '0')
    return if (time >= 3600) "${time / 3600}:$minutes:$remainder" else "$minutes:$remainder"
}
