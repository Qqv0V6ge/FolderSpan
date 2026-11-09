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
import com.folderspan.utils.WindowPaneMode
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import strings.AppStrings

@OptIn(ExperimentalTestApi::class)
class CopyDestinationUiTest : ChineseLocalizationTest() {
    @Test fun recommendedSizesKeepSubmissionReachableAndCaptureBothThemes() {
        listOf(360 to 800, 640 to 360, 720 to 900, 1024 to 768, 1366 to 900, 1600 to 900).forEachIndexed { index, size ->
            runSkikoComposeUiTest(size = Size(size.first.toFloat(), size.second.toFloat())) {
                setContent { MaterialTheme(colorScheme = if (index % 2 == 0) lightColorScheme() else darkColorScheme()) { CopyDestinationSample() } }
                onNodeWithTag("copy-submit").assertIsDisplayed().assertIsEnabled()
                onNodeWithTag("copy-search").assertIsDisplayed()
                onNodeWithTag("copy-target-list").assertIsDisplayed()
                onNodeWithText("GB", substring = true).assertDoesNotExist()
                if (size.first >= 600) onNodeWithTag("copy-selected-list").assertIsDisplayed()
                val file = File("build/reports/copy-destination/${size.first}x${size.second}.png")
                file.parentFile.mkdirs()
                ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
            }
        }
    }

    @Test fun desktopHostOffersTheIndependentWindowAction() = runSkikoComposeUiTest(size = Size(1024f, 900f)) {
        var opened = 0
        setContent { MaterialTheme { CopyDestinationSample(onNewWindow = { opened++ }) } }
        onNodeWithContentDescription(AppStrings.copy_destination_new_window).assertIsDisplayed().performClick()
        runOnIdle { assertEquals(1, opened) }
        val file = File("build/reports/copy-destination/desktop-window.png")
        file.parentFile.mkdirs()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
    }

    @Test fun touchAndKeyboardSelectionSurviveFilteringAndCollapsedGroups() = runSkikoComposeUiTest(size = Size(540f, 800f)) {
        val (state, targets) = sampleCopyDestinationState()
        state.remove(state.selected.value.single().directory)
        var submitted = 0
        setContent { MaterialTheme { TestPage(state, targets, onSubmit = { submitted++ }) } }
        onNodeWithTag("copy-submit").assertIsNotEnabled()
        onNodeWithText("Documents").performTouchInput { click() }
        onNodeWithTag("copy-submit").assertIsEnabled()
        onNodeWithTag("copy-search").performTextInput("no-match")
        onNodeWithTag("copy-submit").assertIsEnabled()
        runOnIdle { assertEquals(1, state.selected.value.size); state.setQuery(""); state.setAllExpanded(false) }
        onNodeWithText("Documents").assertDoesNotExist()
        runOnIdle { state.setAllExpanded(true) }
        onNodeWithText("Documents").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        onNodeWithText("Documents").performKeyInput { pressKey(Key.Spacebar) }
        onNodeWithTag("copy-submit").assertIsNotEnabled()
        onNodeWithText("Documents").performClick()
        onNodeWithTag("copy-submit").performClick()
        runOnIdle { assertEquals(1, submitted) }
    }

    @Test fun localRetryDoesNotClearSelectionAndReadonlyRowsCannotBeSelected() = runSkikoComposeUiTest(size = Size(1000f, 900f)) {
        val (state, targets) = sampleCopyDestinationState()
        var retries = 0
        val failed = CopyDestinationLoad(targets[1].directory.endpoint, "Offline laptop", loading = false, error = "Connection failed")
        setContent { MaterialTheme { TestPage(state, targets, loads = listOf(failed), onRetry = { retries++ }) } }
        onNodeWithText(AppStrings.copy_destination_retry).performClick()
        onNodeWithText("Shared folder").performScrollTo().assertIsNotEnabled()
        runOnIdle { assertEquals(1, retries); assertEquals(1, state.selected.value.size) }
    }

    @Test fun hingeAndLayoutChangesKeepIndependentSelectionsWithLargeText() = runSkikoComposeUiTest(size = Size(1100f, 900f)) {
        val (state, targets) = sampleCopyDestinationState()
        var width by mutableStateOf(1100.dp)
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.4f), LocalCopyDestinationSeparation provides CopyDestinationSeparation(500.dp, 40.dp)) {
                MaterialTheme { Box(Modifier.width(width)) { TestPage(state, targets) } }
            }
        }
        val list = onNodeWithTag("copy-target-list").fetchSemanticsNode().boundsInRoot
        val summary = onNodeWithTag("copy-selected-list").fetchSemanticsNode().boundsInRoot
        assertTrue(summary.left - list.right >= 39f)
        val submit = onNodeWithTag("copy-submit").fetchSemanticsNode().boundsInRoot
        assertTrue(submit.right <= 500f || submit.left >= 540f)
        runOnIdle { width = 540.dp }
        onNodeWithTag("copy-submit").assertIsDisplayed().assertIsEnabled()
        runOnIdle { assertEquals(1, state.selected.value.size) }
        assertEquals(WindowPaneMode.SinglePane, copyDestinationPaneMode(540.dp, 360.dp, null))
    }

    @Composable private fun TestPage(state: CopyDestinationState, targets: List<CopyDestination>, loads: List<CopyDestinationLoad> = emptyList(), onRetry: (CopyEndpointIdentity) -> Unit = {}, onSubmit: () -> Unit = {}) {
        val controls by state.controls.collectAsState()
        val selected by state.selected.collectAsState()
        CopyDestinationPage(controls, loads, selected, state.visibleDestinations(targets), 1, false, emptyList(), null,
            onBack = {}, onQuery = state::setQuery, onType = state::toggleType, onGroup = state::setGroupExpanded,
            onAllExpanded = state::setAllExpanded, onShowSelected = state::showSelected, onScroll = state::rememberScroll,
            onToggle = { target -> if (selected.any { it.directory.sameLocation(target.directory) }) state.remove(target.directory) else state.select(target) },
            onRemove = { state.remove(it.directory) }, onBrowse = {}, onMore = {}, onRetry = onRetry, onRefresh = {}, onSubmit = onSubmit)
    }
}
