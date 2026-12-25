package com.folderspan.ui.screen.sync

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.performTextReplacement
import com.folderspan.sync.rules.SOURCE_FOLDER_NAME
import com.folderspan.sync.rules.SyncRulePackage
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.sync.rules.RuleLocation
import com.folderspan.sync.rules.RuleImportPaths
import com.folderspan.sync.rules.RuleImportPreview
import com.folderspan.sync.rules.SyncRule
import com.folderspan.sync.rules.SyncRuleVariable
import com.folderspan.sync.rules.SyncRuleVariables
import com.folderspan.ui.components.model.StringMapUiState
import com.folderspan.ui.state.main.SyncEndpointType
import com.folderspan.ui.state.main.SyncFolderLink
import com.folderspan.ui.state.main.SyncTask
import strings.AppStrings
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class SyncRuleUiTest {
    @Test
    fun emptyStartHasDirectActionsWithoutAnOverflowMenu() = runComposeUiTest {
        var created = 0
        var imports = 0
        var locations = 0
        setContent {
            MaterialTheme { SyncStart({ created++ }, { imports++ }, { locations++ }) }
        }
        onNodeWithTag("sync-rules-menu").assertDoesNotExist()
        onNodeWithTag("sync-start-new").performScrollTo().performClick()
        onNodeWithTag("sync-rule-import").performScrollTo().performClick()
        onNodeWithTag("sync-rule-variables").performScrollTo().performClick()
        assertEquals(listOf(1, 1, 1), listOf(created, imports, locations))
    }

    @Test
    fun startUsesAvailablePaneWidthAndRespectsASeparatingHinge() {
        assertFalse(splitSyncStart(632.dp, 716.dp))
        assertFalse(splitSyncStart(360.dp, 640.dp))
        assertTrue(splitSyncStart(640.dp, 260.dp))
        assertTrue(splitSyncStart(840.dp, 640.dp))
        assertTrue(splitSyncStart(720.dp, 800.dp, 24.dp))
    }

    @Test
    fun labeledRulePickerDismissesAfterEachAction() = runComposeUiTest {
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
    fun defaultLocationRowKeepsEditAndClearSeparate() = runComposeUiTest {
        val actions = mutableListOf<String>()
        setContent {
            MaterialTheme {
                Column {
                    RuleDefaultRow("local", null, true, { actions += "choose" }, null)
                    RuleDefaultRow("backup", "Archive/photos", true, { actions += "edit" }, { actions += "clear" })
                    RuleDefaultRow("remote", "NAS", false, { actions += "busy" }, { actions += "busy" })
                }
            }
        }
        onNodeWithTag("rule-default-local").performClick()
        onNodeWithTag("rule-default-backup").performClick()
        onNodeWithTag("rule-clear-backup").performClick()
        onNodeWithTag("rule-default-remote").assertIsNotEnabled()
        onNodeWithTag("rule-clear-remote").assertIsNotEnabled()
        onNodeWithTag("rule-clear-local").assertDoesNotExist()
        runOnIdle { assertEquals(listOf("choose", "edit", "clear"), actions) }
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
    fun linkedTaskMenuDistinguishesGroupActionsFromOnePath() = runComposeUiTest {
        val base = RuleLocation(SyncEndpointType.Local, "", "/backup")
        val task = SyncTask(42, "Photos", sourceType = SyncEndpointType.Local, sourcePath = "/photos",
            targetType = base.type, targetPath = "/backup/photos",
            folderLink = SyncFolderLink("batch", 1, 0, 2, SOURCE_FOLDER_NAME, listOf(base)))
        val actions = mutableListOf<String>()
        setContent {
            MaterialTheme {
                SyncTaskCard(task, true, StringMapUiState(emptyMap()), false, false,
                    {}, {}, {}, {}, {}, { actions += "edit" }, {}, {}, onSelectGroup = { actions += "select" })
            }
        }
        onNodeWithText(AppStrings.sync_groups_member.format(arg0 = "2", arg1 = "1", arg2 = "3")).assertExists()
        onNodeWithContentDescription(AppStrings.ui_more_actions).performClick()
        onNodeWithTag("sync-select-group-42").performClick()
        onNodeWithContentDescription(AppStrings.ui_more_actions).performClick()
        onNodeWithText(AppStrings.sync_groups_edit).performClick()
        runOnIdle { assertEquals(listOf("select", "edit"), actions) }
    }

    @Test
    fun authorAddsSourcesTargetsAndSeparateGroupsAndExportsAllPairs() = runComposeUiTest {
        val draft = mutableStateOf(SyncRule("Folders", source = "\$photos", targets = listOf("\$backup")))
        setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    RulePathEditor(draft.value, SyncRuleVariables.positions) { draft.value = it }
                }
            }
        }
        onNodeWithTag("rule-add-source-0").performScrollTo().performClick()
        onNodeWithTag("author-source-0-1").performScrollTo().performTextReplacement("\$videos")
        onNodeWithTag("author-output-0-1").performScrollTo().performTextReplacement("Trips")
        onNodeWithTag("rule-add-target-0").performScrollTo().performClick()
        onNodeWithTag("author-target-0-1").performScrollTo().performTextReplacement("\$archives")
        onNodeWithTag("rule-add-group").performScrollTo().performClick()
        onNodeWithTag("author-source-1-0").performScrollTo().performTextReplacement("\$documents")
        onNodeWithTag("author-target-1-0").performScrollTo().performTextReplacement("\$downloads/Docs")
        runOnIdle {
            val decoded = SyncRulePackage.decode(SyncRulePackage.encode(draft.value))
            assertEquals(listOf("photos", "videos", "backup", "archives", "documents", "downloads"), decoded.locationNames(emptySet()))
            assertEquals(5, decoded.groups.sumOf { it.sources.size * it.targets.size })
            assertEquals(listOf(SOURCE_FOLDER_NAME, "Trips"), decoded.groups.first().sources.map { it.subdirectory })
            assertEquals(listOf("\$downloads/Docs"), decoded.groups.last().targets)
        }
        onNodeWithTag("sync-group-remove-0").performScrollTo().performClick()
        runOnIdle {
            assertEquals("\$documents", draft.value.source)
            assertEquals(listOf("\$downloads/Docs"), draft.value.targets)
        }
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
        val order = listOf("photos", "backup")
        assertEquals(order, rule.locationNames(setOf("backup")))
        assertEquals(order, rule.locationNames(emptySet()))
        val alias = rule.copy(
            targets = listOf("\$vault/a", "\$vault/b"),
            variables = listOf(SyncRuleVariable("vault", "backup", defaultPath = "\$backup")),
        )
        assertEquals(listOf("photos", "vault"), alias.locationNames(setOf("backup")))
        assertEquals(order + "archive", rule.locationNames(setOf("archive", "photos")))
        val first = RuleLocation(SyncEndpointType.Local, "", "/a")
        val selected = RuleSelections().select("backup", first)
        assertTrue(selected.remembered.isEmpty())
        val remembered = selected.rememberLocation("backup", true)
        assertEquals(setOf("backup"), remembered.remembered)
        val edited = remembered.editSuffix(1, "new", "a").editSuffix(2, "", "b")
        val moved = edited.select("backup", first.copy(path = "/b"))
        assertTrue(moved.remembered.isEmpty())
        assertEquals(mapOf(1 to "new", 2 to ""), moved.subdirectories)
        assertEquals(mapOf(2 to ""), edited.editSuffix(1, "a", "a").subdirectories)
        assertFailsWith<IllegalArgumentException> { selected.rememberLocation("photos", true) }
    }

    @Test
    fun aCompleteValidatedPreviewIsRequiredToCreateTheTask() {
        val rule = SyncRule("Photos", source = "\$photos", targets = listOf("\$backup/a", "\$backup/b"))
        val local = RuleLocation(SyncEndpointType.Local, "", "/a")
        val preview = RuleImportPreview(local, listOf(local.copy(path = "/b"), local.copy(path = "/c")),
            emptySet(), null, emptySet(), false, "fingerprint")
        assertTrue(preview.canCreate(rule))
        assertFalse(preview.copy(source = null).canCreate(rule))
        assertFalse(preview.copy(targets = listOf(local)).canCreate(rule))
        assertFalse(preview.copy(targets = listOf(local, null)).canCreate(rule))
        assertFalse(preview.copy(missing = setOf("backup")).canCreate(rule))
        assertFalse(preview.copy(error = "conflict").canCreate(rule))
    }

    @Test
    fun sharedDestinationsHaveOnlyOnePicker() = runComposeUiTest {
        val rule = SyncRule("Photos", source = "\$photos", targets = listOf("\$backup/a", "\$backup/b"))
        val local = RuleLocation(SyncEndpointType.Local, "", "/Pictures")
        val preview = RuleImportPreview(local, listOf(null, null), setOf("backup"), null, emptySet(), false, "test")
        var chosen = ""
        setContent {
            MaterialTheme {
                RuleImportReview(rule, "Personal", emptyList(), preview, RuleSelections(),
                    RuleImportPaths(rule, emptyMap()), { _, _ -> }, false, false, null,
                    { chosen = it }, { _, _ -> }, {}, {}, {})
            }
        }
        onNodeWithTag("sync-rule-confirm-import").assertIsNotEnabled()
        onNodeWithTag("rule-location-backup").performScrollTo().performClick()
        assertEquals("backup", chosen)
    }

    @Test
    fun layoutFollowsWidthAndFoldGap() {
        listOf(360, 640, 720, 839).forEach { assertFalse(ruleTwoPane(it.dp, 360.dp)) }
        listOf(840, 1024, 1366, 1600, 2560).forEach { assertTrue(ruleTwoPane(it.dp, 900.dp)) }
        assertTrue(ruleTwoPane(720.dp, 900.dp, 24.dp))
    }
}
