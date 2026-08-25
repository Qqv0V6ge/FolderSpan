package com.folderspan.ui.watermark

import com.folderspan.ui.navigation.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PageIdentityPayloadTest {
    @Test
    fun packedPayloadRoundTripsKnownIdentities() {
        listOf(
            AppRoute.Home.routeKey,
            "SettingsScreen",
            "Pro:ProEditProfileRoute",
            "Pro:ProFeedbackTicketsRoute:${"ticket-uuid".hashCode()}",
        ).forEach { identity ->
            assertEquals(identity, unpackPageIdentityPayload(packPageIdentityPayload(identity)))
        }
    }

    @Test
    fun damagedCrcReturnsNull() {
        val packed = packPageIdentityPayload("SettingsScreen")
        packed[packed.lastIndex] = (packed.last().toInt() xor 0xFF).toByte()
        assertNull(unpackPageIdentityPayload(packed))
    }

    @Test
    fun truncatedPayloadReturnsNull() {
        assertNull(unpackPageIdentityPayload(packPageIdentityPayload("SettingsScreen").copyOf(6)))
    }

    @Test
    fun longIdentityIsTruncatedToPayloadLimit() {
        val unpacked = unpackPageIdentityPayload(packPageIdentityPayload("A".repeat(80)))
        assertEquals("A".repeat(60), unpacked)
    }
}

class PageIdentityLayoutTest {
    @Test
    fun layoutUsesFourPixelCellsOnlyForCompactSurfaces() {
        val wide = pageWatermarkLayout(1600f, 900f, AppRoute.Home.routeKey)
        assertEquals(200, wide.cols)
        assertEquals(112, wide.rows)

        val compact = pageWatermarkLayout(640f, 400f, AppRoute.Home.routeKey)
        assertEquals(80, compact.cols)
        assertEquals(50, compact.rows)

        val minimum = pageWatermarkLayout(128f, 128f, AppRoute.Home.routeKey)
        assertEquals(32, minimum.cols)
        assertEquals(32, minimum.rows)
    }
}

class PageIdentityRecoveryTest {
    @Test
    fun syntheticCellLumaRecoversIdentityOnClippedBackgrounds() {
        listOf("SettingsScreen", "A".repeat(60)).forEach { identity ->
            listOf(0f, 0.5f, 1f).forEach { background ->
                val layout = pageWatermarkLayout(640f, 400f, identity)
                val cellLuma = FloatArray(layout.cols * layout.rows) { index ->
                    val sign = if (layout.encodedBits[index]) 1f else -1f
                    sign * PAGE_WATERMARK_ALPHA
                }
                assertEquals(identity, recoverIdentity(layout, cellLuma), "background=$background")
            }
        }
    }

    @Test
    fun legacyFixedWidthCellLayoutStillRecoversIdentity() {
        val identity = "SettingsScreen"
        val layout = pageWatermarkLayout(640f, 400f, identity)
        val polarity = pageWatermarkLayout(640f, 400f)
        val legacyBits = BooleanArray(68 * 8)
        packPageIdentityPayload(identity).forEachIndexed { byteIndex, byte ->
            repeat(8) { bitIndex ->
                legacyBits[byteIndex * 8 + bitIndex] =
                    (byte.toInt() and (1 shl (7 - bitIndex))) != 0
            }
        }
        val cellLuma = FloatArray(layout.cols * layout.rows) { index ->
            val col = index % layout.cols
            val row = index / layout.cols
            val tileIndex = row.mod(PAGE_WATERMARK_TILE) * PAGE_WATERMARK_TILE +
                col.mod(PAGE_WATERMARK_TILE)
            val encoded = legacyBits[tileIndex % legacyBits.size] xor polarity.encodedBits[index]
            if (encoded) PAGE_WATERMARK_ALPHA else -PAGE_WATERMARK_ALPHA
        }

        assertEquals(identity, recoverIdentity(layout, cellLuma))
    }
}
