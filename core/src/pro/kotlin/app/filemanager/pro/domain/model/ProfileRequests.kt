package app.filemanager.pro.domain.model

data class UpdateProfileCommand(
    val name: String,
    val avatar: String? = null,
    val signature: String? = null,
)

data class ChangePasswordCommand(
    val oldPassword: String,
    val newPassword: String,
)
