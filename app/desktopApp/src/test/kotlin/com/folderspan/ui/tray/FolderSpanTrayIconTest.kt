package com.folderspan.ui.tray

import androidx.compose.ui.graphics.Color
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

class FolderSpanTrayIconTest {
    @Test
    fun rendersPngAndWindowsIcoWithTheCurrentSkiaRuntime() {
        val iconFiles = renderFolderSpanTrayIconFiles(Color(0xFF6750A4))

        try {
            val pngBytes = File(iconFiles.iconPath).readBytes()
            val icoBytes = File(iconFiles.windowsIconPath).readBytes()

            assertContentEquals(PNG_SIGNATURE, pngBytes.copyOfRange(0, PNG_SIGNATURE.size))
            Image.makeFromEncoded(pngBytes).use { image ->
                assertTrue(image.width > 0)
                assertTrue(image.height > 0)
            }

            assertContentEquals(ICO_HEADER, icoBytes.copyOfRange(0, ICO_HEADER.size))
            assertContentEquals(
                PNG_SIGNATURE,
                icoBytes.copyOfRange(ICO_DATA_OFFSET, ICO_DATA_OFFSET + PNG_SIGNATURE.size),
            )
        } finally {
            File(iconFiles.iconPath).delete()
            File(iconFiles.windowsIconPath).delete()
        }
    }

    private companion object {
        val PNG_SIGNATURE = byteArrayOf(
            0x89.toByte(),
            0x50,
            0x4E,
            0x47,
            0x0D,
            0x0A,
            0x1A,
            0x0A,
        )
        val ICO_HEADER = byteArrayOf(0, 0, 1, 0, 1, 0)
        const val ICO_DATA_OFFSET = 22
    }
}
