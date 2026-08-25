package com.folderspan.ui.watermark

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import com.folderspan.image.ImageFormat
import com.folderspan.image.decodeImage
import com.folderspan.image.encodeImage
import com.folderspan.ui.navigation.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PageIdentityWatermarkJpegTest {
    @Test
    fun minimum128PixelRasterRecoversFullPayload() {
        listOf("SettingsScreen", "A".repeat(60)).forEach { identity ->
            listOf(Color.White, Color.Black, Color(0xFF808080)).forEach { background ->
                val image = watermarkedImage(
                    width = 128,
                    height = 128,
                    background = background,
                    identity = identity,
                )
                assertEquals(identity, decodePageWatermark(image), "identity=$identity background=$background")
            }
        }
    }

    @Test
    fun subMinimumSurfaceDoesNotWritePartialTile() {
        val image = watermarkedImage(
            width = 127,
            height = 128,
            background = Color.White,
            identity = "SettingsScreen",
        )
        val pixels = image.toPixelMap()
        repeat(pixels.height) { y ->
            repeat(pixels.width) { x ->
                assertEquals(Color.White, pixels[x, y], "unexpected watermark pixel at ($x,$y)")
            }
        }
        assertNull(decodePageWatermark(image))
    }

    @Test
    fun losslessRasterRecoversIdentityOnPlainAndBusyBackgrounds() {
        listOf(Color.White, Color.Black, Color(0xFF808080)).forEach { background ->
            val image = watermarkedImage(
                width = 640,
                height = 400,
                background = background,
                identity = "SettingsScreen",
            )
            val png = encodeImage(image, ImageFormat.Png).getOrThrow()
            assertEquals("SettingsScreen", decodePageWatermark(png.bytes))
        }
    }

    @Test
    fun jpegQuality70RecoversIdentity() {
        val source = watermarkedImage(
            width = 1280,
            height = 800,
            background = Color.White,
            identity = "Pro:ProEditProfileRoute",
        )
        val encoded = encodeImage(source, ImageFormat.Jpeg, quality = 70).getOrThrow()
        assertEquals("Pro:ProEditProfileRoute", decodePageWatermark(encoded.bytes))
    }

    @Test
    fun watermarkContrastStaysBelowPerceptibleCheckerboard() {
        val identity = "SettingsScreen"
        val image = watermarkedImage(
            width = 640,
            height = 400,
            background = Color.White,
            identity = identity,
        )
        val pixels = image.toPixelMap()
        var minLuma = 1f
        var maxLuma = 0f
        var y = 0
        while (y < pixels.height) {
            var x = 0
            while (x < pixels.width) {
                val color = pixels[x, y]
                val luma = 0.2126f * color.red + 0.7152f * color.green + 0.0722f * color.blue
                minLuma = minOf(minLuma, luma)
                maxLuma = maxOf(maxLuma, luma)
                x += 4
            }
            y += 4
        }
        assertTrue(
            maxLuma - minLuma <= 2f / 255f + 0.0001f,
            "watermark swing too visible: luma=[$minLuma,$maxLuma]",
        )

        val layout = pageWatermarkLayout(640f, 400f, identity)
        var positiveLuma = 0.0
        var positiveCount = 0
        var negativeLuma = 0.0
        var negativeCount = 0
        repeat(layout.rows) { row ->
            repeat(layout.cols) { col ->
                val index = row * layout.cols + col
                val cellPx = layout.cellWidth.toInt()
                repeat(cellPx) { localY ->
                    repeat(cellPx) { localX ->
                        val color = pixels[
                            col * cellPx + localX,
                            row * cellPx + localY,
                        ]
                        val luma = 0.2126f * color.red + 0.7152f * color.green + 0.0722f * color.blue
                        if (layout.encodedBits[index]) {
                            positiveLuma += luma.toDouble()
                            positiveCount += 1
                        } else {
                            negativeLuma += luma.toDouble()
                            negativeCount += 1
                        }
                    }
                }
            }
        }
        val encodedSwing = positiveLuma / positiveCount - negativeLuma / negativeCount
        assertTrue(
            encodedSwing <= 0.6 / 255.0,
            "watermark encoded swing was quantized too high: $encodedSwing",
        )
    }

    @Test
    fun jpegQuality50AndLongEdgeScaleRecoversIdentity() {
        val source = watermarkedImage(
            width = 1600,
            height = 900,
            background = Color(0xFFF5F5F5),
            identity = "FavoriteScreen",
        )
        val jpeg = encodeImage(source, ImageFormat.Jpeg, quality = 50).getOrThrow()
        val decoded = decodeImage(jpeg.bytes).getOrThrow()
        val scaled = scaleImage(decoded, 1280, 720)
        assertEquals("FavoriteScreen", decodePageWatermark(scaled))
    }

    @Test
    fun croppedRegionRecoversIdentity() {
        val source = watermarkedImage(
            width = 1280,
            height = 800,
            background = Color.White,
            identity = "SettingsScreen",
        )
        val cropped = cropImage(source, left = 37, top = 21, width = 420, height = 320)
        assertEquals("SettingsScreen", decodePageWatermark(cropped))
    }

    @Test
    fun jpegCroppedRegionRecoversIdentity() {
        val source = watermarkedImage(
            width = 1280,
            height = 800,
            background = Color(0xFFF5F5F5),
            identity = "ToolboxScreen",
        )
        val jpeg = encodeImage(source, ImageFormat.Jpeg, quality = 70).getOrThrow()
        val decoded = decodeImage(jpeg.bytes).getOrThrow()
        val cropped = cropImage(decoded, left = 80, top = 60, width = 640, height = 400)
        assertEquals("ToolboxScreen", decodePageWatermark(cropped))
    }

    @Test
    fun halfScaleScreenshotRecoversIdentity() {
        val source = watermarkedImage(
            width = 900,
            height = 740,
            background = Color(0xFFF7FBEA),
            identity = AppRoute.Home.routeKey,
        )
        overlayBusyIcons(source)
        val scaled = scaleImage(source, 450, 370, FilterQuality.None)
        assertEquals(AppRoute.Home.routeKey, decodePageWatermark(scaled))
    }

    @Test
    fun halfScaleCroppedRegionRecoversIdentity() {
        val source = watermarkedImage(
            width = 900,
            height = 740,
            background = Color(0xFFF7FBEA),
            identity = AppRoute.Home.routeKey,
        )
        overlayBusyIcons(source)
        val scaled = scaleImage(source, 450, 370, FilterQuality.None)
        val cropped = cropImage(scaled, left = 20, top = 40, width = 337, height = 236)
        assertEquals(AppRoute.Home.routeKey, decodePageWatermark(cropped))
    }

    @Test
    fun resampledRegionScreenshotRecoversIdentity() {
        val source = watermarkedImage(
            width = 900,
            height = 740,
            background = Color(0xFFF7FBEA),
            identity = AppRoute.Home.routeKey,
        )
        overlayBusyIcons(source)
        val logical = scaleImage(source, 450, 370, FilterQuality.None)
        val resampled = scaleImage(logical, 600, 493, FilterQuality.None)
        val cropped = cropImage(resampled, left = 20, top = 40, width = 337, height = 236)
        assertEquals(AppRoute.Home.routeKey, decodePageWatermark(cropped))
    }
}

