package com.folderspan.ui.state.file

import android.os.Environment
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import com.folderspan.androidContext
import com.folderspan.utils.ShareHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal actual fun conversationDownloadsDirectory(): String? =
    androidContext().getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.absolutePath

@Composable
actual fun rememberConversationFilePicker(
    onSelected: (suspend () -> PreparedExternalFileBatch) -> Unit,
): (() -> Unit)? {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            onSelected {
                require(uris.size <= 256)
                withContext(Dispatchers.IO) {
                    ShareHandler.prepareClipboardFiles(androidContext(), uris)
                }
            }
        }
    }
    return { launcher.launch(arrayOf("*/*")) }
}
