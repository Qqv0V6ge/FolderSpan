package com.folderspan.ui.screen.design

import androidx.compose.ui.unit.dp
import com.folderspan.utils.WindowSizeClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PageDesignReferenceTest {
    @Test
    fun compactWindowUsesSinglePaneAndCompactPadding() {
        val layout = referencePageLayout(
            ReferencePageWindowInfo(
                widthSizeClass = WindowSizeClass.Compact,
                heightSizeClass = ReferenceWindowHeightClass.Medium,
            ),
        )

        assertEquals(ReferencePagePaneMode.Single, layout.paneMode)
        assertEquals(16.dp, layout.horizontalPadding)
        assertEquals(16.dp, layout.verticalPadding)
        assertEquals(0.dp, layout.paneSpacing)
        assertNull(layout.detailContentMaxWidth)
    }

    @Test
    fun mediumAndExpandedWindowsUseProgressivelyWiderListPanes() {
        val medium = referencePageLayout(
            ReferencePageWindowInfo(
                widthSizeClass = WindowSizeClass.Medium,
                heightSizeClass = ReferenceWindowHeightClass.Medium,
            ),
        )
        val expanded = referencePageLayout(
            ReferencePageWindowInfo(
                widthSizeClass = WindowSizeClass.Expanded,
                heightSizeClass = ReferenceWindowHeightClass.Expanded,
            ),
        )

        assertEquals(ReferencePagePaneMode.TwoPane, medium.paneMode)
        assertEquals(240.dp, medium.listPaneWidth)
        assertNull(medium.detailContentMaxWidth)

        assertEquals(ReferencePagePaneMode.TwoPane, expanded.paneMode)
        assertEquals(320.dp, expanded.listPaneWidth)
        assertNull(expanded.detailContentMaxWidth)
    }

    @Test
    fun largeWindowsExpandPanesAndConstrainOnlyDetailContent() {
        val large = referencePageLayout(
            ReferencePageWindowInfo(
                widthSizeClass = WindowSizeClass.Large,
                heightSizeClass = ReferenceWindowHeightClass.Expanded,
            ),
        )
        val extraLarge = referencePageLayout(
            ReferencePageWindowInfo(
                widthSizeClass = WindowSizeClass.ExtraLarge,
                heightSizeClass = ReferenceWindowHeightClass.Expanded,
            ),
        )

        assertEquals(ReferencePagePaneMode.TwoPane, large.paneMode)
        assertEquals(360.dp, large.listPaneWidth)
        assertEquals(840.dp, large.detailContentMaxWidth)

        assertEquals(ReferencePagePaneMode.TwoPane, extraLarge.paneMode)
        assertEquals(400.dp, extraLarge.listPaneWidth)
        assertEquals(840.dp, extraLarge.detailContentMaxWidth)
    }

    @Test
    fun shortWindowsUseCompactVerticalPadding() {
        assertEquals(
            ReferenceWindowHeightClass.Compact,
            calculateReferenceWindowHeightClass(479.dp),
        )
        assertEquals(
            ReferenceWindowHeightClass.Medium,
            calculateReferenceWindowHeightClass(480.dp),
        )
        assertEquals(
            ReferenceWindowHeightClass.Medium,
            calculateReferenceWindowHeightClass(899.dp),
        )
        assertEquals(
            ReferenceWindowHeightClass.Expanded,
            calculateReferenceWindowHeightClass(900.dp),
        )

        val layout = referencePageLayout(
            ReferencePageWindowInfo(
                widthSizeClass = WindowSizeClass.Medium,
                heightSizeClass = ReferenceWindowHeightClass.Compact,
            ),
        )
        assertEquals(8.dp, layout.verticalPadding)
    }

    @Test
    fun windowWidthAndHeightAreClassifiedIndependently() {
        val portrait = referencePageWindowInfo(maxWidth = 360.dp, maxHeight = 800.dp)
        val shortLandscape = referencePageWindowInfo(maxWidth = 640.dp, maxHeight = 360.dp)

        assertEquals(WindowSizeClass.Compact, portrait.widthSizeClass)
        assertEquals(ReferenceWindowHeightClass.Medium, portrait.heightSizeClass)
        assertEquals(WindowSizeClass.Medium, shortLandscape.widthSizeClass)
        assertEquals(ReferenceWindowHeightClass.Compact, shortLandscape.heightSizeClass)
    }

    @Test
    fun separatingPaneGapIsExcludedFromTwoPaneContent() {
        val layout = referencePageLayout(
            ReferencePageWindowInfo(
                widthSizeClass = WindowSizeClass.Expanded,
                heightSizeClass = ReferenceWindowHeightClass.Medium,
                separatingPaneGap = 48.dp,
            ),
        )

        assertEquals(ReferencePagePaneMode.TwoPane, layout.paneMode)
        assertEquals(48.dp, layout.paneSpacing)
    }

    @Test
    fun selectedFileIsResolvedFromHoistedSelection() {
        val file = ReferenceFileUiModel(
            id = "document",
            name = "document.txt",
            path = "/document.txt",
            typeLabel = "Text",
            sizeLabel = "1 KB",
            modifiedLabel = "2026-08-09",
            isDirectory = false,
        )

        assertEquals(
            file,
            PageDesignReferenceUiState(
                files = listOf(file),
                selectedFileId = file.id,
            ).selectedFile,
        )
        assertNull(
            PageDesignReferenceUiState(
                files = listOf(file),
                selectedFileId = "missing",
            ).selectedFile,
        )
    }
}
