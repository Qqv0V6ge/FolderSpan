package com.folderspan.ui.state.file

import android.os.Build
import android.system.OsConstants
import com.folderspan.service.network.StorageContentFileProtection
import com.sun.jna.Function
import com.sun.jna.LastErrorException
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.NativeLong
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Paths
import okio.Path
import okio.Path.Companion.toPath

internal actual fun createDownloadPublicationTempFile(directory: Path): Path =
    // The selected output directory governs published content access, including emulated storage.
    Files.createTempFile(Paths.get(directory.toString()), ".folderspan-download-", ".part").toString().toPath()

internal actual fun publishNewDownloadFile(source: Path, destination: Path): Boolean {
    check(source.parent == destination.parent && StorageContentFileProtection.fileIdentity(source) != null)
    val library = NativeLibrary.getInstance("c")
    Native.setLastError(0)
    try {
        val result = if (Build.VERSION.SDK_INT >= 30) {
            library.getFunction("renameat2", Function.THROW_LAST_ERROR)
                .invokeInt(arrayOf<Any>(-100, source.toString(), -100, destination.toString(), 1))
        } else {
            // Bionic exported renameat2 in API 30; earlier supported ABIs expose it through syscall.
            val abi = if (Native.POINTER_SIZE == 8) Build.SUPPORTED_64_BIT_ABIS.first()
                else Build.SUPPORTED_32_BIT_ABIS.first()
            val number = when (abi) {
                "arm64-v8a" -> 276L
                "armeabi-v7a" -> 382L
                "x86_64" -> 316L
                "x86" -> 353L
                else -> throw IOException("Safe download publication is unavailable on this ABI")
            }
            val value = library.getFunction("syscall", Function.THROW_LAST_ERROR).invoke(
                NativeLong::class.java,
                arrayOf<Any>(NativeLong(number), -100, source.toString(), -100, destination.toString(), 1),
            ) as NativeLong
            value.toInt()
        }
        check(result == 0) { "Safe download publication failed" }
        return true
    } catch (error: LastErrorException) {
        if (error.errorCode == OsConstants.EEXIST) return false
        throw IOException("Safe download publication failed with errno ${error.errorCode}", error)
    }
}
