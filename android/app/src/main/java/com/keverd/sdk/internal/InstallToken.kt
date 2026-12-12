package com.keverd.sdk.internal

import android.content.Context
import java.util.UUID

/**
 * Stable per-install token sent inside fingerprint payloads as `install_token`,
 * matching the identifier persisted by @keverdjs/agent.
 */
internal object InstallToken {
    private const val PREFS_NAME = "keverd_sdk_prefs"
    private const val KEY = "keverd_install_token"

    @Synchronized
    fun get(context: Context): String {
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString(KEY, null)?.let { return it }
        val token = UUID.randomUUID().toString()
        prefs.edit().putString(KEY, token).apply()
        return token
    }
}
