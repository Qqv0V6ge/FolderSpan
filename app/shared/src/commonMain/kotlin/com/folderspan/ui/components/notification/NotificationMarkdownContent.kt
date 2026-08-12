package com.folderspan.ui.components.notification

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.tooling.preview.Preview
import com.folderspan.notification.NotificationContentSegment
import com.folderspan.notification.isAccountNotificationActionAvailable
import com.folderspan.notification.notificationLinkAction
import com.folderspan.notification.parseNotificationContent
import com.folderspan.pro.domain.model.NotificationAction

@Composable
fun NotificationMarkdownContent(
    content: String,
    onAction: (NotificationAction) -> Unit,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
) {
    val segments = remember(content) { parseNotificationContent(content) }
    val currentOnAction by rememberUpdatedState(onAction)
    val linkColor = MaterialTheme.colorScheme.primary
    val focusedLinkBackground = MaterialTheme.colorScheme.secondaryContainer
    val linkStyles = remember(linkColor, focusedLinkBackground) {
        TextLinkStyles(
            style = SpanStyle(
                color = linkColor,
                textDecoration = TextDecoration.Underline,
            ),
            focusedStyle = SpanStyle(background = focusedLinkBackground),
            hoveredStyle = SpanStyle(textDecoration = TextDecoration.Underline),
        )
    }
    val text = remember(segments, linkStyles) {
        buildAnnotatedString {
            segments.forEachIndexed { index, segment ->
                when (segment) {
                    is NotificationContentSegment.PlainText -> append(segment.text)
                    is NotificationContentSegment.InlineLink -> {
                        val action = notificationLinkAction(segment.label, segment.target)
                            ?.takeIf(::isAccountNotificationActionAvailable)
                        if (action == null) {
                            append(segment.label)
                        } else {
                            withLink(
                                LinkAnnotation.Clickable(
                                    tag = "$index:${segment.target}",
                                    styles = linkStyles,
                                    linkInteractionListener = LinkInteractionListener {
                                        currentOnAction(action)
                                    },
                                ),
                            ) {
                                append(segment.label)
                            }
                        }
                    }
                }
            }
        }
    }
    Text(
        text = text,
        modifier = modifier,
        color = color,
        style = style,
    )
}

@Preview
@Composable
private fun NotificationMarkdownContentPreview() {
    MaterialTheme {
        NotificationMarkdownContent(
            content = "Read the [documentation](https://example.com) or open [Settings](route:settings).",
            onAction = {},
        )
    }
}
