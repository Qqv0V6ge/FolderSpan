package com.folderspan.pro.presentation.screen.marketplace

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class MarketplaceCatalogLayoutTest {
    @Test
    fun catalogUsesReadableColumnsAtWindowBoundaries() {
        mapOf(
            360 to 1, 599 to 1, 600 to 1, 640 to 1, 719 to 1,
            720 to 2, 812 to 2, 840 to 2, 1199 to 2,
            1200 to 3, 1366 to 3, 1599 to 3, 1600 to 4,
        ).forEach { (width, columns) ->
            assertEquals(columns, resolveMarketplaceCatalogColumns(width.dp), "width=$width")
        }
    }
}
