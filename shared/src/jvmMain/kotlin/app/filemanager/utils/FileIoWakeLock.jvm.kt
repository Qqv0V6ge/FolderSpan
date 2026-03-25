package app.filemanager.utils

import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

actual object FileIoWakeLock {
    private val stateLock = Any()
    private var refCount = 0
    private var inhibitorProcess: Process? = null
    private val currentPid = ProcessHandle.current().pid()

    init {
        Runtime.getRuntime().addShutdownHook(
            Thread({
                forceReleaseForShutdown()
            }, "file-io-wakelock-shutdown")
        )
    }

    actual fun acquire(reason: String): FileIoWakeLockHandle {
        synchronized(stateLock) {
            refCount++
            if (inhibitorProcess?.isAlive != true) {
                inhibitorProcess = runCatching { startInhibitorProcess(reason) }
                    .onSuccess { process ->
                        if (process != null) {
                            LogKit.d("FileIoWakeLock JVM 已启用，reason=$reason, refCount=$refCount")
                        } else {
                            LogKit.w("FileIoWakeLock JVM 当前平台不支持防休眠，降级执行，reason=$reason")
                        }
                    }
                    .onFailure { error ->
                        LogKit.w("FileIoWakeLock JVM 启用失败，降级执行，reason=$reason", error)
                    }
                    .getOrNull()
            } else {
                LogKit.d("FileIoWakeLock JVM 引用增加，reason=$reason, refCount=$refCount")
            }
        }
        return JvmFileIoWakeLockHandle()
    }

    private fun releaseInternal() {
        synchronized(stateLock) {
            if (refCount <= 0) return
            refCount--
            if (refCount > 0) {
                LogKit.d("FileIoWakeLock JVM 引用减少，remaining=$refCount")
                return
            }
            destroyProcess(inhibitorProcess, "释放")
            inhibitorProcess = null
        }
    }

    private fun startInhibitorProcess(reason: String): Process? {
        val command = buildInhibitorCommand(
            osName = System.getProperty("os.name").orEmpty().lowercase(Locale.US),
            watchedPid = currentPid,
            reason = reason,
        ) ?: return null

        return try {
            ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()
        } catch (error: IOException) {
            LogKit.w("FileIoWakeLock JVM 启动平台防休眠命令失败: ${command.firstOrNull().orEmpty()}", error)
            null
        }
    }

    private fun forceReleaseForShutdown() {
        synchronized(stateLock) {
            refCount = 0
            destroyProcess(inhibitorProcess, "关闭")
            inhibitorProcess = null
        }
    }

    private fun destroyProcess(process: Process?, action: String) {
        runCatching {
            process?.destroy()
            process?.waitFor(2, TimeUnit.SECONDS)
            if (process?.isAlive == true) {
                process.destroyForcibly()
                process.waitFor(2, TimeUnit.SECONDS)
            }
            LogKit.d("FileIoWakeLock JVM 已${action}")
        }.onFailure { error ->
            LogKit.w("FileIoWakeLock JVM ${action}失败", error)
        }
    }

    private class JvmFileIoWakeLockHandle : FileIoWakeLockHandle {
        private var released = false

        override fun release() {
            if (released) return
            released = true
            releaseInternal()
        }
    }
}

internal fun buildInhibitorCommand(
    osName: String,
    watchedPid: Long,
    reason: String,
): List<String>? {
    val normalizedReason = reason
        .replace('\n', ' ')
        .replace('\r', ' ')
        .trim()
        .ifBlank { "File I/O" }
    return when {
        osName.contains("mac") || osName.contains("darwin") -> {
            listOf(
                "caffeinate",
                "-dimsu",
                "-w",
                watchedPid.toString(),
            )
        }

        osName.contains("win") -> {
            val script = buildString {
                appendLine("Add-Type -Namespace FileManager -Name NativeMethods -MemberDefinition @\"")
                appendLine("[DllImport(\"kernel32.dll\")]")
                appendLine("public static extern uint SetThreadExecutionState(uint esFlags);")
                appendLine("\"@")
                appendLine("\$flags = 0x80000001")
                appendLine("[FileManager.NativeMethods]::SetThreadExecutionState(\$flags) | Out-Null")
                appendLine("Wait-Process -Id $watchedPid")
            }
            listOf(
                "powershell",
                "-NoProfile",
                "-NonInteractive",
                "-ExecutionPolicy",
                "Bypass",
                "-Command",
                script
            )
        }

        osName.contains("linux") -> {
            listOf(
                "systemd-inhibit",
                "--what=idle:sleep",
                "--why=FileManager $normalizedReason",
                "sh",
                "-lc",
                "while kill -0 $watchedPid 2>/dev/null; do sleep 5; done"
            )
        }

        else -> null
    }
}
