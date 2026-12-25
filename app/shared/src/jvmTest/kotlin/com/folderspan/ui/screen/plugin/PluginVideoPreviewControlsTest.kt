package com.folderspan.ui.screen.plugin

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.folderspan.data.main.device.DeviceType
import com.folderspan.pro.domain.model.PromoVideo
import com.folderspan.ui.effects.LocalDesktopWindowForeground
import dev.nucleusframework.mediaplayer.PreviewableVideoPlayerState
import dev.nucleusframework.mediaplayer.VideoPlayerState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PluginVideoPreviewControlsTest {
    @Test
    fun timelineHoverShowsPreviewWithoutSeekingAndClearsOnExit() = runDesktopComposeUiTest(width = 960, height = 632) {
        val player = PreviewTestPlayer()
        setContent {
            MaterialTheme {
                DesktopVideoPlayer(
                    player, title = null, chinese = false, expanded = false,
                    close = {}, toggleSize = {}, enterFullscreen = { {} }, modifier = Modifier,
                ) {}
            }
        }

        val timeline = onNodeWithContentDescription("Playback position")
        timeline.performMouseInput {
            enter(center)
            moveTo(Offset(width * .25f, center.y))
            moveTo(center)
        }
        onNodeWithTag("video-seek-time", useUnmergedTree = true).assertIsDisplayed()
        timeline.performMouseInput { exit() }
        onNodeWithTag("video-seek-time", useUnmergedTree = true).assertDoesNotExist()
        runOnIdle { assertEquals(0, player.seeks) }
    }

    @Test
    fun windowsPromoBufferingRequiresStalledPlaybackAfterSeek() = runDesktopComposeUiTest {
        val playback = PreviewTestPlayer()
        var loading by mutableStateOf(true)
        val player = object : VideoPlayerState by playback {
            override val isLoading: Boolean get() = loading
        }
        lateinit var controls: VideoPlayerState
        setContent { controls = rememberWindowsPromoControls(player) }
        mainClock.autoAdvance = false

        runOnIdle { controls.play() }
        repeat(5) { step ->
            runOnIdle { playback.seekTo(700f + step * 5f) }
            mainClock.advanceTimeBy(200)
            runOnIdle { assertFalse(controls.isLoading, "The position is still advancing") }
        }
        mainClock.advanceTimeBy(600)
        runOnIdle {
            assertTrue(controls.isLoading, "A stalled stream must still signal buffering")
            controls.seekStart(800f)
        }
        mainClock.advanceTimeBy(650)
        runOnIdle {
            assertFalse(controls.isLoading)
            controls.seekFinished()
        }
        mainClock.advanceTimeBy(650)
        runOnIdle {
            assertTrue(controls.isLoading)
            playback.seekTo(810f)
        }
        mainClock.advanceTimeBy(80)
        runOnIdle {
            assertFalse(controls.isLoading)
            controls.pause()
        }
        mainClock.advanceTimeBy(650)
        runOnIdle {
            assertFalse(controls.isLoading)
            loading = false
            controls.play()
        }
        mainClock.advanceTimeBy(650)
        runOnIdle { assertFalse(controls.isLoading) }
    }

    @Test
    fun promoVideoReleasesOnceOnEscapeMinimizeOrMacFocusLossWithoutRestarting() {
        for (action in listOf("escape", "minimize", "macFocusLoss")) {
            runDesktopComposeUiTest(width = 960, height = 720) {
                val video = PromoVideo("https://api.example.test/api/v1/plugins/org.example.test/media/vid-1",
                    durationMs = 16_000, width = 640, height = 360, size = 4096, contentType = "video/mp4")
                var foreground by mutableStateOf(true)
                var macFocus by mutableStateOf<Boolean?>(if (action == "macFocusLoss") false else null)
                var closes = 0
                var releases = 0
                val player = object : VideoPlayerState by PreviewTestPlayer() {
                    override fun dispose() { releases++ }
                }
                setContent {
                    CompositionLocalProvider(LocalDesktopWindowForeground provides foreground) {
                        MaterialTheme {
                            MarketplacePromoVideoPlayer(video, player, false, { closes++ }, { error("Unexpected retry") }, macFocus)
                        }
                    }
                }
                val panel = onNodeWithTag("plugin-video-preview").assertIsDisplayed()
                runOnIdle { player.play() }
                when (action) {
                    "minimize" -> runOnIdle { foreground = false }
                    "macFocusLoss" -> {
                        runOnIdle { macFocus = true }
                        panel.assertIsDisplayed()
                        runOnIdle { macFocus = false }
                    }
                    else -> panel.performKeyInput { pressKey(Key.Escape) }
                }
                panel.assertDoesNotExist()
                runOnIdle { foreground = true; if (macFocus != null) macFocus = true }
                panel.assertDoesNotExist()
                runOnIdle {
                    assertFalse(player.isPlaying)
                    assertEquals(1, releases)
                    assertEquals(1, closes)
                }
            }
        }
    }

    @Test
    fun promoVideoShowsDecoderAdviceInTheSelectedLanguage() {
        val reason = "请安装 GStreamer。 / Install GStreamer."
        assertEquals("请安装 GStreamer。", promoVideoUnavailableMessage(reason, chinese = true))
        assertEquals("Install GStreamer.", promoVideoUnavailableMessage(reason, chinese = false))
        assertTrue(promoVideoUnavailableMessage("WebGL2 unavailable", chinese = true).contains("浏览器"))
        assertTrue(promoVideoUnavailableMessage("WebGL2 unavailable", chinese = false).contains("WebGL"))
    }

    @Test
    fun touchCanOpenAfterSurfaceMountWithoutKeyboardFocus() {
        for (platform in DeviceType.entries) {
            assertFalse(videoPreviewSurfaceReady(platform, hasSurface = false, hasFocus = true))
            assertTrue(videoPreviewSurfaceReady(platform, hasSurface = true, hasFocus = true))
            assertEquals(platform == DeviceType.IOS || platform == DeviceType.Android,
                videoPreviewSurfaceReady(platform, hasSurface = true, hasFocus = false))
        }
    }

    @Test
    fun touchPlaysAndPausesAndKeyboardCommitsSeek() = runDesktopComposeUiTest(width = 960, height = 320) {
        val player = PreviewTestPlayer()
        var enabled by mutableStateOf(true)
        setContent { MaterialTheme { PluginVideoPreviewControls(player, enabled, chinese = false) } }
        onNodeWithContentDescription("Play").performTouchInput { click() }
        onNodeWithContentDescription("Pause").performTouchInput { click() }
        onNodeWithContentDescription("Play").assertExists()

        val slider = onNodeWithContentDescription("Playback position")
        slider.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        slider.performKeyInput { pressKey(Key.DirectionRight) }
        runOnIdle {
            assertEquals(10f, player.sliderPos, absoluteTolerance = .01f)
            assertEquals(1, player.seeks)
            enabled = false
        }
        onNodeWithContentDescription("Play").assertIsNotEnabled()
        slider.assertIsNotEnabled()
    }

    @Test
    fun relativeSeekClampsAtBothEnds() = runDesktopComposeUiTest(width = 960, height = 320) {
        val player = PreviewTestPlayer(initialPositionSeconds = 4)
        setContent { MaterialTheme { PluginVideoPreviewControls(player, enabled = true, chinese = false) } }

        onNodeWithContentDescription("Rewind 10 seconds").performClick()
        runOnIdle { assertEquals(0.0, player.currentTime) }
        onNodeWithContentDescription("Forward 10 seconds").performClick()
        runOnIdle {
            assertEquals(10_000.0, player.currentTime, absoluteTolerance = 1.0)
            player.seekTo(990f)
        }
        onNodeWithContentDescription("Forward 10 seconds").performClick()
        runOnIdle { assertEquals(180_000.0, player.currentTime, absoluteTolerance = 1.0) }
    }

    @Test
    fun draggingTimelineCommitsOneSeek() = runDesktopComposeUiTest(width = 960, height = 320) {
        val player = PreviewTestPlayer(initialPositionSeconds = 90)
        setContent { MaterialTheme { PluginVideoPreviewControls(player, enabled = true, chinese = false) } }

        onNodeWithContentDescription("Playback position").performTouchInput {
            swipe(center, Offset(width * .75f, center.y))
        }
        runOnIdle {
            assertFalse(player.userDragging)
            assertEquals(1, player.seeks)
            assertTrue(player.sliderPos in 700f..800f, "Seek should land near the end of the swipe")
        }
    }

    @Test
    fun speedVolumeMuteAndExpandAffectTheSamePlayer() = runDesktopComposeUiTest(width = 960, height = 320) {
        val player = PreviewTestPlayer(initialPositionSeconds = 60)
        var expanded by mutableStateOf(false)
        setContent {
            MaterialTheme {
                PluginVideoPreviewControls(player, enabled = true, chinese = false, expanded = expanded,
                    onToggleExpanded = { expanded = !expanded })
            }
        }

        onNodeWithContentDescription("Playback speed").performClick()
        onNodeWithText("1.5×").performClick()
        runOnIdle { assertEquals(1.5f, player.playbackSpeed) }

        onNodeWithContentDescription("Volume").performSemanticsAction(SemanticsActions.SetProgress) { it(.42f) }
        runOnIdle { assertEquals(.42f, player.volume, absoluteTolerance = .01f) }
        onNodeWithContentDescription("Mute").performClick()
        runOnIdle { assertEquals(0f, player.volume) }
        onNodeWithContentDescription("Unmute").performClick()
        runOnIdle { assertEquals(.42f, player.volume, absoluteTolerance = .01f) }

        onNodeWithContentDescription("Expand player").performClick()
        onNodeWithContentDescription("Restore player size").assertIsDisplayed().performClick()
        onNodeWithContentDescription("Expand player").assertIsDisplayed()
        runOnIdle {
            assertEquals(60_000.0, player.currentTime, absoluteTolerance = 1.0)
            assertEquals(1.5f, player.playbackSpeed)
        }
    }
}

internal class PreviewTestPlayer(initialPositionSeconds: Int = 0) :
    VideoPlayerState by PreviewableVideoPlayerState(duration = 180.0, durationText = "03:00") {
    override var isPlaying by mutableStateOf(false)
    override var sliderPos by mutableStateOf(initialPositionSeconds / 180f * 1000f)
    override var userDragging by mutableStateOf(false)
    override var volume by mutableStateOf(.75f)
    override var playbackSpeed by mutableStateOf(1f)
    private var position by mutableStateOf(initialPositionSeconds * 1000.0)
    var seeks = 0
        private set

    override val currentTime: Double get() = position
    override val positionText: String
        get() {
            val seconds = (position / 1000.0).toInt()
            return "%02d:%02d".format(seconds / 60, seconds % 60)
        }

    override fun play() { isPlaying = true }
    override fun pause() { isPlaying = false }
    override fun seekTo(value: Float) {
        sliderPos = value
        position = value * duration
        seeks++
    }
    override fun seekStart(value: Float) {
        userDragging = true
        sliderPos = value
    }
    override fun seekFinished() {
        seekTo(sliderPos)
        userDragging = false
    }
}
