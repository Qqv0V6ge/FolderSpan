package app.filemanager.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.filemanager.utils.LogKit

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) {
            return
        }

        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                LogKit.i("接收到自启动广播：${intent.action}")
                BackgroundService.start(context.applicationContext)
            }
        }
    }
}