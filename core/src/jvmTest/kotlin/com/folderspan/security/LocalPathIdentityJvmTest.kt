package com.folderspan.security

import kotlin.io.path.createDirectories
import kotlin.io.path.createSymbolicLinkPointingTo
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

class LocalPathIdentityJvmTest {
    @Test
    fun symlinkAliasResolvesToTheSameComparisonIdentity() {
        val directory = createTempDirectory("folderspan-sync-identity")
        val source = directory.resolve("source").createDirectories()
        val alias = directory.resolve("alias").createSymbolicLinkPointingTo(source)

        assertEquals(
            canonicalLocalPathForSecurityComparison(source.toString()).getOrThrow(),
            canonicalLocalPathForSecurityComparison(alias.toString()).getOrThrow(),
        )
        directory.toFile().deleteRecursively()
    }
}
