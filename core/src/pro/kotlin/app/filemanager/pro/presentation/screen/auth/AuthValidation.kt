package app.filemanager.pro.presentation.screen.auth

fun validateLogin(email: String, password: String, agreed: Boolean): String? =
    when {
        email.isBlank() -> "请输入邮箱。"
        "@" !in email -> "请输入有效邮箱。"
        password.length < 6 -> "密码至少需要 6 位。"
        !agreed -> "请先同意服务条款。"
        else -> null
    }

fun validateRegistration(
    name: String,
    email: String,
    password: String,
    confirmPassword: String,
    agreed: Boolean,
): String? =
    when {
        name.isBlank() -> "请输入昵称。"
        email.isBlank() -> "请输入邮箱。"
        "@" !in email -> "请输入有效邮箱。"
        password.length < 6 -> "密码至少需要 6 位。"
        password != confirmPassword -> "两次输入的密码不一致。"
        !agreed -> "请先同意服务条款。"
        else -> null
    }

fun validateEmail(email: String): String? =
    when {
        email.isBlank() -> "请输入邮箱。"
        "@" !in email -> "请输入有效邮箱。"
        else -> null
    }

fun validateRecovery(
    email: String,
    code: String,
    newPassword: String,
    confirmPassword: String,
): String? =
    when {
        validateEmail(email) != null -> validateEmail(email)
        code.isBlank() -> "请输入验证码。"
        newPassword.length < 6 -> "新密码至少需要 6 位。"
        newPassword != confirmPassword -> "两次输入的密码不一致。"
        else -> null
    }

data class RecoveryFieldErrors(
    val email: String? = null,
    val verificationCode: String? = null,
    val newPassword: String? = null,
    val confirmPassword: String? = null,
) {
    fun hasError(): Boolean =
        email != null || verificationCode != null || newPassword != null || confirmPassword != null
}

fun validateRecoveryFields(
    email: String,
    verificationCode: String,
    newPassword: String,
    confirmPassword: String,
): RecoveryFieldErrors =
    RecoveryFieldErrors(
        email = validateEmail(email),
        verificationCode = if (verificationCode.isBlank()) "请输入验证码。" else null,
        newPassword = if (newPassword.length < 6) "新密码至少需要 6 位。" else null,
        confirmPassword = when {
            confirmPassword.isBlank() -> "请再次输入新密码。"
            newPassword != confirmPassword -> "两次输入的密码不一致。"
            else -> null
        },
    )
