package com.folderspan.ui.screen.plugin

import com.folderspan.plugin.PluginBlobStore

internal class PluginTestBlobStore : PluginBlobStore {
    private val files = mutableMapOf<String, ByteArray>()
    override suspend fun get(path: String) = synchronized(files) { files[path]?.copyOf() }
    override suspend fun put(path: String, bytes: ByteArray) { synchronized(files) { files[path] = bytes.copyOf() } }
    override suspend fun delete(path: String) { synchronized(files) { files.remove(path) } }
    override suspend fun list(prefix: String) = synchronized(files) { files.keys.filter { it.startsWith(prefix) }.sorted() }
}
