package com.folderspan.ui.state.main

import com.folderspan.data.main.Local
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.device.DeviceType
import com.folderspan.data.main.network.Network
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.security.DestinationOperation
import com.folderspan.security.SecurityBoundaryException
import com.folderspan.security.TraversalBudget
import com.folderspan.security.TraversalBudgetTracker
import com.folderspan.security.UntrustedRelativePath
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SyncEndpointFileOperationsSecurityTest {
    @Test
    fun localSyncPathIsResolvedInsideTheAuthorizedRoot() = runTest {
        val root = Files.createTempDirectory("folderspan-sync-root").toRealPath()
        try {
            val operations = SyncEndpointFileOperations()
            val resolved = operations.resolveRelativeEndpointPath(
                type = SyncEndpointType.Local,
                desk = Local(),
                authorizedRoot = root.toString(),
                relativePath = UntrustedRelativePath.parse("nested/file.txt"),
                operation = DestinationOperation.Write,
            ).getOrThrow()

            assertTrue(resolved.startsWith(root.toRealPath().toString()))
            assertEquals(
                root.resolve("nested").resolve("file.txt").toString(),
                resolved,
            )
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun localSyncListingRejectsExternalSymlinkEntries() = runTest {
        val root = Files.createTempDirectory("folderspan-sync-root").toRealPath()
        val outside = Files.createTempDirectory("folderspan-sync-outside").toRealPath()
        try {
            Files.writeString(outside.resolve("secret.txt"), "secret")
            Files.createSymbolicLink(root.resolve("escape"), outside)
            val operations = SyncEndpointFileOperations()

            assertFailsWith<SecurityBoundaryException> {
                operations.listChildren(
                    type = SyncEndpointType.Local,
                    ref = "",
                    desk = Local(),
                    authorizedRoot = root.toString(),
                    path = root.toString(),
                ).getOrThrow()
            }
        } finally {
            root.resolve("escape").let { link -> Files.deleteIfExists(link) }
            root.toFile().deleteRecursively()
            outside.toFile().deleteRecursively()
        }
    }

    @Test
    fun localDeviceAndNetworkSyncRejectTraversalAndSingleFileEscapes() = runTest {
        val localRoot = Files.createTempDirectory("folderspan-sync-root").toRealPath()
        try {
            val operations = SyncEndpointFileOperations()
            val device = Device(
                id = "device",
                name = "device",
                pathSeparator = "/",
                host = mutableMapOf(),
                type = DeviceType.JVM,
                token = "",
            )
            val network = Network(
                name = "network",
                pathSeparator = "/",
                protocol = "test",
                host = "example.test",
                username = "",
                password = "",
            )
            val cases = listOf(
                Triple(SyncEndpointType.Local, Local(), localRoot.resolveSibling("escape.txt").toString()),
                Triple(SyncEndpointType.Device, device, "/sync/../escape.txt"),
                Triple(SyncEndpointType.Network, network, "/sync/%2e%2e/escape.txt"),
            )

            cases.forEach { (type, desk, escapedPath) ->
                val root = if (type == SyncEndpointType.Local) localRoot.toString() else "/sync"
                assertFailsWith<SecurityBoundaryException>("type=$type") {
                    operations.listChildren(
                        type = type,
                        ref = type.name,
                        desk = desk,
                        authorizedRoot = root,
                        path = escapedPath,
                    ).getOrThrow()
                }
            }
        } finally {
            localRoot.toFile().deleteRecursively()
        }
    }

    @Test
    fun networkSyncRejectsRepeatedListingEntries() = runTest {
        val repeated = FileSimpleInfo.pathFileSimpleInfo("/sync/repeat.txt").withCopy(
            name = "repeat.txt",
            isDirectory = false,
        )
        val network = object : Network(
            name = "network",
            pathSeparator = "/",
            protocol = "test",
            host = "example.test",
            username = "",
            password = "",
        ) {
            override suspend fun getList(
                path: String,
                requestId: String?,
                batchId: String?,
            ): Result<List<FileSimpleInfo>> = Result.success(listOf(repeated, repeated))
        }

        assertFailsWith<SecurityBoundaryException> {
            SyncEndpointFileOperations().listChildren(
                type = SyncEndpointType.Network,
                ref = "network",
                desk = network,
                authorizedRoot = "/sync",
                path = "/sync",
            ).getOrThrow()
        }
    }

    @Test
    fun cyclicListingAndCancellationCannotCommitPartialSnapshot() {
        val budget = TraversalBudget(
            maxEntries = 8,
            maxDepth = 4,
            maxVisitedIdentities = 8,
            maxAggregatePathBytes = 1024,
            maxDurationMs = 10_000,
        )
        val tracker = TraversalBudgetTracker(budget, 0, { 0 })
        val committed = mutableListOf<String>()
        val result = runCatching {
            val pending = mutableListOf<String>()
            tracker.visit("root", UntrustedRelativePath.root(), 0)
            tracker.visit("child", UntrustedRelativePath.parse("child"), 1)
            pending += "child"
            tracker.visit("root", UntrustedRelativePath.parse("child/loop"), 2)
            pending.toList()
        }
        result.onSuccess(committed::addAll)

        assertTrue(result.isFailure)
        assertTrue(committed.isEmpty())

        val cancelled = TraversalBudgetTracker(
            budget = budget,
            startedAtMs = 0,
            nowMs = { 0 },
            isCancelled = { true },
        )
        assertFailsWith<SecurityBoundaryException> {
            cancelled.visit("cancelled", UntrustedRelativePath.parse("cancelled"), 0)
        }
    }
}
