package com.folderspan.pro.domain.usecase

import com.folderspan.pro.core.network.requiresAccountLifecycleWrite
import kotlin.test.*

class AccountLifecycleRequestPolicyTest {
    @Test fun businessEntryMatrixUsesTheSamePolicyForEveryCaller() {
        listOf(
            "PUT" to "/api/v1/user/profile", "PUT" to "/api/v1/user/profile/avatar",
            "DELETE" to "/api/v1/user/profile/avatar", "POST" to "/api/v1/settings/entries",
            "POST" to "/api/v1/settings/entries/batch", "POST" to "/api/v1/settings/targets/clone",
            "POST" to "/api/v1/plugins/developer/projects", "PUT" to "/api/v1/plugins/developer/projects/a/uploads/b/files/hash",
            "POST" to "/api/v1/plugins/developer/sessions", "POST" to "/api/v1/plugins/developer/submissions",
            "POST" to "/api/v1/orders/plugins/a/orders", "POST" to "/api/v1/payments/",
            "POST" to "/api/v1/reports/plugin", "POST" to "/api/v1/feedbacks", "PUT" to "/api/v1/feedbacks",
            "GET" to "/api/v1/webrtc/ws", "POST" to "/api/v1/webrtc/rooms",
        ).forEach { (method, path) -> assertTrue(requiresAccountLifecycleWrite(method, path), "$method $path") }
        listOf(
            "GET" to "/api/v1/user/profile", "GET" to "/api/v1/user/devices",
            "DELETE" to "/api/v1/user/devices/1", "PUT" to "/api/v1/user/password",
            "POST" to "/api/v1/user/account-deletion", "POST" to "/api/v1/user/account-deletion/a/withdraw",
            "GET" to "/api/v1/settings/entries", "GET" to "/api/v1/orders/plugins/a/orders",
            "GET" to "/api/v1/plugins/developer/earnings", "POST" to "/api/v1/plugins/developer/sessions/stop",
            "POST" to "/api/v1/feedbacks/a/read", "POST" to "/api/v1/feedbacks/a/withdraw",
        ).forEach { (method, path) -> assertFalse(requiresAccountLifecycleWrite(method, path), "$method $path") }
    }
}
