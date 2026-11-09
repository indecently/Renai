package com.birkneo.Renai.ui.personalization.engine

import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import com.birkneo.Renai.ui.personalization.model.ColorPalettePreset

/** Flat-array particle simulation; frame updates reuse the same 1,200 records. */
class PolkaDotEngine {
    private val stride = 7
    private val dots = FloatArray(1200 * stride)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var palette = intArrayOf(0xffd0bcff.toInt(), 0xffccc2dc.toInt(), 0xffefb8c8.toInt(), 0xff625b71.toInt(), 0xff80cbc4.toInt())
    private var width = 0f
    private var height = 0f
    private var touchX = -1f
    private var touchY = -1f
    private var touchAt = 0L
    private var touchActive = false
    private var lastStepMs = 0L

    companion object {
        /**
         * Shared continuous particle simulation instance so screen transitions
         * and multi-pass SharedTransitionLayout frames never reset or accelerate particles.
         */
        val shared = PolkaDotEngine()
    }

    fun setPalette(preset: ColorPalettePreset) {
        palette = when (preset) {
            ColorPalettePreset.SYSTEM, ColorPalettePreset.MODERN -> intArrayOf(0xffd0bcff.toInt(), 0xffccc2dc.toInt(), 0xffefb8c8.toInt(), 0xff625b71.toInt(), 0xff80cbc4.toInt())
            ColorPalettePreset.CYBER -> intArrayOf(0xff00f5ff.toInt(), 0xffff00aa.toInt(), 0xffb000ff.toInt(), 0xff00ff85.toInt(), 0xffffe600.toInt())
            ColorPalettePreset.NATURE -> intArrayOf(0xffa5d6a7.toInt(), 0xff80cbc4.toInt(), 0xffc5e1a5.toInt(), 0xff81c784.toInt(), 0xffdcedc8.toInt())
            ColorPalettePreset.SUNSET -> intArrayOf(0xffffab91.toInt(), 0xffffcc80.toInt(), 0xfff48fb1.toInt(), 0xffce93d8.toInt(), 0xffff8a65.toInt())
            ColorPalettePreset.MONOCHROME -> intArrayOf(0xffeeeeee.toInt(), 0xffbdbdbd.toInt(), 0xff9e9e9e.toInt(), 0xff757575.toInt(), 0xfffafafa.toInt())
        }
    }

    fun setSystemColors(primary: Int, secondary: Int, tertiary: Int, surface: Int) {
        palette = intArrayOf(primary, secondary, tertiary, surface, secondary)
    }

    fun resize(w: Int, h: Int) {
        if (w <= 0 || h <= 0 || (width == w.toFloat() && height == h.toFloat())) return
        width = w.toFloat(); height = h.toFloat()
        for (i in 0 until 1200) reset(i, true)
    }

    private fun reset(i: Int, initial: Boolean) {
        val o = i * stride
        dots[o] = Random.nextFloat() * width.coerceAtLeast(1080f)
        dots[o + 1] = Random.nextFloat() * height.coerceAtLeast(2400f)
        dots[o + 2] = (Random.nextFloat() - .5f) * .5f
        dots[o + 3] = (Random.nextFloat() - .5f) * .5f
        dots[o + 4] = if (initial) Random.nextFloat() else 0f
        dots[o + 5] = Random.nextInt(palette.size).toFloat()
        dots[o + 6] = 200f + Random.nextFloat() * 400f
    }

    fun touch(x: Float?, y: Float?) {
        if (x == null || y == null) { touchActive = false; return }
        if (!touchActive) touchAt = System.nanoTime() / 1_000_000L
        touchActive = true
        touchX = x; touchY = y
    }

    fun draw(canvas: Canvas, now: Long, ripples: Boolean, backgroundColor: Int) {
        if (width <= 0f || height <= 0f) resize(canvas.width, canvas.height)
        canvas.drawColor(backgroundColor)

        val shouldStep = now != lastStepMs
        val dt = if (!shouldStep) {
            0f
        } else if (lastStepMs == 0L || now < lastStepMs) {
            1f
        } else {
            ((now - lastStepMs).coerceIn(1L, 64L)) / 16.6667f
        }
        if (shouldStep) {
            lastStepMs = now
        }

        val t = now * .001f
        val radius = ((now - touchAt) * .4f).coerceAtMost(350f)
        val waveActive = touchX >= 0f && (touchActive || now - touchAt < 900L)

        for (i in 0 until 1200) {
            val o = i * stride
            if (shouldStep) {
                dots[o] += (dots[o + 2] + sin(t + i) * .2f) * dt
                dots[o + 1] += (dots[o + 3] + cos(t * .7f + i) * .2f) * dt
                dots[o + 6] -= 1f * dt
                val dx = dots[o] - touchX
                val dy = dots[o + 1] - touchY
                val suppressed = ripples && waveActive && radius > 0f && dx * dx + dy * dy < radius * radius
                dots[o + 4] = when {
                    suppressed -> (dots[o + 4] - .03f * dt).coerceAtLeast(0f)
                    dots[o + 6] > 100f -> (dots[o + 4] + .0015f * dt).coerceAtMost(1f)
                    dots[o + 6] > 0f -> (dots[o + 6] / 100f).coerceIn(0f, 1f)
                    else -> {
                        reset(i, false)
                        dots[o + 4]
                    }
                }
                if (dots[o] < -50f) dots[o] = width + 50f else if (dots[o] > width + 50f) dots[o] = -50f
                if (dots[o + 1] < -50f) dots[o + 1] = height + 50f else if (dots[o + 1] > height + 50f) dots[o + 1] = -50f
            }
            paint.color = palette[dots[o + 5].toInt().coerceIn(0, palette.lastIndex)]
            paint.alpha = (dots[o + 4] * 255).toInt().coerceIn(0, 255)
            canvas.drawCircle(dots[o], dots[o + 1], 4f + (i % 3) * 2f, paint)
        }
    }
}
