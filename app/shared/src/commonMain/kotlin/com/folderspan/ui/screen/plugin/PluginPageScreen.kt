package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.tooling.preview.Preview
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.folderspan.plugin.*
import com.folderspan.plugin.graphics.host.GraphicsHostEnvironment
import com.folderspan.ui.components.pagestate.*
import com.folderspan.ui.components.error.ErrorBase
import com.folderspan.ui.navigation.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import org.koin.compose.koinInject
import strings.AppStrings

internal fun AppNavigator.openPluginPage(id: String, page: String, projectId: String? = null) {
    val screen = PluginPageScreen(id, page, projectId)
    if (routes.any { it.matchesScreen(screen) }) {
        while (currentRoute?.matchesScreen(screen) != true && canPop) pop()
    } else push(screen)
}

internal class PluginPageScreen(private val id: String, private val page: String, private val projectId: String? = null) : AppScreenRoute {
    override val routeKey = "Plugin:${projectId?.let { "development/$it/" }.orEmpty()}$id/$page"

    @Composable
    override fun Content() {
        val language = currentPluginLanguage()
        val development = koinInject<PluginDevelopmentManager>()
        val developmentEnabled by development.enabled.collectAsState()
        val developmentProjects by development.projects.collectAsState()
        val environment = projectId?.let { if (developmentEnabled && it in developmentProjects) development.environment(it) else null }
        val highlight = if (environment != null && projectId != null) {
            val selection by environment.developmentHighlight.collectAsState()
            selection?.takeIf { it == environment.developmentHighlight.value && it["pluginId"] == JsonPrimitive(id) && it["pageId"] == JsonPrimitive(page) }
        } else null
        val repository = environment?.repository ?: koinInject<PluginRepository>()
        val manager = environment?.runtime ?: koinInject<PluginRuntimeManager>()
        val authorizationGeneration = com.folderspan.proPluginAuthorizationGeneration()
        val fontResolver = LocalFontFamilyResolver.current
        val currentFontResolver by rememberUpdatedState(fontResolver)
        val density = LocalDensity.current
        val direction = LocalLayoutDirection.current
        val platformOwner = capturePluginGraphicsPlatformOwner()
        val currentGraphicsEnvironment by rememberUpdatedState(GraphicsHostEnvironment(density.density, density.fontScale,
            direction, currentPluginGraphicsTheme(), platformOwner))
        DisposableEffect(manager, id, page) {
            val attachment = manager.attachGraphicsPageEnvironment(id, page,
                { currentGraphicsEnvironment }, { currentFontResolver })
            onDispose { attachment.close() }
        }
        val navigator = LocalAppNavigator.currentOrThrow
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
        LaunchedEffect(declaredPage, projectId, installed?.manifest) {
            if (projectId != null && installed != null && declaredPage == null) {
                navigator.pop()
                installed.manifest.contributes.visibleToolboxPages.firstOrNull()?.let { navigator.openPluginPage(id, it.id, projectId) }
            }
        }
        LaunchedEffect(manager, id, page, installed?.enabled, if (projectId == null) installed?.manifest?.version else null, reload, unavailable) {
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
            catch (error: Exception) { failure = error.message ?: AppStrings.ui_operation_failed }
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
                catch (error: Exception) { failure = error.message ?: AppStrings.ui_operation_failed }
            }
        }
        LaunchedEffect(manager, id, page) { manager.pageExits.collect { event ->
            if (event.pluginId == id && event.pageId == page && event.generation == trees[id]?.get(page)?.generation) navigator.pop()
        } }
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
            if (viewState != PageViewState.Content) navigator.pop()
            else if (pluginOverlays.dismissTop()) Unit
            else if (routeIds.size == 1) navigator.pop()
            else scope.launch {
                runCatching { send(buildJsonObject {
                    put("type", "pageBack"); put("pageId", page); put("routeId", routeId); put("generation", tree?.generation)
                }) }.onFailure { snackbar.showSnackbar(it.message.orEmpty()) }
            }
        }
        val navigationState = rememberNavigationEventState(
            currentInfo = PluginNavigationEventInfo(routeId),
            backInfo = routeIds.dropLast(1).asReversed().map(::PluginNavigationEventInfo),
        )
        NavigationBackHandler(state = navigationState, isBackEnabled = true, onBackCompleted = back)
        fun requestReload() {
            scope.launch {
                try {
                    if (projectId != null) development.reload(projectId) else { manager.stop(id); reload++ }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: PluginAuthorizationException) { failureGeneration = authorizationGeneration; authorizationFailure = error.reason }
                catch (error: Exception) { snackbar.showSnackbar(error.message ?: AppStrings.ui_operation_failed) }
            }
        }
        val visiblePage = installed?.manifest?.contributes?.toolboxPages?.firstOrNull { it.id == (navigation?.pageId ?: page) }
        PluginPageContent(
            title = visiblePage?.let { installed?.i18n?.pageTitle(it, language) } ?: id,
            language = language,
            state = viewState, tree = tree, images = images, snackbar = snackbar,
            onBack = back, onReload = ::requestReload,
            viewState = pluginViewState,
            authorizationFailure = licenseFailure,
            pluginName = installed?.let { it.i18n.name(it.manifest, language) } ?: AppStrings.plugin_title,
            onAuthorizationRecovery = if (com.folderspan.PRO_AVAILABLE) { { recovery ->
                when (recovery) {
                    PluginAuthorizationRecovery.SignIn -> com.folderspan.proPluginSignInScreen()?.let(navigator::push)
                    PluginAuthorizationRecovery.Marketplace -> com.folderspan.proMarketplaceScreen()?.let(navigator::push)
                    PluginAuthorizationRecovery.Orders -> com.folderspan.proPluginOrdersScreen()?.let(navigator::push)
                    PluginAuthorizationRecovery.Retry -> requestReload()
                }
            } } else null,
            overlays = pluginOverlays,
            highlight = highlight,
            inspection = environment?.let { PluginPageInspection(it, id, page) },
            onContext = { context = it },
            onEvent = { event ->
                eventSequence[0] = event.sequence
                scope.launch {
                    try {
                        val eventMessage = buildJsonObject {
                            put("type", "uiEvent"); put("pageId", page); put("handlerId", event.handlerId); put("value", event.value)
                            put("nodeKey", event.nodeKey); put("eventName", event.eventName); put("generation", event.generation); put("sequence", event.sequence)
                        }
                        if (environment != null) environment.sendUserEvent(id, eventMessage) else manager.sendUserEvent(id, eventMessage)
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: PluginAuthorizationException) { failureGeneration = authorizationGeneration; authorizationFailure = error.reason }
                    catch (error: Exception) { snackbar.showSnackbar(error.message.orEmpty()) }
                }
            },
        )
    }
}

internal fun pluginPageViewState(enabled: Boolean, unavailable: String?, failure: String?,
    runtime: PluginRunState?, awaitingFirstFrame: Boolean, hasTree: Boolean,
    authorizationFailure: PluginLicenseFailure? = runtime?.authorizationFailure): PageViewState {
    authorizationFailure?.let {
        return PageViewState.Error(PageErrorState(PageErrorType.Authority, pluginAuthorizationMessage(it).title))
    }
    if (!enabled) return PageViewState.Empty(AppStrings.plugin_disabled)
    val error = when {
        unavailable != null -> PageErrorState(PageErrorType.General, AppStrings.plugin_unavailable + ": " + unavailable)
        failure != null || runtime?.phase == "crashed" || runtime?.phase == "stopped" && !hasTree ->
            PageErrorState(PageErrorType.General, failure ?: runtime?.message)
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
) {
    BoxWithConstraints(modifier.fillMaxSize().onPreviewKeyEvent { event ->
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
