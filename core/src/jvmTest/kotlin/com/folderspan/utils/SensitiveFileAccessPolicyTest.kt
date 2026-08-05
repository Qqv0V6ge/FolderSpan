package com.folderspan.utils

import com.folderspan.cleanup.resolveDesktopApplicationDataDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SensitiveFileAccessPolicyTest {
    @Test
    fun classifyMarksSensitiveRootsAndDescendantsWithoutMatchingSimilarPrefixes() {
        val rules = listOf(
            SensitivePathRule(
                path = "/private/database",
                sensitivity = FileSensitivity.Critical,
                category = "database",
            ),
            SensitivePathRule(
                path = "/private/cache",
                sensitivity = FileSensitivity.Sensitive,
                category = "cache",
            ),
        )

        val database = SensitiveFileAccessPolicy.classify("/private/database/main.db", "/", rules)
        val cache = SensitiveFileAccessPolicy.classify("/private/other/../cache/item", "/", rules)
        val ordinary = SensitiveFileAccessPolicy.classify("/private/database-copy/main.db", "/", rules)

        assertEquals(FileSensitivity.Critical, database.sensitivity)
        assertEquals("database", database.category)
        assertEquals(FileSensitivity.Sensitive, cache.sensitivity)
        assertEquals("cache", cache.category)
        assertEquals(FileSensitivity.None, ordinary.sensitivity)
    }

    @Test
    fun classifyFailsClosedForMalformedPaths() {
        val classification = SensitiveFileAccessPolicy.classify(
            path = "relative/file.txt",
            separator = "/",
            rules = emptyList(),
        )

        assertEquals(FileSensitivity.Critical, classification.sensitivity)
        assertEquals("invalid_path", classification.category)
        assertFalse(classification.isValid)
    }

    @Test
    fun classifyUsesCaseInsensitiveWindowsPathComparison() {
        val classification = SensitiveFileAccessPolicy.classify(
            path = "C:\\APP\\PRIVATE\\Token.bin",
            separator = "\\",
            rules = listOf(
                SensitivePathRule(
                    path = "c:\\app\\private",
                    sensitivity = FileSensitivity.Critical,
                    category = "credentials",
                )
            ),
        )

        assertEquals(FileSensitivity.Critical, classification.sensitivity)
        assertEquals("credentials", classification.category)
    }

    @Test
    fun desktopApplicationDataIsProtectedButHomeRootIsNotBlanketBlocked() {
        val applicationData = SensitiveFileAccessPolicy.classify(
            resolveDesktopApplicationDataDirectory().resolve("folderspan.db").toString()
        )
        val home = SensitiveFileAccessPolicy.classify(PathUtils.getHomePath())

        assertTrue(applicationData.isProtected)
        assertEquals("application_private_data", applicationData.category)
        assertEquals(FileSensitivity.None, home.sensitivity)
    }
}
