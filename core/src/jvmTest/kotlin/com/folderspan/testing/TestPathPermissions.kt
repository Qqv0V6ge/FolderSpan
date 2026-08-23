package com.folderspan.testing

import com.folderspan.db.FolderSpanDatabase

internal fun FolderSpanDatabase.grantTestAdministratorAccess() {
    val permissionId = 10_003L
    devicePermissionQueries.insertWithId(
        permissionId,
        System.getProperty("java.io.tmpdir"),
        true,
        true,
        true,
        true,
        true,
        0L,
        "测试根路径权限",
    )
    deviceRoleDevicePermissionQueries.insert(1L, permissionId)
}
