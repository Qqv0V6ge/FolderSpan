package com.folderspan.ui

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppDrawerStructureTest {

    @Test
    fun drawerMoreOptionsUsesDedicatedMenuIconInsteadOfSettingsIcon() {
        val source = readProjectFile("app/shared/src/commonMain/kotlin/com/folderspan/ui/components/drawer/AppDrawer.kt")

        assertTrue(
            source.contains("Icon(Icons.Default.MoreVert, contentDescription = AppStrings.ui_more_options)"),
            "More options should use a dedicated more-options icon"
        )
        assertFalse(
            source.contains("Icon(Icons.Default.Settings, contentDescription = AppStrings.ui_more_options)"),
            "More options should not look like the settings shortcut"
        )
    }

    @Test
    fun moreOptionsDropdownContainsBottomExitItemThatExitsApp() {
        val source = readProjectFile("app/shared/src/commonMain/kotlin/com/folderspan/ui/components/drawer/AppDrawer.kt")
        val dropdownSource = source.substringAfter("private fun MoreOptionsDropdown")
        val settingsLabelIndex = dropdownSource.indexOf("Text(AppStrings.settings_title)")
        val exitLabelIndex = dropdownSource.indexOf("Text(AppStrings.ui_exit_software)")
        val exitCallIndex = dropdownSource.indexOf("exitApp()", startIndex = exitLabelIndex.coerceAtLeast(0))

        assertTrue(source.contains("import com.folderspan.crash.exitApp"), "AppDrawer should import exitApp")
        assertTrue(
            source.contains("Icons.AutoMirrored.Filled.ExitToApp"),
            "Exit item should use the non-deprecated auto-mirrored exit icon"
        )
        assertTrue(
            dropdownSource.contains("leadingIcon = { Icon(Icons.AutoMirrored.Filled.ExitToApp, null) }"),
            "Exit item should be part of MoreOptionsDropdown"
        )
        assertTrue(exitLabelIndex > settingsLabelIndex, "Exit item should be the bottom item in MoreOptionsDropdown")
        assertTrue(exitCallIndex > exitLabelIndex, "Exit item should call exitApp()")
    }

    @Test
    fun clipboardOpenDoesNotLogClipboardValues() {
        val source = readProjectFile(
            "app/shared/src/commonMain/kotlin/com/folderspan/ui/components/drawer/AppDrawerClipboard.kt"
        )

        assertFalse(source.contains("Clipboard text: \$text"))
        assertFalse(source.contains("Clipboard file: \$path"))
        assertFalse(source.contains("Clipboard URL: \$url"))
    }

    @Test
    fun accountAvatarDoesNotUseGenericRemoteImageLoader() {
        val source = readProjectFile("app/shared/src/commonMain/kotlin/com/folderspan/ui/components/drawer/AppDrawer.kt")

        assertFalse(
            source.contains("rememberImagePainter(avatarUrl)"),
            "Backend-controlled avatar URLs must not reach the generic network image loader"
        )
    }

    private fun readProjectFile(relativePath: String): String {
        return Files.readString(projectRoot().resolve(relativePath))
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
