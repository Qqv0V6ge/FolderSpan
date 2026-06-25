package app.filemanager.pro.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

enum class AuthStatusTone {
    Info,
    Success,
    Error,
}

@Composable
fun AuthStatusPanel(
    text: String,
    tone: AuthStatusTone,
    modifier: Modifier = Modifier,
) {
    val containerColor = when (tone) {
        AuthStatusTone.Info -> MaterialTheme.colorScheme.primaryContainer
        AuthStatusTone.Success -> MaterialTheme.colorScheme.tertiaryContainer
        AuthStatusTone.Error -> MaterialTheme.colorScheme.errorContainer
    }
    val contentColor = when (tone) {
        AuthStatusTone.Info -> MaterialTheme.colorScheme.onPrimaryContainer
        AuthStatusTone.Success -> MaterialTheme.colorScheme.onTertiaryContainer
        AuthStatusTone.Error -> MaterialTheme.colorScheme.onErrorContainer
    }
    val icon = when (tone) {
        AuthStatusTone.Info -> Icons.Filled.Info
        AuthStatusTone.Success -> Icons.Filled.CheckCircle
        AuthStatusTone.Error -> Icons.Filled.ErrorOutline
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                color = containerColor,
                shape = MaterialTheme.shapes.large
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .background(
                    color = MaterialTheme.colorScheme.surface,
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(12.dp)
            )
        }
        Text(
            text = text,
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodySmall,
            color = contentColor
        )
    }
}
