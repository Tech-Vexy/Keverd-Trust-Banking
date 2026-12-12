package com.keverd.sdk.internal

import android.util.Log
import com.keverd.sdk.Config

internal object SdkLogger {
    private const val TAG = "KeverdSDK"

    fun d(config: Config?, message: String) {
        if (config?.debug == true) {
            Log.d(TAG, message)
        }
    }

    fun w(config: Config?, message: String, throwable: Throwable? = null) {
        if (config?.debug == true) {
            if (throwable != null) Log.w(TAG, message, throwable) else Log.w(TAG, message)
        }
    }

    fun e(config: Config?, message: String, throwable: Throwable? = null) {
        if (config?.debug == true) {
            if (throwable != null) Log.e(TAG, message, throwable) else Log.e(TAG, message)
        }
    }
}
