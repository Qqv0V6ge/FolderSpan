package com.folderspan.ui.watermark

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toPixelMap
import com.folderspan.image.decodeImage
import com.folderspan.ui.navigation.AppRoute
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

internal const val PAGE_WATERMARK_ALPHA = 1f / 255f
internal const val PAGE_WATERMARK_CELL_PX = 4
internal const val PAGE_WATERMARK_TILE = 32
val LocalPageIdentityWriter = staticCompositionLocalOf<(String) -> Unit> { {} }
private const val LARGE_PAGE_WATERMARK_CELL_PX = 8
private const val MIN_CELLS = 12
private const val MIN_CELL_COUNT = 256
private const val MIN_DECODE_CELL_PX = 4
private const val MIN_SIZE_PX = MIN_DECODE_CELL_PX * MIN_CELLS
private const val MIN_RENDER_SIZE_PX = PAGE_WATERMARK_CELL_PX * PAGE_WATERMARK_TILE
private const val PAYLOAD_MAGIC_0 = 0x46
private const val PAYLOAD_MAGIC_1 = 0x53
private const val PAYLOAD_VERSION = 1
private const val PAYLOAD_MAX_IDENTITY_BYTES = 60
private const val HEADER_BITS = 32
private const val HEADER_CELLS = 96
private const val TILE_CELLS = PAGE_WATERMARK_TILE * PAGE_WATERMARK_TILE
private const val LEGACY_MAX_BITS = (PAYLOAD_MAX_IDENTITY_BYTES + 8) * 8
private const val BUSY_CELL_STD = 6f / 255f
private const val BUSY_CELL_VAR = BUSY_CELL_STD * BUSY_CELL_STD
private const val NEIGHBOR_SPREAD = 2.5f / 255f
private const val RESIDUAL_CAP = 2f / 255f
private const val MIN_FLAT_NEIGHBORS = 3
private const val SMALL_CAPTURE_PIXELS = 1_200_000L
private val RESAMPLE_SCALES = floatArrayOf(0.75f, 0.8f, 2f / 3f, 1.25f, 4f / 3f, 1.5f, 2f)

internal data class PageWatermarkLayout(
    val cols: Int,
    val rows: Int,
    val cellWidth: Float,
    val cellHeight: Float,
    val encodedBits: BooleanArray,
)

private data class CellGrid(
    val cols: Int,
    val rows: Int,
    val residuals: FloatArray,
    val kept: Int = residuals.size,
)

private val TILE_POLARITY = BooleanArray(PAGE_WATERMARK_TILE * PAGE_WATERMARK_TILE) { index ->
    cellPolarity(index % PAGE_WATERMARK_TILE, index / PAGE_WATERMARK_TILE)
}

private val LEGACY_TILE_BIT_INDEX = IntArray(TILE_CELLS) { index -> index % LEGACY_MAX_BITS }

private val DECODE_CELL_PX = intArrayOf(4, 3, 5, 6, 7, 8, 9, 10, 11, 12)
private val GATED_CELL_PX = intArrayOf(4, 8, 5, 6, 7, 9, 10)

fun decodePageWatermark(bytes: ByteArray): String? =
    decodeImage(bytes).getOrNull()?.let(::decodePageWatermark)

fun decodePageWatermark(image: ImageBitmap): String? {
    if (image.width < MIN_SIZE_PX || image.height < MIN_SIZE_PX) return null
    val integral = IntegralLuma(image)
    extractFixedCells(integral, PAGE_WATERMARK_CELL_PX, 0, 0, gated = false)
        ?.let { recoverTiled(it, originZeroOnly = true) }
        ?.let { return it }
    extractFixedCells(integral, LARGE_PAGE_WATERMARK_CELL_PX, 0, 0, gated = false)
        ?.let { recoverTiled(it, originZeroOnly = true) }
        ?.let { return it }
    if (isSmallCapture(image.width, image.height)) {
        decodeCropped(integral, gated = true, cellPx = MIN_DECODE_CELL_PX)?.let { return it }
        decodeCropped(integral, gated = false, cellPx = PAGE_WATERMARK_CELL_PX)?.let { return it }
        decodeCropped(integral, gated = false, cellPx = LARGE_PAGE_WATERMARK_CELL_PX)?.let { return it }
        decodeResampled(image)?.let { return it }
        decodeCropped(integral, gated = true, cellPx = PAGE_WATERMARK_CELL_PX)?.let { return it }
        return decodeCropped(integral, gated = true, cellPx = LARGE_PAGE_WATERMARK_CELL_PX)
    }
    decodeCropped(integral, gated = false)?.let { return it }
    decodeScaledFullFrame(integral)?.let { return it }
    return decodeGated(integral)
}

