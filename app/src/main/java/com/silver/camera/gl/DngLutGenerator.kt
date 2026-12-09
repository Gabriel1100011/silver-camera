package com.silver.camera.gl

import com.silver.camera.model.CurvePoint
import com.silver.camera.model.DngDevelopRecipe
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Pure-Kotlin 33x33x33 RGB8 3D LUT baker implementing Lightroom / ACR PV2012 develop math.
 */
object DngLutGenerator {

    const val LUT_SIZE = 33
    const val LUT_BYTE_COUNT = LUT_SIZE * LUT_SIZE * LUT_SIZE * 3

    // Hue centers (in [0..1]) & half-widths matching Lightroom 8-band HSL mixer
    private val HSL_CENTERS = floatArrayOf(
        0.0f / 360f,    // Red
        30f / 360f,     // Orange
        60f / 360f,     // Yellow
        120f / 360f,    // Green
        180f / 360f,    // Aqua
        230f / 360f,    // Blue
        275f / 360f,    // Purple
        320f / 360f,    // Magenta
    )
    private val HSL_HALF_WIDTHS = floatArrayOf(
        0.10f, 0.095f, 0.11f, 0.12f, 0.12f, 0.14f, 0.11f, 0.11f,
    )

    private class PchipSpline(points: List<CurvePoint>) {
        private val xs: FloatArray
        private val ys: FloatArray
        private val ms: FloatArray

        init {
            val n = points.size
            xs = FloatArray(n) { points[it].x }
            ys = FloatArray(n) { points[it].y }
            ms = FloatArray(n)
            if (n == 2) {
                val slope = (ys[1] - ys[0]) / max(xs[1] - xs[0], 1e-5f)
                ms[0] = slope
                ms[1] = slope
            } else if (n > 2) {
                val d = FloatArray(n - 1) { i ->
                    (ys[i + 1] - ys[i]) / max(xs[i + 1] - xs[i], 1e-5f)
                }
                for (i in 1 until n - 1) {
                    if (d[i - 1] * d[i] > 0f) {
                        val h0 = xs[i] - xs[i - 1]
                        val h1 = xs[i + 1] - xs[i]
                        val w1 = 2f * h1 + h0
                        val w2 = h1 + 2f * h0
                        ms[i] = (w1 + w2) / (w1 / d[i - 1] + w2 / d[i])
                    } else {
                        ms[i] = 0f
                    }
                }
                ms[0] = endpointSlope(xs[1] - xs[0], xs[2] - xs[1], d[0], d[1])
                ms[n - 1] = endpointSlope(
                    xs[n - 1] - xs[n - 2],
                    xs[n - 2] - xs[n - 3],
                    d[n - 2],
                    d[n - 3],
                )
            }
        }

        private fun endpointSlope(h0: Float, h1: Float, d0: Float, d1: Float): Float {
            var m = ((2f * h0 + h1) * d0 - h0 * d1) / max(h0 + h1, 1e-5f)
            if (m * d0 <= 0f) {
                m = 0f
            } else if (d0 * d1 <= 0f && abs(m) > 3f * abs(d0)) {
                m = 3f * d0
            }
            return m
        }

        fun eval(x: Float): Float {
            if (xs.isEmpty()) return x
            if (x <= xs.first()) return ys.first()
            if (x >= xs.last()) return ys.last()
            var lo = 0
            var hi = xs.size - 2
            while (lo < hi) {
                val mid = (lo + hi + 1) ushr 1
                if (xs[mid] <= x) lo = mid else hi = mid - 1
            }
            val h = max(xs[lo + 1] - xs[lo], 1e-5f)
            val t = ((x - xs[lo]) / h).coerceIn(0f, 1f)
            val t2 = t * t
            val t3 = t2 * t
            val h00 = 2f * t3 - 3f * t2 + 1f
            val h10 = t3 - 2f * t2 + t
            val h01 = -2f * t3 + 3f * t2
            val h11 = t3 - t2
            return (h00 * ys[lo] + h10 * h * ms[lo] + h01 * ys[lo + 1] + h11 * h * ms[lo + 1])
                .coerceIn(0f, 1f)
        }
    }

