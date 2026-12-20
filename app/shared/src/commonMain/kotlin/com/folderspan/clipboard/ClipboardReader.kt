package com.folderspan.clipboard

expect suspend fun readClipboardContent(): ClipboardContent?

// Observe formats only. Clipboard contents are read after the user selects Paste.
internal expect fun observePasteAvailability(onChanged: (Boolean) -> Unit): () -> Unit
