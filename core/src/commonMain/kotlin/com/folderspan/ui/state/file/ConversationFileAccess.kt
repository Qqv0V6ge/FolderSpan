package com.folderspan.ui.state.file

import androidx.compose.runtime.Composable

internal expect fun conversationDownloadsDirectory(): String?

@Composable
expect fun rememberConversationFilePicker(
    onSelected: (suspend () -> PreparedExternalFileBatch) -> Unit,
): (() -> Unit)?
