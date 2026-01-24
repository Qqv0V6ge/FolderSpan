package app.filemanager.crash

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.filemanager.androidContext
import app.filemanager.ui.state.main.CrashInfo
import kotlin.system.exitProcess

actual fun installPlatformCrashHandler(onCrash: (CrashInfo) -> Unit) {
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        runCatching { onCrash(CrashInfo.fromThrowable(throwable)) }
        scheduleRestart()
        exitApp()
    }
}

actual fun exitApp() {
    android.os.Process.killProcess(android.os.Process.myPid())
    exitProcess(0)
}

private fun scheduleRestart() {
    val context = runCatching { androidContext() }.getOrNull() ?: return
    val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    val pendingIntent = PendingIntent.getActivity(
        context,
        0,
        intent,
        PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
    val triggerAt = System.currentTimeMillis() + 300
    alarmManager.setExact(AlarmManager.RTC, triggerAt, pendingIntent)
}
