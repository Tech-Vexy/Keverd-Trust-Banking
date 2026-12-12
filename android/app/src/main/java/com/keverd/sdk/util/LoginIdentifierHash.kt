package com.keverd.sdk.util

import com.keverd.sdk.util.HashUtil.sha256

/**
 * Privacy-preserving login identifier hash (parity with web hashLoginIdentifier).
 */
object LoginIdentifierHash {
    private const val PREFIX = "sha256:"

    fun fromIdentifier(identifier: String, salt: String = ""): String {
        require(identifier.isNotBlank()) { "identifier is required for hashing" }
        val normalized = (salt + identifier).lowercase()
        return PREFIX + sha256(normalized)
    }
}
