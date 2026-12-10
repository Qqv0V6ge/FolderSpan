package com.folderspan.ui.state.file

import com.folderspan.data.file.FileProtocol
import com.folderspan.service.network.StorageReference
import com.folderspan.ui.state.main.TaskRuntimeEndpointRef
import com.folderspan.utils.iosApplicationSupportRoot
import okio.FileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

class UrlDownloadHistoryIosTest {
    @Test
    fun historyPagesAndDirectLookupSurviveDatabaseReopen() {
        val fs = FileSystem.SYSTEM
        val root = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "download-history-${Uuid.random()}"
        fun open() = UrlDownloadRecordStore(fs, root / "url-downloads", UrlDownloadSourceStore(null))
        val source = UrlDownloadSource("https://example.test/safe.bin")
        val destination = UrlDownloadDestination("test", TaskRuntimeEndpointRef(
            FileProtocol.Network, "test-storage", "/allowed", StorageReference("id:folder"),
        ), "safe.bin")
        val receipt = UrlDownloadPublicationReceipt(
            "safe (1).bin", ".folderspan-download-test", null, 8_388_608, "0".repeat(64),
        )
        try {
            val first = open()
            try {
                for (id in 1L..120L) {
                    first.create(id, destination.copy(fileName = "record-$id.bin"), false, source)
                    assertEquals(UrlDownloadStatus.Cancelled, first.transition(id, UrlDownloadAction.Cancel)?.status)
                }
                first.create(121, destination, true, source)
                first.transition(121, UrlDownloadAction.Dispatch)
                first.transition(121, UrlDownloadAction.SourceVerified)
                first.transition(121, UrlDownloadAction.Dispatch)
                first.transition(121, UrlDownloadAction.BeginPublication, receipt)
                assertEquals(UrlDownloadStatus.Completed, first.transition(121, UrlDownloadAction.PublicationConfirmed)?.status)
            } finally {
                first.close()
            }
            val reopened = open()
            try {
                assertTrue(reopened.restore().isEmpty())
                val ids = mutableListOf<Long>()
                var cursor: Long? = null
                do {
                    val page = reopened.history(UrlDownloadHistoryFilter(), cursor, 50)
                    assertTrue(page.records.size <= 50)
                    ids += page.records.map { it.id }
                    cursor = page.nextCursor
                } while (cursor != null)
                assertEquals((121L downTo 1L).toList(), ids)
                assertNotNull(reopened.find(1))
                val filtered = reopened.history(UrlDownloadHistoryFilter(
                    "SAFE (1)", setOf(UrlDownloadStatus.Completed), setOf(FileProtocol.Network),
                ), null, 50).records.single()
                assertEquals(destination, filtered.destination)
                assertEquals(receipt, filtered.publication)
                assertTrue(fs.exists(iosApplicationSupportRoot(root) / "download-database" / DOWNLOAD_DATABASE_NAME))
            } finally {
                reopened.close()
            }
        } finally {
            fs.deleteRecursively(root, mustExist = false)
        }
    }
}
