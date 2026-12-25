package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.validatePluginUiTree
import com.folderspan.test.PlatformUiTest
import kotlin.test.*
import kotlinx.serialization.json.*

@OptIn(ExperimentalTestApi::class)
class PluginMaterialControllerTest : PlatformUiTest() {
    @Test
    fun snackbarReturnsNativeActionResultAndDoesNotReplayCommandsOnRerender() = runComposeUiTest {
        val source =
            Json.parseToJsonElement(
                """{"type":"SnackbarHost","key":"snackbar","onStateChange":"state","controller":{"kind":"snackbar","initial":{"message":null},"commands":[{"id":1,"method":"showSnackbar","args":{"message":"Saved","actionLabel":"Undo","duration":"indefinite"}}]}}"""
            )
        var tree by mutableStateOf(validatePluginUiTree(source, emptySet()).copy(generation = 1))
        val events = mutableListOf<PluginNodeEvent>()
        setContent {
            MaterialTheme {
                Box(Modifier.size(480.dp, 300.dp)) {
                    PluginUiRenderer(tree, emptyMap(), events::add)
                }
            }
        }
        onNodeWithText("Saved").assertIsDisplayed()
        onNodeWithText("Undo").performClick()
        waitUntil(timeoutMillis = 3000) {
            events.any { it.value.jsonObject["commandId"] == JsonPrimitive(1) }
        }
        assertEquals(
            JsonPrimitive("actionPerformed"),
            events
                .single { it.value.jsonObject["commandId"] == JsonPrimitive(1) }
                .value
                .jsonObject["result"],
        )
        runOnIdle { tree = tree.copy(renderSequence = 2) }
        onNodeWithText("Saved").assertDoesNotExist()
        runOnIdle {
            assertEquals(1, events.count { it.value.jsonObject["commandId"] == JsonPrimitive(1) })
        }
    }

    @Test
    fun dialogBlocksPageBackUntilItsOwnDismissPolicyAllowsIt() = runComposeUiTest {
        fun tree(allowBack: Boolean) =
            validatePluginUiTree(
                    Json.parseToJsonElement(
                        """{"type":"AlertDialog","key":"dialog","onDismissRequest":"dismiss","dismissOnBackPress":$allowBack,"slots":{"title":{"type":"Text","key":"title","text":"Confirm"},"confirmButton":{"type":"TextButton","key":"confirm","onClick":"confirm","slots":{"content":{"type":"Text","key":"label","text":"OK"}}}}}"""
                    ),
                    emptySet(),
                )
                .copy(generation = 1)
        var current by mutableStateOf(tree(false))
        val overlays = PluginOverlayHost()
        val events = mutableListOf<PluginNodeEvent>()
        setContent {
            MaterialTheme {
                PluginUiRenderer(current, emptyMap(), events::add, overlays = overlays)
            }
        }
        onNodeWithText("Confirm").assertIsDisplayed()
        runOnIdle {
            assertTrue(overlays.dismissTop())
            assertTrue(events.isEmpty())
            current = tree(true)
        }
        runOnIdle {
            assertTrue(overlays.dismissTop())
            assertEquals("dismiss", events.single().handlerId)
        }
        onNodeWithText("OK").performClick()
        runOnIdle { assertEquals("confirm", events.last().handlerId) }
    }

    @Test
    fun dateAndTimeDialogsHonorTheirNativeBackPolicies() =
        runMaterialCases(listOf("DatePickerDialog", "TimePickerDialog")) { component ->
            runComposeUiTest {
                fun tree(allowBack: Boolean) =
                    validatePluginUiTree(
                            buildJsonObject {
                                put("type", component)
                                put("key", "dialog")
                                put("onDismissRequest", "dismiss")
                                put("dismissOnBackPress", allowBack)
                                putJsonObject("slots") {
                                    if (component == "TimePickerDialog")
                                        putJsonObject("title") {
                                            put("type", "Text")
                                            put("text", "Select time")
                                        }
                                    putJsonObject("content") {
                                        put("type", "Text")
                                        put("text", "Dialog body")
                                    }
                                    putJsonObject("confirmButton") {
                                        put("type", "TextButton")
                                        put("onClick", "confirm")
                                        putJsonObject("slots") {
                                            putJsonObject("content") {
                                                put("type", "Text")
                                                put("text", "Confirm")
                                            }
                                        }
                                    }
                                }
                            },
                            emptySet(),
                        )
                        .copy(generation = 1)
                var current by mutableStateOf(tree(false))
                val overlays = PluginOverlayHost()
                val events = mutableListOf<PluginNodeEvent>()
                setContent {
                    MaterialTheme {
                        PluginUiRenderer(
                            current, emptyMap(), events::add,
                            modifier = Modifier.width(360.dp), overlays = overlays,
                        )
                    }
                }
                onNodeWithText("Dialog body").assertIsDisplayed()
                runOnIdle {
                    assertTrue(overlays.dismissTop())
                    assertTrue(events.isEmpty())
                    current = tree(true)
                }
                runOnIdle {
                    assertTrue(overlays.dismissTop())
                    assertEquals("dismiss", events.single().handlerId)
                }
                onNodeWithText("Confirm").assertIsDisplayed().performClick()
                runOnIdle { assertEquals(listOf("dismiss", "confirm"), events.map { it.handlerId }, component) }
            }
        }

