package com.keverd.sdk.collector

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat

internal class NetworkCollector(
    private val context: Context,
) {
    suspend fun collect(): Map<String, Any?> {
        val telephonyManager = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

        val result = mutableMapOf<String, Any?>()
        if (telephonyManager != null) {
            try {
                result["carrier"] = safe { telephonyManager.networkOperatorName }
                result["sim_operator"] = safe { telephonyManager.simOperator }
                result["sim_operator_name"] = safe { telephonyManager.simOperatorName }
                result["sim_country_iso"] = safe { telephonyManager.simCountryIso }
                result["network_operator"] = safe { telephonyManager.networkOperator }
                result["network_operator_name"] = safe { telephonyManager.networkOperatorName }
                result["network_country_iso"] = safe { telephonyManager.networkCountryIso }
                result["network_type"] = networkType(telephonyManager)
                result["mcc"] = mccMnc(telephonyManager.networkOperator)?.first
                result["mnc"] = mccMnc(telephonyManager.networkOperator)?.second
            } catch (_: Exception) {
            }
        }
        if (connectivityManager != null) {
            result["connection_type"] = connectionType(connectivityManager)
            result["is_vpn_active"] = isVpnActive(connectivityManager)
            result["is_proxy_set"] = isProxySet()
        }
        return result
    }

    private fun <T> safe(block: () -> T): T? = try {
        block()
    } catch (_: SecurityException) {
        null
    } catch (_: Exception) {
        null
    }

    private fun networkType(telephonyManager: TelephonyManager): String {
        if (ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.READ_PHONE_STATE,
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return "unknown"
        }
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                telephonyManager.dataNetworkType.toString()
            } else {
                @Suppress("DEPRECATION")
                telephonyManager.networkType.toString()
            }
        } catch (_: Exception) {
            "unknown"
        }
    }

    private fun mccMnc(operator: String?): Pair<String, String>? {
        if (operator.isNullOrBlank() || operator.length < 5) return null
        return operator.substring(0, 3) to operator.substring(3)
    }

    private fun connectionType(cm: ConnectivityManager): String {
        return try {
            val network = cm.activeNetwork ?: return "none"
            val caps = cm.getNetworkCapabilities(network) ?: return "none"
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                else -> "other"
            }
        } catch (_: Exception) {
            "unknown"
        }
    }

    private fun isVpnActive(cm: ConnectivityManager): Boolean = try {
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    } catch (_: Exception) {
        false
    }

    private fun isProxySet(): Boolean = try {
        val host = System.getProperty("http.proxyHost")
        !host.isNullOrBlank()
    } catch (_: Exception) {
        false
    }
}
