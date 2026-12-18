package com.saurav.pixelmusic.ui.glancewidget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.cos
import kotlin.math.sin

val studioArtStyles = listOf("VINYL", "CASSETTE", "WAVEFORM", "ARCH_WINDOW", "STICKERS", "DIAL", "FLOATING", "BENTO", "FULL_ART", "POLAROID", "ORBIT", "SUNBURST")

/** Hero graphic for a style, shared by the widget and the studio preview. */
fun studioStyleArt(
    style: String,
    art: Bitmap?,
    accent: Int,
    px: Int,
    progress: Float = 0.6f
): Bitmap {
    val pProgress = progress.coerceIn(0f, 1f)
    val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = Canvas(out)
    val s = px.toFloat()
    val m = s / 2f
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    fun fill(color: Int) = p.apply { shader = null; this.color = color; this.style = Paint.Style.FILL }
    fun line(color: Int, width: Float) = fill(color).apply { this.style = Paint.Style.STROKE; strokeWidth = width; strokeCap = Paint.Cap.ROUND }
    fun dimColor(color: Int, alphaFraction: Float): Int {
        val a = (android.graphics.Color.alpha(color) * alphaFraction).toInt().coerceIn(0, 255)
        return (a shl 24) or (color and 0x00FFFFFF)
    }
    fun cover(shape: String, x: Float, y: Float, size: Float) {
        c.save()
        c.translate(x, y)
        c.clipPath(studioArtPath(shape, size.toInt().coerceAtLeast(1)))
        if (art != null && !art.isRecycled) {
            c.drawBitmap(art, null, RectF(0f, 0f, size, size), fill(-1))
        } else {
            c.drawPaint(fill(-1).apply {
                shader = LinearGradient(0f, 0f, size, size, 0xFFEFB8C8.toInt(), 0xFF4F378B.toInt(), Shader.TileMode.CLAMP)
            })
        }
        c.restore()
    }
    val dark = 0xFF17151A.toInt()
    when (style) {
        "VINYL" -> {
            c.drawCircle(m, m, m, fill(dark))
            for (i in 1..6) c.drawCircle(m, m, m * (0.55f + i * 0.065f), line(0x33FFFFFF, s * 0.004f))
            c.save()
            c.rotate(pProgress * 360f, m, m)
            cover("CIRCLE", s * 0.25f, s * 0.25f, s * 0.5f)
            c.restore()
            c.drawCircle(m, m, s * 0.03f, fill(accent))
        }
        "CASSETTE" -> {
            c.drawRoundRect(RectF(0f, s * 0.17f, s, s * 0.83f), s * 0.08f, s * 0.08f, fill(accent))
            cover("SQUIRCLE", s * 0.36f, s * 0.22f, s * 0.28f)
            c.drawRoundRect(RectF(s * 0.1f, s * 0.52f, s * 0.9f, s * 0.74f), s * 0.11f, s * 0.11f, fill(dark))
            for (x in listOf(0.27f, 0.73f)) {
                c.drawCircle(s * x, s * 0.63f, s * 0.075f, fill(-1))
                c.drawCircle(s * x, s * 0.63f, s * 0.03f, fill(dark))
            }
            // Live tape progress strip between spools
            val barLeft = s * 0.38f
            val barRight = s * 0.62f
            val barY = s * 0.63f
            c.drawLine(barLeft, barY, barRight, barY, line(0x55FFFFFF, s * 0.022f))
            c.drawLine(barLeft, barY, barLeft + (barRight - barLeft) * pProgress, barY, line(accent, s * 0.022f))
        }
        "WAVEFORM" -> {
            cover("SQUIRCLE", s * 0.3f, 0f, s * 0.4f)
            val totalBars = 23
            val activeBars = (pProgress * totalBars).toInt()
            val dimAccent = dimColor(accent, 0.35f)
            for (i in 0 until totalBars) {
                val h = s * (0.08f + 0.36f * kotlin.math.abs(sin(i * 0.9f) * cos(i * 0.37f)))
                val x = s * (0.04f + i * 0.042f)
                val barColor = if (i <= activeBars) accent else dimAccent
                c.drawLine(x, s * 0.72f - h / 2f, x, s * 0.72f + h / 2f, line(barColor, s * 0.022f))
            }
        }
        "ARCH_WINDOW" -> cover("ARCH", 0f, 0f, s)
        "STICKERS" -> {
            c.save()
            c.rotate(-8f, m, m)
            cover("COOKIE", s * 0.08f, s * 0.08f, s * 0.78f)
            c.restore()
            for ((shape, x, y) in listOf(Triple("BURST", 0.68f, 0.02f), Triple("CLOVER", 0f, 0.7f), Triple("FLOWER", 0.7f, 0.68f))) {
                c.save()
                c.translate(s * x, s * y)
                c.drawPath(studioArtPath(shape, (s * 0.28f).toInt()), fill(accent))
                c.restore()
            }
        }
        "FLOATING" -> {
            fun blob(shape: String, x: Float, y: Float, size: Float) {
                c.save()
                c.translate(s * x, s * y)
                c.drawPath(studioArtPath(shape, (s * size).toInt()), fill(accent))
                c.restore()
            }
            blob("FLOWER", 0f, 0f, 0.42f)
            blob("COOKIE4", 0.62f, 0.6f, 0.38f)
            blob("PENTAGON", 0.04f, 0.72f, 0.24f)
            cover("CLOVER", s * 0.18f, s * 0.12f, s * 0.7f)
        }
        "BENTO" -> {
            cover("SQUIRCLE", 0f, 0f, s * 0.64f)
            c.drawRoundRect(RectF(s * 0.68f, 0f, s, s * 0.64f), s * 0.16f, s * 0.16f, fill(accent))
            c.drawRoundRect(RectF(0f, s * 0.68f, s * 0.3f, s), s * 0.15f, s * 0.15f, fill(accent))
            c.drawRoundRect(RectF(s * 0.34f, s * 0.68f, s, s), s * 0.1f, s * 0.1f, fill(dark))
            val totalBars = 9
            val activeBars = (pProgress * totalBars).toInt()
            val dimAccent = dimColor(accent, 0.35f)
            for (i in 0 until totalBars) {
                val h = s * (0.06f + 0.16f * kotlin.math.abs(sin(i * 1.3f)))
                val x = s * (0.42f + i * 0.062f)
                c.drawLine(x, s * 0.84f - h / 2f, x, s * 0.84f + h / 2f, line(if (i <= activeBars) accent else dimAccent, s * 0.028f))
            }
        }
        "FULL_ART" -> {
            cover("SQUIRCLE", 0f, 0f, s)
            c.drawRoundRect(RectF(s * 0.18f, s * 0.78f, s * 0.82f, s * 0.92f), s * 0.07f, s * 0.07f, fill(dark))
            val barLeft = s * 0.26f
            val barRight = s * 0.74f
            val barY = s * 0.85f
            c.drawLine(barLeft, barY, barRight, barY, line(0x55FFFFFF, s * 0.028f))
            c.drawLine(barLeft, barY, barLeft + (barRight - barLeft) * pProgress, barY, line(accent, s * 0.028f))
        }
        "POLAROID" -> {
            c.rotate(5f, m, m)
            c.drawRoundRect(RectF(s * 0.12f, s * 0.06f, s * 0.88f, s * 0.94f), s * 0.04f, s * 0.04f, fill(-1))
            cover("SQUIRCLE", s * 0.17f, s * 0.11f, s * 0.66f)
            val barLeft = s * 0.24f
            val barRight = s * 0.76f
            c.drawLine(barLeft, s * 0.86f, barRight, s * 0.86f, line(dimColor(accent, 0.35f), s * 0.032f))
            c.drawLine(barLeft, s * 0.86f, barLeft + (barRight - barLeft) * pProgress, s * 0.86f, line(accent, s * 0.032f))
        }
        "ORBIT" -> {
            cover("CIRCLE", s * 0.24f, s * 0.24f, s * 0.52f)
            val angleOffset = pProgress * 2f * Math.PI.toFloat()
            for ((i, r) in listOf(0.34f, 0.46f).withIndex()) {
                c.drawCircle(m, m, s * r, line(dimColor(accent, 0.55f), s * 0.01f))
                val theta = angleOffset * (if (i == 0) 1f else -0.7f) + i * 2.2f - 1.57f
                c.drawCircle(m + s * r * cos(theta), m + s * r * sin(theta), s * 0.042f, fill(accent))
            }
        }
        "SUNBURST" -> {
            c.drawPath(studioArtPath("BURST", px), fill(accent))
            cover("CIRCLE", s * 0.18f, s * 0.18f, s * 0.64f)
        }
        else -> {
            // DIAL — real live progress arc (270° sweep from 135°)
            cover("CIRCLE", s * 0.14f, s * 0.14f, s * 0.72f)
            val ring = RectF(s * 0.045f, s * 0.045f, s * 0.955f, s * 0.955f)
            val trackStroke = s * 0.052f
            c.drawArc(ring, 135f, 270f, false, line(0x55FFFFFF, trackStroke))
            val sweep = (270f * pProgress).coerceAtLeast(2f)
            c.drawArc(ring, 135f, sweep, false, line(accent, trackStroke))
        }
    }
    return out
}
