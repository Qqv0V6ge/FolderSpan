package com.folderspan.sync.rules

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.service.network.StorageReference
import com.folderspan.ui.state.main.StorageDestination
import com.folderspan.ui.state.main.SyncBidiConflictPolicy
import com.folderspan.ui.state.main.SyncConflictPolicy
import com.folderspan.ui.state.main.SyncEndpointType
import com.folderspan.ui.state.main.SyncMode
import com.folderspan.ui.state.main.SyncNotifyLevel
import com.folderspan.ui.state.main.SyncRunStatus
import com.folderspan.ui.state.main.SyncScheduleType
import com.folderspan.ui.state.main.SyncTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SyncRuleExtractionTest {
    private val dirs = mapOf("home" to "/home/author", "downloads" to "/home/author/Downloads/")
    private val task = SyncTask(
        id = 952711,
        name = "Portable",
        sourceType = SyncEndpointType.Local,
        sourcePath = "/home/author/Downloads/测试",
        targetType = SyncEndpointType.Network,
        targetRef = "smb://author:secret@nas",
        targetPath = "/archive/private",
        ownerDeviceName = "Private laptop",
        ownerDeviceId = "private-device",
        preferredEntryIds = listOf(817212),
        lastRunAt = 100,
        nextRunAt = 500,
        lastStatus = SyncRunStatus.Success,
        lastMessage = "private log",
    )

    @Test
    fun restoresBackupPurposeAndDeviceSegmentOnReexport() {
        val backup = "/home/author/Downloads/Backup"
        val local = task.copy(
            targetType = SyncEndpointType.Local,
            targetRef = "",
            targetPath = "$backup/Phone_1/Photos",
        )
        val mappings = mapOf("backup" to RuleLocation(SyncEndpointType.Local, "", backup))
        val restored = SyncRuleExtraction.extract(local, dirs, mappings, "Phone:1")
        assertEquals(listOf("\$backup/\$deviceName/Photos"), restored.targets)
        val bytes = SyncRulePackage.encode(restored).decodeToString()
        assertFalse("Phone_1" in bytes)
        assertFalse(backup in bytes)
        assertEquals(listOf("\$backup/Phone_12/Photos"), SyncRuleExtraction.extract(
            local.copy(targetPath = "$backup/Phone_12/Photos"), dirs, mappings, "Phone:1",
        ).targets)
    }

    @Test
    fun replacesTheMostSpecificWholeDirectoryWithoutCopyingHostData() {
        val rule = SyncRuleExtraction.extract(task, dirs)
        assertEquals("\$downloads/测试", rule.source)
        assertEquals(listOf("\$targetFolder1"), rule.targets)
        assertEquals(listOf(SyncRuleVariable("targetFolder1", connection = true)), rule.variables)
        val bytes = SyncRulePackage.encode(rule)
        val text = bytes.decodeToString()
        listOf("952711", "817212", "author", "archive", "private", "smb", "secret", "laptop", "lastRun",
            "nextRun", "createdAt", "updatedAt", "ownerDevice", "sourceRef", "targetRef", "storageReference", "Success", "preferredEntryIds").forEach {
            assertFalse(text.contains(it, ignoreCase = true), it)
        }
        assertEquals("/home/author/Downloads/测试", task.sourcePath)
        assertEquals("\$home/DownloadsCopy", SyncRuleExtraction.extract(
            task.copy(sourcePath = "/home/author/DownloadsCopy"), dirs,
        ).source)
        assertEquals("\$sourceFolder", SyncRuleExtraction.extract(
            task.copy(sourcePath = "/home/author2/Downloads"), dirs,
        ).source)
        assertEquals("\$documents/工作", SyncRuleExtraction.extract(
            task.copy(sourcePath = "D:\\redirected\\工作"), mapOf("documents" to "D:\\redirected"),
        ).source)
    }

    @Test
    fun refusesSelectionsOpaqueReferencesAndLiteralVariables() {
        fun reject(task: SyncTask, expected: SyncRulePackageError) {
            assertEquals(expected, assertFailsWith<SyncRulePackageException> {
                SyncRuleExtraction.extract(task, dirs)
            }.error)
        }
        reject(task.copy(selectedSources = listOf(FileSimpleInfo.nullFileSimpleInfo())), SyncRulePackageError.UnsupportedSelection)
        reject(task.copy(selectRecommended = true), SyncRulePackageError.UnsupportedSelection)
        reject(task.copy(sourceStorageReference = StorageReference(id = "opaque")), SyncRulePackageError.UnsupportedReference)
        reject(task.copy(targetStorageReference = StorageReference(id = "opaque")), SyncRulePackageError.UnsupportedReference)
        reject(task.copy(sourcePath = "/home/author/\$deviceName"), SyncRulePackageError.Unsafe)
    }

    @Test
    fun createsFreshDisabledTaskWithAllPoliciesAndNewConnections() {
        val original = task.copy(
            destinations = listOf(
                StorageDestination(ref = "author-one", path = "/secret", networkEntryId = 31, connectionBinding = "secret"),
                StorageDestination(ref = "author-two", path = "/secret", networkEntryId = 32, connectionBinding = "secret"),
            ),
            includeSubdirectories = false, includeEmptyDirectories = false, includeRaw = "*.jpg,*.png", filterRaw = "tmp/**",
            useIgnoreFiles = true, ignoreFileNames = listOf(".gitignore"), conflictPolicy = SyncConflictPolicy.Skip,
            scheduleType = SyncScheduleType.Weekly, intervalMinutes = 12, scheduleWeekdays = 9, scheduleTimeMinutes = 655,
            triggerOnDeviceConnect = true, triggerOnNetworkAvailable = true, requireCharging = true, requireWifi = true,
            retryCount = 4, timeoutSeconds = 100, parallelism = 2, backup = true,
            mode = SyncMode.Mirror, bidiConflictPolicy = SyncBidiConflictPolicy.Newer, recycleEnabled = false,
            recycleRetentionDays = 7, deleteThreshold = 3, notifyLevel = SyncNotifyLevel.All,
        )
        val bytes = SyncRulePackage.encode(SyncRuleExtraction.extract(original, dirs))
        assertFalse(bytes.decodeToString().contains("secret"))
        val rule = SyncRulePackage.decode(bytes)
        val source = RuleLocation(SyncEndpointType.Local, "", "/new/source")
        val targets = listOf(
            RuleLocation(ref = "nas-a", path = "/first", networkEntryId = 75, connectionBinding = "new-a"),
            RuleLocation(ref = "nas-b", path = "/second", networkEntryId = 76, connectionBinding = "new-b"),
        )
        val imported = SyncRuleExtraction.instantiate(rule, source, targets)
        assertEquals(0L, imported.id)
        assertFalse(imported.enabled)
        assertEquals("", imported.ownerDeviceId)
        assertEquals(SyncRunStatus.Idle, imported.lastStatus)
        assertEquals(0L, imported.lastRunAt)
        assertEquals(0L, imported.nextRunAt)
        assertEquals("", imported.lastMessage)
        assertTrue(imported.preferredEntryIds.isEmpty())
        assertEquals(targets, imported.destinations)
        assertEquals("nas-a", imported.targetRef)
        assertEquals(source.path, imported.sourcePath)
        assertEquals(original.copy(
            id = 0, enabled = false, sourcePath = source.path, targetPath = "/first", targetRef = "nas-a",
            destinations = targets, ownerDeviceName = "", ownerDeviceId = "", preferredEntryIds = emptyList(),
            lastRunAt = 0, nextRunAt = 0, lastStatus = SyncRunStatus.Idle, lastMessage = "",
            createdAt = imported.createdAt, updatedAt = imported.updatedAt,
        ), imported)
        assertTrue(SyncRuleExtraction.instantiate(rule, source, targets, enabled = true).enabled)
        assertFailsWith<IllegalArgumentException> { SyncRuleExtraction.instantiate(rule, source, targets.take(1)) }
        assertFailsWith<IllegalArgumentException> {
            SyncRuleExtraction.instantiate(rule, source, listOf(targets.first(), targets.first()))
        }
    }
}
