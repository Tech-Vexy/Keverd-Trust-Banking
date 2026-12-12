package com.keverd.sdk.network

import com.keverd.sdk.Config
import com.keverd.sdk.api.KeverdApiService
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

internal object KeverdHttpClientFactory {
    fun createApi(
        config: Config,
        apiKeyProvider: () -> String?,
    ): KeverdApiService {
        val client = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(SdkHeadersInterceptor())
            .addInterceptor(AuthInterceptor(apiKeyProvider))
            .addInterceptor(DebugLoggingInterceptor { config })
            .build()

        val retrofit = Retrofit.Builder()
            .baseUrl(config.normalizedEndpoint() + "/")
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()

        return retrofit.create(KeverdApiService::class.java)
    }
}
