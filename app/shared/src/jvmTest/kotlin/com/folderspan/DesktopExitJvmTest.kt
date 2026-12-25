package com.folderspan

import com.folderspan.crash.awaitDesktopExit
import com.folderspan.crash.exitApp
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.awt.EventQueue
import java.io.File
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopExitJvmTest {
    @Test
    fun exitFromEventThreadAllowsShutdownCleanupOnThatThread() {
        val directory = Files.createTempDirectory("folderspan-desktop-exit")
        val classpath = buildList {
            addAll(System.getProperty("java.class.path").split(File.pathSeparator))
            generateSequence(javaClass.classLoader) { it.parent }
                .filterIsInstance<URLClassLoader>()
                .flatMap { it.urLs.asSequence() }
                .forEach { add(Path.of(it.toURI()).toString()) }
        }.distinct().joinToString(File.pathSeparator)
        val argsFile = directory.resolve("java.args")
        val args = listOf("-Djava.awt.headless=true", "-cp", classpath, DesktopExitProbe::class.java.name)
        Files.writeString(argsFile, args.joinToString("\n") { arg ->
            "\"" + arg.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        })
        val log = directory.resolve("exit.log")
        try {
            val process = ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "@$argsFile")
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start()
            try {
                assertTrue(process.waitFor(10, TimeUnit.SECONDS), "Desktop exit timed out:\n${Files.readString(log)}")
                assertEquals(0, process.exitValue(), Files.readString(log))
                assertContains(Files.readString(log), "Desktop exit signal received")
                assertContains(Files.readString(log), "UI cleanup completed")
            } finally {
                if (process.isAlive) {
                    process.destroyForcibly()
                    check(process.waitFor(5, TimeUnit.SECONDS))
                }
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}

object DesktopExitProbe {
    @JvmStatic
    fun main(args: Array<String>) {
        Runtime.getRuntime().addShutdownHook(Thread({
            EventQueue.invokeAndWait { println("UI cleanup completed") }
        }, "desktop-exit-test-cleanup"))
        EventQueue.invokeAndWait { exitApp() }
        // The desktop window normally receives this signal outside the event callback.
        runBlocking { withTimeout(5_000) { awaitDesktopExit() } }
        println("Desktop exit signal received")
    }
}
