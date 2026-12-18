package com.folderspan

import com.sun.jna.NativeLibrary
import com.sun.jna.ptr.IntByReference

private const val MISSING_GSTREAMER =
    "请安装 GStreamer 1.20 或更高版本及基础播放组件，然后重启 FolderSpan。 / " +
        "Install GStreamer 1.20 or later with its base playback plugins, then restart FolderSpan."
private const val MISSING_DECODER =
    "请为 GStreamer 安装 HTTP、MP4、H.264 与 AAC 插件（通常是 Good 与 Libav 插件包），然后重启 FolderSpan。 / " +
        "Install GStreamer's HTTP, MP4, H.264 and AAC plugins (usually Good and Libav), then restart FolderSpan."

internal fun desktopVideoUnavailableReason(): String? {
    if (!System.getProperty("os.name").startsWith("Linux", ignoreCase = true)) return null
    return try {
        // The bridge links both Base and GL even when it renders frames via system memory.
        NativeLibrary.getInstance("libgstapp-1.0.so.0")
        NativeLibrary.getInstance("libgstgl-1.0.so.0")
        val lib = NativeLibrary.getInstance("libgstreamer-1.0.so.0")
        val major = IntByReference()
        val minor = IntByReference()
        lib.getFunction("gst_version").invokeVoid(arrayOf(major, minor, IntByReference(), IntByReference()))
        // Match Nucleus: GStreamer's plugin scan must not intercept the JVM's safepoint signal.
        lib.getFunction("gst_segtrap_set_enabled").invokeVoid(arrayOf(0))
        val initialized = lib.getFunction("gst_init_check").invokeInt(arrayOf(null, null, null)) != 0
        if (major.value != 1 || minor.value < 20 || !initialized) return MISSING_GSTREAMER
        // A parent shell may have enabled GST_DEBUG, which otherwise traces the media URI.
        lib.getFunction("gst_debug_set_active").invokeVoid(arrayOf(0))

        val find = lib.getFunction("gst_element_factory_find")
        val unref = lib.getFunction("gst_object_unref")
        fun has(vararg names: String): Boolean = names.any { name ->
            val factory = find.invokePointer(arrayOf(name)) ?: return@any false
            unref.invokeVoid(arrayOf(factory))
            true
        }

        when {
            !has("playbin3") -> MISSING_GSTREAMER
            !has("souphttpsrc") || !has("qtdemux") ||
                !has("avdec_h264", "openh264dec", "vah264dec", "vaapih264dec", "nvh264dec") ||
                !has("avdec_aac", "faad", "fdkaacdec") -> MISSING_DECODER
            else -> null
        }
    } catch (_: LinkageError) {
        MISSING_GSTREAMER
    } catch (_: RuntimeException) {
        MISSING_GSTREAMER
    }
}
