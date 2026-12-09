package com.keverd.trustbanking

import android.app.Application
import com.keverd.sdk.Config
import com.keverd.sdk.Keverd

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Keverd.init(
            this,
            Config(
                apiKey = BuildConfig.KEVERD_PUBLIC_KEY, // public key only (kv_pk_...)
                consentRequired = true,                 // we ask for consent on the sign-in screen
                debug = BuildConfig.DEBUG,
            ),
        )
    }
}