private fun watermarkedImage(
    width: Int,
    height: Int,
    background: Color,
    identity: String,
): ImageBitmap {
    val image = ImageBitmap(width, height)
    val canvas = Canvas(image)
    canvas.drawRect(
        left = 0f,
        top = 0f,
        right = width.toFloat(),
        bottom = height.toFloat(),
        paint = Paint().apply { color = background },
    )
    canvas.drawPageIdentityWatermark(width.toFloat(), height.toFloat(), identity)
    return image
}

private fun scaleImage(
    source: ImageBitmap,
    width: Int,
    height: Int,
    quality: FilterQuality = FilterQuality.Low,
): ImageBitmap {
    val output = ImageBitmap(width, height)
    val canvas = Canvas(output)
    canvas.save()
    canvas.scale(
        sx = width / source.width.toFloat(),
        sy = height / source.height.toFloat(),
    )
    canvas.drawImage(
        image = source,
        topLeftOffset = Offset.Zero,
        paint = Paint().apply { filterQuality = quality },
    )
    canvas.restore()
    return output
}

private fun cropImage(
    source: ImageBitmap,
    left: Int,
    top: Int,
    width: Int,
    height: Int,
): ImageBitmap {
    val output = ImageBitmap(width, height)
    val canvas = Canvas(output)
    canvas.save()
    canvas.translate(-left.toFloat(), -top.toFloat())
    canvas.drawImage(
        image = source,
        topLeftOffset = Offset.Zero,
        paint = Paint().apply { filterQuality = FilterQuality.None },
    )
    canvas.restore()
    return output
}

private fun overlayBusyIcons(image: ImageBitmap) {
    val canvas = Canvas(image)
    val ink = Paint().apply { color = Color(0xFF191D13) }
    val cream = Paint().apply { color = Color(0xFFF2F5E5) }
    canvas.drawRect(left = 0f, top = 0f, right = 48f, bottom = image.height.toFloat(), paint = cream)
    canvas.drawRect(left = 64f, top = 72f, right = 112f, bottom = 120f, paint = ink)
    canvas.drawRect(left = 140f, top = 72f, right = 188f, bottom = 120f, paint = ink)
    canvas.drawRect(left = 216f, top = 160f, right = 264f, bottom = 208f, paint = ink)
}
