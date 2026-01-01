package app.filemanager.ui.state.device

import app.filemanager.db.FileManagerDatabase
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
        return deviceTokens.entries.firstOrNull { it.value == token }?.key
    }

    /**
     * 直接通过 token 移除授权（同时清理 token 与 deviceId 的关联）。
     */
    fun removeToken(token: String) {
        permissions.remove(token)
        // 反查并清理 deviceId -> token 的映射（若存在）
        val deviceId = deviceTokens.entries.firstOrNull { it.value == token }?.key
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

    suspend fun checkPermission(token: String, path: String, permission: String): Boolean {
        if (!permissions.contains(token)) {
            return true
        }

        val permissions = database.deviceRoleDevicePermissionQueries
            .queryByRoleId(permissions[token] ?: 0L)
            .executeAsListAwait()

        if (permissions.isEmpty()) {
            return true
        }

        val firstOrNull = permissions.firstOrNull {
            val permissionStatus = mapOf(
                "read" to it.read,
                "write" to it.write,
                "remove" to it.remove,
                "rename" to it.rename,
            )[permission] ?: false

            (permissionStatus && (path == it.path || (path.contains(it.path ?: "") && it.useAll == true)))
        }

        return firstOrNull == null
    }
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
