package com.keverd.sdk.collector

import android.content.Context
import android.os.Build
import android.provider.Settings
import com.keverd.sdk.util.GlesInfo
import com.keverd.sdk.util.HashUtil
import kotlin.math.max

internal class HardwareCollector(
    private val context: Context,
) {
    suspend fun collect(): Map<String, Any?> {
        val metrics = context.resources.displayMetrics
        val gles = GlesInfo.query()
        return mapOf(
            "cores" to max(Runtime.getRuntime().availableProcessors(), 1),
            "screen_width" to metrics.widthPixels,
            "screen_height" to metrics.heightPixels,
            "screen_density" to metrics.density,
            "manufacturer" to Build.MANUFACTURER,
            "model" to Build.MODEL,
            "brand" to Build.BRAND,
            "device" to Build.DEVICE,
            "product" to Build.PRODUCT,
            "hardware" to Build.HARDWARE,
            "board" to Build.BOARD,
            "bootloader" to Build.BOOTLOADER,
            "supported_abis" to Build.SUPPORTED_ABIS.joinToString(","),
            "security_patch" to if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Build.VERSION.SECURITY_PATCH
            } else {
                null
            },
            "gles_renderer" to gles.renderer,
            "gles_vendor" to gles.vendor,
            "gles_version" to gles.version,
            "device_id_hash" to HashUtil.sha256(getAndroidId()),
            "build_fingerprint_hash" to HashUtil.sha256(Build.FINGERPRINT),
        )
    }

    private fun getAndroidId(): String =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: ""
}

internal class SoftwareCollector(
    private val context: Context,
) {
    suspend fun collect(): Map<String, Any?> {
        val locale = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            context.resources.configuration.locales[0]
        } else {
            @Suppress("DEPRECATION")
            context.resources.configuration.locale
        }
        val bootCount = try {
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT)
        } catch (_: Exception) {
            null
        }
        return mapOf(
            "os" to "Android",
            "platform" to "Android",
            "version" to Build.VERSION.RELEASE,
            "sdk_int" to Build.VERSION.SDK_INT,
            "locale" to locale.toString(),
            "timezone" to java.util.TimeZone.getDefault().id,
            "build_type" to Build.TYPE,
            "build_tags" to Build.TAGS,
            "incremental" to Build.VERSION.INCREMENTAL,
            "system_uptime_ms" to android.os.SystemClock.elapsedRealtime(),
            "boot_count" to bootCount,
        )
    }
}
