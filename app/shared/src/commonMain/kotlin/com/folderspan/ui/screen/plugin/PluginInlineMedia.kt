package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.*
import dev.nucleusframework.mediaplayer.*
import dev.nucleusframework.mediaplayer.subtitle.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

internal class PluginWidgetMediaHost(
    private val manager: PluginRuntimeManager, private val picker: PluginFilePickerController,
    private val host: String, private val id: String, private val page: String,
    private val route: String, private val generation: Long, val foreground: Boolean,
) {
    fun capture() = picker.videoPreview.capture(host)
    suspend fun bind(node: PluginUiNode) = manager.bindMedia(id, page, generation, route, node, picker.videoPreview.mountedMediaOrigin(host) ?: throw mediaError("permission_denied"))
}

internal val LocalWidgetMediaHost = staticCompositionLocalOf<PluginWidgetMediaHost?> { null }

private fun mediaError(code: String) = PluginApiException(code, code)
private fun reportError(failure: Exception): JsonObject {
    val code = (failure as? PluginApiException)?.code?.takeIf {
        it in setOf("permission_denied", "invalid_argument", "unsupported", "not_found", "network_error", "cancelled")
    } ?: "io_error"
    return buildJsonObject { put("code", code); put("message", code) }
}

private fun JsonObject.number(key: String, fallback: Float) = this[key]?.jsonPrimitive?.floatOrNull ?: fallback
private fun downloadState(status: String, received: Long = 0, total: Long? = null, error: JsonObject? = null) =
    buildJsonObject { put("status", status); put("receivedBytes", received); put("totalBytes", total); put("error", error ?: JsonNull) }

internal fun pluginBufferedPositionMs(position: Long, ahead: Long, duration: Long?): Long {
    // A looping player can buffer past the end of the current iteration.
    val end = duration ?: Long.MAX_VALUE
    val current = position.coerceIn(0L, end)
    return current + ahead.coerceIn(0L, end - current)
}

/** One mounted node owns the decoder, its authorized readers and every pending download. */
internal class InlinePlayback(private val source: JsonObject, initial: JsonObject, val video: Boolean) : AutoCloseable {
    val ready = CompletableDeferred<Unit>()
    val surfaceMounted = CompletableDeferred<Unit>()
    private val lock = Mutex()
    private var session: PluginWidgetMediaSession? = null
    private var address: PluginVideoPreviewSource? = null
    var decoder: MediaPlaybackState? by mutableStateOf(null)
    var surface: VideoPlayerState? by mutableStateOf(null)
        private set
    private var played = false
    private var status by mutableStateOf("idle")
    private var error by mutableStateOf<JsonObject?>(null)
    var pictureError by mutableStateOf<JsonObject?>(null)
    var subtitleError by mutableStateOf<JsonObject?>(null)
    var volume by mutableFloatStateOf(initial.number("volume", 1f))
    var muted by mutableStateOf(initial.flag("muted"))
    var rate by mutableFloatStateOf(initial.number("rate", 1f))
    private var loop by mutableStateOf(initial.flag("loop"))
    private var gain by mutableFloatStateOf(initial.number("gainDb", 0f))
    private var bands by mutableStateOf(initial["equalizer"] as? JsonArray ?: JsonArray(emptyList()))
    private var position = initial.millis("positionMs") ?: 0L
    var expanded by mutableStateOf(false)
    var subtitleId by mutableStateOf(initial["subtitleId"]?.jsonPrimitive?.contentOrNull)
    var download by mutableStateOf(downloadState("none"))
    private var downloadJob: Job? = null
    private var loadMonitor: Job? = null
    private var closed = false
    val isPlaying get() = decoder?.isPlaying == true
    val positionMs get() = decoder?.positionMs ?: 0L
    val durationMs get() = decoder?.durationMs?.takeIf { it > 0 }
    val failed get() = error != null || decoder?.error != null

