package com.folderspan.pro.data.remote.dto

import kotlinx.serialization.Serializable

@Serializable
data class RegisterRequest(
    val email: String,
    val password: String,
    val name: String? = null,
    val avatar: String? = null,
    val signature: String? = null,
)

@Serializable
data class LoginRequest(
    val email: String,
    val password: String,
)

@Serializable
data class RefreshTokenRequest(
    val refreshToken: String,
)

@Serializable
data class UpdateProfileRequest(
    val name: String,
    val avatar: String? = null,
    val signature: String? = null,
)

@Serializable
data class ForgotPasswordRequest(
    val email: String,
)

@Serializable
data class ResetPasswordRequest(
    val email: String,
    val code: String,
    val newPassword: String,
)

@Serializable
data class ChangePasswordRequest(
    val oldPassword: String,
    val newPassword: String,
)

@Serializable
data class AccountDeviceWebSocketTicketResponse(
    val code: Int = 0,
    val msg: String = "",
    val data: AccountDeviceWebSocketTicket,
)

@Serializable
data class AccountDeviceWebSocketTicket(
    val ticket: String,
    val expiresAt: Long,
)
