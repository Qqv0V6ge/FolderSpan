package com.folderspan.notification

import kotlin.test.Test
import kotlin.test.assertEquals

class AccountNotificationPreviewsTest {
    @Test
    fun listPreviewHandlesExternalRouteMalformedAndMixedContent() {
        val cases = mapOf(
            "[Docs](https://example.test/docs)" to "Docs",
            "[Settings](route:settings)" to "Settings",
            "Keep [unclosed](https://example.test" to "Keep [unclosed](https://example.test",
            "Before [Docs](https://example.test) and [Email](mailto:test@example.test)." to
                "Before Docs and Email.",
        )

        cases.forEach { (content, expected) ->
            assertEquals(expected, accountNotificationListPreview(content), content)
        }
    }

    @Test
    fun bannerPreviewUsesTheSamePlainTextContract() {
        val content = "Line 1 [Ticket](route:feedback_tickets?ticketUuid=ticket%2D1)\n" +
            "Line 2 [Docs](https://example.test) [broken"

        assertEquals(
            "Line 1 Ticket\nLine 2 Docs [broken",
            accountNotificationBannerPreview(content),
        )
    }
}
