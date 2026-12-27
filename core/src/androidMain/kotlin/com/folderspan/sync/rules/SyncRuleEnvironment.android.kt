package com.folderspan.sync.rules

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import com.folderspan.androidContext
import com.folderspan.ui.state.main.SyncDeviceIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

actual suspend fun syncRuleEnvironment(): SyncRuleEnvironment = withContext(Dispatchers.IO) {
    val context = androidContext()
    val identity = SyncDeviceIdentity.current()
    val roots = context.syncRuleRoots()
    val publicStorage = context.canListPublicSyncRuleDirectories()
    val candidates = buildMap {
        put("home", context.filesDir)
        put("temporary", File(System.getProperty("java.io.tmpdir") ?: context.cacheDir.path))
        if (publicStorage) {
            put("documents", publicDirectory(Environment.DIRECTORY_DOCUMENTS))
            put("downloads", publicDirectory(Environment.DIRECTORY_DOWNLOADS))
            put("pictures", publicDirectory(Environment.DIRECTORY_PICTURES))
            put("photos", File(publicDirectory(Environment.DIRECTORY_DCIM), "Camera"))
            put("videos", publicDirectory(Environment.DIRECTORY_MOVIES))
            put("music", publicDirectory(Environment.DIRECTORY_MUSIC))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                put("recordings", publicDirectory(Environment.DIRECTORY_RECORDINGS))
            }
            put("screenshots", File(publicDirectory(Environment.DIRECTORY_PICTURES), "Screenshots"))
        }
    }
    SyncRuleEnvironment(
        os = "android",
        osVersion = Build.VERSION.RELEASE.orEmpty(),
        arch = syncRuleArchitecture(Build.SUPPORTED_ABIS.firstOrNull().orEmpty()),
        deviceName = identity.name,
        deviceType = if (context.resources.configuration.smallestScreenWidthDp >= 600) "tablet" else "phone",
        directories = candidates.mapNotNull { (purpose, directory) ->
            if (directory.isAccessibleRuleDirectory(roots, write = false)) purpose to directory.path else null
        }.toMap(),
        hostId = identity.id,
    )
}

actual suspend fun checkRuleDirectory(path: String, write: Boolean): Boolean = withContext(Dispatchers.IO) {
    File(path).isAccessibleRuleDirectory(androidContext().syncRuleRoots(), write)
}

private fun Context.syncRuleRoots(): List<File> = buildList {
    add(filesDir)
    add(cacheDir)
    addAll(getExternalFilesDirs(null).filterNotNull())
    if (canListPublicSyncRuleDirectories()) {
        @Suppress("DEPRECATION")
        add(Environment.getExternalStorageDirectory())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val storage = getSystemService(StorageManager::class.java)
            storage?.storageVolumes?.mapNotNullTo(this) { it.directory }
        }
    }
}

private fun File.isAccessibleRuleDirectory(roots: List<File>, write: Boolean): Boolean = runCatching {
    if (!isAbsolute || toPath().any { it.toString() == ".." }) return@runCatching false
    val path = toPath().normalize()
    val real = canonicalFile.toPath()
    roots.any { root ->
        val resolved = root.canonicalFile.toPath()
        (path.startsWith(root.toPath()) || path.startsWith(resolved)) && real.startsWith(resolved)
    } && isDirectory && canRead() && (!write || canWrite()) && list() != null
}.getOrDefault(false)

@Suppress("DEPRECATION")
private fun publicDirectory(type: String): File = Environment.getExternalStoragePublicDirectory(type)

@Suppress("DEPRECATION")
private fun Context.canListPublicSyncRuleDirectories(): Boolean {
    val state = Environment.getExternalStorageState()
    if (state != Environment.MEDIA_MOUNTED && state != Environment.MEDIA_MOUNTED_READ_ONLY) return false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return Environment.isExternalStorageManager()
    if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && !Environment.isExternalStorageLegacy()) return false
    return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
}
