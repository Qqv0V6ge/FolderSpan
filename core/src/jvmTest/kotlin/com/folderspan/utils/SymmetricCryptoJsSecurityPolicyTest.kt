package com.folderspan.utils

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SymmetricCryptoJsSecurityPolicyTest {
    @Test
    fun javascriptCredentialEncryptionUsesFailClosedSecureRandomSource() {
        val source = Files.readString(
            projectRoot().resolve("core/src/jsMain/kotlin/com/folderspan/utils/SymmetricCrypto.js.kt")
        )

        assertTrue(
            source.contains("secureRandomBytes(CryptoParameters.ivSize)"),
            "JavaScript credential encryption must use the shared fail-closed CSPRNG",
        )
        assertFalse(
            source.contains("kotlin.random.Random") || source.contains("Random.nextBytes"),
            "JavaScript credential encryption must not fall back to a predictable PRNG",
        )
    }

    private fun projectRoot(): Path {
        var current: Path? = Path.of("").toAbsolutePath()
        while (current != null) {
            if (Files.exists(current.resolve("settings.gradle.kts"))) {
                return current
            }
            current = current.parent
        }
        error("Could not locate project root")
    }
}
