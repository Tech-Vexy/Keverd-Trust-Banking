package com.keverd.sdk.api.dto

import com.keverd.sdk.Action
import com.keverd.sdk.AdaptiveResponse
import com.keverd.sdk.KeverdError
import com.keverd.sdk.VisitorData

internal object VisitorDataMapper {
    fun fromDto(dto: FingerprintResponseDto): VisitorData {
        val visitorId = dto.fingerprint
            ?: dto.sessionId
            ?: dto.requestId
            ?: throw KeverdError(
                KeverdError.Code.PARSE_ERROR,
                "Response missing fingerprint / visitor id",
            )

        val eventId = dto.eventId
            ?: throw KeverdError(
                KeverdError.Code.PARSE_ERROR,
                "Response missing event_id",
            )

        val sessionId = dto.sessionId?.takeIf { it.isNotBlank() } ?: visitorId
        val requestId = dto.requestId?.takeIf { it.isNotBlank() }
            ?: eventId.takeIf { it.isNotBlank() }
            ?: visitorId

        val score = dto.score ?: 0.0
        val action = Action.fromApi(dto.action ?: dto.recommendedAction)

        return VisitorData(
            visitorId = visitorId,
            riskScore = dto.riskScore ?: 0,
            score = score,
            action = action,
            reasons = dto.reason ?: emptyList(),
            sessionId = sessionId,
            requestId = requestId,
            eventId = eventId,
            similarity = dto.similarity,
            isNew = dto.isNew,
            timesSeen = dto.timesSeen,
            firstSeen = dto.firstSeen,
            lastSeen = dto.lastSeen,
            confidence = dto.confidence ?: (1.0 - score).coerceIn(0.0, 1.0),
            deviceMatch = dto.deviceMatch,
            fraudProbability = dto.fraudProbability ?: score,
            recommendedAction = dto.recommendedAction ?: Action.toApi(action),
            adaptiveResponse = dto.adaptiveResponse?.let {
                AdaptiveResponse(
                    recommendedAction = it.recommendedAction ?: Action.toApi(action),
                    challenges = it.challenges ?: emptyList(),
                )
            },
        )
    }
}
