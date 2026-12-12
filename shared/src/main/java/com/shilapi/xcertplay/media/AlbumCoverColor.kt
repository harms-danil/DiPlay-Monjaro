package com.shilapi.xcertplay.media

/** The dominant colour of an album cover, for the cluster music card. */
object AlbumCoverColor {
    /** Ignores transparent pixels, near-black/white and grey covers without a usable hue. */
    fun dominantRgb(pixels: IntArray): Int? {
        val weight = DoubleArray(24)
        val red = DoubleArray(24); val green = DoubleArray(24); val blue = DoubleArray(24)
        for (argb in pixels) {
            if ((argb ushr 24) < 128) continue
            val r = (argb ushr 16) and 255; val g = (argb ushr 8) and 255; val b = argb and 255
            val high = maxOf(r, g, b); val low = minOf(r, g, b)
            val saturation = if (high == 0) 0.0 else (high - low).toDouble() / high
            if (high < 32 || saturation < 0.20 || low > 230) continue
            val bin = (hue(r, g, b) / 15).toInt().coerceIn(0, 23)
            val w = saturation * high / 255.0
            weight[bin] += w; red[bin] += r * w; green[bin] += g * w; blue[bin] += b * w
        }
        val index = weight.indices.maxByOrNull { weight[it] } ?: return null
        val total = weight[index]
        if (total == 0.0) return null
        return (0xff shl 24) or ((red[index] / total).toInt() shl 16) or
            ((green[index] / total).toInt() shl 8) or (blue[index] / total).toInt()
    }

    private fun hue(r: Int, g: Int, b: Int): Double {
        val high = maxOf(r, g, b); val low = minOf(r, g, b); val delta = high - low
        if (delta == 0) return 0.0
        val sector = when (high) {
            r -> (g - b).toDouble() / delta
            g -> (b - r).toDouble() / delta + 2
            else -> (r - g).toDouble() / delta + 4
        }
        return ((sector * 60) % 360 + 360) % 360
    }
}
