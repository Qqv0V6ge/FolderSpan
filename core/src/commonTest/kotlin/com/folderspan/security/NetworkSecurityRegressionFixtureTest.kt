package com.folderspan.security

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NetworkSecurityRegressionFixtureTest {
    @Test
    fun protocolRelativePathsRejectEscapeAndDoubleDecodeInputs() {
        val unsafePaths = listOf(
            "/absolute",
            "\\\\server\\share",
            "C:\\Windows\\system.ini",
            "../escape",
            "nested/../escape",
            "nested\\..\\escape",
            "nested//empty",
            "nested/%2F/escape",
            "nested/%5c/escape",
            "%2e%2e/escape",
            "%252e%252e/escape",
            "name\u0000suffix",
            "name\r\nsuffix",
        )

        unsafePaths.forEach { path ->
            assertFailsWith<SecurityBoundaryException>("path=$path") {
                UntrustedRelativePath.parse(path)
            }
        }

        assertEquals(
            listOf("目录", "résumé 2026.txt"),
            UntrustedRelativePath.parse("目录/résumé 2026.txt").segments,
        )
    }

    @Test
    fun missingOrUnmatchedSftpTrustFailsClosed() {
        assertFalse(
            SftpTrustPolicy.evaluate(
                endpoint = NormalizedRemoteEndpoint("files.example.test", 22),
                knownHosts = "",
            ).trusted,
        )
        assertFalse(
            SftpTrustPolicy.evaluate(
                endpoint = NormalizedRemoteEndpoint("files.example.test", 22),
                knownHosts = "other.example.test ssh-ed25519 AAAATEST",
            ).trusted,
        )
        assertFalse(
            SftpTrustPolicy.evaluate(
                endpoint = NormalizedRemoteEndpoint("files.example.test", 2222),
                knownHosts = "files.example.test ssh-ed25519 AAAATEST",
            ).trusted,
        )
    }

    @Test
    fun generatedScriptValuesAreEncodedAsInertData() {
        val malicious = "name ' \" ${'$'}(touch /tmp/pwned) | & >\r\n目录"

        ShellArtifactTarget.entries.forEach { target ->
            val encoded = ShellArtifactValueCodec.encode(target, malicious)

            assertTrue(encoded.all { char -> char.isLetterOrDigit() || char == '-' || char == '_' })
            assertFalse(encoded.contains("touch"))
            assertFalse(encoded.contains('\r'))
            assertFalse(encoded.contains('\n'))
            assertEquals(malicious, ShellArtifactValueCodec.decode(encoded))
        }
    }
}
