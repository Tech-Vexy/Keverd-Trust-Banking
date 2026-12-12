package com.keverd.sdk.verify

enum class LoginResult {
    SUCCESS,
    FAILURE;

    fun toApi(): String = name.lowercase()
}

enum class AuthMethod {
    PASSWORD,
    PASSWORD_OTP,
    PASSWORD_TOTP,
    SSO,
    MAGIC_LINK,
    PASSKEY,
    UNKNOWN;

    fun toApi(): String = when (this) {
        PASSWORD -> "password"
        PASSWORD_OTP -> "password_otp"
        PASSWORD_TOTP -> "password_totp"
        SSO -> "sso"
        MAGIC_LINK -> "magic_link"
        PASSKEY -> "passkey"
        UNKNOWN -> "unknown"
    }
}

data class LoginContext(
    val identifierHash: String,
    val result: LoginResult,
    val failureReason: String? = null,
    val authMethod: AuthMethod = AuthMethod.UNKNOWN,
    val mfaUsed: Boolean? = null,
    val attemptId: String? = null,
)

data class VerifyLoginOptions(
    val login: LoginContext,
    val metadata: Map<String, Any>? = null,
)
