package app.filemanager.data.main

import app.filemanager.utils.PathUtils

data class DiskMenuPermission(
    val write: Boolean = false,
    val paste: Boolean = false,
    val copy: Boolean = false,
    val move: Boolean = false,
    val delete: Boolean = false,
    val rename: Boolean = false,
    val setting: Boolean = false,
    val favorite: Boolean = false,
    val share: Boolean = false,
    val info: Boolean = false,
) {
    fun hasAnyPermission(): Boolean {
        return write || paste || copy || move || delete || rename || setting || favorite || share || info
    }
}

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
        write = true,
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
