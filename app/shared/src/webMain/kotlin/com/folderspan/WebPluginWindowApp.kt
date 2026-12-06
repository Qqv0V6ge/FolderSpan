package com.folderspan

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalWindowInfo
import com.folderspan.di.initKoin
import com.folderspan.service.webui.WebUiAttachment
import com.folderspan.service.webui.WebUiRuntimeAddress
import com.folderspan.ui.screen.webui.WebUiAttachedOverlay
import com.folderspan.ui.screen.webui.detectWebUiAttachment
import com.folderspan.ui.state.main.MainState
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.koin.compose.koinInject
import org.w3c.dom.events.Event
import kotlin.time.Clock
import kotlin.uuid.Uuid

private const val MAIN_WINDOW_NAME = "folderspan-main"
private const val TARGET_STORAGE_KEY = "folderspan.webui.target"
private const val REPLY_TIMEOUT_MS = 250L
private val pluginIdPattern = Regex("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_-]*)+")
private val pageIdPattern = Regex("[A-Za-z0-9_-]{1,64}")
private val projectIdPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

internal expect fun webQueryParameter(name: String): String?
internal expect fun encodeWebComponent(value: String): String
internal expect class WebPluginChannel(name: String, receive: (String) -> Unit) {
    fun send(message: String)
    fun close()
}

fun webPluginWindowTarget(): PluginWindowTarget? {
    if (!webPluginsAvailable || webQueryParameter("pluginWindow") != "1") return null
    val pluginId = webQueryParameter("pluginId")?.takeIf { it.length <= 128 && pluginIdPattern.matches(it) } ?: return null
    val pageId = webQueryParameter("pageId")?.takeIf(pageIdPattern::matches) ?: return null
    val projectId = webQueryParameter("projectId")
    if (projectId != null && !projectIdPattern.matches(projectId)) return null
    return PluginWindowTarget(pluginId, pageId, projectId)
}

internal fun webPluginWindowUrl(target: PluginWindowTarget): String =
    "/?pluginWindow=1&pluginId=${encodeWebComponent(target.pluginId)}&pageId=${encodeWebComponent(target.pageId)}" +
        target.projectId?.let { "&projectId=${encodeWebComponent(it)}" }.orEmpty()

internal fun JsonObject.webPluginString(key: String): String? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

internal object WebPluginTabs {
    private val listeners = mutableSetOf<(JsonObject) -> Unit>()
    private val liveWindows = mutableMapOf<String, MutableMap<String, Long>>()
    private val channel = WebPluginChannel("folderspan-webui-plugin-v1") { raw ->
        val message = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            ?: return@WebPluginChannel
        val key = message.webPluginString("key")
        val tab = message.webPluginString("tab")
        if (key != null && tab != null) {
            when (message.webPluginString("type")) {
                "windowPresent" -> {
                    prunePresence()
                    liveWindows.getOrPut(key, ::mutableMapOf)[tab] = Clock.System.now().toEpochMilliseconds()
                }
                "windowGone" -> {
                    liveWindows[key]?.remove(tab)
                    if (liveWindows[key].isNullOrEmpty()) liveWindows.remove(key)
                }
            }
        }
        listeners.toList().forEach { it(message) }
    }

    fun send(type: String, vararg fields: Pair<String, String>) {
        channel.send(JsonObject((fields.toMap() + ("type" to type)).mapValues { JsonPrimitive(it.value) }).toString())
    }

    private fun prunePresence() {
        val limit = Clock.System.now().toEpochMilliseconds() - 15_000
        liveWindows.values.forEach { tabs -> tabs.values.removeAll { it < limit } }
        liveWindows.entries.removeAll { it.value.isEmpty() }
    }

    fun focusExisting(key: String): Boolean {
        // shortcut: BroadcastChannel cannot reply synchronously; use announced presence and probe
        // on a blocked open. Unconfirmed tabs still leave the explicit click-to-open action available.
        prunePresence()
        send("focusWindow", "key" to key)
        return !liveWindows[key].isNullOrEmpty()
    }

