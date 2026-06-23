package app.filemanager.service

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import app.filemanager.service.http.server.startBackgroundShareServices
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.utils.LogKit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import java.util.concurrent.atomic.AtomicBoolean

@SuppressLint("NewApi")
class BackgroundService : Service() {
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.IO + serviceJob)
    private val notificationId = 1
    private val channelId = "background_service_channel"
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val isStopping = AtomicBoolean(false)

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        if (!startForegroundServiceCompat()) {
            return
        }
        acquireLocks()

        serviceScope.launch {
            val fileShareState = GlobalContext.get().get<FileShareState>()
            try {
                startBackgroundShareServices(fileShareState)
            } finally {
                stopForegroundService("后台分享服务结束")
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceJob.cancel()
        releaseLocks()
    }

    override fun onTimeout(startId: Int) {
        LogKit.w("前台服务超时，准备停止: startId=$startId")
        stopForegroundService("前台服务超时")
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        LogKit.w("前台服务超时，准备停止: startId=$startId, fgsType=$fgsType")
        stopForegroundService("前台服务超时")
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "文件管理器后台服务",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "保持文件管理器在后台运行"
                setShowBadge(false)
            }

            val notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun startForegroundServiceCompat(): Boolean {
        val notification = createNotification()

        return try {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                    // Android 14+ (API 34+) - 需要指定前台服务类型
                    startForeground(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                }

                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                    // Android 10+ (API 29+) - 支持前台服务类型
                    startForeground(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                }

                else -> {
                    // Android 9 及以下 - 标准前台服务
                    startForeground(notificationId, notification)
                }
            }
            true
        } catch (e: SecurityException) {
            LogKit.e("前台服务启动失败: ${e.message}", e)
            stopSelf()
            false
        } catch (e: RuntimeException) {
            if (e.javaClass.name == FGS_START_NOT_ALLOWED_EXCEPTION) {
                LogKit.w("前台服务启动受限，停止服务: ${e.message}", e)
                stopSelf()
                return false
            }
            throw e
        }
    }

    private fun createNotification(): Notification {
        val notificationIntent = (packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                setPackage(packageName)
            }).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }

        val pendingIntentFlags = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            }

            else -> {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
        }

        val pendingIntent = PendingIntent.getActivity(
            this, 0, notificationIntent, pendingIntentFlags
        )

        return NotificationCompat.Builder(this, channelId)
            .setContentTitle("文件管理器")
            .setContentText("正在后台运行")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun acquireLocks() {
        try {
            val powerManager = getSystemService(POWER_SERVICE) as PowerManager
            cpuWakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "FileManager:FileShareCpu"
            ).apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }

            val wifiManager = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
            val wifiMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL
            }
            wifiLock = wifiManager.createWifiLock(
                wifiMode,
                "FileManager:FileShareWifi"
            ).apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: Exception) {
            LogKit.e("获取唤醒锁失败: ${e.message}", e)
        }
    }

    private fun releaseLocks() {
        try {
            cpuWakeLock?.let { item ->  if (item.isHeld) item.release() }
        } catch (e: Exception) {
            LogKit.e("释放 CPU 唤醒锁失败: ${e.message}", e)
        } finally {
            cpuWakeLock = null
        }

        try {
            wifiLock?.let { item ->  if (item.isHeld) item.release() }
        } catch (e: Exception) {
            LogKit.e("释放 Wi-Fi 唤醒锁失败: ${e.message}", e)
        } finally {
            wifiLock = null
        }
    }

    private fun stopForegroundService(reason: String) {
        if (!isStopping.compareAndSet(false, true)) {
            return
        }
        LogKit.i("停止前台服务: $reason")
        serviceJob.cancel()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            .onFailure { e -> LogKit.w("停止前台通知失败: ${e.message}", e) }
        stopSelf()
    }

    companion object {
        private const val WAKE_LOCK_TIMEOUT_MS = 6 * 60 * 60 * 1000L
        private const val FGS_START_NOT_ALLOWED_EXCEPTION =
            "android.app.ForegroundServiceStartNotAllowedException"

        fun start(context: Context) {
            val intent = Intent(context, BackgroundService::class.java)

            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> {
                    // Android 8.0+ (API 26+) - 必须使用 startForegroundService
                    try {
                        context.startForegroundService(intent)
                    } catch (_: Exception) {
                        // 如果启动前台服务失败，尝试启动普通服务
                        try {
                            context.startService(intent)
                        } catch (_: Exception) {
                            // 忽略启动失败
                        }
                    }
                }

                else -> {
                    // Android 7.1 及以下 - 使用普通服务启动
                    try {
                        context.startService(intent)
                    } catch (_: Exception) {
                        // 忽略启动失败
                    }
                }
            }
        }

        @Suppress("unused")
        fun stop(context: Context) {
            val intent = Intent(context, BackgroundService::class.java)
            context.stopService(intent)
        }
    }
}
