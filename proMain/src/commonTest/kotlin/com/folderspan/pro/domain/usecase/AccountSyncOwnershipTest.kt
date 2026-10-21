package com.folderspan.pro.domain.usecase

import com.folderspan.pro.core.datastore.*
import com.russhwolf.settings.MapSettings
import kotlin.test.*

class AccountSyncOwnershipTest {
    @Test fun queuedLocalDataStaysWithOriginalUuidAndForeignChangesAreQuarantined() {
        val settings = MapSettings()
        SessionManager.initialize(InMemoryAuthSessionStore())
        fun login(uuid: String) = SessionManager.update(AuthSession(uuid, userUuid = uuid, userEmail = "same@example.test"))
        try {
            login("A")
            val owner = AccountSyncOwnership(settings, "origin")
            owner.localChanged()
            assertTrue(owner.canUse())
            SessionManager.clear()
            login("B")
            assertFalse(owner.canUse())
            owner.localChanged()
            login("A")
            assertFalse(owner.canUse())
            assertFalse(AccountSyncOwnership(settings, "other-origin").canUse())
        } finally { SessionManager.clear() }
    }
}
