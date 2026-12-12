package com.keverd.sdk.network

import com.keverd.sdk.Config
import okhttp3.Interceptor
import okhttp3.Response

internal class AuthInterceptor(
    private val apiKeyProvider: () -> String?,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val key = apiKeyProvider()?.trim().orEmpty()
        val request = chain.request().newBuilder()
            .header("X-API-Key", key)
            .header("x-keverd-key", key)
            .build()
        return chain.proceed(request)
    }
}

internal class SdkHeadersInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request().newBuilder()
            .header("X-SDK-Source", "android")
            .header("Content-Type", "application/json")
            .build()
        return chain.proceed(request)
    }
}

internal class DebugLoggingInterceptor(
    private val configProvider: () -> Config?,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val config = configProvider()
        val request = chain.request()
        if (config?.debug == true) {
            android.util.Log.d("KeverdSDK", "--> ${request.method} ${request.url}")
        }
        val response = chain.proceed(request)
        if (config?.debug == true) {
            android.util.Log.d("KeverdSDK", "<-- ${response.code} ${request.url}")
        }
        return response
    }
}