    fun bakeRgb8Lut(recipe: DngDevelopRecipe): ByteArray {
        val out = ByteArray(LUT_BYTE_COUNT)
        val masterSpline = if (recipe.masterCurve.size >= 2) PchipSpline(recipe.masterCurve) else null
        val redSpline = if (recipe.redCurve.size >= 2) PchipSpline(recipe.redCurve) else null
        val greenSpline = if (recipe.greenCurve.size >= 2) PchipSpline(recipe.greenCurve) else null
        val blueSpline = if (recipe.blueCurve.size >= 2) PchipSpline(recipe.blueCurve) else null

        val denom = (LUT_SIZE - 1).toFloat()
        var idx = 0
        for (bIdx in 0 until LUT_SIZE) {
            val b = bIdx / denom
            for (gIdx in 0 until LUT_SIZE) {
                val g = gIdx / denom
                for (rIdx in 0 until LUT_SIZE) {
                    val r = rIdx / denom
                    val rgb = evalColorInternal(
                        rIn = r,
                        gIn = g,
                        bIn = b,
                        recipe = recipe,
                        masterSpline = masterSpline,
                        redSpline = redSpline,
                        greenSpline = greenSpline,
                        blueSpline = blueSpline,
                    )
                    out[idx++] = (rgb[0].coerceIn(0f, 1f) * 255f).roundToInt().toByte()
                    out[idx++] = (rgb[1].coerceIn(0f, 1f) * 255f).roundToInt().toByte()
                    out[idx++] = (rgb[2].coerceIn(0f, 1f) * 255f).roundToInt().toByte()
                }
            }
        }
        return out
    }

    fun evalColor(r: Float, g: Float, b: Float, recipe: DngDevelopRecipe): FloatArray {
        return evalColorInternal(
            rIn = r,
            gIn = g,
            bIn = b,
            recipe = recipe,
            masterSpline = if (recipe.masterCurve.size >= 2) PchipSpline(recipe.masterCurve) else null,
            redSpline = if (recipe.redCurve.size >= 2) PchipSpline(recipe.redCurve) else null,
            greenSpline = if (recipe.greenCurve.size >= 2) PchipSpline(recipe.greenCurve) else null,
            blueSpline = if (recipe.blueCurve.size >= 2) PchipSpline(recipe.blueCurve) else null,
        )
    }

