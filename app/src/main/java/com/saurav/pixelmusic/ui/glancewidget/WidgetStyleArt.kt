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
fun studioStyleArt(style: String, art: Bitmap?, accent: Int, px: Int): Bitmap {
    val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = Canvas(out)
    val s = px.toFloat()
    val m = s / 2f
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    fun fill(color: Int) = p.apply { shader = null; this.color = color; this.style = Paint.Style.FILL }
    fun line(color: Int, width: Float) = fill(color).apply { this.style = Paint.Style.STROKE; strokeWidth = width; strokeCap = Paint.Cap.ROUND }
    fun cover(shape: String, x: Float, y: Float, size: Float) {
        c.save()
        c.translate(x, y)
        c.clipPath(studioArtPath(shape, size.toInt()))
        if (art != null) c.drawBitmap(art, null, RectF(0f, 0f, size, size), fill(-1))
        else c.drawPaint(fill(-1).apply { shader = LinearGradient(0f, 0f, size, size, 0xFFEFB8C8.toInt(), 0xFF4F378B.toInt(), Shader.TileMode.CLAMP) })
        c.restore()
    }
    val dark = 0xFF17151A.toInt()
    when (style) {
        "VINYL" -> {
            c.drawCircle(m, m, m, fill(dark))
            for (i in 1..6) c.drawCircle(m, m, m * (0.55f + i * 0.065f), line(0x33FFFFFF, s * 0.004f))
            cover("CIRCLE", s * 0.25f, s * 0.25f, s * 0.5f)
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
        }
        "WAVEFORM" -> {
            cover("SQUIRCLE", s * 0.3f, 0f, s * 0.4f)
            for (i in 0 until 23) {
                val h = s * (0.08f + 0.36f * kotlin.math.abs(sin(i * 0.9f) * cos(i * 0.37f)))
                val x = s * (0.04f + i * 0.042f)
                c.drawLine(x, s * 0.72f - h / 2f, x, s * 0.72f + h / 2f, line(accent, s * 0.022f))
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
            for (i in 0 until 9) {
                val h = s * (0.06f + 0.16f * kotlin.math.abs(sin(i * 1.3f)))
                val x = s * (0.42f + i * 0.062f)
                c.drawLine(x, s * 0.84f - h / 2f, x, s * 0.84f + h / 2f, line(accent, s * 0.028f))
            }
        }
        "FULL_ART" -> {
            cover("SQUIRCLE", 0f, 0f, s)
            c.drawRoundRect(RectF(s * 0.18f, s * 0.78f, s * 0.82f, s * 0.92f), s * 0.07f, s * 0.07f, fill(dark))
            for (i in 0..2) c.drawCircle(s * (0.34f + i * 0.16f), s * 0.85f, s * 0.035f, fill(accent))
        }
        "POLAROID" -> {
            c.rotate(5f, m, m)
            c.drawRoundRect(RectF(s * 0.12f, s * 0.06f, s * 0.88f, s * 0.94f), s * 0.04f, s * 0.04f, fill(-1))
            cover("SQUIRCLE", s * 0.17f, s * 0.11f, s * 0.66f)
            c.drawLine(s * 0.3f, s * 0.86f, s * 0.7f, s * 0.86f, line(accent, s * 0.035f))
        }
        "ORBIT" -> {
            cover("CIRCLE", s * 0.24f, s * 0.24f, s * 0.52f)
            for ((i, r) in listOf(0.34f, 0.46f).withIndex()) {
                c.drawCircle(m, m, s * r, line(accent, s * 0.008f))
                c.drawCircle(m + s * r * cos(i * 2.4f + 0.6f), m + s * r * sin(i * 2.4f + 0.6f), s * 0.04f, fill(accent))
            }
        }
        "SUNBURST" -> {
            c.drawPath(studioArtPath("BURST", px), fill(accent))
            cover("CIRCLE", s * 0.18f, s * 0.18f, s * 0.64f)
        }
        else -> {
            cover("CIRCLE", s * 0.14f, s * 0.14f, s * 0.72f)
            val ring = RectF(s * 0.04f, s * 0.04f, s * 0.96f, s * 0.96f)
            c.drawArc(ring, 135f, 270f, false, line(0x55FFFFFF, s * 0.05f))
            c.drawArc(ring, 135f, 160f, false, line(accent, s * 0.05f))
        }
    }
    return out
}
