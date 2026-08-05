package com.folderspan.ui.tray

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

internal fun createFolderSpanTrayIcon(fillColor: Color): ImageVector =
    ImageVector.Builder(
        name = "FolderSpanTrayIcon",
        defaultWidth = 24.dp,
        defaultHeight = 19.2.dp,
        viewportWidth = 20f,
        viewportHeight = 16f,
    ).apply {
        addGroup(translationX = -2f, translationY = -4f)
        addPath(
            pathData = PathParser().parsePathString(folderSpanTrayPath).toNodes(),
            pathFillType = PathFillType.EvenOdd,
            fill = SolidColor(fillColor),
        )
        clearGroup()
    }.build()

private val folderSpanTrayPath = """
    M10 4H4c-1.1 0-1.99 0.9-1.99 2L2 18c0 1.1 0.9 2 2 2h16c1.1 0 2-0.9 2-2V8
    c0-1.1-0.9-2-2-2h-8l-2-2z
    M16.084 14.136c0.336-0.352 0.468-0.824 0.396-1.272l0.636-0.192
    c0.168 0.312 0.5 0.528 0.88 0.528c0.552 0 1-0.448 1-1s-0.448-1-1-1
    C17.448 11.2 17 11.648 17 12.2c0 0.032 0 0.06 0.004 0.088l-0.636 0.192
    c-0.208-0.46-0.644-0.8-1.168-0.868v-0.632c0.456-0.092 0.8-0.496 0.8-0.98
    C16 9.448 15.552 9 15 9s-1 0.448-1 1c0 0.484 0.344 0.888 0.8 0.98v0.632
    c-0.52 0.072-0.956 0.408-1.168 0.868l-0.636-0.192C13 12.26 13 12.232 13 12.2
    c0-0.552-0.448-1-1-1s-1 0.448-1 1 0.448 1 1 1c0.38 0 0.712-0.212 0.88-0.528
    l0.64 0.192c-0.072 0.448 0.06 0.92 0.396 1.272l-0.46 0.572
    C13.32 14.64 13.164 14.6 13 14.6c-0.552 0-1 0.448-1 1s0.448 1 1 1 1-0.448 1-1
    c0-0.244-0.088-0.468-0.232-0.64l0.46-0.572c0.472 0.284 1.072 0.284 1.544 0
    l0.46 0.572c-0.144 0.172-0.232 0.396-0.232 0.64 0 0.552 0.448 1 1 1s1-0.448 1-1
    -0.448-1-1-1c-0.164 0-0.32 0.04-0.456 0.108l-0.46-0.572z
""".trimIndent()
