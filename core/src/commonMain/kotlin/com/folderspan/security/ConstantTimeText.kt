package com.folderspan.security

fun constantTimeTextEquals(left: String, right: String, maxBytes: Int = 4_096): Boolean {
    val leftBytes = left.encodeToByteArray()
    val rightBytes = right.encodeToByteArray()
    if (leftBytes.size > maxBytes || rightBytes.size > maxBytes) return false
    var difference = leftBytes.size xor rightBytes.size
    val iterations = maxOf(leftBytes.size, rightBytes.size)
    for (index in 0 until iterations) {
        val leftValue = if (index < leftBytes.size) leftBytes[index].toInt() else 0
        val rightValue = if (index < rightBytes.size) rightBytes[index].toInt() else 0
        difference = difference or (leftValue xor rightValue)
    }
    return difference == 0
}
