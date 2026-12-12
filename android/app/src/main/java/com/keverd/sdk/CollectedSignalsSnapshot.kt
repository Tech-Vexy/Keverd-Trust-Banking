package com.keverd.sdk

/**
 * Device signals collected locally before POST /v2/fingerprint.
 * Matches the v2 `signals` envelope (hashed identifiers only — no raw PII).
 */
data class CollectedSignalsSnapshot(
    val hardware: Map<String, Any?>,
    val software: Map<String, Any?>,
    val network: Map<String, Any?>,
    val session: Map<String, Any?>,
    val behavioral: Map<String, Any?>,
    val mobile: Map<String, Any?>,
    val integrity: Map<String, Any?>,
    val metadata: Map<String, Any?>,
) {
    /** Full payload nested under `signals` as sent to the API. */
    fun toSignalsEnvelope(): Map<String, Any?> = linkedMapOf(
        "hardware" to hardware,
        "software" to software,
        "network" to network,
        "session" to session,
        "behavioral" to behavioral,
        "mobile" to mobile,
        "integrity" to integrity,
        "graphics" to emptyMap<String, Any?>(),
        "audio" to emptyMap<String, Any?>(),
        "_metadata" to metadata,
    )

    fun categories(): List<Pair<String, Map<String, Any?>>> = listOf(
        "hardware" to hardware,
        "software" to software,
        "network" to network,
        "mobile" to mobile,
        "integrity" to integrity,
        "session" to session,
        "behavioral" to behavioral,
        "_metadata" to metadata,
    )

    fun nonEmptyFieldCount(): Int =
        categories().sumOf { (_, map) -> map.count { !it.value.isNullOrBlankString() } }

    private fun Any?.isNullOrBlankString(): Boolean =
        this == null || (this is String && this.isBlank())
}
