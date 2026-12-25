package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleStartEffect
import com.folderspan.PlatformType
import com.folderspan.currentOsName
import com.folderspan.data.main.device.DeviceType
import com.folderspan.pro.domain.model.PromoVideo
import com.folderspan.ui.effects.UserNotificationLifecycleEffect
import dev.nucleusframework.mediaplayer.InitialPlayerState
import dev.nucleusframework.mediaplayer.VideoPlayerState
import dev.nucleusframework.mediaplayer.createVideoPlayerState
import io.github.skeptick.libres.LibresSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import strings.AppStrings

@Composable
internal expect fun MarketplacePromoVideoSurface(player: VideoPlayerState, modifier: Modifier)

internal fun promoVideoUnavailableMessage(reason: String?, chinese: Boolean): String = when {
    reason == "WebGL2 unavailable" -> if (chinese) {
        "浏览器无法使用 WebGL 2。请启用硬件加速，或换用支持 WebGL 2 的浏览器。"
    } else {
        "WebGL 2 is unavailable. Enable hardware acceleration or use a browser that supports WebGL 2."
    }
    // LinuxDesktopVideoSupport supplies both languages for the plugin host.
    !reason.isNullOrBlank() -> if (chinese) reason.substringBefore(" / ") else reason.substringAfter(" / ")
    chinese -> "当前平台无法播放视频。请检查系统媒体解码组件，或关闭后继续浏览插件。"
    else -> "Video playback is unavailable. Check your system codecs or close this window to keep browsing."
}

/**
 * 插件市场宣传视频播放弹层：复用既有跨平台 Nucleus 媒体播放器，禁止自动有声播放。
 * 关闭弹层、切换插件或页面停止时立即停止并释放播放器资源。
 */
@Composable
internal fun MarketplacePromoVideoDialog(
    video: PromoVideo,
    onClose: () -> Unit,
) {
    val chinese = LibresSettings.languageCode?.startsWith("zh") == true
    val media = pluginVideoPreviewMedia(requireLocalFiles = false)
    val unavailableReason = media?.unavailableReason
    if (media == null || unavailableReason != null) {
        AlertDialog(
            onDismissRequest = onClose,
            title = { Text(if (chinese) "无法播放宣传视频" else "Can’t play promotional video") },
            text = { Text(promoVideoUnavailableMessage(unavailableReason, chinese)) },
            confirmButton = {
                TextButton(onClick = onClose) { Text(AppStrings.ui_close) }
            },
        )
        return
    }

    var attempt by remember(video.url) { mutableStateOf(0) }
    key(video.url, attempt) {
        val player = remember { createVideoPlayerState() }
        MarketplacePromoVideoPlayer(video, player, chinese, onClose, onRetry = { attempt++ })
    }
}

