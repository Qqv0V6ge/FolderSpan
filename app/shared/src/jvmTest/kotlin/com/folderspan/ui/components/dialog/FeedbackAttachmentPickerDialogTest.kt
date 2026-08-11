package com.folderspan.ui.components.dialog

import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.pro.domain.model.FeedbackDownload
import com.folderspan.pro.domain.model.MAX_FEEDBACK_ATTACHMENT_BYTES
import com.folderspan.pro.presentation.screen.feedback.LocalFeedbackAttachmentPicker
import com.folderspan.pro.presentation.screen.feedback.LocalFeedbackAttachmentSaver
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import strings.AppStrings
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class FeedbackAttachmentPickerDialogTest {
    @Test
    fun providerOpensFolderSpanFileSelector() = runComposeUiTest {
        setContent {
            MaterialTheme {
                FeedbackAttachmentPickerProvider {
                    val picker = LocalFeedbackAttachmentPicker.current
                    Button(onClick = { picker?.select {} }) {
                        Text("open-app-file-selector")
                    }
                }
            }
        }

        onNodeWithText("open-app-file-selector").performClick()
        onNodeWithText(AppStrings.ui_feedback_upload_attachment).assertIsDisplayed()
        onNodeWithText(AppStrings.ui_cancel).assertIsDisplayed()
    }

    @Test
    fun downloadSaverOpensFolderSpanDirectorySelectorAndCancelDoesNotSave() = runComposeUiTest {
        var saved: Boolean? = null
        setContent {
            MaterialTheme {
                FeedbackAttachmentPickerProvider {
                    val saver = LocalFeedbackAttachmentSaver.current
                    Button(
                        onClick = {
                            saver?.save(
                                FeedbackDownload(
                                    fileName = "diagnostic.log",
                                    contentType = "text/plain",
                                    bytes = "diagnostic".encodeToByteArray(),
                                ),
                            ) { result -> saved = result.getOrThrow() }
                        },
                    ) {
                        Text("choose-download-folder")
                    }
                }
            }
        }

        onNodeWithText("choose-download-folder").performClick()
        onNodeWithText(AppStrings.ui_please_select_directory_save).assertIsDisplayed()
        assertEquals(null, saved)
        onNodeWithText(AppStrings.ui_cancel).performClick()
        assertEquals(false, saved)
    }

    @Test
    fun saveDownloadUsesSelectedDirectorySanitizesNameAndAvoidsOverwrite() = runTest {
        val directory = Files.createTempDirectory("feedback-download-")
        val existing = directory.resolve("diagnostic.log")
        val expectedBytes = "downloaded".encodeToByteArray()
        try {
            Files.write(existing, "existing".encodeToByteArray())

            val saved = saveFeedbackAttachmentDownload(
                directory = directory.toString(),
                download = FeedbackDownload(
                    fileName = "../diagnostic.log",
                    contentType = "text/plain",
                    bytes = expectedBytes,
                ),
            ).getOrThrow()

            assertTrue(saved)
            assertContentEquals("existing".encodeToByteArray(), Files.readAllBytes(existing))
            assertContentEquals(expectedBytes, Files.readAllBytes(directory.resolve("diagnostic (1).log")))
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun selectedAppFileIsReadIntoFeedbackUpload() {
        val path = Files.createTempFile("feedback-attachment-", ".log")
        val bytes = "diagnostic".encodeToByteArray()
        try {
            Files.write(path, bytes)

            val upload = readFeedbackAttachment(file(path.toString(), path.fileName.toString(), bytes.size.toLong()))
                .getOrThrow()

            assertEquals(path.fileName.toString(), upload.fileName)
            assertEquals("", upload.contentType)
            assertContentEquals(bytes, upload.bytes)
        } finally {
            Files.deleteIfExists(path)
        }
    }

    @Test
    fun oversizedSelectionIsRejectedBeforeReading() {
        val result = readFeedbackAttachment(
            file(
                path = "/path/that/does/not/need/to/exist.log",
                name = "too-large.log",
                size = MAX_FEEDBACK_ATTACHMENT_BYTES + 1,
            ),
        )

        assertTrue(result.isFailure)
    }

    private fun file(path: String, name: String, size: Long) = FileSimpleInfo(
        name = name,
        isDirectory = false,
        isHidden = false,
        path = path,
        mineType = "log",
        size = size,
        createdDate = 0,
        updatedDate = 0,
    )
}
