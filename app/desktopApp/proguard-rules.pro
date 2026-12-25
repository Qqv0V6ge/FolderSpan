# JNA resolves native functions and interfaces at runtime.
-keep class com.sun.jna.** { *; }

# QuickJS JNI entry points and callback models.
-keep class com.dokar.quickjs.** { *; }

# Tao, tray and media native libraries resolve JNI classes and callbacks by name.
-keep class dev.nucleusframework.** { *; }
