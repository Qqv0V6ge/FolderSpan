package app.filemanager.utils

import androidx.compose.ui.awt.ComposeWindow
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.Local
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.HomeState
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetAdapter
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.io.File
import javax.swing.SwingUtilities
import kotlinx.coroutines.launch

/**
 * 负责为 Compose Desktop 窗口安装文件拖拽处理逻辑。
 *
 * 当用户拖入文件夹或文件时，将自动切换到目标目录（文件则使用其父目录）。
 */
object DesktopFileDropHandler {

    /**
     * 为指定的 ComposeWindow 注册拖拽监听器。
     *
     * @param window 需要支持拖拽的窗口。
     * @param fileState 用于更新路径的文件状态实例。
     * @return 在不再需要监听器时调用的清理函数。
     */
    fun install(window: ComposeWindow, fileState: FileState, homeState: HomeState): () -> Unit {
        val dropListener = object : DropTargetAdapter() {
            override fun dragEnter(dtde: DropTargetDragEvent) {
                if (dtde.isFileDrag()) {
                    dtde.acceptDrag(DnDConstants.ACTION_COPY)
                    LogKit.d("文件拖拽: dragEnter 接受")
                } else {
                    LogKit.d("文件拖拽: dragEnter 拒绝，非文件类型")
                    dtde.rejectDrag()
                }
            }

            override fun dragOver(dtde: DropTargetDragEvent) {
                if (dtde.isFileDrag()) {
                    dtde.acceptDrag(DnDConstants.ACTION_COPY)
                } else {
                    dtde.rejectDrag()
                }
            }

            override fun drop(dtde: DropTargetDropEvent) {
                if (!dtde.isFileDrop()) {
                    LogKit.d("文件拖拽: drop 拒绝，非文件类型")
                    dtde.rejectDrop()
                    return
                }

                dtde.acceptDrop(DnDConstants.ACTION_COPY)
                val success = runCatching {
                    val files = dtde.transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<*>
                        ?: return@runCatching false
                    val target = files.firstOrNull() as? File ?: return@runCatching false

                    fileState.mainScope.launch {
                        val desk = fileState.deskType.value
                        when (desk) {
                            is Local -> {
                                val targetPath = if (target.isDirectory) {
                                    target.absolutePath
                                } else {
                                    target.parentFile?.absolutePath
                                }

                                if (targetPath.isNullOrBlank()) {
                                    LogKit.d("文件拖拽: 无法识别拖拽目标 ${target.path}")
                                    return@launch
                                }

                                LogKit.i("文件拖拽: 打开路径 $targetPath")
                                fileState.updatePath(targetPath)
                            }

                            is Device -> {
                                val sourcePaths = files.filterIsInstance<File>()
                                    .map { item -> item.absolutePath }
                                homeState.requestDeviceDropUpload(desk.id, fileState.path.value, sourcePaths)
                            }

                            else -> {
                                LogKit.d("文件拖拽: 当前磁盘类型不支持拖拽打开 (${desk::class.simpleName})")
                            }
                        }
                    }
                    true
                }.onFailure { item ->
                    LogKit.e("文件拖拽失败", item)
                }.getOrDefault(false)

                dtde.dropComplete(success)
            }
        }

        val rootDropTarget = DropTarget(window.contentPane, DnDConstants.ACTION_COPY, dropListener, true)
        val childDropTargets = mutableListOf<DropTarget>()

        fun registerChildTargets() {
            window.contentPane.components.forEach { component ->
                if (childDropTargets.none { item ->  item.component == component }) {
                    childDropTargets += DropTarget(component, DnDConstants.ACTION_COPY, dropListener, true)
                }
            }
        }

        registerChildTargets()
        SwingUtilities.invokeLater { registerChildTargets() }

        return {
            rootDropTarget.removeDropTargetListener(dropListener)
            window.contentPane.dropTarget = null
            childDropTargets.forEach { target ->
                runCatching { target.removeDropTargetListener(dropListener) }
            }
        }
    }
}

private fun DropTargetDragEvent.isFileDrag(): Boolean =
    transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)

private fun DropTargetDropEvent.isFileDrop(): Boolean =
    transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)
