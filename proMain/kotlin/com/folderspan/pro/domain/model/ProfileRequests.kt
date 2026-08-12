package com.folderspan.pro.domain.model

data class UpdateProfileCommand(
    val name: String,
    val signature: String? = null,
)

data class ChangePasswordCommand(
    val oldPassword: String,
    val newPassword: String,
)
