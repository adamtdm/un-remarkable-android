package com.unremarkable.core.render

import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.roundToInt

/** OKLCH inversion for explicit ink and raster pixels. Named pens use the companion palette. */
object OklchColor {
    private val linear = DoubleArray(256) {
        val u = it / 255.0
        if (u <= 0.04045) u / 12.92 else ((u + 0.055) / 1.055).pow(2.4)
    }
    private val gray = IntArray(256) { convert(it, it, it) }

    fun invertRgba(color: Rgba): Rgba {
        val rgb = invertArgb(color.toArgbInt())
        return Rgba(rgb shr 16 and 255, rgb shr 8 and 255, rgb and 255, color.a)
    }

    fun invertArgb(argb: Int): Int {
        val r = argb shr 16 and 255
        val g = argb shr 8 and 255
        val b = argb and 255
        val rgb = if (r == g && g == b) gray[r] else convert(r, g, b)
        return (argb and 0xff000000.toInt()) or rgb
    }

    fun invertPixelsInPlace(pixels: IntArray) {
        for (i in pixels.indices) {
            pixels[i] = invertArgb(pixels[i])
        }
    }

    private fun convert(r: Int, g: Int, b: Int): Int {
        val red = linear[r]
        val green = linear[g]
        val blue = linear[b]
        val l = cbrt(0.4122214708 * red + 0.5363325363 * green + 0.0514459929 * blue)
        val m = cbrt(0.2119034982 * red + 0.6806995451 * green + 0.1073969566 * blue)
        val s = cbrt(0.0883024619 * red + 0.2817188376 * green + 0.6299787005 * blue)
        val lightness = 1 - (0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s)
        val a = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
        val ab = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s

        // Keep the OKLab a,b vector (same hue and chroma). Only shorten it for out-of-gamut colours.
        val exact = encode(lightness, a, ab)
        if (exact >= 0) return exact
        var low = 0.0
        var high = 1.0
        repeat(18) {
            val mid = (low + high) / 2
            if (encode(lightness, a * mid, ab * mid, checkOnly = true) < 0) high = mid else low = mid
        }
        return encode(lightness, a * low, ab * low)
    }

    private fun cube(x: Double) = x * x * x

    private fun encode(lightness: Double, a: Double, b: Double, checkOnly: Boolean = false): Int {
        val l = cube(lightness + 0.3963377774 * a + 0.2158037573 * b)
        val m = cube(lightness - 0.1055613458 * a - 0.0638541728 * b)
        val s = cube(lightness - 0.0894841775 * a - 1.2914855480 * b)
        val red = 4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s
        val green = -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s
        val blue = -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s
        if (minOf(red, green, blue) < -1e-6 || maxOf(red, green, blue) > 1.000001) return -1
        if (checkOnly) return 0
        return (srgb(red) shl 16) or (srgb(green) shl 8) or srgb(blue)
    }

    private fun srgb(x: Double): Int {
        val u = if (x <= 0.0031308) 12.92 * x else 1.055 * x.pow(1 / 2.4) - 0.055
        return (255 * u).roundToInt().coerceIn(0, 255)
    }
}
