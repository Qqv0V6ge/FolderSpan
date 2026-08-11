package com.folderspan.share

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.ui.navigation.matchesScreen
import com.folderspan.ui.screen.file.share.FileShareScreen
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.file.ShareListDropResourceRegistry
import com.folderspan.ui.state.file.normalizeShareListDropFiles
import com.folderspan.ui.state.main.MainState

/**
 * 将平台系统分享/文件打开入口归一化后的文件交给分享页。
 *
 * 文件先写入独立于 Composition 的 [FileShareState]，确保冷启动与页面已打开时使用同一条消费路径；
 * 仅当分享页不在栈顶时才发起导航，避免重复压栈。
 */
internal fun openIncomingFilesInFileShare(
    files: List<FileSimpleInfo>,
    fileShareState: FileShareState,
    mainState: MainState,
    releaseResources: (() -> Unit)? = null,
): Boolean {
    val normalizedFiles = normalizeShareListDropFiles(files)
    fileShareState.updateIncomingFiles(normalizedFiles)
    val acceptedFiles = fileShareState.incomingFiles
    if (acceptedFiles.isEmpty()) {
        releaseResources?.invoke()
        return false
    }

    if (releaseResources != null) {
        ShareListDropResourceRegistry.register(
            referencedPaths = acceptedFiles.map { item -> item.path },
            release = releaseResources,
        )
    }
    if (!mainState.currentRoute.matchesScreen(FileShareScreen)) {
        mainState.requestOpenScreen(FileShareScreen)
    }
    return true
}
