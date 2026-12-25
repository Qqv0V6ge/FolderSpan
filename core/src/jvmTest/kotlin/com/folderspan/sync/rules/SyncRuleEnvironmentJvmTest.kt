package com.folderspan.sync.rules

import com.folderspan.service.webui.webUiSyncRuleDirectories
import com.folderspan.test.runSuspendTest
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SyncRuleEnvironmentJvmTest {
    @Test
    fun nativeFoldersAndRevokedRootsAreCheckedOnTheCurrentDesktop() = runSuspendTest {
        val native = when {
            System.getProperty("os.name").startsWith("Windows") -> windowsSyncRuleDirectories(null)
            System.getProperty("os.name").startsWith("Mac") -> macSyncRuleDirectories()
            else -> linuxSyncRuleDirectories(Path.of(System.getProperty("user.home")), null, null)
        }
        assertTrue(Path.of(native.getValue("home")).isAbsolute)
        val root = createTempDirectory("folderspan-rule-授权-").toRealPath()
        try {
            val child = Files.createDirectory(root.resolve("相册 2026"))
            val candidates = mapOf("pictures" to child.toString())
            assertEquals(candidates, accessibleSyncRuleDirectories(candidates, listOf(root)))
            assertTrue(accessibleSyncRuleDirectories(candidates, emptyList()).isEmpty())
            Files.delete(child)
            assertTrue(accessibleSyncRuleDirectories(candidates, listOf(root)).isEmpty())
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun xdgDirectoryRedirectsPreserveUnicodeAndUseTheConfiguredFile() = runSuspendTest {
        val root = createTempDirectory("folderspan-rule-xdg-")
        try {
            val home = Files.createDirectory(root.resolve("home"))
            val xdg = Files.createDirectory(root.resolve("configuration"))
            val docs = Files.createDirectory(root.resolve("已重定向的文档"))
            val pictures = Files.createDirectory(home.resolve("相册"))
            Files.writeString(
                xdg.resolve("user-dirs.dirs"),
                """
                XDG_DOCUMENTS_DIR="$docs"
                XDG_PICTURES_DIR="${'$'}HOME/相册" # User configured
                XDG_DOWNLOAD_DIR="${'$'}HOME"
                XDG_MUSIC_DIR="${'$'}OTHER/music"
                """.trimIndent().replace("\\", "\\\\"),
            )
            assertEquals(
                mapOf("home" to home.toString(), "documents" to docs.toString(), "pictures" to pictures.toString(), "photos" to pictures.toString()),
                accessibleSyncRuleDirectories(linuxSyncRuleDirectories(home, xdg.toString(), null)),
            )
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun deletedUnauthorizedAndAliasedDirectoriesAreOmittedFromWebCandidates() = runSuspendTest {
        val root = createTempDirectory("folderspan-rule-scope-").toRealPath()
        try {
            val scope = Files.createDirectory(root.resolve("authorization"))
            val visible = Files.createDirectory(scope.resolve("合法目录"))
            val privateDir = Files.createDirectory(root.resolve("authorization-other"))
            val removed = Files.createDirectory(scope.resolve("removed"))
            Files.delete(removed)
            val candidates = mutableMapOf(
                "downloads" to visible.toString(),
                "home" to privateDir.toString(),
                "documents" to removed.toString(),
                "temporary" to root.toString(),
            )
            runCatching { Files.createSymbolicLink(scope.resolve("alias"), privateDir) }.getOrNull()?.let {
                candidates["pictures"] = it.toString()
            }
            assertEquals(mapOf("downloads" to visible.toString()), webUiSyncRuleDirectories(candidates, listOf(scope.toString())))
            assertTrue(webUiSyncRuleDirectories(candidates, emptyList()).isEmpty())
            assertTrue(checkRuleDirectory(visible.toString(), write = true))
            assertFalse(checkRuleDirectory(removed.toString(), write = false))
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun invalidRelativeAndDisabledXdgDirectoriesDoNotWidenTheCandidate() {
        val home = Path.of(System.getProperty("user.home"))
        val directories = parseXdgSyncRuleDirectories(
            """
            XDG_DOCUMENTS_DIR="${'$'}HOME"
            XDG_DOWNLOAD_DIR="relative/downloads"
            XDG_PICTURES_DIR="${'$'}HOME/以前的相册"
            XDG_PICTURES_DIR="${'$'}HOME/${'$'}UNSUPPORTED"
            XDG_MUSIC_DIR="${'$'}HOME/Musique\${'$'}"
            XDG_VIDEOS_DIR="${'$'}HOME/../"
            """.trimIndent(),
            home,
        )
        assertEquals(mapOf("music" to home.resolve("Musique${'$'}").toString()), directories)
    }
}
