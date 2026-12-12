package com.keverd.sdk.collector

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.keverd.sdk.util.HashUtil

internal class MobileCollector(
    private val context: Context,
) {
    suspend fun collect(): Map<String, Any?> {
        val telephonyManager = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val simHash = telephonyManager?.let { simSerialHash(it) } ?: ""
        return mapOf(
            "sim_serial_hash" to simHash,
            "phone_type" to telephonyManager?.let { safe { it.phoneType.toString() } },
            "sim_count" to telephonyManager?.let { safe { it.phoneCount } },
        )
    }

    @SuppressLint("MissingPermission", "HardwareIds")
    private fun simSerialHash(telephonyManager: TelephonyManager): String {
        if (ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.READ_PHONE_STATE,
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return ""
        }
        return try {
            HashUtil.sha256(telephonyManager.simSerialNumber ?: "")
        } catch (_: Exception) {
            ""
        }
    }

    private fun <T> safe(block: () -> T): T? = try {
        block()
    } catch (_: Exception) {
        null
    }
}
