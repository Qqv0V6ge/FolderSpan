package com.folderspan.di

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import com.folderspan.androidContext

internal actual object PluginHaptics {
    private val vibrator: Vibrator?
        get() = androidContext().getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    actual val supported: Boolean get() = vibrator?.hasVibrator() == true

    actual fun perform(kind: String): Boolean {
        val target = vibrator?.takeIf { it.hasVibrator() } ?: return false
        val duration = when (kind) {
            "click" -> 12L
            "success" -> 24L
            "warning" -> 32L
            "error" -> 48L
            else -> return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            target.vibrate(VibrationEffect.createOneShot(duration, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION") target.vibrate(duration)
        }
        return true
    }
}
