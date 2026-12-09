# JNA dispatches libc socket options through JNI and a reflected interface.
-keep class com.sun.jna.** { *; }
-keep interface com.folderspan.service.webrtc.models.SocketOptions { *; }

# QuickJS JNI entry points and callback models.
-keep class com.dokar.quickjs.** { *; }

# Tao, tray and media native libraries resolve JNI classes and callbacks by name.
-keep class dev.nucleusframework.** { *; }
