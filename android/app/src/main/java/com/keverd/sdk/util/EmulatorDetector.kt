package com.keverd.sdk.util

import android.os.Build

/**
 * Heuristics for QEMU / AVD / Genymotion emulators.
 * Modern Google AVD images use ranchu + sdk_gphone* and no longer match legacy "generic" fingerprints.
 */
internal object EmulatorDetector {

    data class BuildProps(
        val fingerprint: String,
        val model: String,
        val manufacturer: String,
        val brand: String,
        val device: String,
        val hardware: String,
        val product: String,
    ) {
        companion object {
            fun fromBuild(): BuildProps = BuildProps(
                fingerprint = Build.FINGERPRINT.orEmpty(),
                model = Build.MODEL.orEmpty(),
                manufacturer = Build.MANUFACTURER.orEmpty(),
                brand = Build.BRAND.orEmpty(),
                device = Build.DEVICE.orEmpty(),
                hardware = Build.HARDWARE.orEmpty(),
                product = Build.PRODUCT.orEmpty(),
            )
        }
    }

    fun isEmulator(props: BuildProps = BuildProps.fromBuild()): Boolean {
        val fp = props.fingerprint.lowercase()
        val model = props.model.lowercase()
        val manufacturer = props.manufacturer.lowercase()
        val brand = props.brand.lowercase()
        val device = props.device.lowercase()
        val hardware = props.hardware.lowercase()
        val product = props.product.lowercase()

        if (fp.startsWith("generic") || fp.startsWith("unknown")) return true
        if (fp.contains("emulator") || fp.contains("emu64") || fp.contains("sdk_gphone")) return true
        if (fp.contains("google/sdk") || fp.contains("generic_x86") || fp.contains("generic_arm")) return true

        if (model.contains("google_sdk") || model.contains("droid4x") || model.contains("emulator")) return true
        if (model.contains("android sdk built for") || model.contains("sdk_gphone")) return true

        if (manufacturer.contains("genymotion") || manufacturer.contains("netease")) return true

        if (hardware == "goldfish" || hardware == "ranchu" || hardware.contains("vbox")) return true

        if (product.contains("google_sdk") || product.contains("sdk_gphone") || product == "sdk") return true
        if (product.contains("sdk") && product.contains("google")) return true

        if (device.contains("generic") || device.startsWith("emu")) return true
        if (brand.startsWith("generic") && device.startsWith("generic")) return true

        return false
    }
}
