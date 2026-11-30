package com.mcarplay.app.video

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader

/** The renderer receives already decoded photos, so no provider or file I/O runs on its thread. */
data class ProjectionAppearance(
    val wallpaperVisible: Boolean = true,
    val mode: Mode = Mode.SYSTEM,
    val lightPhoto: Bitmap? = null,
    val darkPhoto: Bitmap? = null,
    val palette: Palette = Palette.OCEAN,
    val lightBrightness: Int = 100,
    val darkBrightness: Int = 100,
) {
    enum class Mode { SYSTEM, LIGHT, DARK }

    enum class Palette {
        OCEAN,
        JADE,
        GRAPHITE,
    }

    fun brightness(night: Boolean): Int = if (night) darkBrightness else lightBrightness

    fun night(systemNight: Boolean): Boolean =
        when (mode) {
            Mode.SYSTEM -> systemNight
            Mode.LIGHT -> false
            Mode.DARK -> true
        }

    fun draw(
        canvas: Canvas,
        width: Int,
        height: Int,
        night: Boolean,
        accent: Int? = null,
    ) {
        if (!wallpaperVisible) {
            canvas.drawColor(Color.BLACK)
            return
        }

        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val photo = if (night) darkPhoto else lightPhoto
        if (photo != null) {
            val scale = maxOf(width.toFloat() / photo.width, height.toFloat() / photo.height)
            val dx = (width - photo.width * scale) / 2f
            val dy = (height - photo.height * scale) / 2f
            canvas.drawBitmap(photo, null, RectF(dx, dy, width - dx, height - dy), paint)
        } else {
            val adjusted = colors(night).map { ProjectionAlbumPalette.blend(it, accent, night) }.toIntArray()
            paint.shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), adjusted, null, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        }

        val opacity = (100 - brightness(night).coerceIn(50, 100)) * 255 / 100
        if (opacity != 0) canvas.drawColor(Color.argb(opacity, 0, 0, 0))
    }

    private fun colors(night: Boolean): IntArray =
        when (palette) {
            Palette.OCEAN ->
                if (night) {
                    intArrayOf(0xFF122038.toInt(), 0xFF254F70.toInt(), 0xFF101726.toInt())
                } else {
                    intArrayOf(0xFF9FC5DB.toInt(), 0xFFEAF0F6.toInt(), 0xFF8CA9C5.toInt())
                }
            Palette.JADE ->
                if (night) {
                    intArrayOf(0xFF102929.toInt(), 0xFF27534D.toInt(), 0xFF121F28.toInt())
                } else {
                    intArrayOf(0xFF9BCBB9.toInt(), 0xFFE2F5E9.toInt(), 0xFF8FB6C0.toInt())
                }
            Palette.GRAPHITE ->
                if (night) {
                    intArrayOf(0xFF252834.toInt(), 0xFF4C4B58.toInt(), 0xFF131621.toInt())
                } else {
                    intArrayOf(0xFFB7B6C2.toInt(), 0xFFECEAF0.toInt(), 0xFF9695AA.toInt())
                }
        }
}
