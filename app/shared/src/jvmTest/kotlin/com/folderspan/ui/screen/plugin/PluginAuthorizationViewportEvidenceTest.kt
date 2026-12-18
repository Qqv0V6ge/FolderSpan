package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.folderspan.image.ImageFormat
import com.folderspan.image.encodeImage
import com.folderspan.plugin.PluginLicenseFailure
import com.folderspan.plugin.PluginRunState
import com.folderspan.ui.theme.FolderSpanTheme
import io.github.skeptick.libres.LibresSettings
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import strings.AppStrings
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Production Compose rendering and semantics only; this does not exercise a system screen reader. */
@OptIn(ExperimentalTestApi::class)
@RunWith(Parameterized::class)
class PluginAuthorizationViewportEvidenceTest(
    private val width: Int,
    private val height: Int,
    private val language: String,
    private val fontScale: Float,
) {
    private val output = Path.of(System.getenv("FOLDERSPAN_AUTHORIZATION_VIEWPORT_OUTPUT")
        ?: "build/reports/paid-plugin-authorization-viewports")
        .resolve("${width}x$height-$language-font$fontScale")
    private var previousLanguage: String? = null
    private val pluginName get() = if (language == "zhHans") "文件整理插件" else "File organizer plugin"

    @Before fun useRequestedLanguage() {
        previousLanguage = LibresSettings.languageCode
        LibresSettings.languageCode = language
    }

    @After fun restoreLanguage() { LibresSettings.languageCode = previousLanguage }

    @Test
    fun blockedPageKeepsFullReasonsAndKeyboardActionsReachable() = evidence("page") {
        runSkikoComposeUiTest(size = Size(width.toFloat(), height.toFloat()), density = Density(1f, fontScale)) {
            var reason by mutableStateOf(PluginLicenseFailure.REFUNDED)
            val recoveries = mutableListOf<PluginAuthorizationRecovery>()
            setContent {
                FolderSpanTheme(darkTheme = false, dynamicColor = false) {
                    Surface(Modifier.fillMaxSize()) {
                        PluginPageContent(pluginName, pluginPageViewState(true, null, null,
                            PluginRunState("blocked", authorizationFailure = reason), false, true),
                            null, emptyMap(), remember { SnackbarHostState() }, {}, {}, {},
                            authorizationFailure = reason, onAuthorizationRecovery = { recoveries += it })
                    }
                }
            }
            val reasons = listOf(PluginLicenseFailure.REFUNDED, PluginLicenseFailure.AUTHORIZATION_UNREACHABLE) +
                if (fontScale == 2f && (width == 320 || height == 360)) listOf(PluginLicenseFailure.CREDENTIAL_EXPIRED) else emptyList()
            for (next in reasons) {
                runOnIdle { reason = next }
                val message = pluginAuthorizationMessage(next)
                capture("page/${next.code}/initial")
                onNodeWithText(message.title).performScrollTo()
                capture("page/${next.code}/reason-start")
                assertReason(message)
                val body = onNodeWithText(message.body, useUnmergedTree = true)
                assertTextLineVisible(body, first = true)
                val action = onNodeWithText(assertNotNull(message.actionLabel))
                action.performScrollTo().requestFocus().assertIsFocused()
                capture("page/${next.code}/action-focused")
                assertActionFullyVisible(action)
                assertTextLineVisible(body, first = false)
                val before = recoveries.size
                action.performKeyInput { pressKey(Key.Enter) }
                runOnIdle { assertEquals(before + 1, recoveries.size); assertEquals(message.recovery, recoveries.last()) }
                action.assertIsFocused()
                onNodeWithText(message.body).assertExists()
            }

            runOnIdle { reason = PluginLicenseFailure.PURCHASE_REQUIRED }
            val purchase = onNodeWithText(AppStrings.plugin_license_purchase)
            val signIn = onNodeWithText(AppStrings.plugin_license_sign_in)
            purchase.performScrollTo().requestFocus().assertIsFocused()
            purchase.performKeyInput { pressKey(Key.Tab) }
            signIn.assertIsFocused()
            assertActionFullyVisible(signIn)
            capture("page/purchase-required/sign-in-focused")
            signIn.performKeyInput { pressKey(Key.Enter) }
            runOnIdle { assertEquals(PluginAuthorizationRecovery.SignIn, recoveries.last()) }
            signIn.assertIsFocused().performKeyInput { keyDown(Key.ShiftLeft); pressKey(Key.Tab); keyUp(Key.ShiftLeft) }
            purchase.assertIsFocused()
            onNodeWithText(pluginAuthorizationMessage(PluginLicenseFailure.PURCHASE_REQUIRED).body).assertExists()
        }
    }

    @Test
    fun foregroundDialogKeepsTheReasonAndBothKeyboardActionsReachable() = evidence("dialog") {
        runSkikoComposeUiTest(size = Size(width.toFloat(), height.toFloat()), density = Density(1f, fontScale)) {
            val id = "org.test.licensed"
            var reason by mutableStateOf(PluginLicenseFailure.REFUNDED)
            var manage = 0
            setContent {
                FolderSpanTheme(darkTheme = false, dynamicColor = false) {
                    Surface(Modifier.fillMaxSize()) {
                        Box {
                            PluginPageContent(pluginName, pluginPageViewState(true, null, null,
                                PluginRunState("blocked", authorizationFailure = reason), false, true),
                                null, emptyMap(), remember { SnackbarHostState() }, {}, {}, {},
                                authorizationFailure = reason, onAuthorizationRecovery = {})
                            PluginAuthorizationNoticeHost(mapOf(id to PluginRunState("blocked",
                                authorizationFailure = reason, authorizationGeneration = 1)),
                                mapOf(id to pluginName), true, { manage++ })
                        }
                    }
                }
            }
            val withinDialog = hasAnyAncestor(hasTestTag("plugin-authorization-dialog"))
            val message = pluginAuthorizationMessage(reason)
            onNodeWithTag("plugin-authorization-dialog").assertIsDisplayed()
            capture("dialog/initial")
            assertReason(message, withinDialog)
            val body = onNode(hasText(message.body) and withinDialog, useUnmergedTree = true)
            val scroll = onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
                and withinDialog, useUnmergedTree = true)
            val bodyOffset = (body.getUnclippedBoundsInRoot().top.value - scroll.getUnclippedBoundsInRoot().top.value).coerceAtLeast(0f)
            scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, bodyOffset) }
            waitForIdle()
            capture("dialog/body-start")
            assertTextLineVisible(body, first = true)
            scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, Float.MAX_VALUE) }
            waitForIdle()
            val range = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            assertEquals(range.maxValue(), range.value(), .5f)
            body.assertIsDisplayed()
            assertTextLineVisible(body, first = false)
            val close = onNodeWithText(AppStrings.ui_close)
            val manageAction = onNodeWithText(AppStrings.plugin_license_manage)
            assertActionFullyVisible(close)
            assertActionFullyVisible(manageAction)
            close.requestFocus().assertIsFocused().performKeyInput { pressKey(Key.Tab) }
            manageAction.assertIsFocused()
            capture("dialog/body-and-manage-focused")
            manageAction.performKeyInput { keyDown(Key.ShiftLeft); pressKey(Key.Tab); keyUp(Key.ShiftLeft) }
            close.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            onNodeWithTag("plugin-authorization-dialog").assertDoesNotExist()
            onNodeWithText(message.title).performScrollTo().assertIsDisplayed()
            onNodeWithText(message.body).assertExists()
            capture("dialog/closed-persistent-reason")
            assertEquals(0, manage)

            runOnIdle { reason = PluginLicenseFailure.REVOKED }
            onNodeWithTag("plugin-authorization-dialog").assertIsDisplayed()
            onNodeWithText(AppStrings.plugin_license_manage).requestFocus().performKeyInput { pressKey(Key.Enter) }
            onNodeWithTag("plugin-authorization-dialog").assertDoesNotExist()
            runOnIdle { assertEquals(1, manage) }
            onNodeWithText(pluginAuthorizationMessage(reason).body).assertExists()
        }
    }

    private fun SkikoComposeUiTest.assertReason(
        message: PluginAuthorizationMessage,
        scope: SemanticsMatcher = SemanticsMatcher("any node") { true },
    ) {
        onNode(hasText(message.title) and scope, useUnmergedTree = true)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        assertTrue(onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive)
            and scope, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        for (text in listOf(message.title, message.body)) {
            val layouts = mutableListOf<TextLayoutResult>()
            onNode(hasText(text) and scope, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            val layout = layouts.single()
            Files.writeString(output.resolve("text-${text.hashCode().toUInt()}.json"), buildJsonObject {
                put("text", text); put("width", layout.size.width); put("height", layout.size.height)
                put("paragraphWidth", layout.multiParagraph.width); put("paragraphHeight", layout.multiParagraph.height)
                put("lineCount", layout.lineCount); put("lastLineBottom", layout.getLineBottom(layout.lineCount - 1))
                put("widestTextLine", (0 until layout.lineCount).maxOf { layout.getLineRight(it) - layout.getLineLeft(it) })
                put("overflowWidth", layout.didOverflowWidth); put("overflowHeight", layout.didOverflowHeight)
                put("exceededMaxLines", layout.multiParagraph.didExceedMaxLines)
            }.toString())
            assertEquals(text, layout.layoutInput.text.text)
            assertEquals(fontScale, layout.layoutInput.density.fontScale)
            // Semantics rebuilds the paragraph with parent constraints but retains Text's intrinsic layout size.
            assertFalse(layout.didOverflowHeight || layout.multiParagraph.didExceedMaxLines, "Text is vertically clipped: $text")
            assertTrue((0 until layout.lineCount).all { layout.getLineRight(it) - layout.getLineLeft(it) <= layout.size.width + 1f },
                "A text line exceeds its measured width: $text")
            assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1))
            assertTrue((0 until layout.lineCount).none(layout::isLineEllipsized), "Text is ellipsized: $text")
        }
    }

    private fun assertActionFullyVisible(action: SemanticsNodeInteraction) {
        action.assertIsDisplayed().assertHasClickAction().assertIsEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        val node = action.fetchSemanticsNode()
        val touch = node.touchBoundsInRoot
        val density = node.layoutInfo.density.density
        assertTrue(touch.width / density >= 48f - .5f && touch.height / density >= 48f - .5f,
            "Touch target must be at least 48dp: $touch, density=$density")
        val unclipped = action.getUnclippedBoundsInRoot()
        val visible = action.getBoundsInRoot()
        for ((actual, expected) in listOf(visible.left.value to unclipped.left.value,
            visible.top.value to unclipped.top.value, visible.right.value to unclipped.right.value,
            visible.bottom.value to unclipped.bottom.value)) {
            assertTrue(abs(actual - expected) < 1f, "Action remains partly clipped: $unclipped, visible=$visible")
        }
        val window = action.fetchSemanticsNode().boundsInWindow
        assertTrue(window.left >= -.5f && window.top >= -.5f && window.right <= width + .5f && window.bottom <= height + .5f,
            "Action is outside the configured viewport: $window")
    }

    private fun SkikoComposeUiTest.assertTextLineVisible(text: SemanticsNodeInteraction, first: Boolean) {
        val layouts = mutableListOf<TextLayoutResult>()
        text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        val layout = layouts.single()
        val line = if (first) 0 else layout.lineCount - 1
        val visible = text.getBoundsInRoot()
        val origin = text.getUnclippedBoundsInRoot().top.value
        val top = origin + layout.getLineTop(line) / density.density
        val bottom = origin + layout.getLineBottom(line) / density.density
        assertTrue(top >= visible.top.value - 1f && bottom <= visible.bottom.value + 1f,
            "Reason line $line must be fully visible: [$top,$bottom], visible=$visible")
    }

    private fun SkikoComposeUiTest.capture(name: String) {
        waitForIdle()
        val destination = output.resolve(name)
        Files.createDirectories(destination.parent)
        val roots = onAllNodes(isRoot(), useUnmergedTree = true)
        val image = captureToImage()
        assertEquals(width, image.width)
        assertEquals(height, image.height)
        Files.write(Path.of("$destination.png"), encodeImage(image, ImageFormat.Png).getOrThrow().bytes)
        Files.writeString(Path.of("$destination.unmerged.txt"), roots.printToString(Int.MAX_VALUE))
        Files.writeString(Path.of("$destination.merged.txt"), onAllNodes(isRoot()).printToString(Int.MAX_VALUE))
        Files.writeString(Path.of("$destination.json"), buildJsonObject {
            put("widthDp", width); put("heightDp", height); put("language", language); put("fontScale", fontScale)
            put("renderedWidthPx", image.width); put("renderedHeightPx", image.height)
            put("surface", "Production Compose components with FolderSpanTheme, Skiko JVM rendering")
            put("scope", "Rendering, Compose keyboard input and semantics; no TalkBack, VoiceOver, browser or purchase backend")
            put("rootCount", roots.fetchSemanticsNodes().size)
            put("focusedNodes", onAllNodes(isFocused(), useUnmergedTree = true).printToString(Int.MAX_VALUE))
        }.toString())
    }

    private fun evidence(name: String, block: () -> Unit) {
        Files.createDirectories(output)
        try {
            block()
            Files.writeString(output.resolve("$name-result.json"), "{\"passed\":true}")
        } catch (error: Throwable) {
            Files.writeString(output.resolve("$name-result.json"), buildJsonObject {
                put("passed", false); put("failure", error.stackTraceToString())
            }.toString())
            throw error
        }
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}x{1}-{2}-font{3}")
        fun windows(): List<Array<Any>> = listOf(320 to 800, 720 to 900, 1024 to 768,
            1366 to 900, 1600 to 900, 640 to 360).flatMap { (width, height) ->
            listOf("en", "zhHans").flatMap { language ->
                listOf(1f, 2f).map { fontScale -> arrayOf<Any>(width, height, language, fontScale) }
            }
        }
    }
}
