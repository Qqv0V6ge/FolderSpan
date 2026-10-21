package com.folderspan.pro.core.datastore

import com.folderspan.pro.domain.model.AccountDeletionTest
import com.russhwolf.settings.MapSettings
import com.russhwolf.settings.Settings
import kotlin.test.*

class AccountDeletionRecoveryStoreTest {
    @Test fun anUnwritableStoreDoesNotPretendTheIntentIsDurable() {
        val settings = object : Settings by MapSettings() {
            override fun putString(key: String, value: String) { error("read only") }
        }
        assertFails { AccountDeletionRecoveryStore(settings).write(AccountDeletionRecovery("origin", "A", AccountDeletionTest.ID, pending = true)) }
    }

    @Test fun restartKeepsIdsButSeparatesOriginAndUuid() {
        val settings = MapSettings()
        val record = AccountDeletionRecovery("https://one.test", "A", AccountDeletionTest.ID, pending = true)
        AccountDeletionRecoveryStore(settings).write(record)
        assertEquals(record, AccountDeletionRecoveryStore(settings).read(record.origin, "A"))
        assertNull(AccountDeletionRecoveryStore(settings).read(record.origin, "B").clientRequestId)
        assertNull(AccountDeletionRecoveryStore(settings).read("https://two.test", "A").clientRequestId)
        val encoded = settings.getString(settings.keys.single(), "")
        assertFalse(encoded.contains("password"))
        settings.putString(settings.keys.single(), "broken")
        assertFails { AccountDeletionRecoveryStore(settings).read(record.origin, "A") }
    }
}
