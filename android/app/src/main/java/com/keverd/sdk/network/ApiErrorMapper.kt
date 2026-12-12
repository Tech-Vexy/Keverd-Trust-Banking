package com.keverd.sdk.network

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.keverd.sdk.KeverdError
import retrofit2.HttpException
import java.io.IOException
import java.net.SocketTimeoutException

internal object ApiErrorMapper {
    fun fromThrowable(throwable: Throwable): KeverdError = when (throwable) {
        is KeverdError -> throwable
        is HttpException -> fromHttp(throwable)
        is SocketTimeoutException -> KeverdError(
            KeverdError.Code.NETWORK_ERROR,
            "Request timed out",
            cause = throwable,
        )
        is IOException -> KeverdError(
            KeverdError.Code.NETWORK_ERROR,
            throwable.message ?: "Network error",
            cause = throwable,
        )
        else -> KeverdError(
            KeverdError.Code.UNKNOWN,
            throwable.message ?: "Unknown error",
            cause = throwable,
        )
    }

    private fun fromHttp(exception: HttpException): KeverdError {
        val code = exception.code()
        val body = exception.response()?.errorBody()?.string()
        val detail = parseDetail(body)
        return when (code) {
            401 -> KeverdError(
                KeverdError.Code.UNAUTHORIZED,
                detail ?: "Invalid or missing API key",
                statusCode = code,
                cause = exception,
            )
            400 -> KeverdError(
                KeverdError.Code.INVALID_REQUEST,
                detail ?: "Invalid request",
                statusCode = code,
                cause = exception,
            )
            in 500..599 -> KeverdError(
                KeverdError.Code.SERVER_ERROR,
                detail ?: "Server error",
                statusCode = code,
                cause = exception,
            )
            else -> KeverdError(
                KeverdError.Code.UNKNOWN,
                detail ?: "HTTP $code",
                statusCode = code,
                cause = exception,
            )
        }
    }

    private fun parseDetail(body: String?): String? {
        if (body.isNullOrBlank()) return null
        return try {
            val json: JsonElement = JsonParser.parseString(body)
            when {
                json.isJsonObject -> {
                    val obj: JsonObject = json.asJsonObject
                    when {
                        obj.has("detail") && obj.get("detail").isJsonPrimitive ->
                            obj.get("detail").asString
                        obj.has("detail") && obj.get("detail").isJsonArray ->
                            obj.get("detail").asJsonArray.joinToString("; ") { it.toString() }
                        else -> body.take(500)
                    }
                }
                else -> body.take(500)
            }
        } catch (_: Exception) {
            body.take(500)
        }
    }
}