@Composable
internal fun MarketplacePromoVideoPlayer(
    video: PromoVideo,
    player: VideoPlayerState,
    chinese: Boolean,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    macWindowFocused: Boolean? = if (PlatformType == DeviceType.JVM && currentOsName().startsWith("Mac", ignoreCase = true)) {
        LocalWindowInfo.current.isWindowFocused
    } else null,
) {
    var stopped by remember(player) { mutableStateOf(false) }
    val releasePlayer: () -> Unit = remember(player) {
        {
            if (!stopped) {
                stopped = true
                try {
                    player.pause()
                } finally {
                    player.dispose()
                }
            }
        }
    }
    fun close() {
        if (stopped) return
        releasePlayer()
        onClose()
    }
    // Tao can minimize a window without stopping the route's lifecycle.
    UserNotificationLifecycleEffect { foreground -> if (!foreground) close() }
    // macOS 隐藏应用时 Tao 窗口仍可见且未最小化。忽略弹窗首次获得焦点前的过渡状态。
    if (macWindowFocused != null) {
        var hadFocus by remember(player) { mutableStateOf(false) }
        LaunchedEffect(player, macWindowFocused) {
            if (macWindowFocused) hadFocus = true else if (hadFocus) close()
        }
    }
    DisposableEffect(player) { onDispose { releasePlayer() } }
    LifecycleStartEffect(player) {
        onStopOrDispose { releasePlayer() }
    }

    var surfaceAttached by remember(player) { mutableStateOf(false) }
    var receivedFocus by remember(player) { mutableStateOf(false) }
    var openFailed by remember(player) { mutableStateOf(false) }
    var expanded by remember(player) { mutableStateOf(false) }
    val ready = videoPreviewSurfaceReady(PlatformType, surfaceAttached, receivedFocus)

    LaunchedEffect(player, ready, video.url) {
        if (ready && !stopped) {
            try {
                // 使用 PAUSE 初始状态，严格避免自动有声播放。
                player.openUri(video.url, InitialPlayerState.PAUSE)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                openFailed = true
            }
        }
    }

    if (openFailed || (!stopped && player.error != null)) {
        LaunchedEffect(player) {
            openFailed = true
            releasePlayer()
        }
        AlertDialog(
            onDismissRequest = onClose,
            title = { Text(if (chinese) "无法播放宣传视频" else "Can’t play promotional video") },
            text = {
                Text(
                    if (chinese) "请检查网络连接、视频是否仍可用，以及设备是否支持 H.264/AAC。你可以重试，或关闭后继续浏览插件。"
                    else "Check your connection, video availability and H.264/AAC support. Retry or close to continue browsing the plugin.",
                )
            },
            confirmButton = {
                TextButton(onClick = onRetry) { Text(if (chinese) "重试" else "Retry") }
            },
            dismissButton = {
                TextButton(onClick = onClose) { Text(AppStrings.ui_close) }
            },
        )
        return
    }

    if (stopped) return

    fun dismiss() {
        if (expanded) expanded = false else close()
    }

    Dialog(
        onDismissRequest = ::dismiss,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) {
        val panelFocus = remember { FocusRequester() }
        LaunchedEffect(panelFocus, surfaceAttached) {
            if (surfaceAttached && PlatformType != DeviceType.IOS && PlatformType != DeviceType.Android) {
                panelFocus.requestFocus()
            }
        }
        PluginVideoPreviewPanel(
            player = if (PlatformType == DeviceType.JVM && currentOsName().startsWith("Windows", ignoreCase = true)) {
                rememberWindowsPromoControls(player)
            } else player,
            fileName = if (chinese) "宣传视频" else "Promotional video",
            showTitle = false,
            chinese = chinese,
            failed = false,
            expanded = expanded,
            onClose = ::close,
            onToggleExpanded = { expanded = !expanded },
            modifier = Modifier.focusRequester(panelFocus)
                .onFocusChanged { if (it.isFocused) receivedFocus = true }
                .onPreviewKeyEvent {
                    if (it.key != Key.Escape) return@onPreviewKeyEvent false
                    if (it.type == KeyEventType.KeyUp) dismiss()
                    true
                },
        ) {
            MarketplacePromoVideoSurface(
                player,
                Modifier.fillMaxSize().onGloballyPositioned {
                    if (it.isAttached && it.size.width > 0 && it.size.height > 0) surfaceAttached = true
                },
            )
        }
    }
}

// Media Foundation can keep isLoading set after a seek, even as frames advance.
// Only the controls need this correction. The video surface keeps the native player.
@Composable
internal fun rememberWindowsPromoControls(player: VideoPlayerState): VideoPlayerState {
    val controls = remember(player) {
        object : VideoPlayerState by player {
            override var isLoading by mutableStateOf(false)
        }
    }
    LaunchedEffect(player) {
        snapshotFlow {
            if (player.isLoading && player.isPlaying && !player.userDragging) player.currentTime else null
        }.collectLatest { position ->
            controls.isLoading = false
            if (position != null) {
                delay(500)
                controls.isLoading = true
            }
        }
    }
    return controls
}
