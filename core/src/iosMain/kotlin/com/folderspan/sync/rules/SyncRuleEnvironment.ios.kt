@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package com.folderspan.sync.rules

import com.folderspan.ui.state.main.SyncDeviceIdentity
import com.folderspan.utils.IosSecurityScopeStore
import com.folderspan.utils.isPathInsideRootLexically
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSDownloadsDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSMoviesDirectory
import platform.Foundation.NSMusicDirectory
import platform.Foundation.NSPicturesDirectory
import platform.Foundation.NSSearchPathDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUserDomainMask
import platform.Foundation.NSString
import platform.Foundation.create
import platform.Foundation.stringByResolvingSymlinksInPath
import platform.UIKit.UIDevice
import platform.UIKit.UIUserInterfaceIdiomPad

actual suspend fun syncRuleEnvironment(): SyncRuleEnvironment = withContext(Dispatchers.Default) {
    val identity = SyncDeviceIdentity.current()
    val device = UIDevice.currentDevice
    val candidates = mapOf(
        "home" to NSHomeDirectory(),
        "temporary" to NSTemporaryDirectory(),
        "documents" to iosSyncRuleDirectory(NSDocumentDirectory),
        "downloads" to iosSyncRuleDirectory(NSDownloadsDirectory),
        "pictures" to iosSyncRuleDirectory(NSPicturesDirectory),
        "videos" to iosSyncRuleDirectory(NSMoviesDirectory),
        "music" to iosSyncRuleDirectory(NSMusicDirectory),
    )
    // Photo-library access and open-in-place URLs don't identify a standard filesystem directory.
    // Explicitly selected locations continue to use the existing security-scope picker.
    SyncRuleEnvironment(
        os = "ios",
        osVersion = device.systemVersion,
        arch = syncRuleArchitecture(kotlin.native.Platform.cpuArchitecture.name),
        deviceName = identity.name,
        deviceType = if (device.userInterfaceIdiom == UIUserInterfaceIdiomPad) "tablet" else "phone",
        directories = candidates.mapNotNull { (purpose, path) ->
            if (path == null || !isIosSandboxRuleDirectory(path, write = false)) null
            else purpose to path
        }.toMap(),
        hostId = identity.id,
    )
}

actual suspend fun checkRuleDirectory(path: String, write: Boolean): Boolean = withContext(Dispatchers.Default) {
    if (!path.startsWith('/') || path.split('/').any { it == ".." } || '\u0000' in path) return@withContext false
    if (isIosSandboxRuleDirectory(path, write)) return@withContext true
    val root = IosSecurityScopeStore.registeredPaths()
        .filter { isPathInsideRootLexically(it, path, "/") }
        .maxByOrNull(String::length) ?: return@withContext false
    val scope = IosSecurityScopeStore.resolve(root) ?: return@withContext false
    if (!scope.startAccessingSecurityScopedResource()) return@withContext false
    try {
        isIosRuleDirectoryWithin(root, path, write)
    } finally {
        scope.stopAccessingSecurityScopedResource()
    }
}

private fun isIosSandboxRuleDirectory(path: String, write: Boolean): Boolean =
    listOf(NSHomeDirectory(), NSTemporaryDirectory()).any { isIosRuleDirectoryWithin(it, path, write) }

private fun isIosRuleDirectoryWithin(root: String, path: String, write: Boolean): Boolean {
    if (!isPathInsideRootLexically(root, path, "/")) return false
    val realRoot = NSString.create(string = root).stringByResolvingSymlinksInPath
    val real = NSString.create(string = path).stringByResolvingSymlinksInPath
    if (!isPathInsideRootLexically(realRoot, real, "/")) return false
    val manager = NSFileManager.defaultManager
    return manager.isReadableFileAtPath(path) &&
        (!write || manager.isWritableFileAtPath(path)) &&
        manager.contentsOfDirectoryAtPath(path, error = null) != null
}

private fun iosSyncRuleDirectory(directory: NSSearchPathDirectory): String? =
    NSSearchPathForDirectoriesInDomains(directory, NSUserDomainMask, true).firstOrNull() as? String
