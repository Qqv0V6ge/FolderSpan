package com.folderspan

import com.sun.jna.NativeLibrary
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference

internal fun hasLinuxStatusNotifierHost(): Boolean = runCatching {
    // Use the same session bus as the Nucleus tray, which cannot show an icon without a host.
    val lib = NativeLibrary.getInstance("libsystemd.so.0")
    val connection = PointerByReference()
    if (lib.getFunction("sd_bus_open_user").invokeInt(arrayOf(connection)) < 0) return@runCatching false
    val bus = connection.value ?: return@runCatching false
    try {
        if (lib.getFunction("sd_bus_set_method_call_timeout").invokeInt(arrayOf(bus, 1_000_000L)) < 0) {
            return@runCatching false
        }
        val registered = IntByReference()
        val status = lib.getFunction("sd_bus_get_property_trivial").invokeInt(arrayOf(
            bus, "org.kde.StatusNotifierWatcher", "/StatusNotifierWatcher",
            "org.kde.StatusNotifierWatcher", "IsStatusNotifierHostRegistered",
            null, 'b'.code.toByte(), registered,
        ))
        status >= 0 && registered.value != 0
    } finally {
        lib.getFunction("sd_bus_unref").invokePointer(arrayOf(bus))
    }
}.getOrDefault(false)
