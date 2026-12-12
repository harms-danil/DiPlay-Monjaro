package com.shilapi.xcertplay.setup

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import com.shilapi.xcertplay.CarHotspotSetup
import com.shilapi.xcertplay.EcarxDim
import com.shilapi.xcertplay.EcarxWheelSpeed
import com.shilapi.xcertplay.network.GeelyHeadUnit

/**
 * Whether the setup guide talks to a Geely / ECARX head unit.
 *
 * [GeelyHeadUnit] only knows the FX11 build names. The Monjaro KX11 reports itself as `QUALCOMM KX11`
 * (`qti/kx11_high`), so the guide also trusts the ECARX car and DIM SDKs that the Geely features use.
 */
object GeelyEcarxHeadUnit {
    /** `adb shell setprop debug.diplay.head_unit geely` previews the Geely guide on an emulator. */
    private const val PREVIEW_PROPERTY = "debug.diplay.head_unit"
    private val BUILD_NAMES = listOf("geely", "lynk", "ecarx", "kx11")

    fun detect(
        bydFirmware: Boolean,
        buildIds: List<String>,
        geelyBuild: Boolean,
        ecarxCarSdk: Boolean,
        ecarxDimSdk: Boolean,
        preview: Boolean,
    ): Boolean {
        if (preview) return true
        if (bydFirmware) return false
        val namedGeely = buildIds.any { id -> BUILD_NAMES.any { id.lowercase().contains(it) } }
        return geelyBuild || namedGeely || ecarxCarSdk || ecarxDimSdk
    }

    fun detected(context: Context): Boolean = detect(
        bydFirmware = runCatching { CarHotspotSetup.isBydHeadUnit(context) }.getOrDefault(false),
        buildIds = runCatching { listOf(Build.PRODUCT, Build.DEVICE, Build.MODEL, Build.BOARD) }
            .getOrDefault(emptyList()).filterNotNull(),
        geelyBuild = GeelyHeadUnit.detected,
        ecarxCarSdk = EcarxWheelSpeed.present(),
        ecarxDimSdk = EcarxDim.present(),
        preview = previewRequested(context),
    )

    /** Only a debuggable build honours the preview property. */
    private fun previewRequested(context: Context): Boolean {
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return false
        return runCatching {
            val cls = Class.forName("android.os.SystemProperties")
            cls.getMethod("get", String::class.java, String::class.java)
                .invoke(null, PREVIEW_PROPERTY, "")?.toString()
        }.getOrNull()?.trim().equals("geely", ignoreCase = true)
    }
}