    suspend fun mount(host: PluginWidgetMediaHost, media: PluginVideoPreviewMedia, node: PluginUiNode) = coroutineScope {
        try {
            if (closed) throw mediaError("cancelled")
            val bound = host.bind(node)
            session = bound
            launch {
                bound.awaitClosed()
                close()
            }
            if (source.string("kind") == "https") {
                launch { try {
                    if (bound.hasDownload(source)) download = downloadState("available")
                } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) {} }
            }
            status = "loading"
            val request = bound.open(source)
            try {
                val uri = media.open(request) ?: throw mediaError("unsupported")
                address = uri
                if (closed) throw mediaError("cancelled")
                val player = if (video) createVideoPlayerState().also { surface = it }.playback
                    else createMediaPlaybackState(audioOnly = true)
                decoder = player
                uri.bindStop(::close)
                bound.checkLive()
                if (closed) throw mediaError("cancelled")
                settings(player)
                player.onPlaybackEnded = { status = "ended" }
                if (video) surfaceMounted.await()
                bound.checkLive()
                if (closed) throw mediaError("cancelled")
                player.openUri(uri.address, InitialPlayerState.PAUSE)
                loadMonitor = launch {
                    snapshotFlow { player.hasMedia }.first { it }
                    if (position > 0) player.seekToMillis(position)
                    if (status == "loading") status = "ready"
                }
                ready.complete(Unit)
                request.awaitClosed()
            } finally { request.close() }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { fail(failure) }
        finally { close() }
    }

    private fun settings(player: MediaPlaybackState) {
        player.volume = if (muted) 0f else volume
        player.playbackSpeed = rate
        player.loop = loop
        player.loudnessGainDb = gain
        player.equalizer = bands.map { EqualizerBand(it.jsonObject.number("frequencyHz", 0f), it.jsonObject.number("gainDb", 0f)) }
    }
    fun fail(failure: Exception) { error = reportError(failure) }

    fun snapshot(): JsonObject {
        val p = decoder
        val problem = error ?: if (p?.error != null) reportError(mediaError("unsupported")) else null
        return buildJsonObject {
            put("status", when { problem != null -> "error"; isPlaying -> "playing"; else -> status })
            put("positionMs", positionMs); put("durationMs", durationMs)
            put("bufferedMs", p?.takeIf { it.hasMedia }?.let { pluginBufferedPositionMs(it.positionMs, it.stats.bufferedAheadMs, durationMs) })
            put("buffering", p?.isLoading == true); put("volume", volume); put("muted", muted)
            put("rate", rate); put("loop", loop); put("gainDb", gain); put("equalizer", bands)
            put("expanded", expanded); put("subtitleId", subtitleId)
            val m = p?.metadata
            put("metadata", if (m == null || m.isAllNull()) JsonNull else buildJsonObject {
                m.width?.let { put("width", it) }; m.height?.let { put("height", it) }
                m.title?.takeIf { !it.contains("://") && !it.contains('/') && !it.contains('\\') }?.take(256)?.let { put("title", it) }
            })
            put("error", problem ?: subtitleError ?: pictureError ?: JsonNull); put("download", download)
        }
    }

