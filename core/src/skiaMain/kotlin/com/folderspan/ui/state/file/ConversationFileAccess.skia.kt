package com.folderspan.ui.state.file

import androidx.compose.runtime.Composable

internal actual fun conversationDownloadsDirectory(): String? = null

@Composable
actual fun rememberConversationFilePicker(
    onSelected: (suspend () -> PreparedExternalFileBatch) -> Unit,
): (() -> Unit)? = null
