package com.folderspan.pro.presentation.screen.feedback

import com.folderspan.pro.domain.model.FeedbackDownload
import com.folderspan.pro.domain.model.FeedbackUpload
import com.folderspan.pro.domain.model.MAX_FEEDBACK_ATTACHMENT_BYTES
import java.nio.file.Files
import java.util.Comparator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FeedbackAttachmentPolicyTest {
    @Test
    fun acceptsSupportedTypeAndSanitizesPath() {
        val result = validateFeedbackUpload(
            FeedbackUpload("../folder/report.pdf", "", byteArrayOf(1, 2)),
        ).getOrThrow()

        assertEquals("report.pdf", result.fileName)
        assertEquals("application/pdf", result.contentType)
    }

    @Test
    fun rejectsUnsupportedTypeAndOversizedFile() {
        assertTrue(validateFeedbackUpload(FeedbackUpload("script.exe", "", byteArrayOf())).isFailure)
        assertTrue(
            validateFeedbackUpload(
                FeedbackUpload("large.txt", "text/plain", ByteArray((MAX_FEEDBACK_ATTACHMENT_BYTES + 1).toInt())),
            ).isFailure,
        )
    }

    @Test
    fun filenameFallbackRemovesPathsAndControls() {
        assertEquals("safe.log", sanitizeFeedbackAttachmentFileName("../bad\u0000/safe.log"))
        assertEquals(null, sanitizeFeedbackAttachmentFileName(".."))
    }

    @Test
    fun desktopAdapterReadsAndSavesSupportedFiles() {
        val directory = Files.createTempDirectory("feedback-attachment-test-")
        try {
            val source = directory.resolve("diagnostic.log")
            Files.write(source, byteArrayOf(1, 2, 3))

            val upload = readDesktopFeedbackUpload(source).getOrThrow()
            assertEquals("diagnostic.log", upload.fileName)
            assertTrue(upload.bytes.contentEquals(byteArrayOf(1, 2, 3)))

            val destination = directory.resolve("saved.log")
            assertTrue(
                saveDesktopFeedbackDownload(
                    destination,
                    FeedbackDownload("saved.log", "text/plain", byteArrayOf(4, 5)),
                ).getOrThrow(),
            )
            assertTrue(Files.readAllBytes(destination).contentEquals(byteArrayOf(4, 5)))
        } finally {
            Files.walk(directory).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
            }
        }
    }
}
