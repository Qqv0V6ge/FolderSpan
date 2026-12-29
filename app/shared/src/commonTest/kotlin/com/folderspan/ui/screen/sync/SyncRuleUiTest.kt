package com.folderspan.ui.screen.sync

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.sync.rules.RuleLocation
import com.folderspan.sync.rules.SyncRule
import com.folderspan.sync.rules.SyncRuleVariable
import com.folderspan.sync.rules.SyncRuleVariables
import com.folderspan.ui.components.model.StringMapUiState
import com.folderspan.ui.state.main.SyncEndpointType
import com.folderspan.ui.state.main.SyncTask
import strings.AppStrings
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class SyncRuleUiTest {
    @Test
    fun ruleActionsRemainReachableWithoutTasks() = runComposeUiTest {
        var imports = 0
        var variables = 0
        setContent { MaterialTheme { SyncRulesMenu({ imports++ }, { variables++ }) } }
        onNodeWithTag("sync-rules-menu").performClick()
        onNodeWithTag("sync-rule-import").performClick()
        onNodeWithTag("sync-rules-menu").performClick()
        onNodeWithTag("sync-rule-variables").performClick()
        assertEquals(1, imports)
        assertEquals(1, variables)
    }

    @Test
    fun ownedTaskMenuOpensRuleAuthorForThatTask() = runComposeUiTest {
        val task = SyncTask(
            id = 42, name = "Photos", sourceType = SyncEndpointType.Local, sourcePath = "/source",
            targetType = SyncEndpointType.Local, targetPath = "/target",
        )
        var opened = false
        setContent {
            MaterialTheme {
                SyncTaskCard(task, true, StringMapUiState(emptyMap()), false, false,
                    {}, {}, {}, {}, {}, {}, {}, {}, onExportRule = { opened = true })
            }
        }
        onNodeWithContentDescription(AppStrings.ui_more_actions).performClick()
        onNodeWithTag("sync-rule-export-42").performClick()
        assertTrue(opened)
    }

    @Test
    fun platformOverridesFollowDependenciesAndRenameOnlyWholeRoots() {
        val project = SyncRuleVariable("project", defaultPath = "$" + "projects",
            overrides = mapOf("windows" to "$" + "documents/Projects"))
        val rule = SyncRule(
            name = "Projects", source = "$" + "project/active",
            targets = listOf("$" + "archive", "$" + "projects/saved"),
            variables = listOf(project, SyncRuleVariable("archive", defaultPath = "$" + "project/old")),
        )
        val renamed = rule.withVariable(0, project.copy(name = "work"))
        SyncRuleVariables.validate(renamed.variables, listOf(renamed.source) + renamed.targets)
        assertEquals("$" + "work/active", renamed.source)
        assertEquals("$" + "projects/saved", renamed.targets.last())
        assertEquals("$" + "documents/Projects/old", renamed.platformPath(renamed.targets.first(), "windows"))
        assertEquals("$" + "projects/old", renamed.platformPath(renamed.targets.first(), "macos"))
        assertEquals("$" + "project/active", rule.source)
    }

    @Test
    fun deduplicatesMissingLocationsAndOnlyRemembersTheSelectedValue() {
        val rule = SyncRule(name = "Photos", source = "$" + "photos", targets = listOf("$" + "backup/a", "$" + "backup/b"))
        assertEquals(listOf("backup", "photos"), rule.locationNames(setOf("backup")))
        val first = RuleLocation(SyncEndpointType.Local, "", "/a")
        val selected = RuleSelections().select("backup", first)
        assertTrue(selected.remembered.isEmpty())
        val remembered = selected.rememberLocation("backup", true)
        assertEquals(setOf("backup"), remembered.remembered)
        assertTrue(remembered.select("backup", first.copy(path = "/b")).remembered.isEmpty())
        assertFailsWith<IllegalArgumentException> { selected.rememberLocation("photos", true) }
    }

    @Test
    fun layoutFollowsWidthAndFoldGap() {
        listOf(360, 640, 720, 839).forEach { assertFalse(ruleTwoPane(it.dp, 360.dp)) }
        listOf(840, 1024, 1366, 1600, 2560).forEach { assertTrue(ruleTwoPane(it.dp, 900.dp)) }
        assertTrue(ruleTwoPane(720.dp, 900.dp, 24.dp))
    }
}
