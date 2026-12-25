package com.folderspan.ui.components.filter

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class FilterSectionCardTest {
    @Test
    fun lastPriceFieldKeepsBothLowerCorners() = runComposeUiTest {
        setContent {
            MaterialTheme {
                FilterSectionCard(title = "Price", icon = Icons.Default.Search, modifier = Modifier.background(Color.White)) {
                    PriceField("min")
                    PriceField("max")
                }
            }
        }
        val first = onNodeWithTag("min").captureToImage().toPixelMap()
        val last = onNodeWithTag("max").captureToImage().toPixelMap()
        val h = first.height
        for (y in h - h / 4 until h) {
            for (offset in 0 until h / 4) {
                for (x in listOf(offset, first.width - 1 - offset)) {
                    // Ignore the background outside the outline and small antialiasing differences.
                    if (first[x, y].luminance() < 0.5f) {
                        assertTrue(last[x, y].alpha > 0.9f && last[x, y].luminance() < 0.6f, "Missing outline at ($x, $y)")
                    }
                }
            }
        }
    }

    @Composable
    private fun PriceField(tag: String) {
        OutlinedTextField(
            value = "",
            onValueChange = {},
            label = { Text(tag) },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().testTag(tag),
        )
    }
}
