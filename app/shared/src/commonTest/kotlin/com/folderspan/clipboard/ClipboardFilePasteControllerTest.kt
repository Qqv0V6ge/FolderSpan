package com.folderspan.clipboard

import strings.AppStrings

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.Local
import com.folderspan.ui.state.file.ExternalFileImportFailure
import com.folderspan.ui.state.file.ExternalFileImportResult
import com.folderspan.ui.state.file.ExternalFileImportTarget
import com.folderspan.ui.state.file.ExternalFileImportTargetCapture
import com.folderspan.ui.state.file.PreparedExternalFileBatch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame

class ClipboardFilePasteControllerTest {
    @Test
    fun permissionFailureDoesNotReadClipboard() = runTest {
        var clipboardRead = false

        val result = executeClipboardFilePaste(
            captureTarget = {
                ExternalFileImportTargetCapture(failure = ExternalFileImportFailure.PermissionDenied)
            },
            reader = {
                clipboardRead = true
                PreparedExternalFileBatch()
            },
            importBatch = { _, _ -> error(AppStrings.ui_test_clipboard_file_paste_controller_should_not_import) },
        )

        assertFalse(clipboardRead)
        assertEquals(ExternalFileImportFailure.PermissionDenied, result.failure)
    }

    @Test
    fun importerReceivesTheTargetCapturedBeforeClipboardRead() = runTest {
        val captured = target("/captured")
        val navigatedElsewhere = target("/later")
        var currentTarget = captured
        var importedTarget: ExternalFileImportTarget? = null

        executeClipboardFilePaste(
            captureTarget = { ExternalFileImportTargetCapture(target = currentTarget) },
            reader = {
                currentTarget = navigatedElsewhere
                PreparedExternalFileBatch(files = listOf(file("source.txt", "/source.txt")))
            },
            importBatch = { target, _ ->
                importedTarget = target
                ExternalFileImportResult(taskKeys = listOf(1L), acceptedCount = 1)
            },
        )

        assertSame(captured, importedTarget)
    }

    private fun target(path: String): ExternalFileImportTarget = ExternalFileImportTarget(
        desk = Local(),
        destination = file(path.substringAfterLast('/'), path, isDirectory = true),
        capturedPath = path,
    )

    private fun file(name: String, path: String, isDirectory: Boolean = false) = FileSimpleInfo(
        name = name,
        isDirectory = isDirectory,
        isHidden = false,
        path = path,
        mineType = if (isDirectory) "" else "text/plain",
        size = 1,
        createdDate = 1,
        updatedDate = 1,
        protocol = FileProtocol.Local,
    )
}
