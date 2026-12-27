package com.folderspan.sync.rules

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.util.UUID

private val windowsKnownFolders = mapOf(
    "home" to "5E6C858F-0E22-4760-9AFE-EA3317B67173",
    "documents" to "FDD39AD0-238F-46AF-ADB4-6C85480369C7",
    "downloads" to "374DE290-123F-4565-9164-39C4925E467B",
    "pictures" to "33E28130-4E1E-4676-835A-98395C3BC3BB",
    "photos" to "AB5FB87B-7CE2-4F83-915D-550846C9537B",
    "videos" to "18989B1D-99B5-455B-841C-AB7C74E4DDFC",
    "music" to "4BD8D571-6D19-48D3-BE97-422220080E43",
    "screenshots" to "B7BEDE81-DF94-4682-A7D8-57A52620B86F",
    "shared" to "DFDF76A2-C82A-4D63-906A-5644AC457385",
)

internal fun windowsSyncRuleDirectories(temporary: String?): Map<String, String> {
    val known = runCatching { WindowsKnownFolders.read() }.getOrDefault(emptyMap())
    return if (temporary == null) known else known + ("temporary" to temporary)
}

private object WindowsKnownFolders {
    private const val COINIT_APARTMENTTHREADED = 2
    private const val RPC_E_CHANGED_MODE = -2147417850

    private interface Shell32 : StdCallLibrary {
        fun SHGetKnownFolderPath(id: Pointer, flags: Int, token: Pointer?, result: PointerByReference): Int
    }

    private interface Ole32 : StdCallLibrary {
        fun CoInitializeEx(reserved: Pointer?, mode: Int): Int
        fun CoUninitialize()
        fun CoTaskMemFree(pointer: Pointer)
    }

    fun read(): Map<String, String> {
        val shell = Native.load("shell32", Shell32::class.java)
        val ole = Native.load("ole32", Ole32::class.java)
        val initialized = ole.CoInitializeEx(null, COINIT_APARTMENTTHREADED)
        if (initialized < 0 && initialized != RPC_E_CHANGED_MODE) return emptyMap()
        return try {
            windowsKnownFolders.mapNotNull { (purpose, text) ->
                val path = readFolder(shell, ole, UUID.fromString(text))
                path?.let { purpose to it }
            }.toMap()
        } finally {
            if (initialized >= 0) ole.CoUninitialize()
        }
    }

    private fun readFolder(shell: Shell32, ole: Ole32, uuid: UUID): String? = Memory(16).use { id ->
        val first = uuid.mostSignificantBits
        id.setInt(0, (first ushr 32).toInt())
        id.setShort(4, (first ushr 16).toShort())
        id.setShort(6, first.toShort())
        for (index in 0 until 8) {
            id.setByte(8L + index, (uuid.leastSignificantBits ushr (56 - index * 8)).toByte())
        }
        val output = PointerByReference()
        val result = shell.SHGetKnownFolderPath(id, 0, null, output)
        val value = output.value ?: return@use null
        try {
            if (result >= 0) value.getWideString(0) else null
        } finally {
            ole.CoTaskMemFree(value)
        }
    }
}
