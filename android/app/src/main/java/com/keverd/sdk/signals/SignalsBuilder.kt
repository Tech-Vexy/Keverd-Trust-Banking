package com.keverd.sdk.signals

import com.keverd.sdk.Config
import com.keverd.sdk.api.dto.LoginPayload
import com.keverd.sdk.api.dto.SignalsRequest
import com.keverd.sdk.verify.LoginContext

internal data class CollectedSignals(
    val hardware: Map<String, Any?>,
    val software: Map<String, Any?>,
    val network: Map<String, Any?>,
    val session: Map<String, Any?>,
    val behavioral: Map<String, Any?>,
    val mobile: Map<String, Any?>,
    val integrity: Map<String, Any?>,
)

internal object SignalsBuilder {
    fun buildRequest(
        collected: CollectedSignals,
        login: LoginContext? = null,
    ): SignalsRequest {
        val metadata = mapOf(
            "platform" to "android",
            "sdk_version" to Config.SDK_VERSION,
        )
        val signals = linkedMapOf<String, Any?>(
            "hardware" to collected.hardware,
            "software" to collected.software,
            "network" to collected.network,
            "session" to collected.session,
            "behavioral" to collected.behavioral,
            "mobile" to collected.mobile,
            "integrity" to collected.integrity,
            "graphics" to emptyMap<String, Any?>(),
            "audio" to emptyMap<String, Any?>(),
            "_metadata" to metadata,
        )
        val loginPayload = login?.let {
            LoginPayload(
                identifierHash = it.identifierHash,
                result = it.result.toApi(),
                failureReason = it.failureReason,
                authMethod = it.authMethod.toApi(),
                mfaUsed = it.mfaUsed,
                attemptId = it.attemptId,
            )
        }
        return SignalsRequest(signals = signals, login = loginPayload)
    }
}
