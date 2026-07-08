package app.filemanager.ui.components.file

import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.DiskMenuPermission
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FileCardMenuTest {
    @Test
    fun fileCardMenuCompositionDoesNotRequireNavigator() {
        assertEquals(false, shouldRequireNavigatorForFileCardMenuComposition())
    }

    @Test
    fun fileCardMenuTriggerShowsForSelectedCardInSelectionMode() {
        assertTrue(
            shouldShowFileCardMenuTrigger(
                isSelectionMode = true,
                isSelected = true
            )
        )
    }

    @Test
    fun fileCardMenuTriggerShowsForUnselectedCardInSelectionMode() {
        assertTrue(
            shouldShowFileCardMenuTrigger(
                isSelectionMode = true,
                isSelected = false
            )
        )
    }

    @Test
    fun fileCardMenuPermissionOmitsPasteWhenCurrentSelectionContainsFolder() {
        val permission = resolveFileCardMenuPermission(
            basePermission = allMenuPermissions,
            file = file(path = "/target"),
            selectedFiles = listOf(file(path = "/folder", isDirectory = true)),
            isPasteCopyFile = true,
            isPasteMoveFile = false,
            hasNavigator = true
        )

        assertFalse(permission.paste)
    }

    @Test
    fun fileCardMenuPermissionOmitsPasteWhenCurrentSelectionHasMultipleItems() {
        val permission = resolveFileCardMenuPermission(
            basePermission = allMenuPermissions,
            file = file(path = "/target"),
            selectedFiles = listOf(file(path = "/one"), file(path = "/two")),
            isPasteCopyFile = true,
            isPasteMoveFile = false,
            hasNavigator = true
        )

        assertFalse(permission.paste)
    }

    @Test
    fun fileCardMenuPermissionKeepsPasteForSingleSelectedFileAndUncheckedTarget() {
        val permission = resolveFileCardMenuPermission(
            basePermission = allMenuPermissions,
            file = file(path = "/target"),
            selectedFiles = listOf(file(path = "/source")),
            isPasteCopyFile = true,
            isPasteMoveFile = false,
            hasNavigator = true
        )

        assertTrue(permission.paste)
    }

    private val allMenuPermissions = DiskMenuPermission(
        paste = true,
        copy = true,
        move = true,
        delete = true,
        rename = true,
        setting = true,
        favorite = true,
        share = true,
        info = true
    )

    private fun file(
        path: String,
        isDirectory: Boolean = false,
        protocol: FileProtocol = FileProtocol.Local,
    ) = FileSimpleInfo(
        name = path.substringAfterLast('/').ifEmpty { path },
        isDirectory = isDirectory,
        isHidden = false,
        path = path,
        mineType = "",
        size = 0,
        createdDate = 0,
        updatedDate = 0,
        protocol = protocol
    )
}
