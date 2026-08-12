package com.folderspan.notification

sealed interface NotificationContentSegment {
    data class PlainText(val text: String) : NotificationContentSegment

    data class InlineLink(
        val label: String,
        val target: String,
    ) : NotificationContentSegment
}

fun parseNotificationContent(content: String): List<NotificationContentSegment> =
    NotificationContentParser(content).parse().segments

fun notificationPlainTextPreview(content: String): String = buildString {
    parseNotificationContent(content).forEach { segment ->
        append(
            when (segment) {
                is NotificationContentSegment.PlainText -> segment.text
                is NotificationContentSegment.InlineLink -> segment.label
            },
        )
    }
}

internal data class NotificationContentParseResult(
    val segments: List<NotificationContentSegment>,
    val inspectedCharacters: Int,
)

internal fun parseNotificationContentWithMetrics(content: String): NotificationContentParseResult =
    NotificationContentParser(content).parse()

private class NotificationContentParser(
    private val content: String,
) {
    private val segments = mutableListOf<NotificationContentSegment>()
    private val plainText = StringBuilder()
    private var inspectedCharacters = 0

    fun parse(): NotificationContentParseResult {
        var index = 0
        while (index < content.length) {
            inspectedCharacters += 1
            if (
                content[index] == '\\' &&
                index + 1 < content.length &&
                content[index + 1] in ESCAPABLE_LINK_CHARACTERS
            ) {
                plainText.append(content[index])
                plainText.append(content[index + 1])
                inspectedCharacters += 1
                index += 2
                continue
            }
            if (content[index] != '[') {
                plainText.append(content[index])
                index += 1
                continue
            }

            when (val candidate = readLink(index)) {
                is LinkCandidate.Valid -> {
                    flushPlainText()
                    segments += NotificationContentSegment.InlineLink(
                        label = unescapeComponent(candidate.labelStart, candidate.labelEnd),
                        target = unescapeComponent(candidate.targetStart, candidate.targetEnd),
                    )
                    index = candidate.endIndex
                }

                is LinkCandidate.Literal -> {
                    appendLiteral(index, candidate.endIndex)
                    index = candidate.endIndex
                }

                is LinkCandidate.RetryAt -> {
                    appendLiteral(index, candidate.index)
                    index = candidate.index
                }
            }
        }
        flushPlainText()
        return NotificationContentParseResult(segments.toList(), inspectedCharacters)
    }

    private fun readLink(startIndex: Int): LinkCandidate {
        var index = startIndex + 1
        val labelStart = index
        var labelEnd = -1
        while (index < content.length) {
            inspectedCharacters += 1
            when (content[index]) {
                '\\' -> index = skipEscapedCharacter(index)
                '[' -> return LinkCandidate.RetryAt(index)
                ']' -> {
                    labelEnd = index
                    index += 1
                    break
                }
                else -> index += 1
            }
        }
        if (labelEnd < 0) return LinkCandidate.Literal(content.length)
        if (index >= content.length || content[index] != '(') return LinkCandidate.Literal(index)

        inspectedCharacters += 1
        index += 1
        val targetStart = index
        var nestedParenthesis = false
        while (index < content.length) {
            inspectedCharacters += 1
            when (content[index]) {
                '\\' -> index = skipEscapedCharacter(index)
                '[' -> return LinkCandidate.RetryAt(index)
                '(' -> {
                    nestedParenthesis = true
                    index += 1
                }
                ')' -> {
                    val targetEnd = index
                    val endIndex = index + 1
                    if (
                        nestedParenthesis ||
                        unescapedComponentIsEmpty(labelStart, labelEnd) ||
                        unescapedComponentIsEmpty(targetStart, targetEnd)
                    ) {
                        return LinkCandidate.Literal(endIndex)
                    }
                    return LinkCandidate.Valid(
                        labelStart = labelStart,
                        labelEnd = labelEnd,
                        targetStart = targetStart,
                        targetEnd = targetEnd,
                        endIndex = endIndex,
                    )
                }
                else -> index += 1
            }
        }
        return LinkCandidate.Literal(content.length)
    }

    private fun skipEscapedCharacter(backslashIndex: Int): Int =
        (backslashIndex + 2).coerceAtMost(content.length)

    private fun unescapedComponentIsEmpty(startIndex: Int, endIndex: Int): Boolean =
        startIndex >= endIndex

    private fun unescapeComponent(startIndex: Int, endIndex: Int): String = buildString {
        var index = startIndex
        while (index < endIndex) {
            val character = content[index]
            if (
                character == '\\' &&
                index + 1 < endIndex &&
                content[index + 1] in ESCAPABLE_LINK_CHARACTERS
            ) {
                append(content[index + 1])
                index += 2
            } else {
                append(character)
                index += 1
            }
        }
    }

    private fun appendLiteral(startIndex: Int, endIndex: Int) {
        for (index in startIndex until endIndex) plainText.append(content[index])
    }

    private fun flushPlainText() {
        if (plainText.isEmpty()) return
        segments += NotificationContentSegment.PlainText(plainText.toString())
        plainText.clear()
    }

    private sealed interface LinkCandidate {
        data class Valid(
            val labelStart: Int,
            val labelEnd: Int,
            val targetStart: Int,
            val targetEnd: Int,
            val endIndex: Int,
        ) : LinkCandidate

        data class Literal(val endIndex: Int) : LinkCandidate

        data class RetryAt(val index: Int) : LinkCandidate
    }
}

private val ESCAPABLE_LINK_CHARACTERS = setOf('\\', '[', ']', '(', ')')
