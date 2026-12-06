package com.folderspan.ui.screen.plugin

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.folderspan.PluginWindowTarget
import com.folderspan.androidContext
import org.koin.core.qualifier.named
import org.koin.mp.KoinPlatformTools

private const val PLUGIN_HOST_ACTIVITY = "com.folderspan.PluginHostActivity"
private const val EXTRA_PLUGIN_ID = "com.folderspan.extra.PLUGIN_ID"
private const val EXTRA_PAGE_ID = "com.folderspan.extra.PAGE_ID"
private const val EXTRA_PROJECT_ID = "com.folderspan.extra.PROJECT_ID"

internal actual object PlatformPluginWindowLauncher {
    actual fun open(target: PluginWindowTarget): Boolean {
        val context = androidContext()
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setClassName(context.packageName, PLUGIN_HOST_ACTIVITY)
            data = Uri.parse(pluginDocumentUri(target, Uri::encode))
            flags = pluginDocumentFlags(context is Activity)
            putExtra(EXTRA_PLUGIN_ID, target.pluginId)
            putExtra(EXTRA_PAGE_ID, target.pageId)
            putExtra(EXTRA_PROJECT_ID, target.projectId)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    actual fun close(target: PluginWindowTarget) = closeHosts { it == target }

    actual fun closeProject(projectId: String) = closeHosts { it.projectId == projectId }

    private fun closeHosts(matches: (PluginWindowTarget) -> Boolean) {
        val close = {
            // AndroidApp owns registration so a document restored without MainActivity is also tracked.
            val hosts = KoinPlatformTools.defaultContext().get().getOrNull<Map<Activity, PluginWindowTarget>>(
                named(PLUGIN_HOST_ACTIVITY),
            )
            if (hosts != null) closeMatchingPluginHosts(hosts, matches, Activity::finishAndRemoveTask)
        }
        val mainLooper = Looper.getMainLooper()
        if (Looper.myLooper() == mainLooper) close() else Handler(mainLooper).post { close() }
    }
}

internal fun pluginDocumentUri(target: PluginWindowTarget, encode: (String) -> String): String =
    "folderspan-plugin://${target.projectId ?: "installed"}/${encode(target.pluginId)}/${encode(target.pageId)}"

internal fun pluginDocumentFlags(fromActivity: Boolean): Int =
    Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_RETAIN_IN_RECENTS or
        (if (fromActivity) 0 else Intent.FLAG_ACTIVITY_NEW_TASK)

internal fun <Host> closeMatchingPluginHosts(
    hosts: Map<Host, PluginWindowTarget>,
    matches: (PluginWindowTarget) -> Boolean,
    finish: (Host) -> Unit,
) = hosts.filterValues(matches).keys.forEach(finish)
