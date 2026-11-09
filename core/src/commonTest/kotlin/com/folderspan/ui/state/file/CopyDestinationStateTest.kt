package com.folderspan.ui.state.file

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.service.mcp.file.FileEndpointRef
import com.folderspan.service.network.StorageReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class CopyDestinationStateTest {
    private val local = endpoint(FileProtocol.Local, "")
    private val network = endpoint(FileProtocol.Network, "network-one")

    @Test
    fun snapshotsRetainEverySourceAndCannotBeMutatedThroughFilesOrInputLists() {
        val file = file("/source.txt", local, directory = false)
        val remote = file("/source.txt", network, directory = false)
            .copy(storageReference = StorageReference(id = "object-one"), size = 12, updatedDate = 34)
        val inputs = mutableListOf(CopyFileSnapshot(local, file), CopyFileSnapshot(network, remote))
        val draft = CopyDestinationState("runtime", inputs)
        inputs.clear()
        file.path = "/changed.txt"
        remote.protocolId = "other"
        draft.sources[1].file.path = "/returned-copy.txt"
        assertEquals(2, draft.sources.size)
        assertEquals("/source.txt", draft.sources[0].file.path)
        assertEquals("network-one", draft.sources[1].file.protocolId)
        assertEquals(StorageReference(id = "object-one"), draft.sources[1].location.storageReference)
        assertEquals(12L, draft.sources[1].file.size)
        assertEquals(34L, draft.sources[1].file.updatedDate)
    }

    @Test
    fun objectAndCanonicalPathAliasesCountAsOneTarget() {
        val draft = draft()
        val first = destination("/one", reference = StorageReference(id = "same"))
        val alias = destination("/alias", reference = StorageReference(id = "same"))
        assertEquals(CopyDestinationSelectionResult.Added, draft.select(first))
        assertEquals(CopyDestinationSelectionResult.AlreadySelected, draft.select(alias))
        val canonicalAlias = CopyDestination(
            CopyFileSnapshot(network, file("/link", network), canonicalPath = "/one"), "Alias", "Connection",
        )
        assertEquals(CopyDestinationSelectionResult.AlreadySelected, draft.select(canonicalAlias))
        assertEquals(1, draft.selected.value.size)
    }

    @Test
    fun separateDiscoveryBindingsDeduplicateAliasesButKeepDifferentRootNamespaces() {
        val draft = draft()
        val first = destination("/one")
        assertEquals(CopyDestinationSelectionResult.Added, draft.select(first))
        val alias = CopyDestination(CopyFileSnapshot(network.copy(connectionBinding = "another-window"), file("/one", network)), "Alias", "Alias")
        assertEquals(CopyDestinationSelectionResult.AlreadySelected, draft.select(alias))
        val otherRoot = network.copy(connectionBinding = "another-root", pathNamespace = "root-two")
        assertEquals(CopyDestinationSelectionResult.Added, draft.select(CopyDestination(CopyFileSnapshot(otherRoot, file("/one", otherRoot)), "Other root", "Cloud")))
        assertEquals(2, draft.selected.value.size)
    }

    @Test
    fun sameConnectionAllowsIndependentDirectoriesButRejectsBothNestingDirections() {
        val draft = draft()
        assertEquals(CopyDestinationSelectionResult.Added, draft.select(destination("/one")))
        assertEquals(CopyDestinationSelectionResult.Added, draft.select(destination("/two")))
        assertEquals(CopyDestinationSelectionResult.OverlappingDirectory, draft.select(destination("/one/child")))
        assertEquals(CopyDestinationSelectionResult.OverlappingDirectory, draft.select(destination("/")))
        assertEquals(2, draft.selected.value.size)
    }

    @Test
    fun objectParentReferencesAlsoRejectNestedAliases() {
        val draft = draft()
        draft.select(destination("/one", reference = StorageReference(id = "parent")))
        val child = destination("/alias", reference = StorageReference(id = "child", parentId = "parent"))
        assertEquals(CopyDestinationSelectionResult.OverlappingDirectory, draft.select(child))
    }

    @Test
    fun identityRetainsRuntimeConnectionAndEndpointPathRules() {
        val windows = endpoint(FileProtocol.Device, "windows", separator = "\\")
        val draft = draft()
        val first = destination("C:\\Target", windows)
        assertEquals(CopyDestinationSelectionResult.Added, draft.select(first))
        assertEquals(CopyDestinationSelectionResult.AlreadySelected, draft.select(destination("c:/target/", windows)))
        assertEquals(CopyDestinationSelectionResult.Added, draft.select(destination("/Target")))
        assertEquals(CopyDestinationSelectionResult.Added, draft.select(destination("/target")))
        assertEquals(CopyDestinationSelectionResult.WrongRuntime,
            draft.select(destination("/other", network.copy(runtimeId = "another-runtime"))))
        assertFalse(draft.belongsToRuntime("another-runtime"))
        assertNotEquals(network, network.copy(connectionBinding = "rebound"))
        assertEquals(3, draft.selected.value.size)
    }

    @Test
    fun sourceVersionAndConnectionChangesNeverMutateTheSnapshot() {
        val original = file("/source.txt", network, directory = false).copy(size = 10, updatedDate = 42)
        val snapshot = CopyFileSnapshot(network, original)
        assertTrue(snapshot.matchesCurrent(network, original))
        assertFalse(snapshot.matchesCurrent(network, original.copy(updatedDate = 43)))
        assertFalse(snapshot.matchesCurrent(network, original.copy(size = 11)))
        assertFalse(snapshot.matchesCurrent(network.copy(connectionBinding = "new-binding"), original))
        assertFalse(snapshot.matchesCurrent(network.copy(runtimeId = "new-runtime"), original))
    }

    @Test
    fun sourceFoldersAndFilesCannotBeCopiedIntoThemselves() {
        val folder = CopyFileSnapshot(network, file("/source", network))
        val draft = CopyDestinationState("runtime", listOf(folder))
        assertEquals(CopyDestinationSelectionResult.SourceDestinationConflict, draft.select(destination("/source")))
        assertEquals(CopyDestinationSelectionResult.SourceDestinationConflict, draft.select(destination("/source/child")))
        assertEquals(CopyDestinationSelectionResult.SourceDestinationConflict, draft.select(destination("/")))
        val fileDraft = CopyDestinationState("runtime", listOf(
            CopyFileSnapshot(network, file("/source/file.txt", network, directory = false)),
        ))
        assertEquals(CopyDestinationSelectionResult.SourceDestinationConflict, fileDraft.select(destination("/source")))
        assertEquals(CopyDestinationSelectionResult.Added, fileDraft.select(destination("/other")))
    }

    @Test
    fun windowsOwnDifferentRequestsAndSelections() {
        val first = draft()
        val second = draft()
        first.select(destination("/one"))
        second.select(destination("/two"))
        assertNotEquals(first.requestId, second.requestId)
        first.remove(first.selected.value.single().directory)
        assertTrue(first.selected.value.isEmpty())
        assertEquals("/two", second.selected.value.single().directory.file.path)
    }

    @Test
    fun unavailableSelectionIsRetainedAndCanBeRemovedWithoutRetargeting() {
        val draft = draft()
        val target = destination("/one")
        draft.select(target)
        draft.updateAvailability(target.directory, "Disconnected")
        assertEquals("Disconnected", draft.selected.value.single().unavailableReason)
        assertEquals("/one", draft.selected.value.single().directory.file.path)
        draft.remove(target.directory)
        assertTrue(draft.selected.value.isEmpty())
        assertEquals(CopyDestinationSelectionResult.Unavailable,
            draft.select(target.copy(unavailableReason = "Read only")))
        assertEquals(CopyDestinationSelectionResult.Unavailable,
            draft.select(CopyDestination(CopyFileSnapshot(network, file("/file", network, false)), "File", "Connection")))
    }

    @Test
    fun invalidEndpointOrSourceOwnershipIsRejected() {
        assertFailsWith<IllegalArgumentException> { network.copy(connectionBinding = "") }
        assertFailsWith<IllegalArgumentException> { CopyFileSnapshot(network, file("/one", local)) }
        assertFailsWith<IllegalArgumentException> { CopyDestinationState("other", draft().sources) }
        assertFailsWith<IllegalArgumentException> { CopyDestinationState("runtime", emptyList()) }
    }

    @Test
    fun searchCombinesNameConnectionAndPathWithTypeFiltersIgnoringCase() {
        val draft = draft()
        val device = endpoint(FileProtocol.Device, "device-one")
        val candidates = listOf(
            destination("/photos", device).copy(name = "Camera", connectionName = "Laptop"),
            destination("/backup", network).copy(name = "Photos", connectionName = "Cloud"),
            destination("/photos", local),
        )
        draft.setQuery(" PHOTOS ")
        draft.toggleType(FileProtocol.Device)
        draft.toggleType(FileProtocol.Network)
        assertEquals(listOf(FileProtocol.Device, FileProtocol.Network),
            draft.visibleDestinations(candidates).map { it.directory.endpoint.endpoint.protocol })
        draft.setQuery("LAPTOP")
        assertEquals("Camera", draft.visibleDestinations(candidates).single().name)
        draft.toggleType(FileProtocol.Device)
        draft.toggleType(FileProtocol.Network)
        draft.setQuery("photos")
        assertEquals(3, draft.visibleDestinations(candidates).size)
        assertTrue(draft.controls.value.types.isEmpty())
    }

    @Test
    fun filtersAndCollapsedGroupsNeverDropSelectedDestinationsOrScroll() {
        val draft = draft()
        val target = destination("/backup")
        draft.select(target)
        draft.rememberScroll(12, 34)
        draft.showSelected(true)
        draft.setGroupExpanded(FileProtocol.Network, false)
        draft.setQuery("no match")
        draft.toggleType(FileProtocol.Local)
        assertTrue(draft.visibleDestinations(listOf(target)).isEmpty())
        assertEquals(1, draft.selected.value.size)
        assertFalse(FileProtocol.Network in draft.controls.value.expandedGroups)
        assertEquals(12, draft.controls.value.firstVisibleItemIndex)
        assertEquals(34, draft.controls.value.firstVisibleItemOffset)
        assertTrue(draft.controls.value.showSelected)
        draft.setQuery("")
        draft.toggleType(FileProtocol.Local)
        assertEquals(listOf(target), draft.visibleDestinations(listOf(target)))
        assertFalse(FileProtocol.Network in draft.controls.value.expandedGroups)
    }

    @Test
    fun expandAllAndCollapseAllOnlyChangeGroupVisibility() {
        val draft = draft()
        draft.select(destination("/backup"))
        draft.setAllExpanded(false)
        assertTrue(draft.controls.value.expandedGroups.isEmpty())
        assertEquals(1, draft.selected.value.size)
        draft.setAllExpanded(true)
        assertEquals(FileProtocol.entries.toSet(), draft.controls.value.expandedGroups)
    }

    @Test
    fun emptyStatesSeparateLoadingNoTargetsFilteringReadOnlyAndErrors() {
        val draft = draft()
        val target = destination("/backup")
        assertEquals(CopyDestinationView.NoTargets, draft.view(emptyList()))
        assertEquals(CopyDestinationView.Loading, draft.view(emptyList(), loading = true))
        assertEquals(CopyDestinationView.Error, draft.view(emptyList(), failed = true))
        assertEquals(CopyDestinationView.NoWritableTargets, draft.view(listOf(target.copy(unavailableReason = "Read only"))))
        assertEquals(CopyDestinationView.Content, draft.view(listOf(target), loading = true, failed = true))
        draft.setQuery("missing")
        assertEquals(CopyDestinationView.NoMatches, draft.view(listOf(target)))
    }

    @Test
    fun controlsAndInvalidSelectionsRemainIsolatedBetweenWindows() {
        val first = draft()
        val second = draft()
        val target = destination("/backup")
        first.select(target)
        first.setQuery("first window")
        first.toggleType(FileProtocol.Network)
        first.setAllExpanded(false)
        first.updateAvailability(target.directory, "Authorization revoked")
        assertEquals(CopyDestinationControls(), second.controls.value)
        assertTrue(second.selected.value.isEmpty())
        assertEquals("Authorization revoked", first.selected.value.single().unavailableReason)
        assertEquals(1, first.selected.value.size)
    }

    private fun draft() = CopyDestinationState("runtime", listOf(
        CopyFileSnapshot(local, file("/source.txt", local, directory = false)),
    ))

    private fun endpoint(protocol: FileProtocol, id: String, separator: String = "/") = CopyEndpointIdentity(
        "runtime", FileEndpointRef(protocol, id), "binding-$id", separator,
    )

    private fun destination(
        path: String,
        endpoint: CopyEndpointIdentity = network,
        reference: StorageReference? = null,
    ) = CopyDestination(CopyFileSnapshot(endpoint, file(path, endpoint).copy(storageReference = reference)), path, "Connection")

    private fun file(path: String, endpoint: CopyEndpointIdentity, directory: Boolean = true) = FileSimpleInfo(
        name = path.replace('\\', '/').substringAfterLast('/'), path = path,
        isDirectory = directory, isHidden = false, mineType = "", size = 0,
        createdDate = 0, updatedDate = 0, protocol = endpoint.endpoint.protocol,
        protocolId = endpoint.endpoint.sourceId,
    )
}
