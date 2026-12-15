package com.shilapi.xcertplay.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HiddenApiExemptionsTest {
    @Test fun aSecondCallerResubmitsTheFirstCallersPrefixes() {
        val submitted = mutableListOf<List<String>>()
        val list = ExemptionList { submitted += it.toList(); true }

        assertTrue(list.add(arrayOf("Landroid/net/IConnectivityManager")))
        assertTrue(list.add(arrayOf("Landroid/bluetooth/BluetoothA2dpSink;->setPriority")))
        assertTrue(list.add(arrayOf("Landroid/net/IConnectivityManager")))

        // VMRuntime.setHiddenApiExemptions replaces the list: each call carries every prefix so far, once.
        assertEquals(listOf(
            listOf("Landroid/net/IConnectivityManager"),
            listOf("Landroid/net/IConnectivityManager", "Landroid/bluetooth/BluetoothA2dpSink;->setPriority"),
            listOf("Landroid/net/IConnectivityManager", "Landroid/bluetooth/BluetoothA2dpSink;->setPriority"),
        ), submitted)
    }

    @Test fun aRefusedCallLeavesTheListAsItWas() {
        var accept = true
        val list = ExemptionList { accept }
        list.add(arrayOf("Landroid/net/IConnectivityManager"))
        accept = false

        assertFalse(list.add(arrayOf("Landroid/bluetooth/BluetoothA2dpSink;->setPriority")))
        assertEquals(listOf("Landroid/net/IConnectivityManager"), list.granted())
    }

    @Test fun onlyAndroid9And10AreAsked() {
        var calls = 0
        val list = ExemptionList { calls += 1; true }
        val prefix = arrayOf("Landroid/bluetooth/BluetoothA2dpSink;->setPriority")

        assertFalse(HiddenApiExemptions.add(prefix, sdk = 27, to = list))
        assertFalse(HiddenApiExemptions.add(prefix, sdk = 30, to = list))
        assertEquals(0, calls)
        assertTrue(HiddenApiExemptions.add(prefix, sdk = 28, to = list))
        assertTrue(HiddenApiExemptions.add(prefix, sdk = 29, to = list))
        assertEquals(2, calls)
    }
}
