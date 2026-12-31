package com.shilapi.xcertplay

import android.content.Context
import org.robolectric.android.util.concurrent.InlineExecutorService

/** A head unit that hands out no picture of the windshield. */
internal class FakeHudSource(override val refused: Boolean = false) : GeelyHudCamera.Source {
    var taken = 0
    var closed = 0
    override val problem = "none"
    override fun take(): ByteArray? = null.also { taken++ }
    override fun close() { closed++ }
}

/** For the HUD window in Settings: the real camera has a thread, which would answer in the middle of a later test. */
internal fun fakeHudCamera(context: Context, show: (HudShot?) -> Unit, source: FakeHudSource = FakeHudSource()) =
    GeelyHudCamera(context, source, worker = InlineExecutorService(), show = show)