    fun listen(listener: (JsonObject) -> Unit): () -> Unit {
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    suspend fun request(
        type: String,
        replyType: String,
        vararg fields: Pair<String, String>,
        accept: (JsonObject) -> Boolean = { true },
    ): JsonObject? {
        val requestId = Uuid.random().toString()
        val reply = CompletableDeferred<JsonObject>()
        val unsubscribe = listen {
            if (it.webPluginString("type") == replyType && it.webPluginString("requestId") == requestId && accept(it)) {
                reply.complete(it)
            }
        }
        return try {
            send(type, "requestId" to requestId, *fields)
            withTimeoutOrNull(REPLY_TIMEOUT_MS) { reply.await() }
        } finally {
            unsubscribe()
        }
    }
}

private fun recoveryRoute(value: String?): PluginMainRecoveryRoute? =
    PluginMainRecoveryRoute.entries.firstOrNull { it.name == value }

private fun currentMainSession(): String? = WebUiAttachment.target?.origin
    ?.takeIf { WebUiAttachment.hasSession && WebUiAttachment.connected }

private suspend fun findMainSession(origin: String? = null): String? {
    val fields = origin?.let { arrayOf("targetOrigin" to it) } ?: emptyArray()
    return WebPluginTabs.request("hello", "sessionGrant", *fields) { message ->
        val candidate = message.webPluginString("targetOrigin") ?: return@request false
        candidate.length <= 512 && (origin == null || origin == candidate) &&
            runCatching {
                WebUiRuntimeAddress.parse(candidate, securePage = window.location.protocol == "https:").origin == candidate
            }.getOrDefault(false)
    }?.webPluginString("targetOrigin")
}

@Composable
fun WebPluginMainTab(content: @Composable () -> Unit) {
    val hasSession = WebUiAttachment.hasSession
    if (!webPluginsAvailable) {
        if (hasSession) content()
        return
    }
    val scope = rememberCoroutineScope()
    var coordinationReady by remember { mutableStateOf(false) }
    LaunchedEffect(hasSession) {
        if (hasSession && !coordinationReady) {
            configureWebPluginDevelopment(scope, null)
            coordinationReady = true
        }
    }
    val mainState = koinInject<MainState>()
    var recovery by remember { mutableStateOf(recoveryRoute(webQueryParameter("pluginRecovery"))) }
    LaunchedEffect(hasSession, recovery) {
        if (hasSession) recovery?.let {
            navigateMainAppForPluginRecovery(mainState, it)
            recovery = null
        }
    }

    DisposableEffect(Unit) {
        window.name = MAIN_WINDOW_NAME
        val tab = Uuid.random().toString()
        var active = true
        val unsubscribe = WebPluginTabs.listen { message ->
            if (!active) return@listen
            when (message.webPluginString("type")) {
                "hello" -> currentMainSession()?.let { origin ->
                    val requestId = message.webPluginString("requestId") ?: return@listen
                    val requestedOrigin = message.webPluginString("targetOrigin")
                    if (requestedOrigin == null || requestedOrigin == origin) {
                        WebPluginTabs.send("sessionGrant", "requestId" to requestId, "targetOrigin" to origin)
                    }
                }
                "findMain" -> message.webPluginString("requestId")?.let {
                    WebPluginTabs.send("mainPresent", "requestId" to it, "tab" to tab)
                }
                "mainRecovery" -> if (message.webPluginString("tab") == tab) {
                    recoveryRoute(message.webPluginString("route"))?.let { route ->
                        window.focus()
                        recovery = route
                    }
                }
            }
        }
        WebPluginTabs.send("discoverWindows")
        val retiring: (Event) -> Unit = {
            if (active) {
                active = false
                currentMainSession()?.let { WebPluginTabs.send("mainRetired", "targetOrigin" to it) }
            }
        }
        val restore: (Event) -> Unit = { active = true }
        window.addEventListener("pagehide", retiring)
        window.addEventListener("pageshow", restore)
        onDispose {
            window.removeEventListener("pagehide", retiring)
            window.removeEventListener("pageshow", restore)
            retiring(Event("pagehide"))
            unsubscribe()
        }
    }

    LaunchedEffect(Unit) {
        var previousOrigin: String? = null
        snapshotFlow { currentMainSession() }.collect { origin ->
            val previous = previousOrigin
            previousOrigin = origin
            if (previous != null && previous != origin && findMainSession(previous) == null && currentMainSession() != previous) {
                WebPluginTabs.send("sessionLocked", "targetOrigin" to previous)
            }
        }
    }
    if (hasSession && coordinationReady) {
        WebPluginStorageEffect()
        content()
    }
}

private fun closeWebPluginWindow(scope: CoroutineScope) {
    window.close()
    scope.launch {
        delay(150)
        if (!window.closed) window.location.replace("/")
    }
}

@Composable
fun WebPluginWindowApp(target: PluginWindowTarget) {
    val scope = rememberCoroutineScope()
    var ready by remember { mutableStateOf(false) }
    var coordinationReady by remember { mutableStateOf(false) }
    var delegatedOrigin by remember { mutableStateOf<String?>(null) }
    var revoking by remember { mutableStateOf(false) }

    LaunchedEffect(target) {
        val selected = runCatching { window.sessionStorage.getItem(TARGET_STORAGE_KEY) }.getOrNull()
        findMainSession(selected)?.let { origin ->
            val saved = runCatching { window.sessionStorage.setItem(TARGET_STORAGE_KEY, origin) }.isSuccess
            if (saved) delegatedOrigin = origin
        }
        detectWebUiAttachment()
        initKoin()
        ready = true
    }

    DisposableEffect(target) {
        val key = target.containerKey
        val tab = Uuid.random().toString()
        fun announce() = WebPluginTabs.send("windowPresent", "key" to key, "tab" to tab)
        var leaving = false
        val unsubscribe = WebPluginTabs.listen { message ->
            if (leaving) return@listen
            val addressed = message.webPluginString("key") == key
            when (message.webPluginString("type")) {
                "discoverWindows" -> announce()
                "focusWindow" -> if (addressed) { announce(); window.focus() }
                "closeWindow" -> if (addressed) closeWebPluginWindow(scope)
                "closeProject" -> if (target.projectId != null && target.projectId == message.webPluginString("projectId")) {
                    closeWebPluginWindow(scope)
                }
                "sessionLocked", "mainRetired" -> {
                    val origin = delegatedOrigin
                    if (origin != null && origin == message.webPluginString("targetOrigin")) scope.launch {
                        if (findMainSession(origin) == null && delegatedOrigin == origin) {
                            delegatedOrigin = null
                            revoking = true
                            // A coordinator is terminal after shutdown. Reload only this tab so a
                            // new local login can create a fresh coordinator without a server logout.
                            try { shutdownPluginProcessRuntime() }
                            finally { window.location.reload() }
                        }
                    }
                }
            }
        }
        announce()
        val heartbeat = scope.launch {
            while (true) { delay(4_000); if (!leaving) announce() }
        }
        val retire: (Event) -> Unit = {
            if (!leaving) {
                leaving = true
                WebPluginTabs.send("windowGone", "key" to key, "tab" to tab)
                if (ready) scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    try { shutdownPluginProcessRuntime() } finally { closeWebPluginDevelopment() }
                }
            }
        }
        val restore: (Event) -> Unit = { if (leaving) window.location.reload() }
        window.addEventListener("pagehide", retire)
        window.addEventListener("beforeunload", retire)
        window.addEventListener("pageshow", restore)
        onDispose {
            retire(Event("pagehide"))
            heartbeat.cancel()
            unsubscribe()
            window.removeEventListener("pagehide", retire)
            window.removeEventListener("beforeunload", retire)
            window.removeEventListener("pageshow", restore)
        }
    }

