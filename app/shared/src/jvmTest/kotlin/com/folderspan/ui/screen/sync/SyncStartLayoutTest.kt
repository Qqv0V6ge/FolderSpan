package com.folderspan.ui.screen.sync

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.test.ChineseLocalizationTest
import com.folderspan.ui.theme.FolderSpanTheme
import org.jetbrains.skia.Image
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SyncStartLayoutTest : ChineseLocalizationTest() {
    @Test
    fun allLocalChoicesAreReachableAcrossPaneSizes() {
        val images = System.getenv("FOLDERSPAN_RULE_SCREENSHOTS")?.let { Files.createDirectories(Path.of(it)) }
        for (size in listOf(
            Size(360f, 720f), Size(424f, 497f), Size(632f, 707f), Size(640f, 260f),
            Size(840f, 600f), Size(1200f, 800f), Size(1800f, 900f),
        )) runSkikoComposeUiTest(size = size) {
            val actions = mutableListOf<String>()
            setContent {
                FolderSpanTheme(darkTheme = size.width == 1200f, dynamicColor = false) {
                    Surface(Modifier.fillMaxSize()) {
                        SyncStart({ actions += "new" }, { actions += "import" }, { actions += "locations" })
                    }
                }
            }
            if (size.height >= 497f) {
                val last = onNodeWithTag("sync-rule-variables").getUnclippedBoundsInRoot()
                assertTrue(last.bottom <= size.height.dp, "Default locations must fit in $size before scrolling: $last")
            }
            if (images != null) {
                Files.write(images.resolve("start-${size.width.toInt()}.png"),
                    Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes)
            }
            for (tag in listOf("sync-start-new", "sync-rule-import", "sync-rule-variables")) {
                onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performClick()
            }
            assertEquals(listOf("new", "import", "locations"), actions)
        }
    }
}

