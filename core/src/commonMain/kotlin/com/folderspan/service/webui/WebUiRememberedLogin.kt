package com.folderspan.service.webui

/** The current browser origin's Web UI access key. Never stores a live session token. */
expect object WebUiRememberedLogin {
    suspend fun read(): String?
    suspend fun save(secret: String)
    suspend fun clear()
    fun listenLogout(onLogout: () -> Unit): () -> Unit
}
