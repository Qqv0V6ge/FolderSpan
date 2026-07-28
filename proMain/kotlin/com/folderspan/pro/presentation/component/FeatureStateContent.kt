package com.folderspan.pro.presentation.component

import strings.AppStrings

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal sealed interface FeatureContentState {
    data class Loading(
        val message: String = AppStrings.ui_loading_30350f71,
        val description: String? = null,
        val visual: FeatureStateVisual = FeatureStateVisual.Default,
    ) : FeatureContentState

    data class Empty(
        val title: String,
        val message: String? = null,
        val actionLabel: String? = null,
        val visual: FeatureStateVisual = FeatureStateVisual.Default,
    ) : FeatureContentState

    data class Failure(
        val title: String,
        val message: String,
        val actionLabel: String = AppStrings.ui_try_again,
        val visual: FeatureStateVisual = FeatureStateVisual.Default,
    ) : FeatureContentState

    data object Content : FeatureContentState
}

internal sealed interface FeatureStateVisual {
    data object Default : FeatureStateVisual

    data class Icon(
        val imageVector: ImageVector,
        val contentDescription: String? = null,
    ) : FeatureStateVisual

    class Widget(
        val content: @Composable () -> Unit,
    ) : FeatureStateVisual
}

@Composable
internal fun FeatureStateContent(
    state: FeatureContentState,
    modifier: Modifier = Modifier,
    onActionClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    when (state) {
        FeatureContentState.Content -> {
            Box(modifier = modifier) {
                content()
            }
        }

        is FeatureContentState.Loading -> {
            FeatureLoadingState(
                message = state.message,
                description = state.description,
                visual = state.visual,
                modifier = modifier,
            )
        }

        is FeatureContentState.Empty -> {
            FeatureEmptyState(
                title = state.title,
                message = state.message,
                actionLabel = state.actionLabel,
                visual = state.visual,
                onActionClick = onActionClick,
                modifier = modifier,
            )
        }

        is FeatureContentState.Failure -> {
            FeatureFailureState(
                title = state.title,
                message = state.message,
                actionLabel = state.actionLabel,
                visual = state.visual,
                onActionClick = onActionClick,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun FeatureLoadingState(
    message: String,
    description: String?,
    visual: FeatureStateVisual,
    modifier: Modifier = Modifier,
) {
    FeatureStatePanel(
        title = message,
        message = description,
        tone = FeatureStateTone.Loading,
        actionLabel = null,
        onActionClick = null,
        visual = visual,
        modifier = modifier,
    )
}

@Composable
private fun FeatureEmptyState(
    title: String,
    message: String?,
    actionLabel: String?,
    visual: FeatureStateVisual,
    onActionClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    FeatureStatePanel(
        title = title,
        message = message,
        tone = FeatureStateTone.Empty,
        actionLabel = actionLabel,
        onActionClick = onActionClick,
        visual = visual,
        modifier = modifier,
    )
}

@Composable
private fun FeatureFailureState(
    title: String,
    message: String,
    actionLabel: String,
    visual: FeatureStateVisual,
    onActionClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    FeatureStatePanel(
        title = title,
        message = message,
        tone = FeatureStateTone.Failure,
        actionLabel = actionLabel,
        onActionClick = onActionClick,
        visual = visual,
        modifier = modifier,
    )
}

@Composable
private fun FeatureStatePanel(
    title: String,
    message: String?,
    tone: FeatureStateTone,
    actionLabel: String?,
    onActionClick: (() -> Unit)?,
    visual: FeatureStateVisual,
    modifier: Modifier = Modifier,
) {
    val palette = featureStatePalette(tone)

    Box(
        modifier = modifier
            .fillMaxSize()
            .consumeStatePointerInput()
            .padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = FeatureStateContentMaxWidth)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FeatureStateVisualHost(
                tone = tone,
                palette = palette,
                visual = visual,
            )
            FeatureStateCopy(
                title = title,
                message = message,
            )
            val visibleActionLabel = actionLabel?.takeIf { it.isNotBlank() }
            if (visibleActionLabel != null && onActionClick != null) {
                FeatureStateActionButton(
                    text = visibleActionLabel,
                    tone = tone,
                    palette = palette,
                    onClick = onActionClick,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun FeatureStateVisualHost(
    tone: FeatureStateTone,
    palette: FeatureStatePalette,
    visual: FeatureStateVisual,
    modifier: Modifier = Modifier,
) {
    val defaultIcon = when (tone) {
        FeatureStateTone.Loading -> null
        FeatureStateTone.Empty -> Icons.Filled.Info
        FeatureStateTone.Failure -> Icons.Filled.ErrorOutline
    }

    Box(
        modifier = modifier.size(44.dp),
        contentAlignment = Alignment.Center,
    ) {
        when (visual) {
            FeatureStateVisual.Default -> {
                if (tone == FeatureStateTone.Loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.5.dp,
                        color = palette.accentColor,
                    )
                } else if (defaultIcon != null) {
                    Icon(
                        imageVector = defaultIcon,
                        contentDescription = null,
                        tint = palette.accentColor,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }

            is FeatureStateVisual.Icon -> {
                Icon(
                    imageVector = visual.imageVector,
                    contentDescription = visual.contentDescription,
                    tint = palette.accentColor,
                    modifier = Modifier.size(30.dp),
                )
            }

            is FeatureStateVisual.Widget -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    visual.content()
                }
            }
        }
    }
}

@Composable
private fun FeatureStateCopy(
    title: String,
    message: String?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        if (!message.isNullOrBlank()) {
            Text(
                text = message,
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun FeatureStateActionButton(
    text: String,
    tone: FeatureStateTone,
    palette: FeatureStatePalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (tone == FeatureStateTone.Failure) {
        Button(
            onClick = onClick,
            modifier = modifier.heightIn(min = 44.dp),
            shape = MaterialTheme.shapes.large,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = palette.accentColor,
                contentColor = palette.onAccentColor,
            ),
        ) {
            FeatureStateButtonText(text = text)
        }
    } else {
        FilledTonalButton(
            onClick = onClick,
            modifier = modifier.heightIn(min = 44.dp),
            shape = MaterialTheme.shapes.large,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = palette.containerColor,
                contentColor = palette.contentColor,
            ),
        ) {
            FeatureStateButtonText(text = text)
        }
    }
}

@Composable
private fun FeatureStateButtonText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        textAlign = TextAlign.Center,
    )
}

private fun Modifier.consumeStatePointerInput(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            event.changes.forEach(PointerInputChange::consume)
        }
    }
}

@Composable
private fun featureStatePalette(tone: FeatureStateTone): FeatureStatePalette {
    val colorScheme = MaterialTheme.colorScheme
    return when (tone) {
        FeatureStateTone.Loading -> FeatureStatePalette(
            accentColor = colorScheme.primary,
            onAccentColor = colorScheme.onPrimary,
            contentColor = colorScheme.onPrimaryContainer,
            containerColor = colorScheme.primaryContainer,
        )

        FeatureStateTone.Empty -> FeatureStatePalette(
            accentColor = colorScheme.tertiary,
            onAccentColor = colorScheme.onTertiary,
            contentColor = colorScheme.onTertiaryContainer,
            containerColor = colorScheme.tertiaryContainer,
        )

        FeatureStateTone.Failure -> FeatureStatePalette(
            accentColor = colorScheme.error,
            onAccentColor = colorScheme.onError,
            contentColor = colorScheme.onErrorContainer,
            containerColor = colorScheme.errorContainer,
        )
    }
}

private enum class FeatureStateTone {
    Loading,
    Empty,
    Failure,
}

private data class FeatureStatePalette(
    val accentColor: Color,
    val onAccentColor: Color,
    val contentColor: Color,
    val containerColor: Color,
)

private val FeatureStateContentMaxWidth: Dp = 320.dp
