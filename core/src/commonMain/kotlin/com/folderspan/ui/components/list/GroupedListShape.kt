package com.folderspan.ui.components.list

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

fun groupedListItemShape(index: Int, count: Int, corner: Dp = 16.dp): RoundedCornerShape = when {
    count <= 1 -> RoundedCornerShape(corner)
    index == 0 -> RoundedCornerShape(topStart = corner, topEnd = corner)
    index == count - 1 -> RoundedCornerShape(bottomStart = corner, bottomEnd = corner)
    else -> RoundedCornerShape(0.dp)
}
