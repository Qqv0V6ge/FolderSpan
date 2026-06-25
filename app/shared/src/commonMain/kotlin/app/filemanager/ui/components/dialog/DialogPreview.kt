package app.filemanager.ui.components.dialog

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.filemanager.data.file.FileSimpleInfo

@Preview
@Composable
private fun FileInfoDialogPreview() {
    FileInfoDialog(
        fileInfo = FileSimpleInfo.nullFileSimpleInfo(),
        onCancel = {}
    )
}

@Preview
@Composable
private fun RemoteOpenConfirmDialogPreview() {
    RemoteOpenConfirmDialog(
        onConfirm = { _ -> },
        onCancel = { _ -> }
    )
}

@Preview
@Composable
private fun TextFieldDialogPreview() {
    TextFieldDialog(
        title = "输入名称",
        label = "名称",
        initText = "新建文件夹",
        onCancel = { _ -> }
    )
}

@Preview
@Composable
private fun TextFieldWithTypeDialogPreview() {
    TextFieldWithTypeDialog(
        title = "新建",
        label = "名称",
        initText = "示例",
        onConfirm = { _, _ -> },
        onCancel = {}
    )
}

@Preview
@Composable
private fun FileWarningDialogItemPreview() {
    FileWarningDialogItem(
        FileSimpleInfo(
            name = "photo.png",
            isDirectory = false,
            isHidden = false,
            path = "/Pictures/photo.png",
            mineType = ".png",
            size = 2048,
            createdDate = 0,
            updatedDate = 0
        )
    )
}
