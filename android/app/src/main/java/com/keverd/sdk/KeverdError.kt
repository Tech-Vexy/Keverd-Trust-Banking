package com.keverd.sdk

/**
 * Typed SDK error with stable codes for integrator handling.
 */
class KeverdError(
    val code: Code,
    override val message: String,
    val statusCode: Int? = null,
    override val cause: Throwable? = null,
) : Exception(message, cause) {

    enum class Code {
        NOT_INITIALIZED,
        CONSENT_REQUIRED,
        UNAUTHORIZED,
        INVALID_REQUEST,
        NETWORK_ERROR,
        SERVER_ERROR,
        PARSE_ERROR,
        UNKNOWN,
    }

    companion object {
        fun notInitialized(): KeverdError =
            KeverdError(Code.NOT_INITIALIZED, "Keverd SDK not initialized. Call Keverd.init() first.")

        fun consentRequired(): KeverdError =
            KeverdError(Code.CONSENT_REQUIRED, "User consent is required before collecting fingerprint data.")
    }
}