    @Test
    fun persistentTooltipCanBeDismissedWhileShowIsSuspended() = runComposeUiTest {
        fun tree(dismiss: Boolean) =
            validatePluginUiTree(
                    Json.parseToJsonElement(
                        """{"type":"TooltipBox","key":"tooltip","isPersistent":true,"onStateChange":"state","controller":{"kind":"tooltip","initial":{"visible":false},"commands":[{"id":1,"method":"show","args":null}${if (dismiss) ",{\"id\":2,\"method\":\"dismiss\",\"args\":null}" else ""}]},"slots":{"content":{"type":"Text","text":"Anchor"},"tooltip":{"type":"PlainTooltip","slots":{"content":{"type":"Text","text":"Tooltip body"}}}}}"""
                    ),
                    emptySet(),
                )
                .copy(generation = 1)
        var current by mutableStateOf(tree(false))
        val events = mutableListOf<PluginNodeEvent>()
        setContent {
            MaterialTheme {
                Box(Modifier.size(480.dp, 300.dp)) {
                    PluginUiRenderer(current, emptyMap(), events::add)
                }
            }
        }
        onNodeWithText("Tooltip body").assertIsDisplayed()
        runOnIdle { current = tree(true) }
        waitForIdle()
        waitUntil(timeoutMillis = 3000) {
            events.any { it.value.jsonObject["commandId"] == JsonPrimitive(2) } &&
                events.any {
                    it.value.jsonObject.getValue("state").jsonObject["visible"] ==
                        JsonPrimitive(false)
                }
        }
        onNodeWithText("Tooltip body").assertDoesNotExist()
        runOnIdle {
            assertNull(
                events
                    .single { it.value.jsonObject["commandId"] == JsonPrimitive(2) }
                    .value
                    .jsonObject["error"]
            )
        }
    }

    @Test
    fun bottomAndSideSheetsAcknowledgeShowAndHideAfterNativeTransitions() =
        runMaterialCases(
            listOf("ModalBottomSheet", "BottomSheetScaffold", "StandardSideSheet", "ModalSideSheet")
        ) { component ->
            verifySheet(component)
        }

    private fun verifySheet(component: String) = runComposeUiTest {
        fun tree(commandId: Int, method: String) =
            validatePluginUiTree(
                    buildJsonObject {
                        put("type", component)
                        put("key", "sheet")
                        put("onStateChange", "state")
                        put("onDismissRequest", "dismiss")
                        putJsonObject("controller") {
                            put("kind", "sheet")
                            putJsonObject("initial") { put("value", "hidden") }
                            putJsonArray("commands") {
                                add(
                                    buildJsonObject {
                                        put("id", commandId)
                                        put("method", method)
                                        put("args", JsonNull)
                                    }
                                )
                            }
                        }
                        putJsonObject("slots") {
                            putJsonObject(
                                if (component == "BottomSheetScaffold") "sheetContent"
                                else "content"
                            ) {
                                put("type", "Text")
                                put("key", "body")
                                put("text", "Sheet body")
                            }
                            if (component == "BottomSheetScaffold")
                                putJsonObject("content") {
                                    put("type", "Text")
                                    put("key", "page")
                                    put("text", "Page")
                                }
                        }
                    },
                    emptySet(),
                )
                .copy(generation = 1)
        var current by mutableStateOf(tree(1, "show"))
        val events = mutableListOf<PluginNodeEvent>()
        setContent {
            MaterialTheme {
                Box(Modifier.size(480.dp, 600.dp)) {
                    PluginUiRenderer(current, emptyMap(), events::add)
                }
            }
        }
        waitUntil(timeoutMillis = 5000) {
            events.any { it.value.jsonObject["commandId"] == JsonPrimitive(1) }
        }
        onNodeWithText("Sheet body").assertIsDisplayed()
        assertTrue(
            events
                .single { it.value.jsonObject["commandId"] == JsonPrimitive(1) }
                .value
                .jsonObject["error"] == null,
            component,
        )
        runOnIdle { current = tree(2, "hide") }
        waitForIdle()
        waitUntil(timeoutMillis = 5000) {
            events.any { it.value.jsonObject["commandId"] == JsonPrimitive(2) }
        }
        val result =
            events.single { it.value.jsonObject["commandId"] == JsonPrimitive(2) }.value.jsonObject
        assertEquals(
            JsonPrimitive("hidden"),
            result.getValue("state").jsonObject["value"],
            component,
        )
        assertNull(result["error"], component)
    }
}
