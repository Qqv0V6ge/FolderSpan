package app.filemanager.share

import platform.Foundation.NSURL
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIViewController

actual fun shareSystemItems(items: List<SystemShareItem>): Boolean {
    if (items.isEmpty()) return false

    val urls = items.mapNotNull { item ->
        val path = item.path.trim()
        if (path.isEmpty()) return@mapNotNull null
        if (path.startsWith("file://")) {
            NSURL.URLWithString(path)
        } else {
            NSURL.fileURLWithPath(path)
        }
    }

    if (urls.isEmpty()) return false
    val rootController = topViewController() ?: return false
    val activityController = UIActivityViewController(activityItems = urls, applicationActivities = null)
    activityController.popoverPresentationController?.sourceView = rootController.view
    rootController.presentViewController(activityController, animated = true, completion = null)
    return true
}

private fun topViewController(): UIViewController? {
    val application = UIApplication.sharedApplication
    val windows = application.windows
    val keyWindow = application.keyWindow ?: windows.firstOrNull { it.isKeyWindow }
    var controller = keyWindow?.rootViewController
    while (controller?.presentedViewController != null) {
        controller = controller.presentedViewController
    }
    return controller
}
