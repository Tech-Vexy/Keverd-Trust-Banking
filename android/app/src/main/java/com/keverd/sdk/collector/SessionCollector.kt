package com.keverd.sdk.collector

import android.content.Context
import android.content.SharedPreferences
import com.keverd.sdk.util.HashUtil
import java.util.UUID

internal class SessionCollector(
    private val prefs: SharedPreferences,
) {
    private val sessionIdKey = "keverd_session_id"
    private val installIdKey = "keverd_install_id"
    private val sessionCountKey = "keverd_session_count"
    private val firstSessionKey = "keverd_first_session"

    suspend fun collect(): Map<String, Any?> {
        val sessionId = getOrCreateSessionId()
        val installId = getOrCreateInstallId()
        return mapOf(
            "session_id" to HashUtil.sha256(sessionId),
            "install_id" to HashUtil.sha256(installId),
            "session_count" to incrementSessionCount(),
            "first_session" to getFirstSessionTime(),
            "timestamp" to System.currentTimeMillis(),
        )
    }

    private fun getOrCreateSessionId(): String {
        prefs.getString(sessionIdKey, null)?.let { return it }
        val newId = UUID.randomUUID().toString()
        prefs.edit().putString(sessionIdKey, newId).apply()
        return newId
    }

    private fun getOrCreateInstallId(): String {
        prefs.getString(installIdKey, null)?.let { return it }
        val newId = UUID.randomUUID().toString()
        prefs.edit().putString(installIdKey, newId).apply()
        return newId
    }

    private fun incrementSessionCount(): Int {
        val count = prefs.getInt(sessionCountKey, 0) + 1
        prefs.edit().putInt(sessionCountKey, count).apply()
        return count
    }

    private fun getFirstSessionTime(): Long {
        val existing = prefs.getLong(firstSessionKey, 0L)
        if (existing > 0) return existing
        val now = System.currentTimeMillis()
        prefs.edit().putLong(firstSessionKey, now).apply()
        return now
    }

    companion object {
        fun prefs(context: Context): SharedPreferences =
            context.applicationContext.getSharedPreferences("keverd_sdk_prefs", Context.MODE_PRIVATE)
    }
}
