package com.folderspan

import java.io.File
import java.net.URLClassLoader
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopPluginCliTest {
    @Test fun exactCommandsAndInvalidArguments() {
        assertEquals(DesktopPluginCommand.Unrequested, parseDesktopPluginCommand(emptyArray()))
        assertEquals(DesktopPluginCommand.Unrequested, parseDesktopPluginCommand(arrayOf("--other")))
        assertEquals(DesktopPluginCommand.Help, parseDesktopPluginCommand(arrayOf("plugin", "--help")))
        assertEquals(DesktopPluginCommand.Run("org.example.demo"), parseDesktopPluginCommand(arrayOf("plugin", "run", "org.example.demo")))
        val invalid = listOf(arrayOf("plugin"), arrayOf("plugin", "status"), arrayOf("plugin", "run"),
            arrayOf("plugin", "run", "../secret"), arrayOf("plugin", "run", "org.Example.demo"),
            arrayOf("plugin", "run", "org.example.demo", "--skip-auth"), arrayOf("plugin", "run", "中文.插件"),
            arrayOf("plugin", "run", "org." + "a".repeat(128)))
        invalid.forEach { args -> assertEquals(DesktopPluginCommand.Invalid, parseDesktopPluginCommand(args)) }
    }

    @Test fun formalMainRejectsArgumentsWithoutGuiOrProfileStartup() {
        val home = Files.createTempDirectory("folderspan-cli-arguments-").toFile()
        val invalid = startCliProcess(home, "com.folderspan.MainKt", listOf("plugin", "run", "../PRIVATE-KEY"))
        val output = captureCliProcess(invalid)
        assertEquals(2, invalid.exitValue(), output)
        assertTrue(output.contains("用法")); assertFalse(output.contains("PRIVATE-KEY")); assertFalse(output.contains("Exception"))
        assertFalse(home.resolve("data/FolderSpan").exists(), "参数拒绝应发生在平台启动前")
        val help = startCliProcess(home, "com.folderspan.MainKt", listOf("plugin", "--help"))
        val helpText = captureCliProcess(help)
        assertEquals(0, help.exitValue(), helpText)
        assertTrue(helpText.contains("持续联网"))
    }

    @Test fun formalMainEmptyOwnedProfileReportsUnknownPluginAndReleasesLock() {
        val home = Files.createTempDirectory("folderspan-cli-profile-").toFile()
        repeat(2) {
            val process = startCliProcess(home, "com.folderspan.MainKt", listOf("plugin", "run", "org.example.missing"))
            val output = captureCliProcess(process)
            val pluginsAvailable = runCatching { Class.forName("com.folderspan.plugin.PluginRuntimeManager") }.isSuccess
            assertEquals(if (pluginsAvailable) 2 else 1, process.exitValue(), output)
            assertTrue(output.contains(if (pluginsAvailable) "未找到已安装的插件" else "未包含插件运行模块"), output)
            val evidence = File(System.getProperty("java.io.tmpdir"), "paid-plugin-desktop-cli-20261105/formal-main-$it")
            evidence.mkdirs()
            evidence.resolve("stdout.log").writeText(output)
            evidence.resolve("process.txt").writeText("pid=${process.pid()}\nexitCode=${process.exitValue()}\nprofile=${home.absolutePath}\nalive=${process.isAlive}\n")
            assertFalse(output.contains("Exception"), output)
            assertFalse(output.contains("退款"), output)
        }
        val lock = com.folderspan.runtime.FolderSpanInstanceLock.tryAcquire(home.resolve("data/FolderSpan").toPath())
        assertTrue(lock != null); lock.close()
    }
}

internal fun startCliProcess(profile: File, main: String, args: List<String>): Process {
    profile.mkdirs()
    profile.resolve("tmp").mkdirs()
    val java = File(System.getProperty("java.home"), "bin/java").absolutePath
    val paths = linkedSetOf<String>()
    var loader: ClassLoader? = DesktopPluginCliTest::class.java.classLoader
    while (loader != null) {
        (loader as? URLClassLoader)?.urLs?.filter { it.protocol == "file" }?.forEach { paths += File(it.toURI()).path }
        loader = loader.parent
    }
    System.getProperty("java.class.path").split(File.pathSeparator).filter(String::isNotBlank).forEach { paths += it }
    val classpath = paths.joinToString(File.pathSeparator)
    val classpathArgs = if (File.separatorChar == '\\') {
        val file = profile.resolve("classpath.args")
        file.writeText("-cp \"${classpath.replace('\\', '/')}\"")
        listOf("@${file.absolutePath}")
    } else listOf("-cp", classpath)
    val process = ProcessBuilder(listOf(java, "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8",
        "-Dstderr.encoding=UTF-8", "-Djava.awt.headless=true", "-Duser.home=${profile.resolve("home")}",
        "-Djava.util.prefs.userRoot=${profile.resolve("prefs")}", "-Djava.util.prefs.systemRoot=${profile.resolve("system-prefs")}",
        "-Djava.io.tmpdir=${profile.resolve("tmp")}") + classpathArgs + main + args)
    process.environment().apply {
        remove("DISPLAY"); remove("WAYLAND_DISPLAY")
        put("XDG_DATA_HOME", profile.resolve("data").absolutePath)
        if (File.separatorChar == '\\') put("APPDATA", profile.resolve("data").absolutePath)
        put("XDG_CACHE_HOME", profile.resolve("cache").absolutePath)
    }
    process.redirectErrorStream(true)
    profile.resolve("launch-command.txt").writeText(process.command().joinToString("\n") + "\nDISPLAY=<unset>\nWAYLAND_DISPLAY=<unset>\n")
    return process.start()
}

internal fun captureCliProcess(process: Process): String {
    val output = StringBuilder()
    val reader = Thread { process.inputStream.bufferedReader().use { output.append(it.readText()) } }.apply { isDaemon = true; start() }
    try {
        assertTrue(process.waitFor(45, TimeUnit.SECONDS), "CLI 子进程启动/退出超时")
        reader.join(2_000)
        return output.toString()
    } finally {
        if (process.isAlive) { process.destroy(); if (!process.waitFor(5, TimeUnit.SECONDS)) { process.destroyForcibly(); process.waitFor(5, TimeUnit.SECONDS) } }
        reader.join(2_000)
        assertFalse(process.isAlive)
    }
}
