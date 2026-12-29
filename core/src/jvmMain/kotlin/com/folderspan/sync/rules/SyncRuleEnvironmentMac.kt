package com.folderspan.sync.rules

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer

internal fun macSyncRuleDirectories(): Map<String, String> =
    runCatching { MacStandardDirectories.read() }.getOrDefault(emptyMap())

private object MacStandardDirectories {
    private const val USER_DOMAIN_MASK = 1L
    private const val UTF8 = 0x08000100
    private val purposes = mapOf(
        "documents" to 9L, // NSDocumentDirectory
        "downloads" to 15L, // NSDownloadsDirectory
        "videos" to 17L, // NSMoviesDirectory
        "music" to 18L, // NSMusicDirectory
        "pictures" to 19L, // NSPicturesDirectory
        "shared" to 21L, // NSSharedPublicDirectory
    )

    private interface Foundation : Library {
        fun NSHomeDirectory(): Pointer?
        fun NSTemporaryDirectory(): Pointer?
        fun NSSearchPathForDirectoriesInDomains(directory: Long, domains: Long, expandTilde: Byte): Pointer?
    }

    private interface CoreFoundation : Library {
        fun CFArrayGetCount(array: Pointer): Long
        fun CFArrayGetValueAtIndex(array: Pointer, index: Long): Pointer?
        fun CFStringGetCString(value: Pointer, buffer: Pointer, size: Long, encoding: Int): Byte
    }

    private interface ObjC : Library {
        fun objc_getClass(name: String): Pointer
        fun sel_registerName(name: String): Pointer
        fun objc_msgSend(receiver: Pointer, selector: Pointer): Pointer
    }

    fun read(): Map<String, String> {
        val objc = Native.load("objc", ObjC::class.java)
        val pool = objc.objc_msgSend(objc.objc_getClass("NSAutoreleasePool"), objc.sel_registerName("new"))
        return try {
            val foundation = Native.load("/System/Library/Frameworks/Foundation.framework/Foundation", Foundation::class.java)
            val core = Native.load("/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation", CoreFoundation::class.java)
            buildMap {
                core.utf8(foundation.NSHomeDirectory())?.let { put("home", it) }
                core.utf8(foundation.NSTemporaryDirectory())?.let { put("temporary", it) }
                for ((purpose, directory) in purposes) {
                    val values = foundation.NSSearchPathForDirectoriesInDomains(directory, USER_DOMAIN_MASK, 1) ?: continue
                    if (core.CFArrayGetCount(values) > 0) {
                        core.utf8(core.CFArrayGetValueAtIndex(values, 0))?.let { put(purpose, it) }
                    }
                }
                get("pictures")?.let { put("photos", it) }
            }
        } finally {
            objc.objc_msgSend(pool, objc.sel_registerName("drain"))
        }
    }

    private fun CoreFoundation.utf8(value: Pointer?): String? {
        if (value == null) return null
        return Memory(16_384).use { buffer ->
            if (CFStringGetCString(value, buffer, buffer.size(), UTF8) == 0.toByte()) null
            else buffer.getString(0, "UTF-8")
        }
    }
}
