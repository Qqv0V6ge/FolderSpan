package com.folderspan.ui.screen.file

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.tooling.preview.Preview
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.service.mcp.file.FileEndpointRef
import com.folderspan.ui.state.file.*

internal fun sampleCopyDestinationState(): Pair<CopyDestinationState, List<CopyDestination>> {
    fun endpoint(type: FileProtocol) = CopyEndpointIdentity("preview", FileEndpointRef(type, if (type == FileProtocol.Local) "" else type.name), type.name, "/")
    val local = endpoint(FileProtocol.Local)
    val source = FileSimpleInfo.pathFileSimpleInfo("/Pictures/photo.jpg").copy(isDirectory = false)
    val state = CopyDestinationState("preview", listOf(CopyFileSnapshot(local, source)))
    val targets = FileProtocol.entries.map { type ->
        val identity = endpoint(type)
        val file = FileSimpleInfo.pathFileSimpleInfo("/Archive/Photos").copy(protocol = type, protocolId = identity.endpoint.sourceId)
        CopyDestination(CopyFileSnapshot(identity, file), when (type) {
            FileProtocol.Local -> "Documents"
            FileProtocol.Device -> "Laptop backup"
            FileProtocol.Share -> "Shared folder"
            FileProtocol.Network -> "Archive · long directory name for family photographs"
        }, type.name, if (type == FileProtocol.Share) "Read-only" else null)
    }
    state.select(targets.first())
    return state to targets
}

@Composable
internal fun CopyDestinationSample(onNewWindow: (() -> Unit)? = null) {
    val (state, targets) = remember { sampleCopyDestinationState() }
    val controls by state.controls.collectAsState()
    val selected by state.selected.collectAsState()
    CopyDestinationPage(controls, emptyList(), selected, state.visibleDestinations(targets), 3, false, emptyList(), null,
        onBack = {}, onQuery = state::setQuery, onType = state::toggleType, onGroup = state::setGroupExpanded,
        onAllExpanded = state::setAllExpanded, onShowSelected = state::showSelected, onScroll = state::rememberScroll,
        onToggle = { target -> if (selected.any { it.directory.sameLocation(target.directory) }) state.remove(target.directory) else state.select(target) },
        onRemove = { state.remove(it.directory) }, onBrowse = {}, onMore = {}, onRetry = {}, onRefresh = {}, onNewWindow = onNewWindow, onSubmit = {})
}

@Preview(name = "Compact", widthDp = 360, heightDp = 800)
@Composable private fun CompactCopyPreview() { MaterialTheme { CopyDestinationSample() } }
@Preview(name = "Short", widthDp = 640, heightDp = 360)
@Composable private fun ShortCopyPreview() { MaterialTheme { CopyDestinationSample() } }
@Preview(name = "Medium", widthDp = 720, heightDp = 900)
@Composable private fun MediumCopyPreview() { MaterialTheme { CopyDestinationSample() } }
@Preview(name = "Expanded", widthDp = 1024, heightDp = 768)
@Composable private fun ExpandedCopyPreview() { MaterialTheme { CopyDestinationSample() } }
@Preview(name = "Large", widthDp = 1366, heightDp = 900)
@Composable private fun LargeCopyPreview() { MaterialTheme { CopyDestinationSample() } }
@Preview(name = "Extra large", widthDp = 1600, heightDp = 900)
@Composable private fun ExtraLargeCopyPreview() { MaterialTheme { CopyDestinationSample() } }
