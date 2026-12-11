package com.keverd.trustbanking

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONException
import org.json.JSONObject

data class Row(
    val createdAt: String,
    val deviceId: String,
    val ip: String,
    val status: String,
    val action: String,
    val kind: String,
)

data class Check(
    val status: String,
    val deviceId: String,
    val ip: String,
    val action: String,
    val reasons: List<String>,
    val stepUp: Boolean,
    val trusted: Boolean,
    val challengeId: String?,
    val riskScore: Int?,
    val trustScore: Int?,
    val country: String?,
    val keverdTimesSeen: Int,
    val firstSeen: String,
    val lastSeen: String,
    val logins: Int,
    val history: List<Row>,
)

data class DemoPayment(
    val ok: Boolean,
    val reference: String,
    val recipient: String,
    val amountCents: Int,
    val balanceCents: Long,
    val deviceId: String,
    val createdAt: String,
)

data class DemoTransaction(
    val reference: String,
    val recipient: String,
    val amountCents: Int,
    val createdAt: String,
)

data class DemoAccount(
    val accountNumber: String,
    val currency: String,
    val balanceCents: Long,
    val openedAt: String,
    val transactions: List<DemoTransaction>,
)

object Api {
    private val http = OkHttpClient()
    private val json = "application/json".toMediaType()

    private fun backendUrl(path: String) = "${BuildConfig.API_BASE_URL.trimEnd('/')}$path"
    private fun supabaseUrl(path: String) = "${BuildConfig.SUPABASE_URL.trimEnd('/')}/auth/v1/$path"

    private fun call(req: Request): JSONObject = http.newCall(req).execute().use { r ->
        val raw = r.body?.string().orEmpty()
        val body = try {
            JSONObject(raw.ifBlank { "{}" })
        } catch (e: JSONException) {
            if (r.isSuccessful) throw IllegalStateException("The server returned an invalid response.")
            JSONObject().put("message", raw.take(300))
        }
        if (!r.isSuccessful) {
            val nestedError = body.optJSONObject("error")
            val detail = sequenceOf(
                body.optString("error_description"),
                body.optString("msg"),
                body.optString("message"),
                if (nestedError == null) body.optString("error") else "",
                nestedError?.optString("message").orEmpty(),
                nestedError?.optString("error_description").orEmpty(),
                nestedError?.optString("msg").orEmpty(),
            ).firstOrNull { it.isNotBlank() } ?: "Request failed"
            val code = sequenceOf(
                body.optString("code"),
                body.optString("error_code"),
                nestedError?.optString("code").orEmpty(),
            ).firstOrNull { it.isNotBlank() }.orEmpty()
            throw IllegalStateException(
                listOf("HTTP ${r.code}", code, detail).filter { it.isNotBlank() }.joinToString(" · "),
            )
        }
        body
    }

    private fun JSONObject.optionalInt(name: String): Int? =
        if (has(name) && !isNull(name)) optInt(name) else null

    private fun parseCheck(r: JSONObject): Check {
        val rawReasons = r.optJSONArray("reasons")
        val rawHistory = r.optJSONArray("history")
        return Check(
            status = r.optString("status", "unknown"),
            deviceId = r.optString("device_id"),
            ip = r.optString("ip"),
            action = r.optString("action"),
            reasons = (0 until (rawReasons?.length() ?: 0)).mapNotNull { index ->
                rawReasons?.optString(index)?.takeIf { it.isNotBlank() }
            },
            stepUp = r.optBoolean("step_up", false),
            trusted = r.optBoolean("trusted", false),
            challengeId = r.optString("challenge_id").ifBlank { null },
            riskScore = r.optionalInt("risk_score"),
            trustScore = r.optionalInt("trust_score"),
            country = r.optString("country").ifBlank { null },
            keverdTimesSeen = r.optInt("keverd_times_seen", 0),
            firstSeen = r.optString("first_seen"),
            lastSeen = r.optString("last_seen"),
            logins = r.optInt("logins", 0),
            history = (0 until (rawHistory?.length() ?: 0)).map { index ->
                val row = rawHistory?.optJSONObject(index)
                Row(
                    createdAt = row?.optString("created_at").orEmpty(),
                    deviceId = row?.optString("device_id").orEmpty(),
                    ip = row?.optString("ip").orEmpty(),
                    status = row?.optString("status").orEmpty(),
                    action = row?.optString("action").orEmpty(),
                    kind = row?.optString("kind").orEmpty(),
                )
            },
        )
    }