fun DrawScope.drawPageIdentityWatermark(identity: String) {
    drawContext.canvas.drawPageIdentityWatermark(size.width, size.height, identity)
}

fun Canvas.drawPageIdentityWatermark(width: Float, height: Float, identity: String) {
    val widthPx = width.roundToInt().coerceAtLeast(1)
    val heightPx = height.roundToInt().coerceAtLeast(1)
    val gridPx = pageWatermarkCellPx(widthPx, heightPx)
    if (widthPx < MIN_RENDER_SIZE_PX || heightPx < MIN_RENDER_SIZE_PX) return
    val layout = pageWatermarkLayout(widthPx.toFloat(), heightPx.toFloat(), identity)
    val white = Paint().apply {
        color = Color.White
        alpha = PAGE_WATERMARK_ALPHA
        blendMode = BlendMode.SrcOver
        isAntiAlias = false
    }
    val black = Paint().apply {
        color = Color.Black
        alpha = PAGE_WATERMARK_ALPHA
        blendMode = BlendMode.SrcOver
        isAntiAlias = false
    }
    // Keep the one-level signal, but halve each cell's painted area and break
    // up the former full-cell checkerboard with deterministic half-cell bands.
    val bandInset = gridPx / 4f
    repeat(layout.rows) { row ->
        repeat(layout.cols) { col ->
            val index = row * layout.cols + col
            val left = (col * gridPx).toFloat()
            val top = (row * gridPx).toFloat()
            val vertical = cellCoverageVertical(col, row)
            drawRect(
                left = if (vertical) left + bandInset else left,
                top = if (vertical) top else top + bandInset,
                right = if (vertical) left + gridPx - bandInset else left + gridPx,
                bottom = if (vertical) top + gridPx else top + gridPx - bandInset,
                paint = if (layout.encodedBits[index]) white else black,
            )
        }
    }
}

internal fun pageWatermarkLayout(width: Float, height: Float, identity: String? = null): PageWatermarkLayout {
    val widthPx = width.roundToInt().coerceAtLeast(1)
    val heightPx = height.roundToInt().coerceAtLeast(1)
    val gridPx = pageWatermarkCellPx(widthPx, heightPx)
    val cols = (widthPx / gridPx).coerceAtLeast(1)
    val rows = (heightPx / gridPx).coerceAtLeast(1)
    val payloadBits = identity?.let { bytesToBits(packPageIdentityPayload(it)) }
    val encodedBits = BooleanArray(cols * rows) { index ->
        val col = index % cols
        val row = index / cols
        val localCol = col.mod(PAGE_WATERMARK_TILE)
        val localRow = row.mod(PAGE_WATERMARK_TILE)
        val polarity = cellPolarity(localCol, localRow)
        if (payloadBits == null) {
            polarity
        } else {
            payloadBits[payloadBitIndex(localCol, localRow, payloadBits.size)] xor polarity
        }
    }
    return PageWatermarkLayout(
        cols = cols,
        rows = rows,
        cellWidth = gridPx.toFloat(),
        cellHeight = gridPx.toFloat(),
        encodedBits = encodedBits,
    )
}

internal fun packPageIdentityPayload(identity: String): ByteArray {
    val data = utf8Prefix(identity.ifBlank { AppRoute.Home.routeKey }, PAYLOAD_MAX_IDENTITY_BYTES)
    val header = byteArrayOf(
        PAYLOAD_MAGIC_0.toByte(),
        PAYLOAD_MAGIC_1.toByte(),
        PAYLOAD_VERSION.toByte(),
        data.size.toByte(),
    )
    val body = header + data
    return body + crc32(body).toBigEndianBytes()
}

