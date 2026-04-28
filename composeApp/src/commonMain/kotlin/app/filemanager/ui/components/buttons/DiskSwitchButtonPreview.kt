package app.filemanager.ui.components.buttons

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

@Preview
@Composable
private fun DeskNetworkMenuButtonPreview() {
    DeskNetworkMenuButton(
        expanded = true,
        uiState = DiskSwitchMenuUiState(
            title = "网络",
            items = listOf(
                DiskSwitchMenuItemUiState(
                    id = "network:smb://192.168.0.10",
                    title = "NAS"
                )
            )
        ),
        onSelect = { _ -> },
        onDismissRequest = { _ -> }
    )
}
