package com.shilapi.xcertplay

import android.text.TextUtils
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HudCallPlateTest {
    private val plate = HudCallPlate(RuntimeEnvironment.getApplication(), windowHeight = 192)

    // About twelve characters fit a line of the small HUD window: a long name must not push the state out.
    @Test fun aLongNameTakesOneLineAndTheStateKeepsItsOwn() {
        plate.show(CallCardLines("Екатерина Смирнова-Покровская", "Входящий"))
        assertEquals(View.VISIBLE, plate.visibility)
        assertEquals("Екатерина Смирнова-Покровская", plate.name.text.toString())
        assertEquals(1, plate.name.maxLines)
        assertEquals(TextUtils.TruncateAt.END, plate.name.ellipsize)
        assertEquals("Входящий", plate.state.text.toString())
        assertEquals(1, plate.state.maxLines)
    }

    @Test fun withoutACallThePlateIsHidden() {
        plate.show(CallCardLines("Мама", "0:42"))
        plate.show(null)
        assertEquals(View.GONE, plate.visibility)
    }
}
