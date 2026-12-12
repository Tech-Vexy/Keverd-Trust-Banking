package com.keverd.sdk

/**
 * Configuration for the Keverd Android SDK.
 */
data class Config(
    val apiKey: String,
    val endpoint: String = DEFAULT_ENDPOINT,
    val userId: String? = null,
    val consentRequired: Boolean = true,
    val debug: Boolean = false,
) {
    companion object {
        const val DEFAULT_ENDPOINT: String = "https://api.keverd.com"
        const val SDK_VERSION: String = "1.0.0"
    }

    fun normalizedEndpoint(): String = endpoint.trim().removeSuffix("/")
}
