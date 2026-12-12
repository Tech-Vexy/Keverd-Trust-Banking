package com.keverd.sdk.network

import android.util.Base64
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.keverd.sdk.Config
import com.keverd.sdk.api.dto.EnvelopePayload
import com.keverd.sdk.api.dto.EphemeralPublicJwk
import com.keverd.sdk.api.dto.SignalsRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypts fingerprint request payloads using the ECDH-P256-AES256GCM envelope
 * required by Keverd's /v2/fingerprint endpoint.
 *
 * Wire format (mirrors @keverdjs/agent):
 *  1. GET {endpoint}/v2/crypto/public-key -> { enabled, jwk: { kty, crv, x, y, kid? } }
 *  2. Ephemeral ECDH P-256 keypair; shared secret = ECDH(ephemeral priv, server pub)
 *  3. AES-256-GCM key = HKDF-SHA256(ikm=shared, salt=zeroes(32), info="keverd.fp.v1", L=32)
 *  4. ct = AES-256-GCM(key, iv=12 random bytes, plaintext=UTF-8 JSON)
 *  5. Body = {"v":1,"alg":"ECDH-P256-AES256GCM","kid","epk":{"kty":"EC","crv":"P-256","x","y"},"iv","ct"}
 *     with x/y/iv/ct base64url (unpadded). x/y are 32-byte big-endian coordinates.
 *
 * When the server reports encryption disabled (or has no usable key), the
 * plaintext SignalsRequest JSON is sent unchanged (legacy behavior).
 */
internal class PayloadCrypto(
    private var config: Config,
    private val installToken: String,
    private val gson: Gson = Gson(),
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val secureRandom = SecureRandom()

    @Volatile
    private var cachedBase: String? = null

    @Volatile
    private var cachedKey: ServerKey? = null

    private data class ServerKey(
        val enabled: Boolean,
        val kid: String,
        val publicKey: ECPublicKey?,
    )

    fun updateConfig(config: Config) {
        this.config = config
    }

    /** Serializes [request] (with install_token) and returns the request body to POST. */
    suspend fun seal(request: SignalsRequest): okhttp3.RequestBody = withContext(Dispatchers.IO) {
        val payload = request.copy(installToken = installToken)
        val plaintext = gson.toJson(payload).toByteArray(Charsets.UTF_8)
        val serverKey = fetchServerKey()
        if (serverKey?.enabled != true || serverKey.publicKey == null) {
            return@withContext plaintext.toRequestBody(JSON_MEDIA_TYPE)
        }
        val envelope = encrypt(plaintext, serverKey)
        gson.toJson(envelope).toRequestBody(JSON_MEDIA_TYPE)
    }

    private suspend fun fetchServerKey(): ServerKey? {
        val base = config.normalizedEndpoint()
        cachedKey?.let { if (cachedBase == base) return it }
        val key = try {
            retrieveServerKey(base)
        } catch (_: Exception) {
            null
        }
        cachedBase = base
        cachedKey = key
        return key
    }

    private fun retrieveServerKey(base: String): ServerKey {
        val apiKey = config.apiKey.trim()
        val url = "$base/v2/crypto/public-key"
        val httpRequest = Request.Builder()
            .url(url)
            .get()
            .header("X-API-Key", apiKey)
            .header("x-keverd-key", apiKey)
            .header("X-SDK-Source", "android")
            .build()
        client.newCall(httpRequest).execute().use { response ->
            if (!response.isSuccessful) {
                return ServerKey(enabled = false, kid = "default", publicKey = null)
            }
            val body = response.body?.string().orEmpty()
            val json = JsonParser.parseString(body).asJsonObject
            val enabled = json.get("enabled")?.asBoolean == true
            val jwk = json.getAsJsonObject("jwk")
            if (!enabled || jwk == null || jwk.get("crv")?.asString != "P-256") {
                return ServerKey(enabled = false, kid = "default", publicKey = null)
            }
            val x = jwk.get("x")?.asString
            val y = jwk.get("y")?.asString
            val kid = jwk.get("kid")?.takeIf { it.isJsonPrimitive }?.asString
                ?.takeIf { it.isNotBlank() } ?: "default"
            val publicKey = if (x != null && y != null) {
                ecPublicKeyFromJwk(x, y)
            } else {
                null
            }
            return ServerKey(enabled = publicKey != null, kid = kid, publicKey = publicKey)
        }
    }

    private fun encrypt(plaintext: ByteArray, serverKey: ServerKey): EnvelopePayload {
        val keyPairGenerator = KeyPairGenerator.getInstance("EC")
        keyPairGenerator.initialize(ECGenParameterSpec("secp256r1"))
        val keyPair = keyPairGenerator.generateKeyPair()

        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(keyPair.private)
        agreement.doPhase(serverKey.publicKey, true)
        val sharedSecret = agreement.generateSecret()

        val aesKeyBytes = hkdfSha256(
            ikm = sharedSecret,
            salt = ByteArray(32),
            info = HKDF_INFO,
            length = AES_KEY_BITS / 8,
        )
        val aesKey = SecretKeySpec(aesKeyBytes, "AES")

        val iv = ByteArray(GCM_IV_BYTES).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, aesKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plaintext)

        val (epkX, epkY) = uncompressedPointCoordinates(keyPair.public.encoded)

        return EnvelopePayload(
            kid = serverKey.kid,
            epk = EphemeralPublicJwk(x = base64Url(epkX), y = base64Url(epkY)),
            iv = base64Url(iv),
            ct = base64Url(ciphertext),
        )
    }

    private fun ecPublicKeyFromJwk(xB64: String, yB64: String): ECPublicKey? {
        return try {
            val x = BigInteger(1, base64UrlDecode(xB64))
            val y = BigInteger(1, base64UrlDecode(yB64))
            val params = AlgorithmParameters.getInstance("EC")
            params.init(ECGenParameterSpec("secp256r1"))
            val ecSpec = params.getParameterSpec(ECParameterSpec::class.java)
            KeyFactory.getInstance("EC")
                .generatePublic(ECPublicKeySpec(ECPoint(x, y), ecSpec)) as ECPublicKey
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Extracts the uncompressed EC point (0x04 || X || Y) from an X.509/DER
     * encoded P-256 public key. The point is the trailing 65 bytes.
     */
    private fun uncompressedPointCoordinates(derEncoded: ByteArray): Pair<ByteArray, ByteArray> {
        val pointLen = 1 + 2 * COORD_BYTES
        require(derEncoded.size >= pointLen) { "Unexpected EC public key encoding" }
        val offset = derEncoded.size - pointLen
        require(derEncoded[offset] == 0x04.toByte()) { "Expected uncompressed EC point" }
        return derEncoded.copyOfRange(offset + 1, offset + 1 + COORD_BYTES) to
            derEncoded.copyOfRange(offset + 1 + COORD_BYTES, offset + pointLen)
    }

    private fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val prk = hmacSha256(salt, ikm)
        val out = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            val take = minOf(t.size, length - offset)
            System.arraycopy(t, 0, out, offset, take)
            offset += take
            counter++
        }
        return out
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun base64Url(data: ByteArray): String =
        Base64.encodeToString(data, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun base64UrlDecode(data: String): ByteArray {
        val padded = data + "=".repeat((4 - data.length % 4) % 4)
        return Base64.decode(padded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val HKDF_INFO = "keverd.fp.v1".toByteArray(Charsets.UTF_8)
        const val COORD_BYTES = 32
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
        const val AES_KEY_BITS = 256
    }
}
