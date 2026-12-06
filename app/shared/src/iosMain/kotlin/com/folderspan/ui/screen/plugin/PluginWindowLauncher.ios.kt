package com.folderspan.ui.screen.plugin

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.ComposeUIViewController
import com.folderspan.PluginMainRecoveryRoute
import com.folderspan.PluginStandaloneWindowContent
import com.folderspan.PluginWindowTarget
import com.folderspan.navigateMainAppForPluginRecovery
import com.folderspan.ui.state.main.MainState
import kotlinx.cinterop.ExperimentalForeignApi
import org.koin.mp.KoinPlatformTools
import platform.Foundation.NSThread
import platform.UIKit.UIApplication
import platform.UIKit.UIModalPresentationFullScreen
import platform.UIKit.UISceneActivationStateForegroundActive
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.transitionCoordinator
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_after
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_sync
import platform.darwin.dispatch_time

@OptIn(ExperimentalForeignApi::class)
internal actual object PlatformPluginWindowLauncher {
    actual fun open(target: PluginWindowTarget): Boolean {
        var opened = false
        onMain { opened = IosPluginModalManager.open(target) }
        return opened
    }

    actual fun close(target: PluginWindowTarget) = onMain { IosPluginModalManager.close(target) }

    actual fun closeProject(projectId: String) = onMain { IosPluginModalManager.closeProject(projectId) }

    private fun onMain(block: () -> Unit) {
        if (NSThread.isMainThread) block() else dispatch_sync(dispatch_get_main_queue(), block)
    }
}

@OptIn(ExperimentalForeignApi::class)
private object IosPluginModalManager {
    private val opened = LinkedHashMap<String, Pair<PluginWindowTarget, UIViewController>>()
    private val closing = mutableSetOf<UIViewController>()
    private var focusedTarget by mutableStateOf<PluginWindowTarget?>(null, referentialEqualityPolicy())
    private var pendingRecovery: PluginMainRecoveryRoute? = null
    private var transitioning = false
    private var retryScheduled = false

    fun open(target: PluginWindowTarget): Boolean {
        val chain = activeModalChain() ?: return false
        val key = target.containerKey
        val existing = opened[key]
        if (!transitioning && existing != null && opened.values.last().second === existing.second &&
            chain.last() === existing.second &&
            existing.second.presentingViewController != null && existing.second.presentedViewController == null
        ) {
            focusedTarget = existing.first
            return true
        }

        opened.remove(key)
        opened[key] = existing ?: createContainer(target)
        reconcile()
        return true
    }

    fun close(target: PluginWindowTarget) {
        val (_, controller) = opened.remove(target.containerKey) ?: return
        closing += controller
        reconcile()
    }

    fun closeProject(projectId: String) {
        val targets = opened.values.filter { (target) -> target.projectId == projectId }
        if (targets.isEmpty()) return
        targets.forEach { (target, controller) ->
            opened.remove(target.containerKey)
            closing += controller
        }
        reconcile()
    }

    private fun createContainer(target: PluginWindowTarget): Pair<PluginWindowTarget, UIViewController> {
        // A callback from a dismissed controller must not affect a newly opened copy of its entry.
        val owner = target.copy()
        val controller = ComposeUIViewController {
            PluginStandaloneWindowContent(
                target = owner,
                hostId = "ios:${owner.containerKey}",
                isWindowFocused = focusedTarget === owner,
                onCloseContainer = { if (opened[owner.containerKey]?.first === owner) close(owner) },
                onOpenMainRecovery = { route ->
                    if (opened[owner.containerKey]?.first === owner) {
                        pendingRecovery = route
                        closing += opened.values.map { it.second }
                        opened.clear()
                        reconcile()
                    }
                },
            )
        }.apply { modalPresentationStyle = UIModalPresentationFullScreen }
        return owner to controller
    }

    private fun reconcile(animated: Boolean = true) {
        if (transitioning) return
        if (opened.isEmpty() && closing.isEmpty() && pendingRecovery == null) {
            focusedTarget = null
            return
        }
        val chain = activeModalChain() ?: return retryReconciliation(animated)
        val top = chain.last()
        val desired = if (pendingRecovery == null) opened.values.map { it.second } else emptyList()
        closing.retainAll(chain.toSet())
        val managed = (opened.values.map { it.second } + closing).toSet()
        val actual = chain.filter { it in managed }
        focusedTarget = opened.values.firstOrNull { it.second === top }?.first

        val common = actual.zip(desired).takeWhile { (shown, requested) -> shown === requested }.size
        if (actual.size == common && desired.size == common) {
            val route = pendingRecovery ?: return
            if (chain.size != 1 || top.transitionCoordinator != null) return retryReconciliation(animated)
            pendingRecovery = null
            val mainState = KoinPlatformTools.defaultContext().get().get<MainState>()
            navigateMainAppForPluginRecovery(mainState, route)
            if (opened.isNotEmpty()) reconcile()
            return
        }

        if (chain.any { it.isBeingPresented() || it.isBeingDismissed() } ||
            (animated && top.transitionCoordinator != null) || top.viewIfLoaded?.window == null
        ) return retryReconciliation(animated)

        if (common < actual.size) {
            val first = actual[common]
            // UIKit dismisses the entire suffix. Leave an unrelated modal in place until it closes.
            if (chain.dropWhile { it !== first }.any { it !in managed }) return retryReconciliation(animated)
            val dismissing = if (first === top) first else {
                first.presentingViewController ?: return retryReconciliation(animated)
            }
            val rebuilding = common < desired.size
            // Reattach the same controllers without animation so their Compose scenes stay alive.
            transitioning = true
            dismissing.dismissViewControllerAnimated(animated && !rebuilding) {
                transitioning = false
                reconcile(animated = !rebuilding)
            }
        } else {
            if (actual.isNotEmpty() && top !in managed) return retryReconciliation(animated)
            val next = desired[common]
            transitioning = true
            var completed = false
            top.presentViewController(next, animated = animated, completion = {
                completed = true
                transitioning = false
                reconcile(animated)
            })
            if (!completed && next.presentingViewController == null) {
                transitioning = false
                retryReconciliation(animated)
            }
        }
    }

    private fun retryReconciliation(animated: Boolean) {
        if (retryScheduled) return
        retryScheduled = true
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 100_000_000), dispatch_get_main_queue()) {
            retryScheduled = false
            reconcile(animated)
        }
    }

    private fun activeModalChain(): List<UIViewController>? {
        val root = UIApplication.sharedApplication.connectedScenes
            .filterIsInstance<UIWindowScene>()
            .filter { it.activationState == UISceneActivationStateForegroundActive }
            .firstNotNullOfOrNull { scene ->
                scene.windows.filterIsInstance<UIWindow>().firstOrNull { it.isKeyWindow() }?.rootViewController
            } ?: return null
        return generateSequence(root) { it.presentedViewController }.toList()
    }
}
