package com.keverd.sdk

/**
 * Callback-friendly result of fingerprint / verify operations.
 */
sealed class Result {
    data class Success(val data: VisitorData) : Result()

    data class Error(
        val error: KeverdError,
    ) : Result() {
        val message: String get() = error.message
        val code: KeverdError.Code get() = error.code
        val throwable: Throwable? get() = error.cause ?: error
    }

    object ConsentRequired : Result()
}
