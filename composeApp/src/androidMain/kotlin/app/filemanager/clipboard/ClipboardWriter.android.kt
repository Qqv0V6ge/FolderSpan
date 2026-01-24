package app.filemanager.clipboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import app.filemanager.androidContext

actual suspend fun writeClipboardText(text: String): Boolean {
    val context = androidContext()
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
    clipboard.setPrimaryClip(ClipData.newPlainText("crash", text))
    return true
}
