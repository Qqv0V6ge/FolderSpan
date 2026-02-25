@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package app.filemanager

import androidx.compose.ui.window.ComposeViewport
import app.filemanager.di.initKoin
import app.filemanager.ui.effects.ExternalFileDropEffect
import app.filemanager.ui.state.file.FileState
import kotlinx.browser.document
import kotlinx.browser.window
import kotlin.js.ExperimentalWasmJsInterop
import org.koin.compose.koinInject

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

actual fun openUrl(url: String?) {
    val target = url ?: return
    window.open(target, "_blank")
}

fun main() {
    installWebGlDebugRendererInfoGuard()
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
