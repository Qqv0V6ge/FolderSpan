@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package app.filemanager.utils

import platform.Foundation.NSLock
import platform.Foundation.NSURL

/**
 * Stores security-scoped URLs (typically from the Files app) keyed by file system path.
 * This allows iOS file operations to temporarily start/stop security access on demand,
 * without copying the file into the app sandbox.
 */
object IosSecurityScopeStore {
    private val lock = NSLock()
    private val urlsByPath = linkedMapOf<String, NSURL>()

    fun register(url: NSURL) {
        val path = url.path?.trim().orEmpty()
        if (path.isEmpty()) return
        lock.lock()
        try {
            urlsByPath.remove(path)
            urlsByPath[path] = url
        } finally {
            lock.unlock()
        }
    }

    fun unregister(path: String) {
        val key = path.trim()
        if (key.isEmpty()) return
        lock.lock()
        try {
            urlsByPath.remove(key)
        } finally {
            lock.unlock()
        }
    }

    fun resolve(path: String): NSURL? {
        val key = path.trim()
        if (key.isEmpty()) return null
        lock.lock()
        return try {
            urlsByPath[key]
        } finally {
            lock.unlock()
        }
    }

    fun registeredPaths(): List<String> {
        lock.lock()
        return try {
            urlsByPath.keys.toList()
        } finally {
            lock.unlock()
        }
    }

    fun hasRegisteredPaths(): Boolean {
        lock.lock()
        return try {
            urlsByPath.isNotEmpty()
        } finally {
            lock.unlock()
        }
    }

    inline fun <T> withSecurityScopeIfNeeded(path: String, block: () -> T): T {
        val url = resolve(path)
        if (url == null) {
            return block()
        }
        val accessed = url.startAccessingSecurityScopedResource()
        return try {
            block()
        } finally {
            if (accessed) {
                url.stopAccessingSecurityScopedResource()
            }
        }
    }
}
