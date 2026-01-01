package app.filemanager

import android.content.Context

object AndroidContextHolder {
    @Volatile
    private var applicationContext: Context? = null

    fun initialize(context: Context) {
        applicationContext = context.applicationContext
    }

    fun get(): Context =
        applicationContext ?: error("Android context not initialized")
}

fun androidContext(): Context = AndroidContextHolder.get()
