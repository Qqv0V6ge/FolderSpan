@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.folderspan

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.ComposeViewport
import com.folderspan.di.initKoin
import com.folderspan.notification.LocalNotifier
import com.folderspan.notification.initializeWebNotificationBackend
import com.folderspan.service.browser.download.BrowserDownloadRegistry
import com.folderspan.service.browser.download.BrowserDownloadSupport
import com.folderspan.ui.effects.ExternalFileDropEffect
import com.folderspan.ui.screen.webui.WebUiAttachedOverlay
import com.folderspan.ui.screen.webui.awaitWebUiSession
import com.folderspan.ui.screen.webui.detectWebUiAttachment
import com.folderspan.ui.state.file.FileState
import com.mmk.kmpnotifier.KMPNotifier
import com.mmk.kmpnotifier.local.LocalNotifications
import com.mmk.kmpnotifier.notification.configuration.NotificationPlatformConfiguration
import com.folderspan.utils.installAppLogging
import kotlinx.browser.document
import org.koin.compose.koinInject
import kotlin.js.ExperimentalWasmJsInterop

private var loggingInitialized = false
private var webRuntimeInitialized = false

private fun initLoggingOnce() {
    if (loggingInitialized) return
    installAppLogging()
    loggingInitialized = true
}

@OptIn(ExperimentalWasmJsInterop::class)
private fun installWebGlDebugRendererInfoGuard() {
    js(
        """
        (function () {
          var patch = function (proto) {
            if (!proto || proto.__fmGetParameterPatched) return;
            var originalGetParameter = proto.getParameter;
            if (typeof originalGetParameter !== "function") return;
            proto.getParameter = function (pname) {
              if (pname === 37445 || pname === 37446) {
                var ext = this.getExtension && this.getExtension("WEBGL_debug_renderer_info");
                if (!ext) return null;
              }
              return originalGetParameter.call(this, pname);
            };
            proto.__fmGetParameterPatched = true;
          };
          patch(globalThis.WebGLRenderingContext && globalThis.WebGLRenderingContext.prototype);
          patch(globalThis.WebGL2RenderingContext && globalThis.WebGL2RenderingContext.prototype);
        })();
        """
    )
}

@OptIn(ExperimentalWasmJsInterop::class)
private fun developmentLink(): String? = js("new URL(window.location.href).searchParams.get('pluginDevelopment')")

fun main() {
    initLoggingOnce()
    installWebGlDebugRendererInfoGuard()
    val body = document.body
    if (body != null) {
        body.innerHTML = ""
        ComposeViewport(body) {
            WebApp()
        }
        return
    }
    ComposeViewport {
        WebApp()
    }
}

@Composable
private fun WebApp() {
    val pluginWindow = remember { webPluginWindowTarget() }
    if (pluginWindow != null) {
        WebPluginWindowApp(pluginWindow)
        return
    }
    var targetReady by remember { mutableStateOf(false) }
    var bootstrapReady by remember { mutableStateOf(false) }
    var platformRuntimeReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        detectWebUiAttachment()
        targetReady = true
        awaitWebUiSession()
        initKoin()
        handlePluginDevelopmentLink(developmentLink())
        bootstrapReady = true
    }
    if (!targetReady) return
    if (bootstrapReady) {
        WebPluginMainTab { App(
            overlayContent = {
                if (platformRuntimeReady) {
                    ExternalFileDropEffect(koinInject<FileState>())
                }
            },
            onFirstFrameRendered = {
                initializeWebRuntime()
                platformRuntimeReady = true
            },
        ) }
    }
    WebUiAttachedOverlay()
}

private fun initializeWebRuntime() {
    if (webRuntimeInitialized) return
    webRuntimeInitialized = true
    KMPNotifier.initialize(
        NotificationPlatformConfiguration.Web(askNotificationPermissionOnStart = false),
        LocalNotifications,
    )
    initializeWebNotificationBackend()
    LocalNotifier.initialize(askPermissionOnStart = false)
    BrowserDownloadRegistry.install(BrowserDownloadSupport)
}
