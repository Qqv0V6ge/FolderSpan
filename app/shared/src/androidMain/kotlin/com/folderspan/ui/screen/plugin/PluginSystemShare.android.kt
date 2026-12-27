package com.folderspan.ui.screen.plugin

import android.content.ActivityNotFoundException
import android.content.Intent
import com.folderspan.androidContext
import com.folderspan.plugin.isPluginShareText
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal actual object PluginSystemShare {
    actual val textSupported = true
    actual val fileSupported = false

    actual suspend fun shareText(text: String): String {
        if (!isPluginShareText(text)) return "failed"
        currentCoroutineContext().ensureActive()
        return try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            val chooser = Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            androidContext().startActivity(chooser)
            "handedOff"
        } catch (_: ActivityNotFoundException) {
            "unsupported"
        } catch (_: SecurityException) {
            "failed"
        }
    }

    actual suspend fun shareFile(name: String, bytes: ByteArray): String = "unsupported"
}
