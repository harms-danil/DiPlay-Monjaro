package com.shilapi.xcertplay

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.network.CarHotspotSettings
import com.shilapi.xcertplay.network.CarHotspotStatus
import com.shilapi.xcertplay.network.CarHotspotTethering

/** What DiPlay offers where the car hotspot is off: its settings, and turning it on by itself from now on. */
internal object CarHotspotHelp {
    /** A way on from a hotspot reported off, as its button's label. */
    enum class Offer(val label: Int) {
        ENABLE(R.string.hotspot_auto_offer),
        ALLOW_ACCESS(R.string.settings_write_settings_allow),
        /** For firmware that reports a hotspot that is on as off (#604). */
        ALREADY_ON(R.string.hotspot_already_on_offer),
    }

    /** Null when DiPlay already turns the hotspot on by itself, or this Android lets no app do it. */
    fun offer(context: Context): Offer? = when {
        !CarHotspotTethering.appStartSupported() -> null
        !CarHotspotSettings.enabled(context) -> Offer.ENABLE
        !CarHotspotTethering.permitted(context) -> Offer.ALLOW_ACCESS
        else -> null
    }

    /** For a connection that stopped at the hotspot: with nothing left to turn on, Android's report may be wrong. */
    fun offerAfterFailure(context: Context): Offer? = offer(context)
        ?: Offer.ALREADY_ON.takeIf { CarHotspotSettings.reportedOff(context, CarHotspotStatus.isEnabled(context)) }

    /** The driver took the offer. False when Android's access is still to be allowed on its own screen. */
    fun accept(context: Context): Boolean {
        setAutomatic(context, true)
        return CarHotspotTethering.permitted(context)
    }

    /** Turned on, it replaces an earlier "the hotspot is on, whatever Android says": DiPlay may start it again. */
    fun setAutomatic(context: Context, enabled: Boolean) {
        CarHotspotSettings.setEnabled(context, enabled)
        if (enabled) CarHotspotSettings.setOffReportIgnored(context, false)
    }

    /** Whether a connection can start now: the hotspot is on, or DiPlay turns it on first. */
    fun ready(context: Context): Boolean = CarHotspotStatus.isEnabled(context) == true ||
        (CarHotspotTethering.appStartSupported() && offer(context) == null)

    /** Android's "Modify system settings" screen for DiPlay. False when the head unit has none. */
    fun openWriteAccess(activity: Activity): Boolean =
        open(activity, Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${activity.packageName}")))

    fun openHotspotSettings(activity: Activity): Boolean {
        val tether = Intent("com.android.settings.WIFI_TETHER_SETTINGS")
        // Without an app that answers the AOSP hotspot action, Wi-Fi settings are the nearest screen.
        if (activity.packageManager.resolveActivity(tether, 0) != null && open(activity, tether)) return true
        return open(activity, Intent(Settings.ACTION_WIRELESS_SETTINGS))
    }

    private fun open(activity: Activity, intent: Intent) = runCatching { activity.startActivity(intent) }.isSuccess
}
