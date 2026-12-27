package com.folderspan.di

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.provider.MediaStore
import com.folderspan.androidContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

internal actual object PluginNativeMedia {
    actual suspend fun call(method: String, args: JsonObject): String? {
        val intent = when (method) {
            "media.capturePhoto" -> Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            "media.pickPhotos" -> Intent(
                if (Build.VERSION.SDK_INT >= 33) MediaStore.ACTION_PICK_IMAGES else Intent.ACTION_OPEN_DOCUMENT,
            ).apply {
                type = "image/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, args["multiple"]?.jsonPrimitive?.booleanOrNull == true)
                if (Build.VERSION.SDK_INT >= 33) {
                    args["max"]?.jsonPrimitive?.intOrNull?.let { max ->
                        if (max in 1..128) putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, max)
                    }
                }
                addCategory(Intent.CATEGORY_OPENABLE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            "media.scan" -> Intent("com.google.zxing.client.android.SCAN").apply {
                val formats = args["formats"]?.jsonArray?.joinToString(",") { it.jsonPrimitive.content }.orEmpty()
                if (formats.isNotEmpty()) putExtra("SCAN_FORMATS", formats)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            else -> return null
        }
        return try {
            androidContext().startActivity(intent)
            "handedOff"
        } catch (_: ActivityNotFoundException) {
            "unsupported"
        } catch (_: SecurityException) {
            // Android did not grant a safe system handoff. No result callback exists here.
            "unsupported"
        }
    }
}
