package com.shilapi.xcertplay.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlbumCoverColorTest {
    @Test fun majorityColoredRegionWinsOverMinorAccentAndGreyBorder() {
        val pixels = IntArray(576) { when {
            it < 300 -> 0xffdd2222.toInt()
            it < 400 -> 0xff2222dd.toInt()
            else -> 0xff777777.toInt()
        } }
        assertEquals(0xffdd2222.toInt(), AlbumCoverColor.dominantRgb(pixels))
    }
    @Test fun transparentBlackWhiteAndGreysHaveNoValidHue() {
        assertNull(AlbumCoverColor.dominantRgb(intArrayOf(0xff000000.toInt(),
            0xffffffff.toInt(), 0xff777777.toInt(), 0x00ff0000)))
        assertNull(AlbumCoverColor.dominantRgb(intArrayOf()))
    }
}