    /** Supabase Auth (email + password). Returns the access token (JWT). */
    suspend fun auth(signUp: Boolean, email: String, password: String): String = withContext(Dispatchers.IO) {
        val path = if (signUp) "signup" else "token?grant_type=password"
        val body = JSONObject().put("email", email).put("password", password).toString().toRequestBody(json)
        val res = call(
            Request.Builder().url(supabaseUrl(path))
                .header("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY).post(body).build(),
        )
        res.optString("access_token").ifBlank {
            throw IllegalStateException("Check your email to confirm your account, then sign in.")
        }
    }

    /** Sends a fresh Keverd event to the backend for a login or non-authorizing recheck. */
    suspend fun deviceCheck(token: String, eventId: String, kind: String = "login"): Check =
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("eventId", eventId).put("kind", kind).toString().toRequestBody(json)
            parseCheck(
                call(
                    Request.Builder().url(backendUrl("/api/device-check"))
                        .header("Authorization", "Bearer $token").post(body).build(),
                ),
            )
        }

    /** Starts a separate Supabase email-OTP authentication flow for step-up verification. */
    suspend fun sendEmailOtp(email: String): Unit = withContext(Dispatchers.IO) {
        val body = JSONObject().put("email", email).put("create_user", false).toString().toRequestBody(json)
        call(
            Request.Builder().url(supabaseUrl("otp"))
                .header("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY).post(body).build(),
        )
        Unit
    }

    /** Verifies the emailed code and returns the new, OTP-authenticated access token. */
    suspend fun verifyEmailOtp(email: String, code: String): String = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("type", "email")
            .put("email", email)
            .put("token", code)
            .toString()
            .toRequestBody(json)
        val res = call(
            Request.Builder().url(supabaseUrl("verify"))
                .header("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY).post(body).build(),
        )
        res.optString("access_token").ifBlank {
            throw IllegalStateException("Supabase did not return a new access token.")
        }
    }

    /** Confirms the challenge with the new OTP JWT; the backend owns the trusted transition. */
    suspend fun confirmDevice(challengeId: String, newJwt: String): Check = withContext(Dispatchers.IO) {
        val body = JSONObject().put("challengeId", challengeId).toString().toRequestBody(json)
        parseCheck(
            call(
                Request.Builder().url(backendUrl("/api/device-check/confirm"))
                    .header("Authorization", "Bearer $newJwt").post(body).build(),
            ),
        )
    }

    /** Uses a fresh Keverd event and the current JWT to authorize a simulated payment. */
    suspend fun demoPayment(token: String, eventId: String, amountCents: Int, recipient: String): DemoPayment =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("eventId", eventId)
                .put("amountCents", amountCents)
                .put("recipient", recipient)
                .toString()
                .toRequestBody(json)
            val r = call(
                Request.Builder().url(backendUrl("/api/demo-payment"))
                    .header("Authorization", "Bearer $token").post(body).build(),
            )
            DemoPayment(
                ok = r.optBoolean("ok", false),
                reference = r.optString("reference"),
                recipient = r.optString("recipient"),
                amountCents = r.optInt("amount_cents", 0),
                balanceCents = r.optLong("balance_cents", 0),
                deviceId = r.optString("device_id"),
                createdAt = r.optString("created_at"),
            )
        }

    suspend fun demoAccount(token: String): DemoAccount = withContext(Dispatchers.IO) {
        val r = http.newCall(
            Request.Builder().url(backendUrl("/api/account")).header("Authorization", "Bearer $token").get().build(),
        ).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            val body = try { JSONObject(raw.ifBlank { "{}" }) } catch (_: JSONException) { JSONObject() }
            if (!response.isSuccessful) {
                val detail = body.optString("error").ifBlank { "Account request failed (HTTP ${response.code})" }
                throw IllegalStateException(detail)
            }
            body
        }
        val history = r.optJSONArray("transactions")
        DemoAccount(
            accountNumber = r.optString("account_number"),
            currency = r.optString("currency", "USD"),
            balanceCents = r.optLong("balance_cents", 0),
            openedAt = r.optString("opened_at"),
            transactions = (0 until (history?.length() ?: 0)).mapNotNull { index ->
                history?.optJSONObject(index)?.let { row ->
                    DemoTransaction(
                        reference = row.optString("reference"),
                        recipient = row.optString("recipient"),
                        amountCents = row.optInt("amount_cents", 0),
                        createdAt = row.optString("created_at"),
                    )
                }
            },
        )
    }

    /** Best-effort server logout. Local session state must be cleared independently by the caller. */
    suspend fun logout(token: String): Unit = withContext(Dispatchers.IO) {
        call(
            Request.Builder().url(supabaseUrl("logout"))
                .header("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
                .header("Authorization", "Bearer $token")
                .post("".toRequestBody(json))
                .build(),
        )
        Unit
    }
}
