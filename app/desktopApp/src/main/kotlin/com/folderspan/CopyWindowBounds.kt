package com.folderspan

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import java.awt.GraphicsEnvironment
import java.awt.Insets
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window
import java.awt.geom.Area

/** Keep controls visible after display changes, including windows which span adjacent monitors. */
internal fun recoverCopyWindowBounds(bounds: Rectangle, workAreas: List<Rectangle>): Rectangle {
    if (workAreas.isEmpty()) return bounds
    val uncovered = Area(bounds)
    workAreas.forEach { uncovered.subtract(Area(it)) }
    if (uncovered.isEmpty) return bounds
    val area = workAreas.minBy { area ->
        val dx = bounds.centerX - area.centerX
        val dy = bounds.centerY - area.centerY
        dx * dx + dy * dy
    }
    val width = bounds.width.coerceAtMost(area.width).coerceAtLeast(1)
    val height = bounds.height.coerceAtMost(area.height).coerceAtLeast(1)
    return Rectangle(bounds.x.coerceIn(area.x, area.x + area.width - width), bounds.y.coerceIn(area.y, area.y + area.height - height), width, height)
}

@Composable
internal fun RecoverCopyWindowVisibility(window: Window) {
    LaunchedEffect(window) {
        var previousAreas: List<Rectangle>? = null
        while (true) {
            val areas = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { device ->
                val config = device.defaultConfiguration
                val insets = runCatching { Toolkit.getDefaultToolkit().getScreenInsets(config) }.getOrDefault(Insets(0, 0, 0, 0))
                Rectangle(config.bounds).apply {
                    x += insets.left
                    y += insets.top
                    width -= insets.left + insets.right
                    height -= insets.top + insets.bottom
                }
            }
            if (areas != previousAreas) {
                val recovered = recoverCopyWindowBounds(window.bounds, areas)
                if (recovered != window.bounds) window.bounds = recovered
                previousAreas = areas
            }
            delay(1_000)
        }
    }
}