    if (!ready) return
    if (!revoking && (delegatedOrigin != null || WebUiAttachment.hasSession && WebUiAttachment.connected)) {
        LaunchedEffect(target) {
            configureWebPluginDevelopment(scope, target)
            ensurePluginProcessRuntimeStarted()
            coordinationReady = true
        }
        if (coordinationReady) {
            WebPluginStorageEffect()
            PluginStandaloneWindowContent(
                target = target,
                hostId = "web:${target.containerKey}",
                isWindowFocused = LocalWindowInfo.current.isWindowFocused,
                onCloseContainer = { closeWebPluginWindow(scope) },
                onOpenMainRecovery = { route ->
                    scope.launch {
                        val tab = WebPluginTabs.request("findMain", "mainPresent")?.webPluginString("tab")
                        if (tab != null) {
                            WebPluginTabs.send("mainRecovery", "tab" to tab, "route" to route.name)
                        } else {
                            window.open("/?pluginRecovery=${route.name}", MAIN_WINDOW_NAME)?.focus()
                        }
                    }
                },
                onMetadataChanged = { title, name, _ -> document.title = "$title · $name" },
            )
        }
    }
    // A delegated tab has no token or WebSocket, so it must never mount the logout-owning overlay.
    if (delegatedOrigin == null) WebUiAttachedOverlay()
}