    private fun evalColorInternal(
        rIn: Float,
        gIn: Float,
        bIn: Float,
        recipe: DngDevelopRecipe,
        masterSpline: PchipSpline?,
        redSpline: PchipSpline?,
        greenSpline: PchipSpline?,
        blueSpline: PchipSpline?,
    ): FloatArray {
        // 1. Linearize sRGB
        var lr = rIn.coerceIn(0f, 1f).pow(2.2f)
        var lg = gIn.coerceIn(0f, 1f).pow(2.2f)
        var lb = bIn.coerceIn(0f, 1f).pow(2.2f)

        // 2. Exposure EV with soft highlight rolloff
        if (abs(recipe.exposureEv) > 0.001f) {
            val gain = 2.0.pow(recipe.exposureEv.toDouble()).toFloat()
            lr = softHighlightRolloff(lr * gain)
            lg = softHighlightRolloff(lg * gain)
            lb = softHighlightRolloff(lb * gain)
        }

        // 3. Perceptual sRGB [0..1]
        var r = lr.coerceIn(0f, 1f).pow(1f / 2.2f)
        var g = lg.coerceIn(0f, 1f).pow(1f / 2.2f)
        var b = lb.coerceIn(0f, 1f).pow(1f / 2.2f)

        // 4. Contrast + Highlights / Shadows / Whites / Blacks
        if (abs(recipe.contrast) > 0.1f) {
            val k = -0.062f * (recipe.contrast / 100f)
            r = (r + k * sin((2.0 * PI * r).toFloat())).coerceIn(0f, 1f)
            g = (g + k * sin((2.0 * PI * g).toFloat())).coerceIn(0f, 1f)
            b = (b + k * sin((2.0 * PI * b).toFloat())).coerceIn(0f, 1f)
        }

        val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
        if (abs(recipe.highlights) > 0.1f || abs(recipe.shadows) > 0.1f ||
            abs(recipe.whites) > 0.1f || abs(recipe.blacks) > 0.1f
        ) {
            val hiMask = smoothstep(0.45f, 0.92f, lum)
            val shMask = 1f - smoothstep(0.06f, 0.55f, lum)
            val whMask = smoothstep(0.72f, 0.99f, lum)
            val blMask = (1f - smoothstep(0.0f, 0.24f, lum)) * smoothstep(0.0f, 0.04f, lum)
            val delta = (recipe.highlights / 100f) * 0.18f * hiMask +
                (recipe.shadows / 100f) * 0.22f * shMask +
                (recipe.whites / 100f) * 0.16f * whMask +
                (recipe.blacks / 100f) * 0.15f * blMask
            r = (r + delta).coerceIn(0f, 1f)
            g = (g + delta).coerceIn(0f, 1f)
            b = (b + delta).coerceIn(0f, 1f)
        }

        // 5. Vibrance & Saturation
        if (abs(recipe.vibrance) > 0.1f || abs(recipe.saturation) > 0.1f) {
            val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val satEst = maxC - minC
            val vibScale = 1f + (recipe.vibrance / 100f) * (1f - satEst) * 0.65f
            val satScale = 1f + (recipe.saturation / 100f)
            val totalSat = (vibScale * satScale).coerceIn(0f, 2.2f)
            r = (l + (r - l) * totalSat).coerceIn(0f, 1f)
            g = (l + (g - l) * totalSat).coerceIn(0f, 1f)
            b = (l + (b - l) * totalSat).coerceIn(0f, 1f)
        }

        // 6. 8-Band HSL Mixer (with deep-black lumMask guard)
        if (hasNonZero(recipe.hslHue) || hasNonZero(recipe.hslSat) || hasNonZero(recipe.hslLum)) {
            val hsl = rgbToHsl(r, g, b)
            val origH = hsl[0]
            val origSat = hsl[1]
            if (origSat >= 0.01f) {
                val satMask = smoothstep(0.05f, 0.30f, origSat)
                val lumMask = smoothstep(0.08f, 0.28f, hsl[2])
                var h = hsl[0]
                var s = hsl[1]
                var l = hsl[2]
                for (band in 0 until 8) {
                    val w = hueBandWeight(origH, HSL_CENTERS[band], HSL_HALF_WIDTHS[band])
                    if (w > 0.0001f) {
                        val hAdj = recipe.hslHue.getOrElse(band) { 0f } / 100f
                        val sAdj = recipe.hslSat.getOrElse(band) { 0f } / 100f
                        val lAdj = recipe.hslLum.getOrElse(band) { 0f } / 100f
                        h += hAdj * (30f / 360f) * w
                        s *= (1f + sAdj * w * lumMask).coerceAtLeast(0f)
                        l += lAdj * 0.26f * w * satMask * lumMask
                    }
                }
                val outRgb = hslToRgb(
                    ((h % 1f) + 1f) % 1f,
                    s.coerceIn(0f, 1f),
                    l.coerceIn(0f, 1f),
                )
                r = outRgb[0]
                g = outRgb[1]
                b = outRgb[2]
            }
        }

        // 7. Convert to Grayscale + 8-band GrayMixer
        if (recipe.convertToGrayscale) {
            val hsl = rgbToHsl(r, g, b)
            val baseMono = 0.2126f * r + 0.7152f * g + 0.0722f * b
            var mixerBoost = 0f
            if (hsl[1] > 0.01f && hasNonZero(recipe.grayMixer)) {
                val satW = smoothstep(0.04f, 0.35f, hsl[1])
                for (band in 0 until 8) {
                    val w = hueBandWeight(hsl[0], HSL_CENTERS[band], HSL_HALF_WIDTHS[band])
                    val adj = recipe.grayMixer.getOrElse(band) { 0f } / 100f
                    mixerBoost += adj * 0.30f * w * satW
                }
            }
            val mono = (baseMono + mixerBoost * baseMono).coerceIn(0f, 1f)
            r = mono
            g = mono
            b = mono
        }

        // 8. PV2012 PCHIP Tone Curves (Master -> R/G/B with black-neutrality splitAmt)
        if (masterSpline != null) {
            r = masterSpline.eval(r)
            g = masterSpline.eval(g)
            b = masterSpline.eval(b)
        }
        if (redSpline != null || greenSpline != null || blueSpline != null) {
            val cr = redSpline?.eval(r) ?: r
            val cg = greenSpline?.eval(g) ?: g
            val cb = blueSpline?.eval(b) ?: b
            val baseLum = 0.2126f * r + 0.7152f * g + 0.0722f * b
            val splitAmt = 0.22f + 0.78f * smoothstep(0.04f, 0.28f, baseLum)
            val avg = (cr + cg + cb) / 3f
            r = avg + (cr - avg) * splitAmt
            g = avg + (cg - avg) * splitAmt
            b = avg + (cb - avg) * splitAmt
        }

        // 9. Split Toning / Color Grading (anchored above deep blacks)
        if (recipe.shadowSat > 0.5f || recipe.midtoneSat > 0.5f || recipe.highlightSat > 0.5f) {
            val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
            val blackGuard = smoothstep(0.03f, 0.14f, l)
            if (recipe.shadowSat > 0.5f) {
                val sw = (1f - smoothstep(0.10f, 0.58f, l)) * blackGuard * (recipe.shadowSat / 100f) * 0.25f
                val tintRgb = hslToRgb((recipe.shadowHue / 360f).coerceIn(0f, 1f), 0.7f, 0.5f)
                r = (r + (tintRgb[0] - 0.5f) * sw).coerceIn(0f, 1f)
                g = (g + (tintRgb[1] - 0.5f) * sw).coerceIn(0f, 1f)
                b = (b + (tintRgb[2] - 0.5f) * sw).coerceIn(0f, 1f)
            }
            if (recipe.midtoneSat > 0.5f) {
                val mw = (4f * l * (1f - l)) * blackGuard * (recipe.midtoneSat / 100f) * 0.22f
                val tintRgb = hslToRgb((recipe.midtoneHue / 360f).coerceIn(0f, 1f), 0.7f, 0.5f)
                r = (r + (tintRgb[0] - 0.5f) * mw).coerceIn(0f, 1f)
                g = (g + (tintRgb[1] - 0.5f) * mw).coerceIn(0f, 1f)
                b = (b + (tintRgb[2] - 0.5f) * mw).coerceIn(0f, 1f)
            }
            if (recipe.highlightSat > 0.5f) {
                val hw = smoothstep(0.42f, 0.92f, l) * (recipe.highlightSat / 100f) * 0.25f
                val tintRgb = hslToRgb((recipe.highlightHue / 360f).coerceIn(0f, 1f), 0.7f, 0.5f)
                r = (r + (tintRgb[0] - 0.5f) * hw).coerceIn(0f, 1f)
                g = (g + (tintRgb[1] - 0.5f) * hw).coerceIn(0f, 1f)
                b = (b + (tintRgb[2] - 0.5f) * hw).coerceIn(0f, 1f)
            }
        }

        return floatArrayOf(r, g, b)
    }

