package app.filemanager.utils

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopDpiSupportTest {
    @Test
    fun applyDesktopUiScalePropertyUsesForcedScale() {
        val key = "sun.java2d.uiScale"
        val previous = System.getProperty(key)

        try {
            System.clearProperty(key)
            DesktopDpiSupport.applyDesktopUiScaleProperty(uiScalePropertyValue = null)
            assertEquals("1.5", System.getProperty(key))
        } finally {
            if (previous.isNullOrBlank()) {
                System.clearProperty(key)
            } else {
                System.setProperty(key, previous)
            }
        }
    }

    @Test
    fun applyDesktopUiScalePropertyOverridesExistingScale() {
        val key = "sun.java2d.uiScale"
        val previous = System.getProperty(key)

        try {
            System.setProperty(key, "1")
            DesktopDpiSupport.applyDesktopUiScaleProperty(uiScalePropertyValue = "1")
            assertEquals("1.5", System.getProperty(key))
        } finally {
            if (previous.isNullOrBlank()) {
                System.clearProperty(key)
            } else {
                System.setProperty(key, previous)
            }
        }
    }

    @Test
    fun resolveDensityOverrideUsesForcedScaleWhenDiffers() {
        assertEquals(
            1.5f,
            DesktopDpiSupport.resolveDensityOverride(currentDensity = 1f)
        )
        assertNull(
            DesktopDpiSupport.resolveDensityOverride(currentDensity = 1.5f)
        )
    }

    @Test
    fun shouldOverrideScaleIgnoresIdentityAndTinyDiffs() {
        assertFalse(DesktopDpiSupport.shouldOverrideScale(currentScale = 1f, targetScale = 1f))
        assertFalse(DesktopDpiSupport.shouldOverrideScale(currentScale = 1.48f, targetScale = 1.5f))
        assertTrue(DesktopDpiSupport.shouldOverrideScale(currentScale = 1f, targetScale = 1.5f))
    }
}
