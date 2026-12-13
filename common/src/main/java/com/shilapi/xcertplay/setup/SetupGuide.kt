package com.shilapi.xcertplay.setup

import android.content.Context

/** Which features the setup guide offers for each car, and how well each is proven. */
object SetupGuide {
    const val STEP_CAR = 0
    const val STEP_CONNECTION = 1
    const val STEP_IPHONE = 2
    const val STEP_FEATURES = 3
    const val STEP_DONE = 4
    const val STEP_COUNT = 5

    enum class Feature { AUTO_CONNECT, LOCATION, CLUSTER_MAP, GEELY_HUD_MAP }

    /** TESTED: confirmed on at least one car of this make. */
    enum class Status { TESTED }

    /**
     * [status] null: a plain setting with no badge. The dashboard and HUD maps left Experiments in 1.4.0, so the
     * guide no longer marks them "Experimental", and a car other than the owner's Geely is not called tested.
     */
    data class Entry(val feature: Feature, val status: Status?, val needsAdb: Boolean)

    /** Another car: the map goes to a card on the centre screen when there is no cluster display. */
    fun features(): List<Entry> = listOf(
        Entry(Feature.AUTO_CONNECT, Status.TESTED, needsAdb = false),
        Entry(Feature.LOCATION, Status.TESTED, needsAdb = false),
        Entry(Feature.CLUSTER_MAP, status = null, needsAdb = false),
    )

    /**
     * The dashboard and HUD maps need MConfig+ and the ECARX DIM SDK, so they are offered only where
     * [com.shilapi.xcertplay.GeelyClusterMap] can open them.
     */
    fun geelyFeatures(clusterMapAvailable: Boolean): List<Entry> = buildList {
        add(Entry(Feature.AUTO_CONNECT, Status.TESTED, needsAdb = false))
        add(Entry(Feature.LOCATION, Status.TESTED, needsAdb = false))
        if (clusterMapAvailable) {
            add(Entry(Feature.CLUSTER_MAP, status = null, needsAdb = false))
            add(Entry(Feature.GEELY_HUD_MAP, status = null, needsAdb = false))
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences("diplay", Context.MODE_PRIVATE)

    fun seen(context: Context): Boolean = prefs(context).getBoolean("setup_guide_seen", false)

    fun markSeen(context: Context) {
        prefs(context).edit().putBoolean("setup_guide_seen", true).apply()
    }

    /** Only a first launch opens the guide by itself; anyone with a saved iPhone has already set up. */
    fun shouldOpenOnLaunch(seen: Boolean, phoneChosen: Boolean): Boolean = !seen && !phoneChosen
}
