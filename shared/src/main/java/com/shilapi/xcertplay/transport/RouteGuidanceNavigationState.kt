package com.shilapi.xcertplay.transport

import com.shilapi.xcertplay.hud.BydHudRouteState

/**
 * Whether the iPhone reports navigation as active, from RouteGuidanceUpdate (0x5201) parameters
 * that the maneuver decoder does not use: RouteGuidanceState (0x01) and the navigation source name
 * (0x13). Each update carries only some parameters, so the last known value of each is kept.
 */
internal class RouteGuidanceNavigationState {
    /** Last RouteGuidanceState (0x01), null until one came. */
    var state: Int? = null
        private set

    /** Last navigation source name (0x13), null until one came. */
    var source: String? = null
        private set

    val active: Boolean
        get() = when {
            source == "" -> false
            state in ACTIVE_STATES -> true
            state != null -> false
            else -> source != null
        }

    /** The iPhone said outright that there is no route: an inactive state, else an empty source. */
    val ended: Boolean
        get() = state?.let { it !in ACTIVE_STATES } ?: (source == "")

    fun accept(messageId: Int, payload: ByteArray) {
        if (messageId != BydHudRouteState.ROUTE_GUIDANCE_UPDATE || !validTlvs(payload)) return
        var offset = 0
        while (offset < payload.size) {
            val length = u16(payload, offset)
            val id = u16(payload, offset + 2)
            val value = offset + 4
            val valueLength = length - 4
            when {
                id == 0x01 && valueLength >= 1 -> state = payload[value].toInt() and 0xff
                id == 0x13 -> source = utf8(payload, value, valueLength)
            }
            offset += length
        }
    }

    fun clear() {
        state = null
        source = null
    }

    private fun validTlvs(data: ByteArray): Boolean {
        var offset = 0
        while (offset < data.size) {
            if (offset + 4 > data.size) return false
            val length = u16(data, offset)
            if (length < 4 || length > data.size - offset) return false
            offset += length
        }
        return true
    }

    private fun u16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xff) shl 8) or (data[offset + 1].toInt() and 0xff)

    private fun utf8(data: ByteArray, offset: Int, length: Int): String {
        var end = offset
        while (end < offset + length && data[end] != 0.toByte()) end++
        return String(data, offset, end - offset, Charsets.UTF_8).trim()
    }

    private companion object {
        /** RouteSet, Loading, Locating, Rerouting, ProceedToRoute; 0 NoRouteSet and 2 Arrived end it. */
        val ACTIVE_STATES = setOf(1, 3, 4, 5, 6)
    }
}
