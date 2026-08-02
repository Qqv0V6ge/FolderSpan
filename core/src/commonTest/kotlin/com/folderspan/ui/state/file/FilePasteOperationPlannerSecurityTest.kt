package com.folderspan.ui.state.file

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.security.SecurityBoundaryException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FilePasteOperationPlannerSecurityTest {
    private val planner = FilePasteOperationPlanner { _, _ -> "/" }

    @Test
    fun remoteSourceNameMustBeSafeAndMatchItsPath() {
        val destination = entry(
            name = "destination",
            path = "/destination",
            protocol = FileProtocol.Local,
            isDirectory = true,
        )
        listOf(
            entry("../escape", "/remote/safe.txt", FileProtocol.Device),
            entry("other.txt", "/remote/safe.txt", FileProtocol.Device),
            entry("nested/file", "/remote/nested/file", FileProtocol.Network),
            entry("encoded%2Ffile", "/remote/encoded%2Ffile", FileProtocol.Network),
        ).forEach { source ->
            assertFailsWith<SecurityBoundaryException> {
                planner.buildPendingOperations(
                    selectedOperations = listOf(
                        FileOperation(src = source, dest = destination)
                    ),
                    destFileInfo = destination,
                    fileAndFolders = emptyList(),
                )
            }
        }
    }

    @Test
    fun safeRemoteSourceStaysWithinSelectedDestination() {
        val source = entry("report.txt", "/remote/report.txt", FileProtocol.Device)
        val destination = entry(
            name = "destination",
            path = "/destination",
            protocol = FileProtocol.Local,
            isDirectory = true,
        )

        val operation = planner.buildPendingOperations(
            selectedOperations = listOf(FileOperation(src = source, dest = destination)),
            destFileInfo = destination,
            fileAndFolders = emptyList(),
        ).single()

        assertEquals("/destination/report.txt", operation.dest.path)
        assertEquals("report.txt", operation.dest.name)
    }

    private fun entry(
        name: String,
        path: String,
        protocol: FileProtocol,
        isDirectory: Boolean = false,
    ): FileSimpleInfo = FileSimpleInfo(
        name = name,
        isDirectory = isDirectory,
        isHidden = false,
        path = path,
        mineType = "",
        size = if (isDirectory) -1L else 1L,
        createdDate = 0L,
        updatedDate = 0L,
        protocol = protocol,
    )
}