internal fun unpackPageIdentityPayload(bytes: ByteArray): String? {
    if (bytes.size < 8) return null
    if (bytes[0].toInt() and 0xFF != PAYLOAD_MAGIC_0) return null
    if (bytes[1].toInt() and 0xFF != PAYLOAD_MAGIC_1) return null
    if (bytes[2].toInt() and 0xFF != PAYLOAD_VERSION) return null
    val length = bytes[3].toInt() and 0xFF
    if (length > PAYLOAD_MAX_IDENTITY_BYTES) return null
    val bodyEnd = 4 + length
    if (bytes.size < bodyEnd + 4) return null
    val body = bytes.copyOf(bodyEnd)
    if (crc32(body) != bytes.readBigEndianInt(bodyEnd)) return null
    return body.decodeToString(startIndex = 4).takeIf { it.isNotEmpty() }
}

internal fun recoverIdentity(layout: PageWatermarkLayout, cellLuma: FloatArray): String? =
    recoverTiled(CellGrid(layout.cols, layout.rows, cellLuma), originZeroOnly = true)

private fun decodeGated(integral: IntegralLuma): String? {
    for (cellPx in GATED_CELL_PX) {
        decodeCropped(integral, gated = true, cellPx = cellPx)?.let { return it }
    }
    return null
}

private fun decodeResampled(image: ImageBitmap): String? {
    if (!isSmallCapture(image.width, image.height)) return null
    for (scale in RESAMPLE_SCALES) {
        val scaled = scaleNearest(image, scale) ?: continue
        val integral = IntegralLuma(scaled)
        decodeCropped(integral, gated = true, cellPx = MIN_DECODE_CELL_PX)?.let { return it }
        decodeCropped(integral, gated = true, cellPx = LARGE_PAGE_WATERMARK_CELL_PX)?.let { return it }
    }
    return null
}

private fun isSmallCapture(width: Int, height: Int): Boolean =
    width.toLong() * height <= SMALL_CAPTURE_PIXELS

private fun scaleNearest(image: ImageBitmap, scale: Float): ImageBitmap? {
    val width = snapDecodeWidth((image.width * scale).roundToInt())
    val height = snapDecodeWidth((image.height * scale).roundToInt())
    if (width < MIN_SIZE_PX || height < MIN_SIZE_PX) return null
    if (width == image.width && height == image.height) return null
    val output = ImageBitmap(width, height)
    val canvas = Canvas(output)
    canvas.save()
    canvas.scale(
        sx = width / image.width.toFloat(),
        sy = height / image.height.toFloat(),
    )
    canvas.drawImage(
        image = image,
        topLeftOffset = Offset.Zero,
        paint = Paint().apply { filterQuality = FilterQuality.None },
    )
    canvas.restore()
    return output
}

private fun snapDecodeWidth(length: Int): Int =
    (length - length % MIN_DECODE_CELL_PX).coerceAtLeast(0)

private fun decodeCropped(
    integral: IntegralLuma,
    gated: Boolean,
    cellPx: Int? = null,
): String? {
    val cellSizes = if (cellPx != null) intArrayOf(cellPx) else DECODE_CELL_PX
    for (size in cellSizes) {
        val ranked = ArrayList<CellGrid>(size * size)
        for (phaseY in 0 until size) {
            for (phaseX in 0 until size) {
                extractFixedCells(integral, size, phaseX, phaseY, gated = gated)?.let(ranked::add)
            }
        }
        if (gated) {
            ranked.sortByDescending { it.kept }
        } else {
            ranked.sortByDescending(::residualEnergy)
        }
        val preferred = size == PAGE_WATERMARK_CELL_PX || size == MIN_DECODE_CELL_PX
        val limit = minOf(ranked.size, if (preferred) 8 else 3)
        var index = 0
        while (index < limit) {
            val grid = ranked[index]
            if (!gated || grid.kept >= MIN_CELL_COUNT) {
                recoverTiled(grid)?.let { return it }
            }
            index += 1
        }
    }
    return null
}

