package com.keverd.sdk

/**
 * Fingerprint and risk assessment result — same shape as web [KeverdVisitorData].
 *
 * [visitorId], [sessionId], and [requestId] come from the API `fingerprint` field
 * (workspace-scoped when the API key is tied to a dashboard account).
 */
data class VisitorData(
    val visitorId: String,
    val riskScore: Int,
    val score: Double,
    val action: Action,
    val reasons: List<String>,
    val sessionId: String,
    val requestId: String,
    val eventId: String,
    val similarity: Double? = null,
    val isNew: Boolean? = null,
    val timesSeen: Int? = null,
    val firstSeen: String? = null,
    val lastSeen: String? = null,
    val confidence: Double? = null,
    val deviceMatch: Boolean? = null,
    val fraudProbability: Double? = null,
    val recommendedAction: String? = null,
    val adaptiveResponse: AdaptiveResponse? = null,
)

enum class Action {
    ALLOW,
    SOFT_CHALLENGE,
    HARD_CHALLENGE,
    BLOCK;

    companion object {
        fun fromApi(value: String?): Action = when (value?.lowercase()) {
            "soft_challenge" -> SOFT_CHALLENGE
            "hard_challenge" -> HARD_CHALLENGE
            "block" -> BLOCK
            else -> ALLOW
        }

        fun toApi(value: Action): String = when (value) {
            ALLOW -> "allow"
            SOFT_CHALLENGE -> "soft_challenge"
            HARD_CHALLENGE -> "hard_challenge"
            BLOCK -> "block"
        }
    }
}

data class AdaptiveResponse(
    val recommendedAction: String,
    val challenges: List<String> = emptyList(),
)
