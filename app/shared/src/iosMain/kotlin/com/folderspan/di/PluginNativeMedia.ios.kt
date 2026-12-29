package com.folderspan.di

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import platform.UIKit.UIApplication
import platform.UIKit.UIImagePickerController
import platform.UIKit.UIImagePickerControllerSourceType
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.UISceneActivationStateForegroundActive

internal actual object PluginNativeMedia {
    /** Opens the system-owned picker and deliberately returns only the handoff state.
     * The plugin contract has no callback channel for media results, so this host never
     * fabricates a file reference or claims delivery after opening the panel.
     */
    actual suspend fun call(method: String, args: JsonObject): String? = withContext(Dispatchers.Main.immediate) {
        val source = when (method) {
            "media.capturePhoto" -> UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypeCamera
            "media.pickPhotos" -> UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypePhotoLibrary
            else -> return@withContext if (method == "media.scan") "unsupported" else null
        }
        val host = activePresenter() ?: return@withContext "unsupported"
        val picker = UIImagePickerController()
        if (!UIImagePickerController.isSourceTypeAvailable(source)) return@withContext "unsupported"
        picker.sourceType = source
        picker.mediaTypes = listOf("public.image")
        host.presentViewController(picker, animated = true, completion = null)
        "handedOff"
    }

    private fun activePresenter(): UIViewController? {
        val root = UIApplication.sharedApplication.connectedScenes
            .filterIsInstance<UIWindowScene>()
            .filter { it.activationState == UISceneActivationStateForegroundActive }
            .flatMap { it.windows.filterIsInstance<UIWindow>() }
            .singleOrNull { it.isKeyWindow() }?.rootViewController ?: return null
        val top = generateSequence(root) { it.presentedViewController }.last()
        return top.takeUnless { it.isBeingPresented() || it.isBeingDismissed() || it.view.window == null }
    }
}