    private fun softHighlightRolloff(v: Float): Float {
        return if (v > 0.85f) {
            0.85f + 0.15f * tanh(((v - 0.85f) / 0.35f).toDouble()).toFloat()
        } else {
            v
        }
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / max(edge1 - edge0, 1e-5f)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun hueBandWeight(h: Float, center: Float, halfWidth: Float): Float {
        var diff = abs(h - center)
        diff = min(diff, 1f - diff)
        val t = (1f - diff / halfWidth).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun hasNonZero(list: List<Float>): Boolean = list.any { abs(it) > 0.1f }

    private fun rgbToHsl(r: Float, g: Float, b: Float): FloatArray {
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val d = maxC - minC
        val l = 0.5f * (maxC + minC)
        val s = if (d < 0.0001f) 0f else d / max(1f - abs(2f * l - 1f), 0.0001f)
        var h = 0f
        if (d >= 0.0001f) {
            h = when (maxC) {
                r -> (g - b) / d + (if (g < b) 6f else 0f)
                g -> (b - r) / d + 2f
                else -> (r - g) / d + 4f
            }
            h /= 6f
        }
        return floatArrayOf(h, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
    }

    private fun hue2rgb(p: Float, q: Float, tIn: Float): Float {
        var t = tIn - kotlin.math.floor(tIn)
        if (t < 0f) t += 1f
        if (t < 1f / 6f) return p + (q - p) * 6f * t
        if (t < 0.5f) return q
        if (t < 2f / 3f) return p + (q - p) * (2f / 3f - t) * 6f
        return p
    }

    private fun hslToRgb(h: Float, sIn: Float, lIn: Float): FloatArray {
        val s = sIn.coerceIn(0f, 1f)
        val l = lIn.coerceIn(0f, 1f)
        if (s < 0.0001f) return floatArrayOf(l, l, l)
        val q = if (l < 0.5f) l * (1f + s) else l + s - l * s
        val p = 2f * l - q
        return floatArrayOf(
            hue2rgb(p, q, h + 1f / 3f),
            hue2rgb(p, q, h),
            hue2rgb(p, q, h - 1f / 3f),
        )
    }
}
