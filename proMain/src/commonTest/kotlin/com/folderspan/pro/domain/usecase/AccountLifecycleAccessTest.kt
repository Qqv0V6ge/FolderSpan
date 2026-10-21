package com.folderspan.pro.domain.usecase

import com.folderspan.pro.domain.model.*
import kotlin.test.*
import kotlin.time.Instant

class AccountLifecycleAccessTest {
    @Test fun onlyCurrentSessionAndNonDecreasingRevisionCanRestoreWrites() {
        val access = AccountLifecycleAccess(now = { Instant.parse("2026-10-21T00:00:00Z") })
        val a = AccountIdentity("https://one.test", "A", 1)
        val b = a.copy(userUuid = "B", generation = 2)
        access.bind(a)
        assertFalse(access.canWrite(a))
        assertTrue(access.accept(a, state("cooling_off", 4)))
        access.bind(b)
        assertFalse(access.accept(a, state("active", 5)))
        assertFalse(access.canWrite(b))
        assertTrue(access.accept(b, state("cooling_off", 4)))
        assertFalse(access.accept(b, state("active", 3)))
        assertFalse(access.accept(b, state("active", 4)))
        assertFalse(access.canWrite(b))
        assertTrue(access.accept(b, state("active", 5)))
        assertTrue(access.canWrite(b))
        access.bind(b.copy(generation = 3), state("active", 5))
        assertFalse(access.canWrite(b.copy(generation = 3)))
    }

    @Test fun fixedDeadlineExpiresAtTheBoundaryAndCannotBeExtendedByClockRollback() {
        val end = Instant.parse("2026-11-04T00:00:00Z")
        var now = Instant.parse("2026-11-03T23:59:59Z")
        var elapsed = 0L
        val access = AccountLifecycleAccess(now = { now }, elapsedMillis = { elapsed })
        val identity = AccountIdentity("origin", "A", 1)
        access.bind(identity)
        access.accept(identity, state("cooling_off", 4))
        assertFalse(access.checkDeadline())
        now = Instant.parse("2026-10-20T00:00:00Z")
        elapsed = 999
        access.accept(identity, state("cooling_off", 4))
        assertFalse(access.checkDeadline())
        elapsed = 1_000
        assertTrue(access.checkDeadline())
        assertFalse(access.accept(identity, state("active", 5)))
        now = end
        assertTrue(access.checkDeadline())
        assertFalse(access.canWrite(identity))
    }

    @Test fun pendingRestoreAndInvalidProjectionNeverReleaseRestrictions() {
        val access = AccountLifecycleAccess(now = { Instant.parse("2026-10-21T00:00:00Z") })
        val identity = AccountIdentity("origin", "A", 1)
        access.bind(identity)
        access.accept(identity, state("cooling_off", 4))
        access.accept(identity, state("withdrawing", 5))
        assertFalse(access.canWrite(identity))
        access.restrict(identity)
        assertFalse(access.canWrite(identity))
        assertFails { access.accept(identity, state("active", 6).copy(contractVersion = "future")) }
        assertFalse(access.canWrite(identity))
        access.accept(identity, state("active", 6))
        assertTrue(access.canWrite(identity))
    }

    private fun state(phase: String, revision: Long) = parseAccountDeletionState(AccountDeletionTest.fixture(phase, revision))
}
