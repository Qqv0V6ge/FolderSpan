package com.folderspan.ui.screen.file

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.folderspan.test.ChineseLocalizationTest
import com.folderspan.ui.state.file.*
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import strings.AppStrings

@OptIn(ExperimentalTestApi::class)
class CopyDestinationUiTest : ChineseLocalizationTest() {
    @Test fun resourceListKeepsThePrimaryActionReachableAtAllSixSizes() {
        listOf(360 to 800, 640 to 360, 720 to 900, 1024 to 768, 1366 to 900, 1600 to 900).forEachIndexed { index, size ->
            runSkikoComposeUiTest(size = Size(size.first.toFloat(), size.second.toFloat())) {
                setContent { MaterialTheme(colorScheme = if (index % 2 == 0) lightColorScheme() else darkColorScheme()) { CopyDestinationSample() } }
                onNodeWithTag("copy-submit").assertIsDisplayed().assertIsEnabled()
                onNodeWithTag("copy-target-list").assertIsDisplayed()
                onNodeWithTag("copy-target-list").performScrollToNode(hasTestTag("copy-add-directory"))
                onNodeWithTag("copy-add-directory").assertIsDisplayed()
                onNodeWithTag("copy-search").assertDoesNotExist()
                onNodeWithTag("copy-selected-list").assertDoesNotExist()
                onNodeWithText("GB", substring = true).assertDoesNotExist()
                onNodeWithTag("copy-target-list").performScrollToIndex(0)
                val file = File("build/reports/copy-destination/${size.first}x${size.second}.png")
                file.parentFile.mkdirs()
                ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
            }
        }
    }

    @Test fun touchAndKeyboardSelectTheResourceWithoutOpeningDirectoryNavigation() = runSkikoComposeUiTest(size = Size(540f, 800f)) {
        val (state, targets) = sampleCopyDestinationState()
        state.remove(state.selected.value.single().directory)
        var submitted = 0
        setContent { MaterialTheme { TestPage(state, targets, onSubmit = { submitted++ }) } }
        onNodeWithTag("copy-submit").assertIsNotEnabled()
        onNodeWithText("本机", substring = false).performTouchInput { click() }
        onNodeWithTag("copy-submit").assertIsEnabled()
        onNodeWithText("本机", substring = false).performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        onNodeWithText("本机", substring = false).performKeyInput { pressKey(Key.Spacebar) }
        onNodeWithTag("copy-submit").assertIsNotEnabled()
        onNodeWithText("Redmi K30 Pro").performClick()
        onNodeWithTag("copy-submit").performClick()
        runOnIdle {
            assertEquals(1, submitted)
            assertEquals("/storage/emulated/0", state.selected.value.single().directory.file.path)
        }
    }

    @Test fun addedDirectoriesStaySeparateAndUnavailableSelectionsCanBeRemoved() = runSkikoComposeUiTest(size = Size(1000f, 900f)) {
        val (state, targets) = sampleCopyDestinationState()
        val unavailable = targets.first().copy(unavailableReason = "Permission revoked")
        val extra = targets.first().copy(name = "照片", directory = CopyFileSnapshot(targets.first().directory.endpoint,
            targets.first().directory.file.copy(path = "/home/webb/Pictures")))
        state.updateAvailability(targets.first().directory, "Permission revoked")
        setContent { MaterialTheme { TestPage(state, listOf(unavailable) + targets.drop(1) + extra) } }
        onNodeWithTag("copy-submit").assertIsNotEnabled()
        onNodeWithText("本机", substring = false).performClick()
        onNodeWithText("照片", substring = false).performClick()
        onNodeWithTag("copy-submit").assertIsEnabled()
        runOnIdle { assertEquals("/home/webb/Pictures", state.selected.value.single().directory.file.path) }
    }

    @Test fun addFolderUsesOneMenuAndFailedConnectionsHaveLocalRetry() = runSkikoComposeUiTest(size = Size(1000f, 900f)) {
        val (state, targets) = sampleCopyDestinationState()
        var retries = 0
        var browsing = ""
        var showFailure by mutableStateOf(true)
        val failed = CopyDestinationLoad(targets[1].directory.endpoint, "Offline laptop", loading = false, error = "Connection failed")
        setContent { MaterialTheme { TestPage(state, targets, loads = if (showFailure) listOf(failed) else emptyList(), onRetry = { retries++ }, onBrowse = { browsing = it.connectionName }) } }
        onNodeWithContentDescription(AppStrings.copy_destination_retry).performClick()
        runOnIdle { assertEquals(1, retries); showFailure = false }
        onNodeWithTag("copy-target-list").performScrollToNode(hasTestTag("copy-add-directory"))
        onNodeWithTag("copy-add-directory").performClick()
        val file = File("build/reports/copy-destination/add-folder.png")
        file.parentFile.mkdirs()
        ImageIO.write(onNode(isPopup()).captureToImage().toAwtImage(), "png", file)
        onNodeWithTag("copy-browse-Local").performClick()
        runOnIdle { assertEquals(1, retries); assertEquals("本机", browsing); assertEquals(1, state.selected.value.size) }
    }

    @Test fun longNamesResizingAndLargerTextKeepTheSameResourceSelection() = runSkikoComposeUiTest(size = Size(1100f, 900f)) {
        val (state, targets) = sampleCopyDestinationState()
        val longName = "办公室备份设备：照片、项目文件与长期归档"
        val longTargets = targets.map { it.copy(name = longName, connectionName = longName) }
        var width by mutableStateOf(1100.dp)
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.4f)) {
                MaterialTheme { Box(Modifier.width(width)) { TestPage(state, longTargets) } }
            }
        }
        onNodeWithTag("copy-submit").assertIsDisplayed().assertIsEnabled()
        runOnIdle { width = 360.dp }
        onNodeWithTag("copy-submit").assertIsDisplayed().assertIsEnabled()
        onNodeWithTag("copy-target-list").performScrollToNode(hasTestTag("copy-add-directory"))
        onNodeWithTag("copy-add-directory").assertIsDisplayed()
        runOnIdle { assertEquals(1, state.selected.value.size) }
    }

    @Composable private fun TestPage(state: CopyDestinationState, targets: List<CopyDestination>, loads: List<CopyDestinationLoad> = emptyList(), onRetry: (CopyEndpointIdentity) -> Unit = {}, onBrowse: (CopyDestination) -> Unit = {}, onSubmit: () -> Unit = {}) {
        val controls by state.controls.collectAsState()
        val selected by state.selected.collectAsState()
        val resources = targets.distinctBy { it.directory.endpoint }.map { target ->
            CopyDestinationLoad(target.directory.endpoint, target.connectionName, listOf(target), false)
        }
        CopyDestinationPage(controls, loads + resources, selected, state.visibleDestinations(targets), 1, false, emptyList(), null,
            onBack = {}, onScroll = state::rememberScroll,
            onToggle = { target -> if (selected.any { it.directory.sameLocation(target.directory) }) state.remove(target.directory) else state.select(target) },
            onBrowse = onBrowse, onMore = {}, onRetry = onRetry, onRefresh = {}, onSubmit = onSubmit)
    }
}