private fun decodeScaledFullFrame(integral: IntegralLuma): String? {
    val minCols = max(PAGE_WATERMARK_TILE, integral.width / 16)
    val maxCols = (integral.width / 4).coerceAtLeast(minCols)
    var cols = minCols
    while (cols <= maxCols) {
        val rows = ((cols.toLong() * integral.height + integral.width / 2) / integral.width)
            .toInt()
            .coerceAtLeast(MIN_CELLS)
        if (rows >= MIN_CELLS && cols * rows >= MIN_CELL_COUNT && integral.height >= rows) {
            extractProportionalCells(integral, cols, rows)
                ?.let { recoverTiled(it, originZeroOnly = true) }
                ?.let { return it }
        }
        cols += 1
    }
    return null
}

private fun extractFixedCells(
    integral: IntegralLuma,
    cellPx: Int,
    phaseX: Int,
    phaseY: Int,
    gated: Boolean,
): CellGrid? {
    val cols = (integral.width - phaseX) / cellPx
    val rows = (integral.height - phaseY) / cellPx
    if (!hasEnoughCells(cols, rows)) return null
    val luma = FloatArray(cols * rows)
    val variance = if (gated) FloatArray(cols * rows) else null
    repeat(rows) { row ->
        repeat(cols) { col ->
            val stats = integral.rectStats(
                left = phaseX + col * cellPx,
                top = phaseY + row * cellPx,
                right = phaseX + (col + 1) * cellPx,
                bottom = phaseY + (row + 1) * cellPx,
            )
            luma[row * cols + col] = stats.mean
            if (variance != null) variance[row * cols + col] = stats.variance
        }
    }
    return if (gated && variance != null) {
        gatedResiduals(cols, rows, luma, variance)
    } else {
        CellGrid(cols, rows, localResiduals(cols, rows, luma))
    }
}

private fun extractProportionalCells(integral: IntegralLuma, cols: Int, rows: Int): CellGrid? {
    if (!hasEnoughCells(cols, rows)) return null
    val luma = FloatArray(cols * rows)
    repeat(rows) { row ->
        repeat(cols) { col ->
            luma[row * cols + col] = integral.rectMean(
                left = cellStart(col, integral.width, cols),
                top = cellStart(row, integral.height, rows),
                right = cellStart(col + 1, integral.width, cols),
                bottom = cellStart(row + 1, integral.height, rows),
            )
        }
    }
    return CellGrid(cols, rows, localResiduals(cols, rows, luma))
}

private fun hasEnoughCells(cols: Int, rows: Int): Boolean =
    cols >= MIN_CELLS && rows >= MIN_CELLS && cols * rows >= MIN_CELL_COUNT

private fun pageWatermarkCellPx(widthPx: Int, heightPx: Int): Int =
    if (
        widthPx < LARGE_PAGE_WATERMARK_CELL_PX * PAGE_WATERMARK_TILE ||
        heightPx < LARGE_PAGE_WATERMARK_CELL_PX * PAGE_WATERMARK_TILE
    ) {
        PAGE_WATERMARK_CELL_PX
    } else {
        LARGE_PAGE_WATERMARK_CELL_PX
    }

private fun recoverTiled(grid: CellGrid, originZeroOnly: Boolean = false): String? {
    val buckets = FloatArray(PAGE_WATERMARK_TILE * PAGE_WATERMARK_TILE)
    var row = 0
    while (row < grid.rows) {
        val bucketRow = row % PAGE_WATERMARK_TILE
        var col = 0
        while (col < grid.cols) {
            val residual = grid.residuals[row * grid.cols + col]
            if (residual != 0f) {
                buckets[bucketRow * PAGE_WATERMARK_TILE + (col % PAGE_WATERMARK_TILE)] += residual
            }
            col += 1
        }
        row += 1
    }
    val originLimit = if (originZeroOnly) 1 else PAGE_WATERMARK_TILE
    val headerScores = FloatArray(HEADER_BITS)
    var originY = 0
    while (originY < originLimit) {
        var originX = 0
        while (originX < originLimit) {
            headerScores.fill(0f)
            var tileRow = 0
            while (tileRow < PAGE_WATERMARK_TILE) {
                val srcRow = (tileRow - originY).mod(PAGE_WATERMARK_TILE) * PAGE_WATERMARK_TILE
                var tileCol = 0
                while (tileCol < PAGE_WATERMARK_TILE) {
                    val rank = permutedTileIndex(tileCol, tileRow)
                    if (rank < HEADER_CELLS) {
                        val residual = buckets[srcRow + (tileCol - originX).mod(PAGE_WATERMARK_TILE)]
                        val tileIndex = tileRow * PAGE_WATERMARK_TILE + tileCol
                        val signed = if (TILE_POLARITY[tileIndex]) -residual else residual
                        headerScores[rank % HEADER_BITS] += signed
                    }
                    tileCol += 1
                }
                tileRow += 1
            }
            headerCandidates(headerScores).forEach { candidate ->
                recoverBody(buckets, originX, originY, candidate)?.let { return it }
            }
            originX += 1
        }
        originY += 1
    }
    return recoverLegacyTiled(buckets, originLimit)
}

