@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.folderspan

import androidx.compose.ui.window.ComposeViewport
import com.folderspan.di.initKoin
import com.folderspan.notification.LocalNotifier
import com.folderspan.notification.initializeWebNotificationBackend
import com.folderspan.service.webrtc.download.WebRtcBrowserDownloadRegistry
import com.folderspan.service.webrtc.download.WebRtcBrowserDownloadSupport
import com.folderspan.ui.effects.ExternalFileDropEffect
import com.folderspan.ui.state.file.FileState
import com.mmk.kmpnotifier.KMPNotifier
import com.mmk.kmpnotifier.local.LocalNotifications
import com.mmk.kmpnotifier.notification.configuration.NotificationPlatformConfiguration
import io.github.aakira.napier.DebugAntilog
import io.github.aakira.napier.Napier
import kotlinx.browser.document
import org.koin.compose.koinInject
import kotlin.js.ExperimentalWasmJsInterop

private var loggingInitialized = false

private fun initLoggingOnce() {
    if (loggingInitialized) return
    Napier.base(DebugAntilog())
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

fun main() {
    initLoggingOnce()
    installWebGlDebugRendererInfoGuard()
    KMPNotifier.initialize(
        NotificationPlatformConfiguration.Web(askNotificationPermissionOnStart = false),
        LocalNotifications,
    )
    initializeWebNotificationBackend()
    LocalNotifier.initialize(askPermissionOnStart = false)
    WebRtcBrowserDownloadRegistry.install(WebRtcBrowserDownloadSupport)
    initKoin()
    val body = document.body
    if (body != null) {
        body.innerHTML = ""
        ComposeViewport(body) {
            App(
                overlayContent = {
                    ExternalFileDropEffect(koinInject<FileState>())
                }
            )
        }
        return
    }
    ComposeViewport {
        App(
            overlayContent = {
                ExternalFileDropEffect(koinInject<FileState>())
            }
        )
    }
}
