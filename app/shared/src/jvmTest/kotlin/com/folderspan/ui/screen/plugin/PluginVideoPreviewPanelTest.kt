package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.folderspan.ui.theme.FolderSpanTheme
import dev.nucleusframework.mediaplayer.VideoPlayerState
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PluginVideoPreviewPanelTest {
    @Test
    fun desktopDockKeepsPlayCenteredAndTransportReachable() {
        for ((width, height) in listOf(360 to 640, 640 to 300, 960 to 600, 1920 to 600)) {
            runDesktopComposeUiTest(width = width, height = height) {
                val player = PreviewTestPlayer(initialPositionSeconds = 75)
                val fullscreen: () -> (() -> Unit) = { {} }
                setContent {
                    CompositionLocalProvider(LocalVideoFullscreen provides fullscreen) {
                        PreviewPanel(player, false)
                    }
                }
                val dock = onNodeWithTag("video-controls").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                val play = onNodeWithTag("video-play-toggle").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertEquals(dock.center.x, play.center.x, absoluteTolerance = 1f)
                assertTrue(dock.width <= 820f && dock.bottom <= height)
                val mute = onNodeWithContentDescription("Mute").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                val expand = onNodeWithContentDescription("Fullscreen").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                val speed = onNodeWithContentDescription("Playback speed").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertTrue(mute.right <= play.left && play.right <= speed.left && speed.right <= expand.left)
                onNodeWithContentDescription("Playback position").assertIsDisplayed()
                onNodeWithTag(PANEL_TAG).saveScreenshot("desktop-dock-$width")
                onNodeWithTag("video-play-toggle").performClick()
                runOnIdle { assertTrue(player.isPlaying) }
            }
        }
    }

    @Test
    fun fullscreenUsesHostAndRestoresOnExitOrDisposal() = runDesktopComposeUiTest(width = 960, height = 632) {
        var expanded by mutableStateOf(false)
        var mounted by mutableStateOf(true)
        val player = PreviewTestPlayer()
        var entries = 0
        var restores = 0
        val fullscreen: () -> (() -> Unit) = {
            entries++
            val restore: () -> Unit = { restores++ }
            restore
        }
        setContent {
            CompositionLocalProvider(LocalVideoFullscreen provides fullscreen) {
                if (mounted) PreviewPanel(player, false, expanded = expanded, onToggleExpanded = { expanded = !expanded })
            }
        }
        mainClock.autoAdvance = false
        onNodeWithContentDescription("Fullscreen").performClick()
        mainClock.advanceTimeBy(350)
        val frame = onNodeWithTag(FRAME_TAG).fetchSemanticsNode().boundsInRoot
        assertEquals(960f, frame.width)
        assertEquals(632f, frame.height)
        onNodeWithContentDescription("Exit fullscreen").performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        onNodeWithContentDescription("Exit fullscreen").performKeyInput { pressKey(Key.Spacebar) }
        mainClock.advanceTimeBy(100)
        runOnIdle {
            assertTrue(player.isPlaying)
            assertTrue(expanded)
        }
        waitUntil(timeoutMillis = 6000) {
            mainClock.advanceTimeBy(100)
            onAllNodesWithContentDescription("Exit fullscreen").fetchSemanticsNodes().isEmpty()
        }
        mainClock.advanceTimeBy(500)
        onNodeWithContentDescription("Exit fullscreen").assertDoesNotExist()
        runOnIdle { player.pause() }
        mainClock.advanceTimeBy(350)
        onNodeWithContentDescription("Exit fullscreen").performClick()
        mainClock.advanceTimeBy(350)
        runOnIdle {
            assertEquals(1, entries)
            assertEquals(1, restores)
            expanded = true
        }
        mainClock.advanceTimeBy(100)
        runOnIdle { mounted = false }
        mainClock.advanceTimeBy(100)
        runOnIdle {
            assertEquals(2, entries)
            assertEquals(2, restores)
        }
    }

    @Test
    fun playbackAndVolumeThumbsShareTheirTrackCenterline() = runDesktopComposeUiTest(width = 960, height = 632) {
        val player = PreviewTestPlayer(initialPositionSeconds = 90).apply { volume = .5f }
        setContent { PreviewPanel(player, failed = false) }

        onNodeWithTag(PANEL_TAG).saveScreenshot("video-preview-material3")
        for (label in listOf("Playback position", "Volume")) {
            val pixels = onNodeWithContentDescription(label).captureToImage().toPixelMap()
            val background = pixels[0, 0]
            fun paintedRows(column: Int) = (0 until pixels.height).filter { row ->
                pixels[column, row] != background
            }
            val thumb = paintedRows(pixels.width / 2)
            val played = paintedRows(pixels.width / 4)
            val remaining = paintedRows(pixels.width * 3 / 4)
            assertTrue(played.isNotEmpty() && remaining.isNotEmpty(), "$label track must be visible")
            assertTrue(thumb.size > maxOf(played.size, remaining.size), "$label thumb must be visible")
            for (track in listOf(played, remaining)) {
                assertEquals(
                    (track.first() + track.last()) / 2f,
                    (thumb.first() + thumb.last()) / 2f,
                    absoluteTolerance = 1f,
                    message = "$label thumb is not centered on its track",
                )
            }
        }
    }

    @Test
    fun widePanelSeparatesTitlePictureAndTransport() = runDesktopComposeUiTest(width = 960, height = 632) {
        val player = PreviewTestPlayer(initialPositionSeconds = 60)
        setContent { PreviewPanel(player, failed = false) }

        val title = onNodeWithText(FILE_NAME).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val frame = onNodeWithTag(FRAME_TAG).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val timeline = onNodeWithContentDescription("Playback position").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val volume = onNodeWithContentDescription("Volume").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        onNodeWithTag(CLOSE_TAG).assertIsDisplayed()
        onNodeWithContentDescription("Expand player").assertIsDisplayed()

        assertTrue(title.bottom <= frame.top, "Title overlaps the picture")
        assertTrue(frame.bottom <= timeline.top, "Timeline overlaps the picture")
        assertTrue(volume.top >= frame.bottom, "Volume overlaps the picture")
        assertTrue(frame.height >= 360f, "Wide preview lost its main viewing area")
        onNodeWithTag(PANEL_TAG).saveScreenshot("preview-wide")
    }

    @Test
    fun narrowPanelKeepsEssentialControlsOnScreen() = runDesktopComposeUiTest(width = 360, height = 540) {
        val player = PreviewTestPlayer(initialPositionSeconds = 60)
        setContent { PreviewPanel(player, failed = false) }

        val panel = onNodeWithTag(PANEL_TAG).assertIsDisplayed()
        val bounds = panel.fetchSemanticsNode().boundsInRoot
        val controls = listOf(
            onNodeWithTag(CLOSE_TAG),
            onNodeWithContentDescription("Play"),
            onNodeWithContentDescription("Playback position"),
            onNodeWithContentDescription("Playback speed"),
            onNodeWithContentDescription("Volume controls"),
            onNodeWithContentDescription("Expand player"),
        )
        controls.forEach { control ->
            val visible = control.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue(visible.width > 0 && visible.height > 0)
            assertTrue(visible.left >= bounds.left && visible.right <= bounds.right)
            assertTrue(visible.top >= bounds.top && visible.bottom <= bounds.bottom)
        }
        onNodeWithContentDescription("Volume").assertDoesNotExist()
        panel.saveScreenshot("preview-narrow")
        onNodeWithContentDescription("Volume controls").performClick()
        onNodeWithContentDescription("Volume").assertIsDisplayed()
    }

    @Test
    fun failedPanelKeepsCloseButDoesNotOfferPlayback() = runDesktopComposeUiTest(width = 760, height = 488) {
        var closes = 0
        val player = PreviewTestPlayer()
        setContent { PreviewPanel(player, failed = true, onClose = { closes++ }) }

        onNodeWithText(FILE_NAME).assertIsDisplayed()
        onNodeWithText("This video can’t play").assertIsDisplayed()
        onNodeWithContentDescription("Play").assertDoesNotExist()
        onNodeWithContentDescription("Playback position").assertDoesNotExist()
        onNodeWithTag(PANEL_TAG).saveScreenshot("preview-error")
        onNodeWithTag(CLOSE_TAG).assertIsDisplayed().performClick()
        runOnIdle { assertEquals(1, closes) }
    }

    @Test
    fun focusedPanelShortcutsDoNotDoubleSubmitTheFocusedTimeline() = runDesktopComposeUiTest(width = 960, height = 632) {
        val player = PreviewTestPlayer(initialPositionSeconds = 60)
        var expanded by mutableStateOf(false)
        setContent {
            PreviewPanel(player, failed = false, expanded = expanded, onToggleExpanded = { expanded = !expanded })
        }

        val panel = onNodeWithTag(PANEL_TAG)
        panel.performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        panel.assertIsFocused().performKeyInput { pressKey(Key.Spacebar) }
        onNodeWithContentDescription("Pause").assertIsDisplayed()
        panel.performKeyInput { pressKey(Key.Spacebar) }
        onNodeWithContentDescription("Play").assertIsDisplayed()

        panel.performKeyInput { pressKey(Key.DirectionRight) }
        runOnIdle { assertEquals(70_000.0, player.currentTime, absoluteTolerance = 1.0) }
        panel.performKeyInput { pressKey(Key.DirectionLeft) }
        runOnIdle { assertEquals(60_000.0, player.currentTime, absoluteTolerance = 1.0) }

        panel.performKeyInput { pressKey(Key.F) }
        onNodeWithContentDescription("Restore player size").assertIsDisplayed()
        panel.performKeyInput { pressKey(Key.F) }
        onNodeWithContentDescription("Expand player").assertIsDisplayed()

        val timeline = onNodeWithContentDescription("Playback position")
        timeline.performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        timeline.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        runOnIdle {
            assertEquals(3, player.seeks, "One seek per arrow, including the focused timeline")
            assertEquals(61_800.0, player.currentTime, absoluteTolerance = 1.0)
        }
    }

    @Test
    fun openingAndBufferingAreDistinctAndScrubShowsTheTargetBeforeSeek() = runDesktopComposeUiTest(width = 860, height = 580) {
        val playback = PreviewTestPlayer(initialPositionSeconds = 60)
        var ready by mutableStateOf(false)
        var buffering by mutableStateOf(false)
        val player = object : VideoPlayerState by playback {
            override val hasMedia: Boolean get() = ready
            override val isLoading: Boolean get() = buffering
        }
        setContent { PreviewPanel(player, failed = false) }

        onNodeWithText("Opening video…").assertIsDisplayed()
        onNodeWithText("Buffering…").assertDoesNotExist()
        onNodeWithContentDescription("Playback position").assertDoesNotExist()
        runOnIdle { ready = true; buffering = true }
        onNodeWithText("Opening video…").assertDoesNotExist()
        onNodeWithText("Buffering…").assertIsDisplayed()
        onNodeWithContentDescription("Playback position").assertIsDisplayed()

        runOnIdle { buffering = false; playback.seekStart(500f) }
        onNodeWithText("01:30").assertIsDisplayed()
        runOnIdle {
            assertEquals(0, playback.seeks)
            assertEquals(60_000.0, playback.currentTime)
        }
    }

    @Composable
    private fun PreviewPanel(
        player: VideoPlayerState,
        failed: Boolean,
        onClose: () -> Unit = {},
        expanded: Boolean = false,
        onToggleExpanded: () -> Unit = {},
    ) {
        FolderSpanTheme(darkTheme = false, dynamicColor = false) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PluginVideoPreviewPanel(
                    player = player,
                    fileName = FILE_NAME,
                    chinese = false,
                    failed = failed,
                    expanded = expanded,
                    onClose = onClose,
                    onToggleExpanded = onToggleExpanded,
                ) {
                    if (!failed) {
                        val frame = remember {
                            System.getenv("FOLDERSPAN_PREVIEW_FRAME")?.let { path ->
                                checkNotNull(ImageIO.read(File(path))) { "Preview test frame must be an image" }
                                    .toComposeImageBitmap()
                            }
                        }
                        Box(Modifier.fillMaxSize().testTag(FRAME_TAG).background(Color.Black), contentAlignment = Alignment.Center) {
                            if (frame != null) {
                                Image(frame, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                            } else {
                                Text("Preview test frame", color = Color.White)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun SemanticsNodeInteraction.saveScreenshot(name: String) {
        val output = System.getenv("FOLDERSPAN_PREVIEW_SCREENSHOTS") ?: return
        val path = Files.createDirectories(Path.of(output)).resolve("$name.png")
        check(ImageIO.write(captureToImage().toAwtImage(), "png", path.toFile()))
    }

    private companion object {
        const val FILE_NAME = "preview-h264-aac.mp4"
        const val PANEL_TAG = "plugin-video-preview"
        const val FRAME_TAG = "preview-test-frame"
        const val CLOSE_TAG = "plugin-video-close"
    }
}
