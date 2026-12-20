package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.folderspan.FolderSpanAppTheme
import com.folderspan.PluginMainRecoveryRoute
import com.folderspan.PluginWindowTarget
import com.folderspan.ensurePluginProcessRuntimeStarted
import com.folderspan.plugin.*
import com.folderspan.proPluginAuthorizationGeneration
import com.folderspan.plugin.graphics.host.GraphicsHostEnvironment
import com.folderspan.service.mcp.file.FileEndpointErrorCode
import com.folderspan.service.mcp.file.FileEndpointException
import com.folderspan.ui.components.pagestate.*
import com.folderspan.ui.components.error.ErrorBase
import com.folderspan.ui.components.crash.CrashBoundary
import com.folderspan.ui.components.image.ImagePreviewHost
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import org.koin.compose.getKoin
import org.koin.compose.koinInject
import strings.AppStrings

@Composable
internal fun PluginStandaloneShell(
    target: PluginWindowTarget,
    hostId: String,
    isWindowFocused: Boolean,
    onCloseContainer: () -> Unit,
    onOpenMainRecovery: (PluginMainRecoveryRoute) -> Unit,
    onMetadataChanged: (String, String, ByteArray?) -> Unit,
) = key(target, hostId) {
    val koin = getKoin()
    val coordinator = koinInject<PluginProcessRuntimeCoordinator>()
    val accepted by SettingsUtils.welcomeAgreementAccepted.collectAsState()
    val runtimeState by coordinator.state.collectAsState()
    LaunchedEffect(koin) { ensurePluginProcessRuntimeStarted(koin) }
    PluginProcessWindowEffect()

    // The plugin receives localeChanged. Disposing this composition would send pageClose.
    FolderSpanAppTheme(recreateOnLanguageChange = false) {
        CrashBoundary {
            ImagePreviewHost {
                if (accepted && runtimeState == PluginProcessRuntimeState.Ready) {
                    PluginConsentHost(hostId, target, isWindowFocused)
                    PluginFilePickerHost(hostId, target, isWindowFocused)
                    PluginStandalonePage(target, hostId, onCloseContainer, onOpenMainRecovery, onMetadataChanged)
                } else {
                    val title = AppStrings.plugin_title
                    PluginWindowMetadata(title, title, null, onMetadataChanged)
                    PluginStandaloneFrame(title, false, onCloseContainer) {
                        when {
                            !accepted -> {
                                val chinese = currentPluginLanguage().startsWith("zh")
                                Column(
                                    Modifier.align(Alignment.Center).padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(if (chinese) "同意软件用户协议和隐私政策后才能运行插件。"
                                        else "Accept the software user agreement and privacy policy to run plugins.")
                                    Button({ onOpenMainRecovery(PluginMainRecoveryRoute.WelcomeAgreement) }) {
                                        Text(if (chinese) "打开主界面确认协议" else "Open the main app to review the agreement")
                                    }
                                    TextButton(onCloseContainer) { Text(AppStrings.ui_close) }
                                }
                            }
                            runtimeState == PluginProcessRuntimeState.Unavailable -> ErrorBase(
                                text = AppStrings.plugin_unavailable,
                                actionLabel = AppStrings.plugin_title,
                                onAction = { onOpenMainRecovery(PluginMainRecoveryRoute.ManagePlugins) },
                            )
                            else ->
                                PageStateLayout(PageViewState.Loading, Modifier.fillMaxSize()) {}
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PluginStandaloneFrame(
    title: String,
    showContent: Boolean,
    onClose: () -> Unit,
    routeIds: List<String> = listOf("0"),
    onBack: () -> Unit = onClose,
    onRetry: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val eventState = rememberNavigationEventState(
        currentInfo = PluginNavigationEventInfo(routeIds.last()),
        backInfo = routeIds.dropLast(1).asReversed().map(::PluginNavigationEventInfo),
    )
    NavigationBackHandler(state = eventState, isBackEnabled = true, onBackCompleted = onBack)

    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().onPreviewKeyEvent {
                if (it.key == Key.Escape && it.type == KeyEventType.KeyUp) {
                    onBack()
                    true
                } else false
            }.focusRequester(focus).focusable(),
        ) {
            if (!showContent) {
                TopAppBar(
                    title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = { IconButton(onClose) { Icon(Icons.Default.Close, AppStrings.ui_close) } },
                    actions = { onRetry?.let { IconButton(it) { Icon(Icons.Default.Refresh, AppStrings.plugin_reload) } } },
                )
            }
            Box(Modifier.fillMaxWidth().weight(1f), content = content)
        }
    }
}

private data class WindowMetadata(val title: String, val pluginName: String, val icon: ByteArray?)

@Composable
private fun PluginWindowMetadata(
    title: String,
    pluginName: String,
    icon: ByteArray?,
    onMetadataChanged: (String, String, ByteArray?) -> Unit,
) {
    val previous = remember { arrayOfNulls<WindowMetadata>(1) }
    SideEffect {
        val last = previous[0]
        if (last?.title != title || last.pluginName != pluginName || !last.icon.contentEquals(icon)) {
            previous[0] = WindowMetadata(title, pluginName, icon)
            onMetadataChanged(title, pluginName, icon)
        }
    }
}

// UI-thread only. Storage verification can outlast several drag samples.
internal class PluginUiEventQueue {
    private class Pending(var event: PluginNodeEvent)
    private val sending = Mutex()
    private var tail: Pending? = null

    suspend fun dispatch(event: PluginNodeEvent, send: suspend (PluginNodeEvent) -> Unit) {
        val last = tail
        if (event.isSliderChange && last != null && last.event.nodeKey == event.nodeKey &&
            last.event.generation == event.generation) {
            last.event = event
            return
        }
        val pending = if (event.isSliderChange) Pending(event) else null
        tail = pending
        sending.withLock {
            if (tail === pending) tail = null
            send(pending?.event ?: event)
        }
    }

    suspend fun back(send: suspend () -> Unit) {
        tail = null
        sending.withLock { send() }
    }
}

@Composable
private fun PluginStandalonePage(
    target: PluginWindowTarget,
    hostId: String,
    onCloseContainer: () -> Unit,
    onOpenMainRecovery: (PluginMainRecoveryRoute) -> Unit,
    onMetadataChanged: (String, String, ByteArray?) -> Unit,
) {
    val (id, page, projectId) = target
    val language = currentPluginLanguage()
    val development = koinInject<PluginDevelopmentManager>()
    val developmentEnabled by development.enabled.collectAsState()
    val developmentProjects by development.projects.collectAsState()
    val environment = projectId?.let { if (developmentEnabled && it in developmentProjects) development.environment(it) else null }
    val highlight = if (environment != null) {
        val selection by environment.developmentHighlight.collectAsState()
        selection?.takeIf { it == environment.developmentHighlight.value && it["pluginId"] == JsonPrimitive(id) && it["pageId"] == JsonPrimitive(page) }
    } else null
    val repository = environment?.repository ?: koinInject<PluginRepository>()
    val manager = environment?.runtime ?: koinInject<PluginRuntimeManager>()
    val picker = koinInject<PluginFilePickerController>()
    val authorizationGeneration = proPluginAuthorizationGeneration()
    val fontResolver = LocalFontFamilyResolver.current
    val currentFontResolver by rememberUpdatedState(fontResolver)
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val platformOwner = capturePluginGraphicsPlatformOwner()
    val currentGraphicsEnvironment by rememberUpdatedState(GraphicsHostEnvironment(density.density, density.fontScale,
        direction, currentPluginGraphicsTheme(), platformOwner))
    if (projectId == null || environment != null) {
        DisposableEffect(manager, id, page) {
            val attachment = manager.attachGraphicsPageEnvironment(id, page,
                { currentGraphicsEnvironment }, { currentFontResolver })
            onDispose { attachment.close() }
        }
    }
    val plugins by repository.plugins.collectAsState()
    val states by manager.states.collectAsState()
    val trees by manager.trees.collectAsState()
    val unavailable by manager.unavailableReason.collectAsState()
    val installed = if (projectId == null || environment != null) plugins[id] else null
    val pageAuthorizationGeneration = authorizationGeneration.takeIf { installed?.onlineArtifact != null }
    val images = installed?.images.orEmpty()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val pluginViewStates = remember(id, page, pageAuthorizationGeneration) { mutableMapOf<String, PluginViewState>() }
    val events = remember(manager, id, page, pageAuthorizationGeneration) { PluginUiEventQueue() }
    val eventSequence = remember(id, page, pageAuthorizationGeneration) { longArrayOf(0L) }
    var context by remember { mutableStateOf<JsonObject?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var pageOpened by remember(manager, id, page) { mutableStateOf(false) }
    var awaitingFirstFrame by remember(manager, id, page) { mutableStateOf(true) }
    var failure by remember { mutableStateOf<String?>(null) }
    var authorizationFailure by remember(manager, id, page) { mutableStateOf<PluginLicenseFailure?>(null) }
    var failureGeneration by remember(manager, id, page) { mutableStateOf<Long?>(null) }
    val declaredPage = installed?.manifest?.contributes?.toolboxPages?.firstOrNull { it.id == page }
    suspend fun send(event: JsonObject) { if (environment != null) environment.send(id, event) else manager.send(id, event) }
    val closeContainer by rememberUpdatedState(onCloseContainer)
    LaunchedEffect(manager, id, page) {
        manager.pageExits.collect { event ->
            if (event.pluginId == id && event.pageId == page && event.generation == manager.states.value[id]?.generation) {
                closeContainer()
            }
        }
    }
    LaunchedEffect(manager, id, page, installed?.enabled, declaredPage != null,
        if (projectId == null) installed?.manifest?.version else null, reload, unavailable) {
        failure = null
        authorizationFailure = null
        failureGeneration = null
        pageOpened = false
        awaitingFirstFrame = true
        if (installed?.enabled != true || declaredPage == null || unavailable != null) return@LaunchedEffect
        try {
            send(buildJsonObject { put("type", "pageOpen"); put("pageId", page) })
            pageOpened = true
            withTimeoutOrNull(10_000) { manager.trees.first { it[id]?.get(page) != null } }
            awaitingFirstFrame = false
            awaitCancellation()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: PluginAuthorizationException) { failureGeneration = authorizationGeneration; authorizationFailure = error.reason }
        catch (error: Exception) { failure = pluginHostFailureMessage(error) }
        finally { withContext(NonCancellable) {
            if (environment != null) runCatching { environment.send(id, buildJsonObject { put("type", "pageClose"); put("pageId", page) }) }
            else manager.closePage(id, page)
        } }
    }
    LaunchedEffect(manager) { manager.toasts.collect { if (it.pluginId == id && !it.global) snackbar.showSnackbar(it.message) } }
    LaunchedEffect(manager, id, page, pageOpened, context, states[id]?.phase, authorizationGeneration) {
        if (pageOpened && installed?.enabled == true && states[id]?.forAuthorizationGeneration(authorizationGeneration)?.phase == "running") context?.let {
            try { send(buildJsonObject { put("type", "pageContext"); put("pageId", page); put("context", it) }) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: PluginAuthorizationException) { failureGeneration = authorizationGeneration; authorizationFailure = error.reason }
            catch (error: Exception) { failure = pluginHostFailureMessage(error) }
        }
    }
    val tree = trees[id]?.get(page)
    val runtime = states[id]?.forAuthorizationGeneration(authorizationGeneration).takeIf { pageOpened || it?.authorizationFailure != null }
    val licenseFailure = pluginLicenseFailureForGeneration(authorizationFailure, failureGeneration, authorizationGeneration) ?: runtime?.authorizationFailure
    val viewState = pluginPageViewState(installed?.enabled == true && declaredPage != null,
        unavailable, failure, runtime, awaitingFirstFrame, tree != null, licenseFailure)
    val navigation = tree?.navigation
    val routeIds = navigation?.routes ?: listOf("0")
    val routeId = routeIds.last()
    val pluginOverlays = remember(routeId, pageAuthorizationGeneration) { PluginOverlayHost() }
    val pluginViewState = pluginViewStates.getOrPut(routeId) { PluginViewState() }
    pluginViewState.sequence = maxOf(pluginViewState.sequence, eventSequence[0])
    SideEffect { pluginViewStates.keys.retainAll(routeIds.toSet()) }
    val back: () -> Unit = {
        if (viewState == PageViewState.Content && pluginOverlays.dismissTop()) Unit
        else if (routeIds.size == 1) onCloseContainer()
        else scope.launch {
            try {
                events.back {
                    send(buildJsonObject {
                        put("type", "pageBack"); put("pageId", page); put("routeId", routeId); put("generation", tree?.generation)
                    })
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                snackbar.showSnackbar(pluginHostFailureMessage(error))
            }
        }
    }
    fun requestReload() {
        scope.launch {
            try {
                if (projectId != null) development.reload(projectId) else { manager.stop(id); reload++ }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: PluginAuthorizationException) { failureGeneration = authorizationGeneration; authorizationFailure = error.reason }
            catch (error: Exception) { snackbar.showSnackbar(pluginHostFailureMessage(error)) }
        }
    }
    val visiblePage = installed?.manifest?.contributes?.toolboxPages?.firstOrNull { it.id == (navigation?.pageId ?: page) }
    val title = (visiblePage ?: declaredPage)?.let { installed?.i18n?.pageTitle(it, language) } ?: AppStrings.plugin_title
    val pluginName = installed?.let { it.i18n.name(it.manifest, language) } ?: AppStrings.plugin_title
    val icon = sequenceOf(visiblePage?.icon, installed?.manifest?.icon)
        .mapNotNull { pluginIconAssetPath(it)?.takeIf { path -> path.endsWith(".png", ignoreCase = true) } }
        .firstNotNullOfOrNull(images::get)
    PluginWindowMetadata(title, pluginName, icon, onMetadataChanged)
    PluginStandaloneFrame(
        title, viewState == PageViewState.Content, onCloseContainer, routeIds, back,
        onRetry = if (viewState == PageViewState.Loading) ::requestReload else null,
    ) {
        val foreground = pluginWindowForeground()
        val mediaHost = remember(manager, picker, hostId, id, page, routeId, tree?.generation, pageAuthorizationGeneration, foreground) {
            PluginWidgetMediaHost(manager, picker, hostId, id, page, routeId, tree?.generation ?: -1, foreground)
        }
        CompositionLocalProvider(LocalWidgetMediaHost provides mediaHost) {
        PluginPageContent(
            title = title,
            language = language,
            state = viewState, tree = tree, images = images, snackbar = snackbar,
            onBack = back, onReload = ::requestReload,
            viewState = pluginViewState,
            authorizationFailure = licenseFailure,
            pluginName = pluginName,
            onAuthorizationRecovery = if (com.folderspan.PRO_AVAILABLE) { { recovery ->
                when (recovery) {
                    PluginAuthorizationRecovery.SignIn -> onOpenMainRecovery(PluginMainRecoveryRoute.SignIn)
                    PluginAuthorizationRecovery.Marketplace -> onOpenMainRecovery(PluginMainRecoveryRoute.Marketplace)
                    PluginAuthorizationRecovery.Orders -> onOpenMainRecovery(PluginMainRecoveryRoute.Orders)
                    PluginAuthorizationRecovery.Retry -> requestReload()
                }
            } } else null,
            overlays = pluginOverlays,
            highlight = highlight,
            inspection = environment?.let { PluginPageInspection(it, id, page) },
            onContext = { context = it },
            onEvent = { event ->
                val previewOrigin = if (event.eventName == "onClick" && event.generation == tree?.generation &&
                    event.sequence > eventSequence[0]) picker.videoPreview.capture(hostId) else null
                eventSequence[0] = maxOf(eventSequence[0], event.sequence)
                scope.launch {
                    try {
                        events.dispatch(event) { next ->
                            val eventMessage = buildJsonObject {
                                put("type", "uiEvent"); put("pageId", page); put("handlerId", next.handlerId); put("value", next.value)
                                put("nodeKey", next.nodeKey); put("eventName", next.eventName); put("generation", next.generation); put("sequence", next.sequence)
                            }
                            if (environment != null) environment.sendUserEvent(id, eventMessage, previewOrigin)
                            else manager.sendUserEvent(id, eventMessage, previewOrigin)
                        }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: PluginAuthorizationException) { failureGeneration = authorizationGeneration; authorizationFailure = error.reason }
                    catch (error: Exception) { snackbar.showSnackbar(pluginHostFailureMessage(error)) }
                }
            },
        )
        }
    }
}

internal fun pluginHostFailureMessage(error: Throwable): String = when (error) {
    is PluginAuthorizationException -> pluginAuthorizationMessage(error.reason).title
    is PluginStorageException -> AppStrings.plugin_runtime_storage_failed
    is PluginUnavailableException -> AppStrings.plugin_unavailable
    is FileEndpointException -> when (error.code) {
        FileEndpointErrorCode.PermissionDenied -> AppStrings.plugin_picker_folder_reauthorize
        else -> AppStrings.ui_operation_failed
    }
    else -> error.message?.takeIf { it.isNotBlank() } ?: AppStrings.ui_operation_failed
}

internal fun pluginPageViewState(enabled: Boolean, unavailable: String?, failure: String?,
    runtime: PluginRunState?, awaitingFirstFrame: Boolean, hasTree: Boolean,
    authorizationFailure: PluginLicenseFailure? = runtime?.authorizationFailure): PageViewState {
    authorizationFailure?.let {
        return PageViewState.Error(PageErrorState(PageErrorType.Authority, pluginAuthorizationMessage(it).title))
    }
    if (!enabled) return PageViewState.Empty(AppStrings.plugin_disabled)
    val error = when {
        unavailable != null -> PageErrorState(PageErrorType.General, AppStrings.plugin_unavailable)
        failure != null || runtime?.phase == "crashed" || runtime?.phase == "stopped" && !hasTree ->
            PageErrorState(PageErrorType.General, failure ?: AppStrings.plugin_runtime_execution_failed)
        else -> null
    }
    return resolvePageViewState(
        isLoading = error == null && !hasTree && (awaitingFirstFrame || runtime?.phase == null || runtime.phase == "starting"),
        errorState = error, isEmpty = !hasTree, emptyMessage = AppStrings.plugin_no_content,
    )
}

private data class PluginNavigationEventInfo(val routeId: String) : NavigationEventInfo()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PluginPageContent(
    title: String,
    state: PageViewState,
    tree: PluginUiNode?,
    images: Map<String, ByteArray>,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onReload: () -> Unit,
    onEvent: (PluginNodeEvent) -> Unit,
    modifier: Modifier = Modifier,
    viewState: PluginViewState = remember { PluginViewState() },
    overlays: PluginOverlayHost = remember { PluginOverlayHost() },
    onContext: (JsonObject) -> Unit = {},
    language: String = "en",
    highlight: JsonObject? = null,
    authorizationFailure: PluginLicenseFailure? = null,
    onAuthorizationRecovery: ((PluginAuthorizationRecovery) -> Unit)? = null,
    pluginName: String = title,
    inspection: PluginPageInspection? = null,
    contentWindowInsets: WindowInsets = WindowInsets.safeDrawing,
) {
    // Scaffold handles its own insets. Bare widgets must stay clear of the system bars.
    val viewport = if (tree == null || tree.type == "Scaffold") modifier else modifier.windowInsetsPadding(contentWindowInsets)
    BoxWithConstraints(viewport.fillMaxSize().onPreviewKeyEvent { event ->
        if (event.key == Key.Escape && event.type == KeyEventType.KeyUp) { onBack(); true } else false
    }) {
        val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
        LaunchedEffect(maxWidth, maxHeight, dark, language) {
            onContext(buildJsonObject { put("width", maxWidth.value); put("height", maxHeight.value); put("dark", dark); put("language", language) })
        }
        PageStateLayout(state, Modifier.fillMaxSize(), onRetry = onReload,
            error = {
                if (authorizationFailure != null) PluginAuthorizationFeedback(authorizationFailure,
                    Modifier.verticalScroll(rememberScrollState()), onAuthorizationRecovery, pluginName)
                else ErrorBase(text = it.message ?: AppStrings.ui_operation_failed, actionLabel = AppStrings.plugin_reload, onAction = onReload)
            }) {
            tree?.let { PluginUiRenderer(it, images, onEvent, Modifier.fillMaxSize(), viewState, overlays, highlight, inspection) }
        }
        SnackbarHost(snackbar, Modifier.align(androidx.compose.ui.Alignment.BottomCenter))
    }
}

@Preview(widthDp = 360, heightDp = 800)
@Preview(widthDp = 640, heightDp = 360)
@Preview(widthDp = 720, heightDp = 900)
@Preview(widthDp = 1024, heightDp = 768)
@Preview(widthDp = 1366, heightDp = 900)
@Preview(widthDp = 1600, heightDp = 900)
@Composable
private fun PluginPagePreview() {
    MaterialTheme {
        PluginPageContent("Plugin", PageViewState.Empty(AppStrings.plugin_no_content), null, emptyMap(),
            remember { SnackbarHostState() }, {}, {}, {})
    }
}
