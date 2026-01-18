package app.filemanager.permission

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import app.filemanager.androidContext

actual object PlatformPermissionProvider {
    private var requester: AndroidPermissionRequester? = null

    fun bind(activity: ComponentActivity) {
        requester = AndroidPermissionRequester(activity)
    }

    actual fun permissions(): List<PlatformPermission> = buildList {
        add(PlatformPermission(PermissionIds.Storage, PermissionAction.Request))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            add(PlatformPermission(PermissionIds.AllFilesAccess, PermissionAction.OpenSettings))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(PlatformPermission(PermissionIds.Notifications, PermissionAction.Request))
        }
    }

    actual suspend fun status(permission: PlatformPermission): PermissionStatus {
        val context = androidContext()
        return when (permission.id) {
            PermissionIds.Storage -> storageStatus(context)
            PermissionIds.AllFilesAccess -> allFilesStatus()
            PermissionIds.Notifications -> notificationStatus(context)
            else -> PermissionStatus.Unsupported
        }
    }

    actual fun request(permission: PlatformPermission, onResult: (PermissionStatus) -> Unit) {
        val context = androidContext()
        val currentStatus = when (permission.id) {
            PermissionIds.Storage -> storageStatus(context)
            PermissionIds.AllFilesAccess -> allFilesStatus()
            PermissionIds.Notifications -> notificationStatus(context)
            else -> PermissionStatus.Unsupported
        }
        if (currentStatus == PermissionStatus.Granted || permission.action == PermissionAction.None) {
            onResult(currentStatus)
            return
        }

        val requester = requester
        if (requester == null) {
            onResult(PermissionStatus.Unsupported)
            return
        }

        when (permission.id) {
            PermissionIds.Storage -> requester.requestStorage { onResult(storageStatus(context)) }
            PermissionIds.AllFilesAccess -> requester.requestAllFilesAccess { onResult(allFilesStatus()) }
            PermissionIds.Notifications -> requester.requestNotifications { onResult(notificationStatus(context)) }
            else -> onResult(PermissionStatus.Unsupported)
        }
    }
}

private class AndroidPermissionRequester(private val activity: ComponentActivity) {
    private var storageCallback: (() -> Unit)? = null
    private var notificationCallback: (() -> Unit)? = null
    private var allFilesCallback: (() -> Unit)? = null

    private val storagePermissionLauncher =
        activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            storageCallback?.invoke()
            storageCallback = null
        }

    private val notificationPermissionLauncher =
        activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            notificationCallback?.invoke()
            notificationCallback = null
        }

    private val manageAllFilesPermissionLauncher =
        activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            allFilesCallback?.invoke()
            allFilesCallback = null
        }

    fun requestStorage(onResult: () -> Unit) {
        storageCallback = onResult
        storagePermissionLauncher.launch(buildStoragePermissions())
    }

    fun requestNotifications(onResult: () -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            onResult()
            return
        }
        notificationCallback = onResult
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    fun requestAllFilesAccess(onResult: () -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()) {
            onResult()
            return
        }

        val packageUri = Uri.fromParts("package", activity.packageName, null)
        val manageAppIntent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, packageUri).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
        }
        val manageAllIntent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).apply {
            data = packageUri
        }

        val intentToLaunch = when {
            manageAppIntent.resolveActivity(activity.packageManager) != null -> manageAppIntent
            manageAllIntent.resolveActivity(activity.packageManager) != null -> manageAllIntent
            else -> null
        }

        if (intentToLaunch == null) {
            onResult()
            return
        }
        allFilesCallback = onResult
        manageAllFilesPermissionLauncher.launch(intentToLaunch)
    }
}

private fun buildStoragePermissions(): Array<String> = buildList {
    add(Manifest.permission.READ_EXTERNAL_STORAGE)
    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
        add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }
}.distinct().toTypedArray()

private fun storageStatus(context: Context): PermissionStatus {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()) {
        return PermissionStatus.Granted
    }
    val readGranted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.READ_EXTERNAL_STORAGE
    ) == PackageManager.PERMISSION_GRANTED
    if (!readGranted) return PermissionStatus.Denied
    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
        val writeGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
        if (!writeGranted) return PermissionStatus.Denied
    }
    return PermissionStatus.Granted
}

private fun notificationStatus(context: Context): PermissionStatus {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        return PermissionStatus.Granted
    }
    val granted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS
    ) == PackageManager.PERMISSION_GRANTED
    return if (granted) PermissionStatus.Granted else PermissionStatus.Denied
}

private fun allFilesStatus(): PermissionStatus {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
        return PermissionStatus.Unsupported
    }
    return if (Environment.isExternalStorageManager()) {
        PermissionStatus.Granted
    } else {
        PermissionStatus.Denied
    }
}
