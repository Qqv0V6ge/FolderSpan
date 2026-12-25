package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.validatePluginUiTree
import com.folderspan.test.PlatformUiTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

@OptIn(ExperimentalTestApi::class)
class PluginMaterialFocusTest : PlatformUiTest() {
    @Test
    fun nestedDialogsTrapTabFocusAndRestoreEachPreviousInput() = runComposeUiTest {
        val level = mutableStateOf(0)
        val overlays = PluginOverlayHost()
        fun input(tag: String) =
            """{"type":"OutlinedTextField","key":"$tag","value":"","onValueChange":"$tag","modifier":[{"op":"semantics","value":{"testTag":"$tag"}}]}"""
        fun dialog(tag: String, child: String = "") =
            """{"type":"BasicAlertDialog","key":"${tag}-dialog","onDismissRequest":"close","slots":{"content":{"type":"Column","children":[${input(tag)}$child]}}}"""
        fun tree() =
            validatePluginUiTree(
                    Json.parseToJsonElement(
                        """{
            "type":"Column","children":[${input("page")}${if (level.value > 0) "," + dialog("outer", if (level.value > 1) "," + dialog("inner") else "") else ""}]
        }"""
                    ),
                    emptySet(),
                )
                .copy(generation = 1)
        setContent {
            MaterialTheme {
                Box(Modifier.size(600.dp, 600.dp)) {
                    PluginUiRenderer(
                        tree(),
                        emptyMap(),
                        { if (it.handlerId == "close") level.value-- },
                        overlays = overlays,
                    )
                }
            }
        }
        onNodeWithTag("page").performTextInput("page")
        onNodeWithTag("page").assertIsFocused()
        runOnIdle { level.value = 1 }
        onNodeWithTag("outer").performTextInput("outer")
        onNodeWithTag("outer").assertIsFocused()
        runOnIdle { level.value = 2 }
        onNodeWithTag("inner").performTextInput("inner")
        onNodeWithTag("inner").assertIsFocused().performKeyInput { pressKey(Key.Tab) }
        for (covered in listOf("page", "outer")) {
            onNodeWithTag(covered).assertDoesNotExist()
            onNodeWithTag(covered, useUnmergedTree = true).assertIsNotFocused()
        }
        runOnIdle { assertTrue(overlays.dismissTop()) }
        onNodeWithTag("outer").assertIsFocused()
        runOnIdle { assertTrue(overlays.dismissTop()) }
        onNodeWithTag("page").assertIsFocused()
    }
}