private data class HeaderCandidate(
    val bytes: ByteArray,
    val positiveScoresAreOne: Boolean,
)

private fun headerCandidates(scores: FloatArray): List<HeaderCandidate> = buildList {
    listOf(true, false).forEach { positiveScoresAreOne ->
        val bytes = bitsToBytes(BooleanArray(HEADER_BITS) { index ->
            if (positiveScoresAreOne) scores[index] > 0f else scores[index] < 0f
        })
        if (
            bytes[0].toInt() and 0xFF == PAYLOAD_MAGIC_0 &&
            bytes[1].toInt() and 0xFF == PAYLOAD_MAGIC_1 &&
            bytes[2].toInt() and 0xFF == PAYLOAD_VERSION &&
            bytes[3].toInt() and 0xFF <= PAYLOAD_MAX_IDENTITY_BYTES
        ) {
            add(HeaderCandidate(bytes, positiveScoresAreOne))
        }
    }
}

private fun recoverBody(
    buckets: FloatArray,
    originX: Int,
    originY: Int,
    header: HeaderCandidate,
): String? {
    val identityBytes = header.bytes[3].toInt() and 0xFF
    val bodyBits = (identityBytes + 4) * 8
    val scores = FloatArray(bodyBits)
    var tileRow = 0
    while (tileRow < PAGE_WATERMARK_TILE) {
        val srcRow = (tileRow - originY).mod(PAGE_WATERMARK_TILE) * PAGE_WATERMARK_TILE
        var tileCol = 0
        while (tileCol < PAGE_WATERMARK_TILE) {
            val rank = permutedTileIndex(tileCol, tileRow)
            if (rank >= HEADER_CELLS) {
                val bodyPosition = rank - HEADER_CELLS
                val bitIndex = bodyPosition % bodyBits
                val residual = buckets[srcRow + (tileCol - originX).mod(PAGE_WATERMARK_TILE)]
                val tileIndex = tileRow * PAGE_WATERMARK_TILE + tileCol
                val signed = if (TILE_POLARITY[tileIndex]) -residual else residual
                scores[bitIndex] += signed
            }
            tileCol += 1
        }
        tileRow += 1
    }
    val body = bitsToBytes(BooleanArray(bodyBits) { index ->
        if (header.positiveScoresAreOne) scores[index] > 0f else scores[index] < 0f
    })
    return unpackPageIdentityPayload(header.bytes + body)
}

private fun recoverLegacyTiled(buckets: FloatArray, originLimit: Int): String? {
    val scores = FloatArray(LEGACY_MAX_BITS)
    var originY = 0
    while (originY < originLimit) {
        var originX = 0
        while (originX < originLimit) {
            scores.fill(0f)
            var tileRow = 0
            while (tileRow < PAGE_WATERMARK_TILE) {
                val srcRow = (tileRow - originY).mod(PAGE_WATERMARK_TILE) * PAGE_WATERMARK_TILE
                var tileCol = 0
                while (tileCol < PAGE_WATERMARK_TILE) {
                    val residual = buckets[srcRow + (tileCol - originX).mod(PAGE_WATERMARK_TILE)]
                    val tileIndex = tileRow * PAGE_WATERMARK_TILE + tileCol
                    val signed = if (TILE_POLARITY[tileIndex]) -residual else residual
                    scores[LEGACY_TILE_BIT_INDEX[tileIndex]] += signed
                    tileCol += 1
                }
                tileRow += 1
            }
            unpackLegacyScores(scores)?.let { return it }
            originX += 1
        }
        originY += 1
    }
    return null
}

