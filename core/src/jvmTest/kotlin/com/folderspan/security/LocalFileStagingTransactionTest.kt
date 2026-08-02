package com.folderspan.security

import java.nio.file.Files
import kotlin.io.path.absolutePathString
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalFileStagingTransactionTest {
    @Test
    fun rollbackPreservesTheExistingFinalFile() {
        val directory = Files.createTempDirectory("local-staging-rollback")
        val finalPath = directory.resolve("target.bin")
        Files.write(finalPath, byteArrayOf(1, 2, 3))
        val transaction = LocalFileStagingTransaction(
            finalPath = finalPath.absolutePathString(),
            expectedBytes = 3L,
            token = "rollback-test",
        )

        transaction.prepare().getOrThrow()
        Files.write(java.nio.file.Path.of(transaction.stagingPath), byteArrayOf(9))
        transaction.rollback()

        assertContentEquals(byteArrayOf(1, 2, 3), Files.readAllBytes(finalPath))
        assertFalse(Files.exists(java.nio.file.Path.of(transaction.stagingPath)))
    }

    @Test
    fun commitPublishesOnlyAnExactLengthStagedFile() {
        val directory = Files.createTempDirectory("local-staging-commit")
        val finalPath = directory.resolve("target.bin")
        Files.write(finalPath, byteArrayOf(1, 2, 3))
        val transaction = LocalFileStagingTransaction(
            finalPath = finalPath.absolutePathString(),
            expectedBytes = 4L,
            token = "commit-test",
        )

        transaction.prepare().getOrThrow()
        Files.write(java.nio.file.Path.of(transaction.stagingPath), byteArrayOf(4, 5, 6, 7))

        assertTrue(transaction.commit().getOrThrow())
        assertContentEquals(byteArrayOf(4, 5, 6, 7), Files.readAllBytes(finalPath))
    }
}
