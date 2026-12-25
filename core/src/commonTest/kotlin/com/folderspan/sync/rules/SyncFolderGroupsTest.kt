package com.folderspan.sync.rules

import com.folderspan.ui.state.main.SyncEndpointType
import com.folderspan.ui.state.main.SyncMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncFolderGroupsTest {
    private val original = SyncRule("Paths", source = "\$photos", targets = listOf("\$backup"))
    private val group = original.folderGroups.single().addSource("\$videos")
    private val rule = original.withGroups(listOf(group, SyncFolderGroup(
        listOf(SyncFolderSource("\$documents", "")), listOf("\$archives", "\$downloads"))))

    @Test
    fun portableGroupsRoundTripAndRejectAmbiguousOrUnsafePayloads() {
        assertFalse(SyncRulePackage.encode(original).decodeToString().contains("\"groups\""))
        assertEquals(rule, SyncRulePackage.decode(SyncRulePackage.encode(rule)))
        assertEquals(listOf(SOURCE_FOLDER_NAME, SOURCE_FOLDER_NAME), group.sources.map { it.subdirectory })
        fun rejects(candidate: SyncRule) {
            assertFailsWith<SyncRulePackageException> { SyncRulePackage.encode(candidate) }
        }
        rejects(rule.copy(source = "\$music"))
        rejects(rule.copy(targets = listOf("\$music")))
        rejects(rule.copy(groups = rule.groups + group.copy(targets = emptyList())))
        rejects(rule.copy(groups = rule.groups + group.copy(sources = emptyList())))
        rejects(rule.copy(groups = rule.groups + group.copy(targets = List(33) { "\$backup/$it" })))
        rejects(rule.copy(groups = rule.groups + group.copy(targets = listOf("\$remote", "\$remote"))))
        rejects(rule.copy(groups = rule.groups + group.copy(sources = listOf(group.sources.first(), group.sources.first()))))
        for (path in listOf("", "..", "/escape", "a/b/../c", "C:\\Win", "a//b", "\$backup", "%2e%2e", "CON", "a\\b")) {
            rejects(rule.copy(groups = listOf(group.copy(sources = listOf(group.sources[0], SyncFolderSource("\$videos", path))))))
        }
    }

    @Test
    fun importEditsDoNotChangeOtherSourcesOrRootVariables() {
        val paths = RuleImportPaths(rule, mapOf(1 to "Films", 4 to "Docs", 6 to "travel/2026"))
        assertEquals(listOf("\$photos", "\$videos/Films", "\$backup", "\$documents", "\$archives/Docs", "\$downloads"), paths.expressions)
        assertEquals("travel/2026", paths.outputFolders[paths.folderKey(0)])
        assertEquals(SOURCE_FOLDER_NAME, paths.originalSuffix(paths.folderKey(0)))
        assertTrue(paths.valid)
        assertFalse(RuleImportPaths(rule, mapOf(3 to "\$targetDeviceName")).valid)
        assertFalse(RuleImportPaths(rule, mapOf(6 to "..")).valid)
        assertFailsWith<IllegalArgumentException> { RuleImportPaths(rule, mapOf(8 to "invalid")) }
    }

    @Test
    fun crossGroupOverlapAndUnsafeMutatingSourcesAreBlocked() {
        fun root(path: String) = RuleLocation(SyncEndpointType.Local, "", path)
        fun row(group: Int, source: String, target: String) = SyncFolderRow(group, 0,
            SyncFolderSource(root(source), ""), listOf(root(target)), listOf(root(target)))
        val first = row(0, "C:\\photos", "D:\\backup")
        assertNotNull(listOf(first, row(1, "C:/docs", "d:/BACKUP/docs")).folderError(SyncMode.Update))
        assertNotNull(listOf(first, row(1, "D:/backup/a", "E:/docs")).folderError(SyncMode.Update))
        val repeated = listOf(first, row(1, "C:/photos", "E:/backup"))
        assertNull(repeated.folderError(SyncMode.Update))
        assertNotNull(repeated.folderError(SyncMode.BackupThenClean))
        assertNotNull(repeated.folderError(SyncMode.Bidirectional))
    }
}