private fun unpackLegacyScores(scores: FloatArray): String? {
    unpackPageIdentityPayload(bitsToBytes(BooleanArray(LEGACY_MAX_BITS) { scores[it] > 0f }))
        ?.let { return it }
    return unpackPageIdentityPayload(bitsToBytes(BooleanArray(LEGACY_MAX_BITS) { scores[it] < 0f }))
}

private fun residualEnergy(grid: CellGrid): Float {
    var energy = 0f
    for (residual in grid.residuals) {
        energy += abs(residual)
    }
    return energy
}

private fun cellStart(index: Int, lengthPx: Int, count: Int): Int =
    index * lengthPx / count

private fun localResiduals(cols: Int, rows: Int, luma: FloatArray): FloatArray {
    val residual = FloatArray(luma.size)
    repeat(rows) { row ->
        repeat(cols) { col ->
            var sum = 0f
            var count = 0
            for (dy in -1..1) {
                for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val neighborRow = row + dy
                    val neighborCol = col + dx
                    if (neighborRow in 0 until rows && neighborCol in 0 until cols) {
                        sum += luma[neighborRow * cols + neighborCol]
                        count += 1
                    }
                }
            }
            val mean = if (count == 0) luma[row * cols + col] else sum / count
            residual[row * cols + col] = luma[row * cols + col] - mean
        }
    }
    return residual
}

private fun gatedResiduals(
    cols: Int,
    rows: Int,
    luma: FloatArray,
    variance: FloatArray,
): CellGrid {
    val residual = FloatArray(luma.size)
    var kept = 0
    var row = 0
    while (row < rows) {
        var col = 0
        while (col < cols) {
            val index = row * cols + col
            if (variance[index] <= BUSY_CELL_VAR) {
                var neighborSum = 0f
                var neighborMin = Float.POSITIVE_INFINITY
                var neighborMax = Float.NEGATIVE_INFINITY
                var neighborCount = 0
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val neighborRow = row + dy
                        val neighborCol = col + dx
                        if (neighborRow in 0 until rows && neighborCol in 0 until cols) {
                            val neighborIndex = neighborRow * cols + neighborCol
                            if (variance[neighborIndex] <= BUSY_CELL_VAR) {
                                val value = luma[neighborIndex]
                                neighborSum += value
                                neighborCount += 1
                                if (value < neighborMin) neighborMin = value
                                if (value > neighborMax) neighborMax = value
                            }
                        }
                    }
                }
                if (neighborCount >= MIN_FLAT_NEIGHBORS && neighborMax - neighborMin <= NEIGHBOR_SPREAD) {
                    var value = luma[index] - neighborSum / neighborCount
                    if (value > RESIDUAL_CAP) value = RESIDUAL_CAP
                    else if (value < -RESIDUAL_CAP) value = -RESIDUAL_CAP
                    if (value != 0f) {
                        residual[index] = value
                        kept += 1
                    }
                }
            }
            col += 1
        }
        row += 1
    }
    return CellGrid(cols, rows, residual, kept)
}

private data class RectStats(val mean: Float, val variance: Float)

private class IntegralLuma(image: ImageBitmap) {
    val width = image.width
    val height = image.height
    private val stride = width + 1
    private val sum = FloatArray((width + 1) * (height + 1))
    private val sumSq = FloatArray((width + 1) * (height + 1))

    init {
        val pixels = image.toPixelMap()
        var y = 0
        while (y < height) {
            var rowSum = 0f
            var rowSumSq = 0f
            var x = 0
            while (x < width) {
                val color = pixels[x, y]
                val luma = 0.2126f * color.red + 0.7152f * color.green + 0.0722f * color.blue
                rowSum += luma
                rowSumSq += luma * luma
                val index = (y + 1) * stride + (x + 1)
                sum[index] = sum[index - stride] + rowSum
                sumSq[index] = sumSq[index - stride] + rowSumSq
                x += 1
            }
            y += 1
        }
    }

    fun rectMean(left: Int, top: Int, right: Int, bottom: Int): Float = rectStats(left, top, right, bottom).mean

