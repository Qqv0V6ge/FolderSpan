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
    val targets = listOf(
        Triple(FileProtocol.Local, "本机", "/home/webb"),
        Triple(FileProtocol.Device, "Redmi K30 Pro", "/storage/emulated/0"),
        Triple(FileProtocol.Network, "家庭文件库", "/Archive"),
    ).map { (type, name, path) ->
        val identity = endpoint(type)
        val file = FileSimpleInfo.pathFileSimpleInfo(path).copy(protocol = type, protocolId = identity.endpoint.sourceId)
        CopyDestination(CopyFileSnapshot(identity, file), name, name)
    }
    state.select(targets.first())
    return state to targets
}

@Composable
internal fun CopyDestinationSample() {
    val (state, targets) = remember { sampleCopyDestinationState() }
    val controls by state.controls.collectAsState()
    val selected by state.selected.collectAsState()
    CopyDestinationPage(controls, targets.map { CopyDestinationLoad(it.directory.endpoint, it.connectionName, listOf(it), false) },
        selected, state.visibleDestinations(targets), 1, false, emptyList(), null,
        onBack = {}, onScroll = state::rememberScroll,
        onToggle = { target -> if (selected.any { it.directory.sameLocation(target.directory) }) state.remove(target.directory) else state.select(target) },
        onBrowse = {}, onMore = {}, onRetry = {}, onRefresh = {}, onSubmit = {})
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
