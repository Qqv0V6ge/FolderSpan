package app.filemanager.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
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
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                    intent.action == Intent.ACTION_BOOT_COMPLETED
                ) {
                    LogKit.w("Android 14+ 禁止 BOOT_COMPLETED 启动 dataSync 前台服务，跳过自启动")
                    return
                }
                BackgroundService.start(context.applicationContext)
            }
        }
    }
}
