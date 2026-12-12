package com.keverd.sdk.util

import java.security.MessageDigest

object HashUtil {
    fun sha256(input: String): String {
        if (input.isEmpty()) return ""
        val digest = MessageDigest.getInstance("SHA-256")
        val hash = digest.digest(input.toByteArray(Charsets.UTF_8))
        return hash.joinToString("") { "%02x".format(it) }
    }
}
