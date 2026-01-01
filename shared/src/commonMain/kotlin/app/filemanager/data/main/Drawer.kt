package app.filemanager.data.main

import app.filemanager.utils.PathUtils

abstract class DiskBase {
    abstract val name: String
    abstract val pathSeparator: String
}

data class Local(
    override val name: String = "本地",
    override val pathSeparator: String = PathUtils.getPathSeparator(),
) : DiskBase() {
    // Equality is based solely on name
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Local) return false
        return name == other.name
    }

    override fun hashCode(): Int = name.hashCode()
}

enum class NetworkProtocol {
    FTP,
    SFTP,
    SMB,
    WebDav,
}

data class Network(
    override val name: String,
    override val pathSeparator: String,
    val protocol: String,
    val host: String,
    val username: String,
    val password: String
) : DiskBase()
