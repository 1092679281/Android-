package com.mcarplay.app.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.AtomicFile
import com.mcarplay.app.video.ProjectionAppearance
import java.io.File
import java.util.concurrent.Executors

/** Stores bounded, private copies so a wallpaper still works after restarting the app. */
internal object WallpaperPrefs {
    private const val PREFS = "projection_appearance"
    private const val MAX_EDGE = 1280
    private val io = Executors.newSingleThreadExecutor()

    @Volatile private var appearance = ProjectionAppearance()

    @Volatile
    var vehiclePhoto: Bitmap? = null
        private set

    fun current(): ProjectionAppearance = appearance

    @Synchronized
    fun load(
        context: Context,
        onLoaded: () -> Unit = {},
    ) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        appearance =
            appearance.copy(
                wallpaperVisible = prefs.getBoolean("shown", true),
                mode =
                    ProjectionAppearance.Mode.entries.firstOrNull { it.name == prefs.getString("mode", null) }
                        ?: ProjectionAppearance.Mode.SYSTEM,
                palette =
                    ProjectionAppearance.Palette.entries.firstOrNull { it.name == prefs.getString("palette", null) }
                        ?: ProjectionAppearance.Palette.OCEAN,
                lightBrightness = prefs.getInt("light_brightness", 100).coerceIn(50, 100),
                darkBrightness = prefs.getInt("dark_brightness", 100).coerceIn(50, 100),
            )
        io.execute {
            val light = readCustomWallpaper(app, dark = false)
            val dark = readCustomWallpaper(app, dark = true)
            updatePhotos(light, dark)
            vehiclePhoto = readBitmap(vehicleFile(app))
            app.mainExecutor.execute(onLoaded)
        }
    }

    @Synchronized
    private fun updatePhotos(
        light: Bitmap?,
        dark: Bitmap?,
    ) {
        appearance = appearance.copy(lightPhoto = light, darkPhoto = dark)
    }

    @Synchronized
    fun setVisible(
        context: Context,
        visible: Boolean,
    ) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean("shown", visible)
            .apply()
        appearance = appearance.copy(wallpaperVisible = visible)
    }

    @Synchronized
    fun setMode(
        context: Context,
        mode: ProjectionAppearance.Mode,
    ) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString("mode", mode.name)
            .apply()
        appearance = appearance.copy(mode = mode)
    }

    @Synchronized
    fun setBrightness(
        context: Context,
        dark: Boolean,
        percent: Int,
    ) {
        val value = percent.coerceIn(50, 100)
        val key = if (dark) "dark_brightness" else "light_brightness"
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(key, value)
            .apply()
        appearance =
            if (dark) appearance.copy(darkBrightness = value) else appearance.copy(lightBrightness = value)
    }

    fun save(
        context: Context,
        dark: Boolean,
        uri: Uri,
        finished: (Boolean) -> Unit,
    ) {
        val app = context.applicationContext
        saveBitmap(app, file(app, dark), uri, finished) { bitmap ->
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            check(prefs.edit().putBoolean(customWallpaperKey(dark), true).commit())
            updateWallpaper(dark, bitmap)
        }
    }

    fun useBuiltIn(
        context: Context,
        dark: Boolean,
        palette: ProjectionAppearance.Palette? = null,
        finished: (Boolean) -> Unit,
    ) {
        val app = context.applicationContext
        io.execute {
            val success =
                runCatching {
                    val edit =
                        app
                            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                            .edit()
                            .putBoolean(customWallpaperKey(dark), false)
                    if (palette != null) edit.putString("palette", palette.name)
                    // Commit the selection before removing the superseded image.
                    check(edit.commit())
                    updateWallpaper(dark, bitmap = null, palette = palette)
                    AtomicFile(file(app, dark)).delete()
                }.isSuccess
            app.mainExecutor.execute { finished(success) }
        }
    }

    @Synchronized
    private fun updateWallpaper(
        dark: Boolean,
        bitmap: Bitmap?,
        palette: ProjectionAppearance.Palette? = null,
    ) {
        appearance =
            appearance.copy(
                lightPhoto = if (dark) appearance.lightPhoto else bitmap,
                darkPhoto = if (dark) bitmap else appearance.darkPhoto,
                palette = palette ?: appearance.palette,
            )
    }

    fun saveVehicle(
        context: Context,
        uri: Uri?,
        finished: (Boolean) -> Unit,
    ) {
        saveBitmap(context, vehicleFile(context), uri, finished) { vehiclePhoto = it }
    }

    private fun saveBitmap(
        context: Context,
        path: File,
        uri: Uri?,
        finished: (Boolean) -> Unit,
        update: (Bitmap?) -> Unit,
    ) {
        val app = context.applicationContext
        io.execute {
            val success =
                runCatching {
                    val destination = AtomicFile(path)
                    val bitmap = uri?.let { decode(app, it) }
                    if (bitmap == null) {
                        destination.delete()
                        check(!destination.baseFile.exists())
                    } else {
                        val stream = destination.startWrite()
                        try {
                            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
                            destination.finishWrite(stream)
                        } catch (failure: Exception) {
                            destination.failWrite(stream)
                            throw failure
                        }
                    }
                    update(bitmap)
                }.isSuccess
            app.mainExecutor.execute { finished(success) }
        }
    }

    private fun decode(
        context: Context,
        uri: Uri,
    ): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val size = info.size
            val scale = (MAX_EDGE.toFloat() / maxOf(size.width, size.height)).coerceAtMost(1f)
            decoder.setTargetSize(
                (size.width * scale).toInt().coerceAtLeast(1),
                (size.height * scale).toInt().coerceAtLeast(1),
            )
        }

    private fun readBitmap(file: File): Bitmap? =
        runCatching { AtomicFile(file).openRead().use { BitmapFactory.decodeStream(it) } }.getOrNull()

    private fun readCustomWallpaper(
        context: Context,
        dark: Boolean,
    ): Bitmap? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return if (prefs.getBoolean(customWallpaperKey(dark), true)) readBitmap(file(context, dark)) else null
    }

    private fun customWallpaperKey(dark: Boolean): String = if (dark) "dark_custom_wallpaper" else "light_custom_wallpaper"

    private fun vehicleFile(context: Context): File = File(context.filesDir, "cockpit-vehicle.png")

    private fun file(
        context: Context,
        dark: Boolean,
    ): File = File(context.filesDir, if (dark) "projection-wallpaper-dark.png" else "projection-wallpaper-light.png")
}
