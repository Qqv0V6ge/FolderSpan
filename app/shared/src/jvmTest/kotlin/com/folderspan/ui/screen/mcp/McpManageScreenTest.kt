package com.folderspan.ui.screen.mcp

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import com.folderspan.service.mcp.auth.McpTokenScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class McpManageScreenTest {
    @Test
    fun responsiveGridUsesOneColumnOnNarrowWindowsAndTwoOnWideWindows() {
        assertEquals(1, mcpManageColumnCount(480.dp))
        assertEquals(2, mcpManageColumnCount(900.dp))
    }

    @Test
    fun tokenPresetsIncreasePrivilegesWithoutDroppingReadScopes() {
        val readOnly = mcpPresetScopes(McpTokenPreset.ReadOnly)
        val operator = mcpPresetScopes(McpTokenPreset.Operator)
        val administrator = mcpPresetScopes(McpTokenPreset.Administrator)

        assertTrue(readOnly.all { it.value.endsWith(".read") })
        assertTrue(operator.containsAll(readOnly))
        assertTrue(McpTokenScope.FilesWrite in operator)
        assertEquals(McpTokenScope.entries.toSet(), administrator)
    }

    @Test
    fun narrowGridStacksCardsAndRendersInLightTheme() = runComposeUiTest {
        setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                TestMcpGrid(width = 480)
            }
        }

        val first = onNodeWithTag("mcp-test-first").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val second = onNodeWithTag("mcp-test-second").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(first.left, second.left)
        assertTrue(second.top > first.top)
    }

    @Test
    fun wideGridPlacesCardsSideBySideInDarkTheme() = runComposeUiTest {
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                TestMcpGrid(width = 900)
            }
        }

        val first = onNodeWithTag("mcp-test-first").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val second = onNodeWithTag("mcp-test-second").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(first.top, second.top)
        assertTrue(second.left > first.left)
    }

    @Test
    fun responsiveGridUsesSuppliedDynamicLikeColorScheme() = runComposeUiTest {
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Color(0xff6750a4),
                    surface = Color(0xfffffbfe),
                )
            ) {
                TestMcpGrid(width = 900)
            }
        }

        onNodeWithTag("mcp_manage_grid").assertIsDisplayed()
        onNodeWithTag("mcp-test-first").assertIsDisplayed()
        onNodeWithTag("mcp-test-second").assertIsDisplayed()
    }
}

@Composable
private fun TestMcpGrid(width: Int) {
    McpManageResponsiveGrid(
        modifier = Modifier.size(width.dp, 400.dp),
    ) {
        item(key = "first") {
            Card(
                modifier = Modifier
                    .height(96.dp)
                    .testTag("mcp-test-first"),
            ) {}
        }
        item(key = "second") {
            Card(
                modifier = Modifier
                    .height(96.dp)
                    .testTag("mcp-test-second"),
            ) {}
        }
    }
}
