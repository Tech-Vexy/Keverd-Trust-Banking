package com.keverd.sdk.api

import com.keverd.sdk.api.dto.FingerprintResponseDto
import okhttp3.RequestBody
import retrofit2.http.Body
import retrofit2.http.POST

internal interface KeverdApiService {
    @POST("/v2/fingerprint")
    suspend fun fingerprint(@Body request: RequestBody): FingerprintResponseDto

    @POST("/fingerprint/verify/login")
    suspend fun verifyLogin(@Body request: RequestBody): FingerprintResponseDto
}
