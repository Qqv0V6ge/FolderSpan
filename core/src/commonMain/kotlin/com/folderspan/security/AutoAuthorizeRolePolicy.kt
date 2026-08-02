package com.folderspan.security

import com.folderspan.db.FolderSpanDatabase
import com.folderspan.utils.executeAsListAwait
import com.folderspan.utils.executeAsOneOrNullAwait

private const val SUPER_ADMIN_ROLE_ID = 1L
private val WINDOWS_ROOT_PERMISSION_PATH = Regex("^[A-Za-z]:/*$")

/**
 * 自动授权只接受显式配置且权限边界足够窄的角色。
 *
 * 角色配置可由配置快照替换，因此不能只校验角色是否存在。每次自动授权都必须重新读取权限，
 * 并拒绝超级管理员、递归权限、根路径权限、损坏的权限映射以及没有有效操作的角色。
 */
internal suspend fun FolderSpanDatabase.resolveSafeAutoAuthorizeRoleId(
    preferredRoleId: Long,
): Long? {
    if (preferredRoleId <= 0L || preferredRoleId == SUPER_ADMIN_ROLE_ID) {
        return null
    }
    if (deviceRoleQueries.selectById(preferredRoleId).executeAsOneOrNullAwait() == null) {
        return null
    }

    val permissions = deviceRoleDevicePermissionQueries
        .queryByRoleId(preferredRoleId)
        .executeAsListAwait()
    if (permissions.isEmpty()) {
        return null
    }
    if (
        permissions.any { permission ->
            permission.id == null ||
                permission.path.isNullOrBlank() ||
                permission.useAll == true ||
                isRootWideAutoAuthorizePermissionPath(permission.path.orEmpty())
        }
    ) {
        return null
    }
    if (
        permissions.none { permission ->
            permission.read == true ||
                permission.write == true ||
                permission.remove == true ||
                permission.rename == true
        }
    ) {
        return null
    }
    return preferredRoleId
}

private fun isRootWideAutoAuthorizePermissionPath(path: String): Boolean {
    val normalized = path.trim().replace('\\', '/')
    if (normalized.split('/').any { segment -> segment == "." || segment == ".." }) {
        // 运行时路径授权会折叠点段；自动授权必须在折叠前拒绝，避免窄路径变成父目录或根目录。
        return true
    }
    if (normalized.isEmpty() || normalized.all { character -> character == '/' }) {
        return true
    }
    if (WINDOWS_ROOT_PERMISSION_PATH.matches(normalized)) {
        return true
    }
    if (normalized.startsWith("//")) {
        val segments = normalized.split('/').filter(String::isNotEmpty)
        return segments.size <= 2
    }
    return false
}
