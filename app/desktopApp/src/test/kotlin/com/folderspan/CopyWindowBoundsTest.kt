package com.folderspan

import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals

class CopyWindowBoundsTest {
    @Test fun disconnectingADisplayRecoversOnlyTheInvisibleWindow() {
        val display = Rectangle(0, 0, 1920, 1040)
        val visible = Rectangle(100, 50, 900, 640)
        assertEquals(visible, recoverCopyWindowBounds(visible, listOf(display)))
        assertEquals(Rectangle(1020, 50, 900, 640), recoverCopyWindowBounds(Rectangle(2200, 50, 900, 640), listOf(display)))
        assertEquals(Rectangle(0, 0, 1920, 1040), recoverCopyWindowBounds(Rectangle(-3000, -1000, 2500, 1500), listOf(display)))
    }
    @Test fun aVisibleTitleBarDoesNotLeaveTheSubmissionControlsOutsideTheRemainingDisplay() {
        assertEquals(Rectangle(0, 0, 800, 600), recoverCopyWindowBounds(Rectangle(0, 400, 800, 600), listOf(Rectangle(0, 0, 800, 600))))
        val spanning = Rectangle(500, 100, 1000, 400)
        assertEquals(spanning, recoverCopyWindowBounds(spanning, listOf(Rectangle(0, 0, 1000, 800), Rectangle(1000, 0, 1000, 800))))
    }
    @Test fun negativeDisplayCoordinatesAndShortWindowsArePreserved() {
        val display = Rectangle(-1280, 0, 1280, 720)
        val short = Rectangle(-1200, 40, 600, 360)
        assertEquals(short, recoverCopyWindowBounds(short, listOf(display)))
        assertEquals(short, recoverCopyWindowBounds(short, emptyList()))
    }
}