    fun rectStats(left: Int, top: Int, right: Int, bottom: Int): RectStats {
        val insetX = max(1, (right - left) / 6)
        val insetY = max(1, (bottom - top) / 6)
        val x0 = (left + insetX).coerceIn(0, width)
        val y0 = (top + insetY).coerceIn(0, height)
        val x1 = (right - insetX).coerceIn(x0, width)
        val y1 = (bottom - insetY).coerceIn(y0, height)
        val area = (x1 - x0) * (y1 - y0)
        if (area <= 0) return RectStats(mean = 0f, variance = 0f)
        val total = sum[y1 * stride + x1] -
            sum[y0 * stride + x1] -
            sum[y1 * stride + x0] +
            sum[y0 * stride + x0]
        val totalSq = sumSq[y1 * stride + x1] -
            sumSq[y0 * stride + x1] -
            sumSq[y1 * stride + x0] +
            sumSq[y0 * stride + x0]
        val mean = total / area
        val variance = (totalSq / area - mean * mean).coerceAtLeast(0f)
        return RectStats(mean = mean, variance = variance)
    }
}

private fun cellPolarity(col: Int, row: Int): Boolean = (mix(col, row, 0x51ED) ushr 31) == 1

private fun payloadBitIndex(col: Int, row: Int, payloadBits: Int): Int {
    // Repeat the fixed four-byte header three times, then use the remaining
    // cells for as many copies of the actual identity + CRC body as will fit.
    val rank = permutedTileIndex(col, row)
    if (rank < HEADER_CELLS) return rank % HEADER_BITS
    return HEADER_BITS + (rank - HEADER_CELLS) % (payloadBits - HEADER_BITS)
}

private fun cellCoverageVertical(col: Int, row: Int): Boolean =
    (mix(col.mod(PAGE_WATERMARK_TILE), row.mod(PAGE_WATERMARK_TILE), 0x7A31) and 1) == 0

private fun permutedTileIndex(col: Int, row: Int): Int =
    ((row * PAGE_WATERMARK_TILE + col) * 607 + 191).mod(TILE_CELLS)

private fun mix(col: Int, row: Int, salt: Int): Int {
    var x = col * -1640531527 xor row * -2048144789 xor salt
    x = x xor (x ushr 16)
    x *= 0x7FEB352D
    x = x xor (x ushr 15)
    x *= -2073254261
    return x xor (x ushr 16)
}

private fun bytesToBits(bytes: ByteArray): BooleanArray {
    val bits = BooleanArray(bytes.size * 8)
    bytes.forEachIndexed { index, byte ->
        val value = byte.toInt() and 0xFF
        repeat(8) { bit ->
            bits[index * 8 + bit] = ((value shr (7 - bit)) and 1) == 1
        }
    }
    return bits
}

private fun bitsToBytes(bits: BooleanArray): ByteArray {
    val bytes = ByteArray((bits.size + 7) / 8)
    bits.forEachIndexed { index, bit ->
        if (bit) {
            val shift = 7 - (index % 8)
            bytes[index / 8] = (bytes[index / 8].toInt() or (1 shl shift)).toByte()
        }
    }
    return bytes
}

private fun utf8Prefix(text: String, maxBytes: Int): ByteArray {
    val bytes = text.encodeToByteArray()
    if (bytes.size <= maxBytes) return bytes
    var end = maxBytes
    while (end > 0 && end < bytes.size && (bytes[end].toInt() and 0xC0) == 0x80) {
        end -= 1
    }
    return bytes.copyOf(end)
}

private fun crc32(bytes: ByteArray): Int {
    var crc = -1
    for (byte in bytes) {
        crc = crc xor (byte.toInt() and 0xFF)
        repeat(8) {
            crc = if (crc and 1 != 0) {
                (crc ushr 1) xor -306674912
            } else {
                crc ushr 1
            }
        }
    }
    return crc xor -1
}

private fun Int.toBigEndianBytes(): ByteArray = byteArrayOf(
    (this ushr 24).toByte(),
    (this ushr 16).toByte(),
    (this ushr 8).toByte(),
    toByte(),
)

private fun ByteArray.readBigEndianInt(index: Int): Int {
    return ((this[index].toInt() and 0xFF) shl 24) or
        ((this[index + 1].toInt() and 0xFF) shl 16) or
        ((this[index + 2].toInt() and 0xFF) shl 8) or
        (this[index + 3].toInt() and 0xFF)
}
