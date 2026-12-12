package com.keverd.sdk.internal

import com.keverd.sdk.Config
import com.keverd.sdk.KeverdError

internal object ConsentGuard {
    fun requireConsent(config: Config, hasConsent: Boolean) {
        if (config.consentRequired && !hasConsent) {
            throw KeverdError.consentRequired()
        }
    }
}
