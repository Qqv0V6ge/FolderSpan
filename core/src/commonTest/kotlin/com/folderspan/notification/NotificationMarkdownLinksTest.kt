package com.folderspan.notification

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class NotificationMarkdownLinksTest {
    @Test
    fun plainContentAndLineBreaksRemainUnchanged() {
        val content = "First line\nSecond line"

        assertEquals(
            listOf(NotificationContentSegment.PlainText(content)),
            parseNotificationContent(content),
        )
        assertEquals(content, notificationPlainTextPreview(content))
    }

    @Test
    fun parsesOneMultipleAndAdjacentLinksInSourceOrder() {
        val content = "See [Docs](https://example.test/docs), " +
            "[Settings](route:settings)[Profile](route:user_profile)."

        assertEquals(
            listOf(
                NotificationContentSegment.PlainText("See "),
                NotificationContentSegment.InlineLink("Docs", "https://example.test/docs"),
                NotificationContentSegment.PlainText(", "),
                NotificationContentSegment.InlineLink("Settings", "route:settings"),
                NotificationContentSegment.InlineLink("Profile", "route:user_profile"),
                NotificationContentSegment.PlainText("."),
            ),
            parseNotificationContent(content),
        )
        assertEquals("See Docs, SettingsProfile.", notificationPlainTextPreview(content))
    }

    @Test
    fun escapedDelimitersDoNotTerminateValidComponents() {
        val content = "[Read \\] this](https://example.test/a\\)b) and \\[literal](ignored)"

        assertEquals(
            listOf(
                NotificationContentSegment.InlineLink(
                    label = "Read ] this",
                    target = "https://example.test/a)b",
                ),
                NotificationContentSegment.PlainText(" and \\[literal](ignored)"),
            ),
            parseNotificationContent(content),
        )
        assertEquals("Read ] this and \\[literal](ignored)", notificationPlainTextPreview(content))
    }

    @Test
    fun emptyMalformedNestedAndUnclosedSyntaxRemainLiteral() {
        val inputs = listOf(
            "[](https://example.test)",
            "[Label]()",
            "[Label]not-a-target",
            "[Label](nested(value))",
            "[Unclosed](https://example.test",
            "[Unclosed label",
        )

        inputs.forEach { content ->
            assertEquals(
                listOf(NotificationContentSegment.PlainText(content)),
                parseNotificationContent(content),
                content,
            )
            assertEquals(content, notificationPlainTextPreview(content), content)
        }
    }

    @Test
    fun malformedPrefixDoesNotHideFollowingValidLink() {
        val content = "[broken [Docs](https://example.test)"

        assertEquals(
            listOf(
                NotificationContentSegment.PlainText("[broken "),
                NotificationContentSegment.InlineLink("Docs", "https://example.test"),
            ),
            parseNotificationContent(content),
        )
    }

    @Test
    fun parserWorkIsLinearlyBoundedForLongAndAdversarialContent() {
        val inputs = listOf(
            "plain text ".repeat(10_000),
            "[".repeat(100_000),
            "[label](target)".repeat(8_000),
            "[label](unterminated ".repeat(5_000),
        )

        inputs.forEach { content ->
            val result = parseNotificationContentWithMetrics(content)
            assertTrue(
                result.inspectedCharacters <= content.length * 3 + 1,
                "Inspected ${result.inspectedCharacters} characters for ${content.length} input characters",
            )
            assertIs<List<NotificationContentSegment>>(result.segments)
        }
    }
}
