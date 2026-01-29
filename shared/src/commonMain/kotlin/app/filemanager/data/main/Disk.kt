package app.filemanager.data.main

import app.filemanager.utils.PathUtils

data class DiskMenuPermission(
    val paste: Boolean = false,
    val copy: Boolean = false,
    val move: Boolean = false,
    val delete: Boolean = false,
    val rename: Boolean = false,
    val setting: Boolean = false,
    val favoriteStatus: Boolean = false,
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

enum class NetworkProtocol {
    FTP,
    SFTP,
    SMB,
    WebDav,
}

open class Network(
    override val name: String,
    override val pathSeparator: String,
    open val protocol: String,
    open val host: String,
    open val username: String,
    open val password: String
) : DiskBase() {
    override val menuPermission: DiskMenuPermission = DiskMenuPermission(
        paste = false,
        copy = false,
        move = false,
        delete = false,
        rename = false,
        setting = false,
        favorite = false,
        share = false,
        info = false,
    )
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Network) return false
        return name == other.name &&
            pathSeparator == other.pathSeparator &&
            protocol == other.protocol &&
            host == other.host &&
            username == other.username &&
            password == other.password
    }

    override fun hashCode(): Int {
        var result = name.hashCode()
        result = 31 * result + pathSeparator.hashCode()
        result = 31 * result + protocol.hashCode()
        result = 31 * result + host.hashCode()
        result = 31 * result + username.hashCode()
        result = 31 * result + password.hashCode()
        return result
    }

    override fun toString(): String {
        return "Network(name=$name, pathSeparator=$pathSeparator, protocol=$protocol, host=$host, username=$username, password=$password)"
    }
}

fun Network.buildProtocolId(): String {
    return "network:$protocol:$host:$username"
}
