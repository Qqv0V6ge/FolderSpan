package app.filemanager

import android.content.Context
import android.os.Build
import java.nio.file.Paths
import org.apache.sshd.common.util.io.PathUtils as SshdPathUtils

object AndroidContextHolder {
    @Volatile
    private var applicationContext: Context? = null

    fun initialize(context: Context) {
        val appContext = context.applicationContext
        applicationContext = appContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                SshdPathUtils.setUserHomeFolderResolver {
                    Paths.get(appContext.filesDir.absolutePath)
                }
            }
        } else {
            runCatching {
                System.setProperty("user.home", appContext.filesDir.absolutePath)
            }
        }
    }

    fun get(): Context =
        applicationContext ?: error("Android context not initialized")
}

fun androidContext(): Context = AndroidContextHolder.get()
