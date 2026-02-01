package app.filemanager.data.main

import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.data.main.network.NetworkAccess
import app.filemanager.data.main.network.NetworkClientFactory
import app.filemanager.data.main.network.NetworkDriveExtras
import app.filemanager.data.main.network.NetworkFileEntry
import app.filemanager.ui.state.main.Task
import app.filemanager.utils.FileUtils
import app.filemanager.utils.PathUtils
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

data class DiskMenuPermission(
    val paste: Boolean = false,
    val copy: Boolean = false,
    val move: Boolean = false,
    val delete: Boolean = false,
    val rename: Boolean = false,
    val setting: Boolean = false,
    val favorite: Boolean = false,
    val share: Boolean = false,
    val info: Boolean = false,
)

abstract class DiskBase {
    abstract val name: String
    abstract val pathSeparator: String
    open val menuPermission: DiskMenuPermission? = null
}

data class Local(
    override val name: String = "本地",
    override val pathSeparator: String = PathUtils.getPathSeparator(),
) : DiskBase() {
    override val menuPermission: DiskMenuPermission = DiskMenuPermission(
        paste = true,
        copy = true,
        move = true,
        delete = true,
        rename = true,
        setting = true,
        favorite = true,
        share = true,
        info = true,
    )

    // Equality is based solely on name
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Local) return false
        return name == other.name
    }

    override fun hashCode(): Int = name.hashCode()
}
