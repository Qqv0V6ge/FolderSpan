package com.folderspan.pro.presentation.screen.marketplace

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MarketplaceDetailLayoutTest {
    @Test
    fun actionsMoveBesidePluginInfoWhenTheWindowHasRoom() {
        listOf(360, 599).forEach { assertFalse(marketplaceDetailHasSideActions(it.dp)) }
        listOf(600, 720, 840, 1024, 1200, 1366, 1600).forEach { assertTrue(marketplaceDetailHasSideActions(it.dp)) }
    }
}
