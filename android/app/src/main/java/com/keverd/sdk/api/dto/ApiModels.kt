package com.keverd.sdk.api.dto

import com.google.gson.annotations.SerializedName

internal data class SignalsRequest(
    val signals: Map<String, Any?>,
    val login: LoginPayload? = null,
    @SerializedName("install_token") val installToken: String? = null,
)

/**
 * Encrypted request envelope required by Keverd when payload encryption is
 * enabled (ECDH-P256 key agreement + HKDF-SHA256 + AES-256-GCM). Mirrors the
 * wire format produced by @keverdjs/agent.
 */
internal data class EnvelopePayload(
    val v: Int = 1,
    val alg: String = "ECDH-P256-AES256GCM",
    val kid: String,
    val epk: EphemeralPublicJwk,
    val iv: String,
    val ct: String,
)

internal data class EphemeralPublicJwk(
    val kty: String = "EC",
    val crv: String = "P-256",
    val x: String,
    val y: String,
)

internal data class LoginPayload(
    @SerializedName("identifier_hash") val identifierHash: String,
    val result: String,
    @SerializedName("failure_reason") val failureReason: String? = null,
    @SerializedName("auth_method") val authMethod: String? = null,
    @SerializedName("mfa_used") val mfaUsed: Boolean? = null,
    @SerializedName("attempt_id") val attemptId: String? = null,
)

internal data class FingerprintResponseDto(
    val fingerprint: String? = null,
    @SerializedName("event_id") val eventId: String? = null,
    @SerializedName("risk_score") val riskScore: Int? = null,
    val score: Double? = null,
    val action: String? = null,
    val reason: List<String>? = null,
    val similarity: Double? = null,
    @SerializedName("is_new") val isNew: Boolean? = null,
    @SerializedName("times_seen") val timesSeen: Int? = null,
    @SerializedName("first_seen") val firstSeen: String? = null,
    @SerializedName("last_seen") val lastSeen: String? = null,
    val confidence: Double? = null,
    @SerializedName("device_match") val deviceMatch: Boolean? = null,
    @SerializedName("fraud_probability") val fraudProbability: Double? = null,
    @SerializedName("recommended_action") val recommendedAction: String? = null,
    @SerializedName("adaptive_response") val adaptiveResponse: AdaptiveResponseDto? = null,
    @SerializedName("session_id") val sessionId: String? = null,
    @SerializedName("requestId") val requestId: String? = null,
)

internal data class AdaptiveResponseDto(
    @SerializedName("recommended_action") val recommendedAction: String? = null,
    val challenges: List<String>? = null,
)
