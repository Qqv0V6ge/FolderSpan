package com.folderspan.service.http.server.linkshare

import com.folderspan.security.SecurityBoundaryException
import com.folderspan.shared.generated.resources.Res
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.io.path.absolutePathString
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.io.path.exists
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LinkShareGeneratedArtifactExecutionTest {
    @Test
    fun bashArtifactRejectsTraversalNamesReturnedByShareManifest() = runBlocking {
        val workDir = Files.createTempDirectory("folderspan-script-name-test")
        try {
            val escapedTarget = workDir.resolve("escaped-by-name")
            val template = Res.readBytes("files/share-file/shell/script.sh").decodeToString()
            val rendered = renderLinkShareShellTemplate(
                template = template,
                apiServer = "https://127.0.0.1:1205",
                sessionToken = "abcdefghijklmnopqrstuvwxyz012345",
                requestPath = "/",
            )
            val fakeBin = workDir.resolve("bin").createDirectories()
            val fakeCurl = fakeBin.resolve("curl").createFile()
            fakeCurl.writeText(
                """
                |#!/bin/sh
                |output=""
                |previous=""
                |for argument in "${'$'}@"; do
                |  if [ "${'$'}previous" = "-o" ]; then
                |    output="${'$'}argument"
                |  fi
                |  previous="${'$'}argument"
                |done
                |if [ -n "${'$'}output" ]; then
                |  : > "${'$'}output"
                |else
                |  printf '%s' '[{"name":"../escaped-by-name","isDirectory":false,"path":"/download"}]'
                |fi
                |""".trimMargin()
            )
            assertTrue(fakeCurl.toFile().setExecutable(true))
            val script = workDir.resolve("download.sh").createFile()
            script.writeText(rendered)
            assertTrue(script.toFile().setExecutable(true))

            val process = ProcessBuilder("bash", script.absolutePathString())
                .directory(workDir.toFile())
                .redirectErrorStream(true)
                .apply {
                    environment()["PATH"] =
                        fakeBin.absolutePathString() + ":" + environment().getValue("PATH")
                }
                .start()
            val completed = process.waitFor(10, TimeUnit.SECONDS)
            if (!completed) process.destroyForcibly()
            val output = process.inputStream.bufferedReader().readText()

            assertTrue(completed, output)
            assertEquals(0, process.exitValue(), output)
            assertFalse(escapedTarget.exists(), output)
            assertTrue(output.contains("拒绝不安全的远端名称"), output)
        } finally {
            workDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun bashArtifactTreatsAdversarialRequestPathAsInertData() = runBlocking {
        val workDir = Files.createTempDirectory("folderspan-script-test")
        try {
            val marker = workDir.resolve("command-was-executed")
            val maliciousPath = buildString {
                append("/space ' \" ")
                append("\$(touch ")
                append(marker.absolutePathString())
                append(") \$HOME | pipe > redirect\r\n目录\\windows")
            }
            val template = Res.readBytes("files/share-file/shell/script.sh").decodeToString()
            val rendered = renderLinkShareShellTemplate(
                template = template,
                apiServer = "https://127.0.0.1:1205",
                sessionToken = "abcdefghijklmnopqrstuvwxyz012345",
                requestPath = maliciousPath,
            )

            assertFalse(rendered.contains("\$(touch"))
            assertFalse(rendered.contains("\r\n目录"))
            assertFalse(rendered.contains("%24%28touch"))
            assertFalse(rendered.contains("#ROOT_PATH#"))
            assertFalse(rendered.contains("#LINK_SHARE_SESSION_TOKEN#"))

            val fakeBin = workDir.resolve("bin").createDirectories()
            val fakeCurl = fakeBin.resolve("curl").createFile()
            fakeCurl.writeText(
                """
                |#!/bin/sh
                |output=""
                |previous=""
                |for argument in "${'$'}@"; do
                |  if [ "${'$'}previous" = "-o" ]; then
                |    output="${'$'}argument"
                |  fi
                |  previous="${'$'}argument"
                |done
                |if [ -n "${'$'}output" ]; then
                |  : > "${'$'}output"
                |else
                |  printf '[]'
                |fi
                |""".trimMargin()
            )
            assertTrue(fakeCurl.toFile().setExecutable(true))

            val script = workDir.resolve("download.sh").createFile()
            script.writeText(rendered)
            assertTrue(script.toFile().setExecutable(true))

            val process = ProcessBuilder("bash", script.absolutePathString())
                .directory(workDir.toFile())
                .redirectErrorStream(true)
                .apply {
                    environment()["PATH"] =
                        fakeBin.absolutePathString() + ":" + environment().getValue("PATH")
                }
                .start()
            val completed = process.waitFor(10, TimeUnit.SECONDS)
            if (!completed) process.destroyForcibly()
            val output = process.inputStream.bufferedReader().readText()

            assertTrue(completed, output)
            assertEquals(0, process.exitValue(), output)
            assertFalse(marker.exists(), output)
        } finally {
            workDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun manifestRejectsValuesOutsidePortableSafeAlphabet() {
        val template = "#API_SERVER# #LINK_SHARE_SESSION_TOKEN# #ROOT_PATH#"

        assertFailsWith<SecurityBoundaryException> {
            renderLinkShareShellTemplate(
                template = template,
                apiServer = "https://safe.test/\"; touch injected",
                sessionToken = "abcdefghijklmnopqrstuvwxyz012345",
                requestPath = "/",
            )
        }
        assertFailsWith<SecurityBoundaryException> {
            renderLinkShareShellTemplate(
                template = template,
                apiServer = "https://safe.test",
                sessionToken = "safe-token\r\nInjected: yes",
                requestPath = "/",
            )
        }
    }
}
