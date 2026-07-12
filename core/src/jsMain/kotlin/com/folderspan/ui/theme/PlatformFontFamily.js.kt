package com.folderspan.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.folderspan.shared.generated.resources.Res
import com.folderspan.shared.generated.resources.noto_sans_sc_variable
import org.jetbrains.compose.resources.Font

@Composable
actual fun platformFontFamily(): FontFamily? {
    return FontFamily(
        Font(Res.font.noto_sans_sc_variable, weight = FontWeight.Normal)
    )
}
