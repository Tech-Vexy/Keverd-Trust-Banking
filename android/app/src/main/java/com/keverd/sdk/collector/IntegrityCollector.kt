package com.keverd.sdk.collector

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import com.keverd.sdk.util.EmulatorDetector
import java.io.File

internal class IntegrityCollector(
    private val context: Context,
) {
    suspend fun collect(): Map<String, Any?> = mapOf(
        "is_emulator" to EmulatorDetector.isEmulator(),
        "is_rooted" to isRooted(),
        "adb_enabled" to isAdbEnabled(),
        "developer_options_enabled" to isDeveloperOptionsEnabled(),
        "mock_location_enabled" to isMockLocationEnabled(),
        "debuggable" to isDebuggable(),
        "is_vpn_active" to isVpnActive(),
    )

    private fun isRooted(): Boolean {
        if (Build.TAGS?.contains("test-keys") == true) return true
        val paths = arrayOf(
            "/system/app/Superuser.apk",
            "/sbin/su",
            "/system/bin/su",
            "/system/xbin/su",
            "/data/local/xbin/su",
            "/data/local/bin/su",
            "/system/sd/xbin/su",
            "/system/bin/failsafe/su",
            "/data/local/su",
            "/su/bin/su",
        )
        if (paths.any { File(it).exists() }) return true
        return try {
            Runtime.getRuntime().exec(arrayOf("/system/xbin/which", "su"))
                .inputStream.bufferedReader().readLine()?.isNotBlank() == true
        } catch (_: Exception) {
            false
        }
    }

    private fun isAdbEnabled(): Boolean = try {
        Settings.Global.getInt(
            context.contentResolver,
            Settings.Global.ADB_ENABLED,
            0,
        ) == 1
    } catch (_: Exception) {
        false
    }

    private fun isDeveloperOptionsEnabled(): Boolean = try {
        Settings.Global.getInt(
            context.contentResolver,
            Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
            0,
        ) == 1
    } catch (_: Exception) {
        false
    }

    @Suppress("DEPRECATION")
    private fun isMockLocationEnabled(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val appOps = context.getSystemService(Context.APP_OPS_SERVICE)
                    as? android.app.AppOpsManager
                if (appOps != null) {
                    val mode = appOps.checkOpNoThrow(
                        android.app.AppOpsManager.OPSTR_MOCK_LOCATION,
                        android.os.Process.myUid(),
                        context.packageName,
                    )
                    return mode == android.app.AppOpsManager.MODE_ALLOWED
                }
            }
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ALLOW_MOCK_LOCATION,
            ) != "0"
        } catch (_: Exception) {
            false
        }
    }

    private fun isDebuggable(): Boolean =
        (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0

    private fun isVpnActive(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        return try {
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        } catch (_: Exception) {
            false
        }
    }
}