    suspend fun command(method: String, args: JsonElement, origin: PluginVideoPreviewOrigin?, scope: CoroutineScope,
        tracks: JsonArray): JsonElement = lock.withLock {
        if (closed) throw mediaError(error?.string("code") ?: "cancelled")
        try {
            val bound = session ?: throw mediaError("unsupported")
            bound.checkLive()
            val params = args as? JsonObject ?: JsonObject(emptyMap())
            when (method) {
                "play" -> {
                    if (!played) bound.authorizePlay(origin)
                    ready.await()
                    val p = decoder ?: throw mediaError("cancelled")
                    bound.checkLive()
                    played = true
                    p.play()
                    status = "playing"
                }
                "pause" -> { decoder?.pause(); status = "paused" }
                "stop" -> { decoder?.stop(); position = 0; status = "stopped" }
                "seekTo" -> { position = params.getValue("positionMs").jsonPrimitive.long; decoder?.seekToMillis(position) }
                "setMuted" -> muted = params.flag("muted")
                "setVolume" -> volume = params.number("volume", 1f)
                "setRate" -> rate = params.number("rate", 1f)
                "setLoop" -> loop = params.flag("loop")
                "setGain" -> gain = params.number("gainDb", 0f)
                "setEqualizer" -> bands = params.getValue("bands").jsonArray
                "setExpanded" -> expanded = params.flag("expanded")
                "selectSubtitle" -> {
                    val selected = params.getValue("subtitleId").jsonPrimitive.contentOrNull
                    if (!video || selected != null && tracks.none { it.jsonObject.string("id") == selected }) throw mediaError("invalid_argument")
                    subtitleId = selected
                }
                "startDownload" -> {
                    if (source.string("kind") != "https") throw mediaError("unsupported")
                    if (downloadJob?.isActive != true) downloadJob = scope.launch {
                        download = downloadState("downloading")
                        try {
                            bound.download(source) { received, total -> download = downloadState("downloading", received, total) }
                            download = downloadState("available", download.millis("receivedBytes") ?: 0, download.millis("totalBytes"))
                        } catch (cancelled: CancellationException) { download = downloadState("none"); throw cancelled }
                        catch (failure: Exception) { download = downloadState("error", error = reportError(failure)) }
                    }
                }
                "cancelDownload" -> downloadJob?.cancelAndJoin()
                "deleteDownload" -> {
                    if (source.string("kind") != "https") throw mediaError("unsupported")
                    downloadJob?.cancelAndJoin()
                    bound.deleteDownload(source)
                    download = downloadState("none")
                }
                else -> throw mediaError("invalid_argument")
            }
            decoder?.let(::settings)
            error = null
            JsonNull
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { fail(failure); throw mediaError(error!!.string("code")) }
    }

    suspend fun thumbnail(display: (ImageBitmap) -> Unit) {
        val bound = session ?: return
        val privateAddress = address ?: return
        bound.checkLive()
        val frame = loadVideoThumbnail(privateAddress.address, position) ?: return
        bound.checkLive()
        display(frame)
        bound.awaitClosed()
    }

    suspend fun resource(ref: JsonObject, kind: String, callback: (ByteArray) -> Unit) {
        val bound = session ?: throw mediaError("cancelled")
        val request = bound.open(ref, kind)
        try {
            if (request.size !in 1..1048576L) throw mediaError("unsupported")
            val bytes = request.readRange(0, request.size.toInt()).bytes
            if (bytes.size.toLong() != request.size) throw mediaError("io_error")
            bound.checkLive()
            callback(bytes)
            request.awaitClosed()
        } finally { request.close() }
    }
    override fun close() {
        if (closed) return
        closed = true
        if (status != "idle" && error == null) status = "stopped"
        ready.complete(Unit)
        surfaceMounted.complete(Unit)
        downloadJob?.cancel()
        loadMonitor?.cancel()
        session?.close()
        try { surface?.dispose() ?: decoder?.dispose() } finally {
            decoder = null
            surface = null
            address?.close()
            address = null
        }
    }
}

@Composable
internal fun PluginInlineMedia(node: PluginUiNode, context: PluginRenderContext, modifier: Modifier) {
    val host = LocalWidgetMediaHost.current
    val visible = node.flag("visible", true)
    val media = if (visible) pluginVideoPreviewMedia(audioOnly = node.type == "AudioPlayer") else null
    val foreground = host != null && host.foreground
    val video = node.type == "VideoPreview"
    val source = node.properties.getValue("source").jsonObject
    val p = remember(host, media, source, visible) { InlinePlayback(source, node.initial(), video) }
    val scope = rememberCoroutineScope()
    val tracks = node.properties["subtitles"] as? JsonArray ?: JsonArray(emptyList())
    LaunchedEffect(p) {
        if (!visible) return@LaunchedEffect
        if (!foreground || host == null || media == null || media.unavailableReason != null) p.fail(mediaError("unsupported")) else p.mount(host, media, node)
    }
    DisposableEffect(p) { onDispose { p.close() } }
    PluginControllerEffect(node, context, p::snapshot, mediaCommand = { method, args, origin ->
        if (!visible) {
            val failure = mediaError("cancelled")
            p.fail(failure)
            throw failure
        }
        p.command(method, args, origin, scope, tracks)
    })
    if (!visible) return
    fun native(method: String, args: JsonElement = JsonNull) {
        val origin = if (method == "play") host?.capture() else null
        scope.launch {
            try { p.command(method, args, origin, scope, tracks) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: PluginApiException) {}
        }
    }

    val picture = node.properties[if (video) "thumbnail" else "artwork"] as? JsonObject
    var bitmap by remember(p, picture) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(p, picture) {
        p.pictureError = null
        p.ready.await()
        try {
            if (picture != null) p.resource(picture, if (video) "thumbnail" else "artwork") {
                bitmap = PluginImageCache().load(it, icon = false) ?: throw mediaError("unsupported")
            } else if (video && source.string("kind") == "file") p.thumbnail { bitmap = it }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { if (picture != null) p.pictureError = reportError(failure) }
        finally { bitmap = null }
    }
    val track = tracks.firstOrNull { it.jsonObject.string("id") == p.subtitleId }?.jsonObject
    var cues by remember(p, track) { mutableStateOf<SubtitleCueList?>(null) }
    LaunchedEffect(p, track) {
        p.subtitleError = null
        if (track == null) return@LaunchedEffect
        p.ready.await()
        try { p.resource(track.getValue("source").jsonObject, track.string("format")) {
            val text = it.decodeToString(throwOnInvalidSequence = true)
            cues = if (track.string("format") == "srt") SrtParser.parse(text) else WebVttParser.parse(text)
        } } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { p.subtitleError = reportError(failure) }
        finally { cues = null }
    }
    val chinese = currentPluginLanguage().startsWith("zh")
    val custom = node.text("controls") == "custom"
    val content: @Composable (Modifier) -> Unit = { bounds ->
        BoxWithConstraints(bounds) {
            val bounded = constraints.hasBoundedHeight
            Column(if (bounded) Modifier.fillMaxSize() else Modifier.fillMaxWidth()) {
                if (video || bitmap != null) {
                    Box((if (bounded) Modifier.weight(1f) else Modifier.aspectRatio(16f / 9f)).fillMaxWidth().background(Color.Black)) {
                        val scale = if (node.text("fit") == "cover") ContentScale.Crop else ContentScale.Fit
                        p.surface?.let { VideoPlayerSurface(it, Modifier.fillMaxSize().onGloballyPositioned { layout ->
                            if (layout.size.width > 0 && layout.size.height > 0) p.surfaceMounted.complete(Unit)
                        }, scale) }
                        if (!video || !p.isPlaying && p.positionMs == 0L) bitmap?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = scale) }
                        cues?.getActiveCues(p.positionMs)?.joinToString("\n") { it.text }?.takeIf { it.isNotEmpty() }?.let {
                            Text(it, Modifier.align(Alignment.BottomCenter).background(Color.Black.copy(alpha = .7f)), color = Color.White)
                        }
                    }
                }
                if (!custom) {
                    Surface(Modifier.fillMaxWidth(), color = PreviewShell, contentColor = PreviewInk) {
                        Column {
                            val player = p.decoder
                            PluginMediaControls(player?.hasMedia == true, chinese, p.expanded,
                                if (video) { { p.expanded = !p.expanded } } else null,
                                p.isPlaying, player?.duration ?: 0.0, player?.sliderPos ?: 0f, player?.userDragging == true,
                                player?.positionText ?: "0:00", player?.durationText ?: "0:00", if (p.muted) 0f else p.volume, p.rate,
                                { native(if (p.isPlaying) "pause" else "play") },
                                { player?.seekStart(it) }, { player?.seekFinished() },
                                { seconds -> native("seekTo", buildJsonObject { put("positionMs", (p.positionMs + seconds * 1000L).coerceAtLeast(0)) }) },
                                { volume ->
                                    native("setMuted", buildJsonObject { put("muted", volume == 0f) })
                                    if (volume > 0f) native("setVolume", buildJsonObject { put("volume", volume) })
                                },
                                { speed -> native("setRate", buildJsonObject { put("rate", speed) }) },
                            )
                            if (p.failed) Text(if (chinese) "媒体无法播放" else "Media unavailable")
                        }
                    }
                }
            }
        }
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    if (p.expanded && !custom) {
        PluginOverlayRegistration(context.overlays, node, true) { p.expanded = false }
        PluginPageLayer(context.overlays) { content(Modifier.fillMaxSize()) }
    } else content(if (p.expanded) Modifier.fillMaxWidth().height(context.overlays.coordinates?.let { with(density) { it.size.height.toDp() } } ?: 420.dp) else modifier)
}
