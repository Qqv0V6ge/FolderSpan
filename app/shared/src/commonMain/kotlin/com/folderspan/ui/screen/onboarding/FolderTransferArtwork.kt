package com.folderspan.ui.screen.onboarding

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

/** 文件夹、照片和文稿共用主题色，在浅色和暗色背景上保持前后层次。 */
@Composable
internal fun FolderTransferArtwork(modifier: Modifier = Modifier) {
    val palette = MaterialTheme.colorScheme
    Canvas(modifier) {
        val scale = minOf(size.width / 320f, size.height / 188f)
        val origin = Offset((size.width - 320f * scale) / 2, (size.height - 188f * scale) / 2)
        withTransform({
            translate(origin.x, origin.y)
            scale(scale, scale, Offset.Zero)
        }) {
            fun sheet(color: Color, x: Float, y: Float, w: Float, h: Float, radius: Float) {
                drawRoundRect(color, Offset(x, y), Size(w, h), CornerRadius(radius))
            }
            drawOval(palette.secondaryContainer.copy(alpha = .45f), Offset(52f, 22f), Size(218f, 152f))
            drawOval(palette.primary.copy(alpha = .12f), Offset(59f, 159f), Size(210f, 14f))
            // 文件夹背面与标签
            sheet(palette.primary, 77f, 64f, 165f, 100f, 16f)
            sheet(palette.primary, 77f, 49f, 76f, 46f, 15f)
            rotate(-12f, Offset(130f, 82f)) {
                sheet(palette.surfaceContainerLowest, 95f, 25f, 80f, 102f, 10f)
                for (line in 0..3) {
                    sheet(
                        if (line == 0) palette.primary else palette.outlineVariant,
                        108f, 39f + line * 12f, if (line == 0) 26f else 48f, 5f, 2.5f,
                    )
                }
            }
            rotate(12f, Offset(196f, 63f)) {
                sheet(palette.surfaceContainerLowest, 158f, 23f, 84f, 82f, 10f)
                sheet(palette.secondaryContainer, 165f, 30f, 70f, 60f, 6f)
                drawCircle(palette.onPrimary, 7f, Offset(182f, 46f))
                drawPath(Path().apply {
                    moveTo(165f, 79f)
                    lineTo(185f, 58f)
                    lineTo(198f, 69f)
                    lineTo(218f, 45f)
                    lineTo(235f, 64f)
                    lineTo(235f, 90f)
                    lineTo(165f, 90f)
                    close()
                }, palette.tertiary)
            }
            // 前盖与 FolderSpan 的节点标记
            drawPath(Path().apply {
                moveTo(82f, 82f)
                lineTo(231f, 82f)
                quadraticTo(249f, 82f, 246f, 100f)
                lineTo(238f, 149f)
                quadraticTo(236f, 165f, 219f, 165f)
                lineTo(96f, 165f)
                quadraticTo(79f, 165f, 77f, 149f)
                lineTo(67f, 100f)
                quadraticTo(64f, 82f, 82f, 82f)
                close()
            }, palette.primaryContainer)
            val nodes = listOf(Offset(143f, 124f), Offset(173f, 108f), Offset(173f, 140f))
            nodes.drop(1).forEach { drawLine(palette.onPrimaryContainer, nodes.first(), it, 5f) }
            nodes.forEach { drawCircle(palette.onPrimaryContainer, 8f, it) }
            // 右侧传输端
            rotate(9f, Offset(252f, 130f)) {
                sheet(palette.onSurface, 230f, 90f, 45f, 78f, 9f)
                sheet(palette.surfaceContainerLowest, 234f, 94f, 37f, 70f, 6f)
                sheet(palette.onSurface, 246f, 96f, 13f, 3f, 1.5f)
                drawCircle(palette.tertiary, 13f, Offset(252f, 129f))
                drawLine(palette.onTertiary, Offset(246f, 129f), Offset(250f, 133f), 3f, StrokeCap.Round)
                drawLine(palette.onTertiary, Offset(250f, 133f), Offset(258f, 125f), 3f, StrokeCap.Round)
            }
        }
    }
}

@Preview
@Composable
private fun FolderTransferPreview() {
    MaterialTheme { FolderTransferArtwork(Modifier.size(320.dp, 188.dp)) }
}
