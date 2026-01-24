package app.filemanager.ui.state.device

import app.filemanager.db.FileManagerDatabase
import app.filemanager.utils.PathUtils
import app.filemanager.utils.executeAsListAwait

class DeviceCertificateState(private val database: FileManagerDatabase) {
    // Map<连接的token, 角色id>
    private val permissions = mutableMapOf<String, Long>()

    // Map<设备ID, 连接token>
    private val deviceTokens = mutableMapOf<String, String>()

    // Map<token, 鉴权指纹>
    private val tokenFingerprints = mutableMapOf<String, DeviceTokenFingerprint>()

    /**
     * 设置设备权限
     * @param deviceId 设备ID
     * @param roleId 角色ID
     */
    fun setDevicePermission(deviceId: String, roleId: Long) {
        deviceTokens[deviceId]?.let { token ->
            permissions[token] = roleId
        }
    }

    /**
     * 设置设备token和权限
     * @param deviceId 设备ID
     * @param token 连接token
     * @param roleId 角色ID
     */
    fun setDeviceTokenAndPermission(
        deviceId: String,
        token: String,
        roleId: Long,
        fingerprint: DeviceTokenFingerprint? = null
    ) {
        deviceTokens[deviceId] = token
        permissions[token] = roleId
        updateFingerprint(token, deviceId, fingerprint)
    }

    /**
     * 移除设备权限
     * @param deviceId 设备ID
     */
    fun removeDevicePermission(deviceId: String) {
        deviceTokens[deviceId]?.let { token ->
            permissions.remove(token)
            tokenFingerprints.remove(token)
        }
    }

    /**
     * 设置设备token
     * @param deviceId 设备ID
     * @param token 连接token
     */
    fun setDeviceToken(
        deviceId: String,
        token: String,
        fingerprint: DeviceTokenFingerprint? = null
    ) {
        deviceTokens[deviceId] = token
        updateFingerprint(token, deviceId, fingerprint)
    }

    /**
     * 移除设备token
     * @param deviceId 设备ID
     */
    fun removeDeviceToken(deviceId: String) {
        deviceTokens[deviceId]?.let { token ->
            permissions.remove(token)
            tokenFingerprints.remove(token)
        }
        deviceTokens.remove(deviceId)
    }

    /**
     * 通过 token 获取对应的设备ID
     */
    fun getDeviceIdByToken(token: String): String? {
        return deviceTokens.entries.firstOrNull { item ->  item.value == token }?.key
    }

    /**
     * 直接通过 token 移除授权（同时清理 token 与 deviceId 的关联）。
     */
    fun removeToken(token: String) {
        permissions.remove(token)
        // 反查并清理 deviceId -> token 的映射（若存在）
        val deviceId = deviceTokens.entries.firstOrNull { item ->  item.value == token }?.key
        if (deviceId != null) {
            deviceTokens.remove(deviceId)
        }
        tokenFingerprints.remove(token)
    }

    /**
     * 校验 token 是否有效（是否在当前已登记的权限映射中）
     */
    fun isTokenValid(token: String, fingerprint: DeviceTokenFingerprint? = null): Boolean {
        if (!permissions.contains(token)) return false
        val expectedFingerprint = tokenFingerprints[token] ?: return true
        val matched = expectedFingerprint.matches(fingerprint)
        if (!matched) {
            removeToken(token)
        }
        return matched
    }

    /**
     * 检查是否具备指定权限。
     * 路径匹配前会规范化，兼容 Windows 分隔符和大小写差异。
     *
     * @param token 设备认证 token
     * @param path 目标路径
     * @param permission 权限类型（read/write/remove/rename）
     * @return true 表示无权限（应拒绝），false 表示允许
     */
    suspend fun checkPermission(token: String, path: String, permission: String): Boolean {
        if (!permissions.contains(token)) {
            return true
        }

        val rolePermissions = database.deviceRoleDevicePermissionQueries
            .queryByRoleId(permissions[token] ?: 0L)
            .executeAsListAwait()

        if (rolePermissions.isEmpty()) {
            return true
        }

        val normalizedPath = normalizePermissionPath(path)
        val firstOrNull = rolePermissions.firstOrNull { item ->
            val permissionStatus = mapOf(
                "read" to item.read,
                "write" to item.write,
                "remove" to item.remove,
                "rename" to item.rename,
            )[permission] ?: false

            if (!permissionStatus) {
                return@firstOrNull false
            }

            val permissionPath = normalizePermissionPath(item.path ?: "")
            if (permissionPath.isEmpty()) {
                return@firstOrNull false
            }

            normalizedPath == permissionPath ||
                (item.useAll == true && normalizedPath.contains(permissionPath))
        }

        return firstOrNull == null
    }

    /**
     * 规范化权限路径，统一跨平台格式。
     *
     * @param path 原始路径
     * @return 规范化后的路径
     */
    private fun normalizePermissionPath(path: String): String {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return ""
        return if (PathUtils.getPathSeparator() == "\\") {
            normalizeWindowsPath(trimmed)
        } else {
            normalizeUnixPath(trimmed)
        }
    }

    /**
     * Windows 路径不区分大小写，分隔符统一为反斜杠。
     * 会将盘符根路径统一为 `c:\` 形式。
     *
     * @param path 原始路径
     * @return 规范化后的路径
     */
    private fun normalizeWindowsPath(path: String): String {
        var normalized = path.replace('/', '\\').trim()
        val driveRootRegex = Regex("^[A-Za-z]:\\\\?$")
        if (driveRootRegex.matches(normalized)) {
            val drive = normalized.substring(0, 2).lowercase()
            return "$drive\\"
        }
        if (normalized.length > 1 && normalized.endsWith("\\")) {
            normalized = normalized.trimEnd('\\')
            if (normalized.isEmpty()) {
                normalized = "\\"
            }
        }
        return normalized.lowercase()
    }

    /**
     * Unix 路径区分大小写，分隔符统一为斜杠。
     *
     * @param path 原始路径
     * @return 规范化后的路径
     */
    private fun normalizeUnixPath(path: String): String {
        var normalized = path.replace('\\', '/')
        if (normalized.length > 1 && normalized.endsWith("/")) {
            normalized = normalized.dropLast(1)
        }
        return normalized
    }
    /**
     * 更新 token 的指纹信息。
     *
     * @param token 设备认证 token
     * @param deviceId 设备 ID
     * @param fingerprint 指纹信息，传 null 表示清除
     */
    private fun updateFingerprint(
        token: String,
        deviceId: String,
        fingerprint: DeviceTokenFingerprint?
    ) {
        if (fingerprint == null) {
            tokenFingerprints.remove(token)
            return
        }

        tokenFingerprints[token] = fingerprint.copy(deviceId = deviceId)
    }
}

data class DeviceTokenFingerprint(
    val deviceId: String,
    val clientIp: String?,
    val userAgent: String?
) {
    fun matches(other: DeviceTokenFingerprint?): Boolean {
        if (other == null) return false

        if (deviceId.isNotEmpty()) {
            if (other.deviceId.isEmpty()) return false
            if (deviceId != other.deviceId) return false
        }

        if (!clientIp.isNullOrBlank() && !other.clientIp.isNullOrBlank() && clientIp != other.clientIp) {
            return false
        }

        if (!userAgent.isNullOrBlank() && !other.userAgent.isNullOrBlank() && userAgent != other.userAgent) {
            return false
        }

        return true
    }
}
