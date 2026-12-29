@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.folderspan.ui.screen.plugin

import com.folderspan.plugin.PLUGIN_SHARE_FILE_MAX_BYTES
import com.folderspan.plugin.isPluginShareFileName
import com.folderspan.plugin.isPluginShareText
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.Foundation.NSItemProvider
import platform.Foundation.NSItemProviderRepresentationVisibilityAll
import platform.Foundation.create
import platform.UIKit.UIActivityItemsConfiguration
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UISceneActivationStateForegroundActive
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.create
import platform.UIKit.popoverPresentationController
import platform.UniformTypeIdentifiers.UTType
import platform.UniformTypeIdentifiers.UTTypeData
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import kotlin.coroutines.resume

internal actual object PluginSystemShare {
    actual val textSupported = true
    actual val fileSupported = true

    actual suspend fun shareText(text: String): String {
        if (!isPluginShareText(text)) return "failed"
        return present { UIActivityViewController(activityItems = listOf(text), applicationActivities = null) }
    }

    actual suspend fun shareFile(name: String, bytes: ByteArray): String {
        val provider = fileProvider(name, bytes) ?: return "failed"
        return present {
            UIActivityViewController.create(UIActivityItemsConfiguration(itemProviders = listOf(provider)))
        }
    }

    internal fun fileProvider(name: String, bytes: ByteArray): NSItemProvider? {
        if (!isPluginShareFileName(name) || bytes.size > PLUGIN_SHARE_FILE_MAX_BYTES) return null
        val data = if (bytes.isEmpty()) NSData.create(bytes = null, length = 0uL) else bytes.usePinned {
            NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong())
        }
        val type = name.substringAfterLast('.', "").takeIf { it.isNotEmpty() }
            ?.let { UTType.typeWithFilenameExtension(it, conformingToType = UTTypeData) } ?: UTTypeData
        val provider = NSItemProvider()
        provider.suggestedName = name
        provider.registerDataRepresentationForTypeIdentifier(type.identifier, NSItemProviderRepresentationVisibilityAll) { done ->
            done?.invoke(data, null)
            null
        }
        return provider
    }

    private suspend fun present(create: () -> UIActivityViewController): String = withContext(Dispatchers.Main.immediate) {
        val host = activePresenter() ?: return@withContext "failed"
        suspendCancellableCoroutine { continuation ->
            if (!continuation.isActive) return@suspendCancellableCoroutine
            val panel = create()
            panel.completionWithItemsHandler = { _, completed, _, error ->
                val result = when {
                    error != null -> "failed"
                    completed -> "shared"
                    else -> "cancelled"
                }
                if (continuation.isActive) continuation.resume(result)
            }
            panel.popoverPresentationController?.let { popover ->
                popover.sourceView = host.view
                popover.sourceRect = host.view.bounds
            }
            continuation.invokeOnCancellation {
                dispatch_async(dispatch_get_main_queue()) {
                    if (panel.presentingViewController != null) panel.dismissViewControllerAnimated(true, null)
                }
            }
            host.presentViewController(panel, animated = true, completion = null)
        }
    }

    private fun activePresenter(): UIViewController? {
        val root = UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>()
            .filter { it.activationState == UISceneActivationStateForegroundActive }
            .flatMap { it.windows.filterIsInstance<UIWindow>() }
            .singleOrNull { it.isKeyWindow() }?.rootViewController ?: return null
        val top = generateSequence(root) { it.presentedViewController }.last()
        return top.takeUnless { it.isBeingPresented() || it.isBeingDismissed() || it.view.window == null }
    }
}
