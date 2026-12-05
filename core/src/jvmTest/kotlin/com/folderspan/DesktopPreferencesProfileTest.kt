package com.folderspan

import java.util.UUID
import java.util.prefs.Preferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DesktopPreferencesProfileTest {
    @Test fun defaultProfileKeepsTheExistingPlatformRoot() {
        assertSame(Preferences.userRoot(), desktopPreferences(null))
    }

    @Test fun explicitProfilesPersistSeparatelyUsingThePlatformUserBackend() {
        val firstName = "sdk-profile-${UUID.randomUUID()}"
        val secondName = "sdk-profile-${UUID.randomUUID()}"
        val key = "acceptance-${UUID.randomUUID()}"
        val first = desktopPreferences(firstName)
        val second = desktopPreferences(secondName)
        try {
            assertTrue(first.isUserNode)
            first.put(key, "original")
            first.flush()
            assertEquals("original", desktopPreferences(firstName).get(key, null))
            assertNull(second.get(key, null))
            assertNull(desktopPreferences(null).get(key, null))
            second.clear()
            assertEquals("original", first.get(key, null))
        } finally {
            first.removeNode()
            second.removeNode()
            Preferences.userRoot().flush()
        }
    }

    @Test fun invalidProfileNamesAreRejectedBeforeSelectingAPlatformNode() {
        for (name in listOf("", "/", "nested/profile", "../profile", "x".repeat(81))) {
            val failure = assertFailsWith<IllegalArgumentException> { desktopPreferences(name) }
            assertTrue(failure.message.orEmpty().contains("folderspan.preferencesNode"))
        }
    }
}
