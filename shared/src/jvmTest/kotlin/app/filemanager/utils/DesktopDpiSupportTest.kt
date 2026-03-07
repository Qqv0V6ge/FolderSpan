package app.filemanager.utils

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopDpiSupportTest {
    @Test
    fun parseGnomeDisplayConfigScaleExtractsPrimaryScale() {
        val output = """
            (uint32 11, [], [(0, 0, 1.5, uint32 0, true, [('eDP-1', 'BOE', '0x0c11', '0x00000000')], @a{sv} {}), (1920, 0, 1, uint32 0, false, [('DP-3', 'HWV', 'ZQE-CBA', '0xc080f622')], @a{sv} {})], {'layout-mode': <uint32 1>})
        """.trimIndent()

        assertEquals(1.5f, DesktopDpiSupport.parseGnomeDisplayConfigScale(output))
    }

    @Test
    fun parseGnomeMonitorsXmlScaleUsesPrimaryScale() {
        val xml = """
            <monitors version="2">
              <configuration>
                <logicalmonitor>
                  <x>0</x>
                  <y>0</y>
                  <scale>1.5</scale>
                  <primary>yes</primary>
                </logicalmonitor>
              </configuration>
              <configuration>
                <logicalmonitor>
                  <x>0</x>
                  <y>0</y>
                  <scale>1</scale>
                  <primary>yes</primary>
                </logicalmonitor>
              </configuration>
              <configuration>
                <logicalmonitor>
                  <x>0</x>
                  <y>0</y>
                  <scale>1.5</scale>
                  <primary>yes</primary>
                </logicalmonitor>
              </configuration>
            </monitors>
        """.trimIndent()

        assertEquals(1.5f, DesktopDpiSupport.parseGnomeMonitorsXmlScale(xml))
    }

    @Test
    fun parseGnomeSettingsScaleHandlesDisabledValue() {
        assertNull(DesktopDpiSupport.parseGnomeSettingsScale("uint32 0"))
        assertEquals(2f, DesktopDpiSupport.parseGnomeSettingsScale("uint32 2"))
    }

    @Test
    fun parseKdeKscreenDoctorScaleUsesPrimaryOutput() {
        val output = """
            Output: 1 eDP-1 enabled connected priority 2 Panel Modes: 2880x1800@90*! Geometry: 0,0 1920x1200 Scale: 1.25 Rotation: 1 Overscan: 0 Vrr: incapable RgbRange: unknown
            Output: 2 HDMI-A-1 enabled connected primary priority 1 Samsung Electric Company 27” Modes: 3840x2160@60*! Geometry: 1920,0 2560x1440 Scale: 1.5 Rotation: 1 Overscan: 0 Vrr: incapable RgbRange: unknown
        """.trimIndent()

        assertEquals(1.5f, DesktopDpiSupport.parseKdeKscreenDoctorScale(output))
    }

    @Test
    fun parseHyprctlMonitorsScaleUsesFocusedMonitor() {
        val output = """
            [{"id":0,"name":"eDP-1","description":"Built-in Display","make":"BOE","model":"0x0c11","serial":"","width":1920,"height":1200,"refreshRate":60.0,"x":0,"y":0,"activeWorkspace":{"id":1,"name":"1"},"specialWorkspace":{"id":0,"name":"special"},"reserved":[0,0,0,0],"scale":1.5,"transform":0,"focused":true,"dpmsStatus":true,"vrr":false,"solitary":"0","activelyTearing":false,"directScanoutTo":false,"disabled":false,"currentFormat":"XRGB8888","mirrorOf":"none","availableModes":["2880x1800@60.00"]}]
        """.trimIndent()

        assertEquals(1.5f, DesktopDpiSupport.parseHyprctlMonitorsScale(output))
    }

    @Test
    fun parseHyprlandConfigScaleUsesMonitorScaleField() {
        val config = """
            monitor = eDP-1, preferred, auto, 1.5
            monitor = HDMI-A-1, 2560x1440@144, 1920x0, 1
        """.trimIndent()

        assertEquals(1.5f, DesktopDpiSupport.parseHyprlandConfigScale(config))
    }

    @Test
    fun parseScaleOutputSupportsDesktopCommandFormats() {
        assertEquals(1.5f, DesktopDpiSupport.parseScaleOutput("(1.5,)"))
        assertEquals(2f, DesktopDpiSupport.parseScaleOutput("uint32 2"))
    }

    @Test
    fun parseDpiScaleOutputSupportsXfceAndDeepinFormats() {
        assertEquals(1.5f, DesktopDpiSupport.parseDpiScaleOutput("144"))
        assertEquals(1.5f, DesktopDpiSupport.parseDpiScaleOutput("147456", divisor = 1024f))
    }

    @Test
    fun resolveHyprlandConfigPathReturnsNullWhenConfigDoesNotExist() {
        val path = DesktopDpiSupport.resolveHyprlandConfigPath(
            configPath = "/tmp/not-found.conf",
            homePath = "/tmp"
        )

        assertNull(path)
    }

    @Test
    fun scaleFromDpiConvertsCommonDesktopScales() {
        assertEquals(1f, DesktopDpiSupport.scaleFromDpi(96))
        assertEquals(1.25f, DesktopDpiSupport.scaleFromDpi(120))
        assertEquals(1.5f, DesktopDpiSupport.scaleFromDpi(144))
        assertEquals(2f, DesktopDpiSupport.scaleFromDpi(192))
    }

    @Test
    fun scaleFromRawDpiHandlesFloatInput() {
        assertEquals(1.5f, DesktopDpiSupport.scaleFromRawDpi(144f))
        assertNull(DesktopDpiSupport.scaleFromRawDpi(Float.NaN))
    }

    @Test
    fun scaleFromDpiRejectsOutOfRangeValues() {
        assertNull(DesktopDpiSupport.scaleFromDpi(0))
        assertNull(DesktopDpiSupport.scaleFromDpi(48))
        assertNull(DesktopDpiSupport.scaleFromDpi(1200))
    }

    @Test
    fun selectSystemScalePrefersMeaningfulTransformThenDpi() {
        assertEquals(1.5f, DesktopDpiSupport.selectSystemScale(transformScale = 1.5f, dpiScale = 1.25f))
        assertEquals(1.5f, DesktopDpiSupport.selectSystemScale(transformScale = 1f, dpiScale = 1.5f))
        assertEquals(1f, DesktopDpiSupport.selectSystemScale(transformScale = 1f, dpiScale = null))
        assertNull(DesktopDpiSupport.selectSystemScale(transformScale = null, dpiScale = null))
    }

    @Test
    fun desktopSessionDetectorsRecognizeNewDesktopFamilies() {
        assertTrue(DesktopDpiSupport.isXfceSession(currentDesktop = "XFCE"))
        assertTrue(DesktopDpiSupport.isCinnamonSession(currentDesktop = "X-Cinnamon"))
        assertTrue(DesktopDpiSupport.isMateSession(currentDesktop = "MATE"))
        assertTrue(DesktopDpiSupport.isDeepinSession(currentDesktop = "DDE"))
        assertTrue(DesktopDpiSupport.isDeepinSession(desktopSession = "deepin"))
        assertTrue(DesktopDpiSupport.isDeepinSession(gdmSession = "uos"))
        assertFalse(DesktopDpiSupport.isXfceSession(currentDesktop = "GNOME"))
    }

    @Test
    fun applyDesktopUiScalePropertyUsesAutomaticScale() {
        val key = "sun.java2d.uiScale"
        val previous = System.getProperty(key)

        try {
            System.clearProperty(key)
            DesktopDpiSupport.applyDesktopUiScaleProperty(
                uiScalePropertyValue = null,
                systemScale = 1.5f
            )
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
    fun applyDesktopUiScalePropertyKeepsExistingScaleSetting() {
        val key = "sun.java2d.uiScale"
        val previous = System.getProperty(key)

        try {
            System.setProperty(key, "1.25")
            DesktopDpiSupport.applyDesktopUiScaleProperty(
                uiScalePropertyValue = "1.25",
                systemScale = 1.5f
            )
            assertEquals("1.25", System.getProperty(key))
        } finally {
            if (previous.isNullOrBlank()) {
                System.clearProperty(key)
            } else {
                System.setProperty(key, previous)
            }
        }
    }

    @Test
    fun resolveDensityOverrideUsesAutomaticScaleWhenDiffers() {
        assertEquals(
            1.5f,
            DesktopDpiSupport.resolveDensityOverride(
                currentDensity = 1f,
                systemScale = 1.5f
            )
        )
        assertNull(
            DesktopDpiSupport.resolveDensityOverride(
                currentDensity = 1.5f,
                systemScale = 1.5f
            )
        )
    }

    @Test
    fun shouldOverrideScaleIgnoresIdentityAndTinyDiffs() {
        assertFalse(DesktopDpiSupport.shouldOverrideScale(currentScale = 1f, targetScale = 1f))
        assertFalse(DesktopDpiSupport.shouldOverrideScale(currentScale = 1f, targetScale = 1.03f))
        assertFalse(DesktopDpiSupport.shouldOverrideScale(currentScale = 1.48f, targetScale = 1.5f))
        assertTrue(DesktopDpiSupport.shouldOverrideScale(currentScale = 1f, targetScale = 1.5f))
    }
}
