package com.mcarplay.app.video

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.opengl.GLUtils
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import com.mcarplay.app.media.MediaSessionsState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.opengl.GLES20 as GL

/** GL-thread-only background compositor. Source video is drawn over its allocated rectangle. */
internal class ProjectedDashboardRenderer(
    private var layout: ProjectedDashboardLayout,
    private val readPhone: () -> ProjectionPhoneStatus = { ProjectionPhoneStatus(null, null) },
    private val runtimeFps: () -> Int = { 0 },
    private val systemNight: () -> Boolean? = { null },
    private val appearanceSource: () -> ProjectionAppearance = { ProjectionAppearance() },
) {
    private val widgetSampler = ProjectionWidgetSampler()
    private var program = 0
    private var texture = 0
    private var wallpaper = 0
    private var wallpaperSampler = -1
    private var aspectLoc = -1
    private var pixelLoc = -1
    private var darkLoc = -1
    private var cardLocations = IntArray(3)
    private var cardUniforms = panelUniforms()
    private var lastPressUniformRect: ProjectionRect? = null
    private var pressUniform = ProjectionGlass.normalized(null, layout.height)

    private fun panelUniforms(): List<FloatArray> {
        val cards = ProjectionGlass.panels(layout)
        return List(3) { ProjectionGlass.normalized(cards.getOrNull(it), layout.height) }
    }

    private var pressRectLoc = -1
    private var pressureLoc = -1
    private var focusLoc = -1
    private var focusBounds: ProjectionRect? = null
    private var focusUniform = ProjectionGlass.normalized(null, layout.height)
    private var pressRect: ProjectionRect? = null
    private var pressTarget: ProjectionRect? = null
    private var pressStart = 0L
    private var pressFrom = 0f
    private var pressAmount = 0f
    private var pressMoving = false
    private var sampledArt: Bitmap? = null
    private var albumAccent: Int? = null
    private var wallpaperAccent: Int? = null
    private var wallpaperAppearance = appearanceSource()
    private var night = true
    private var desiredNight = true
    private var sourceStatus = ProjectionSourceStatus.WAITING
    private var transitionStart = -1L
    private var brightness = -1
    var displayedMedia: MediaSessionsState.NowPlaying? = null
        private set
    var displayedCapabilities = ProjectionMediaCapabilities.NONE
        private set
    private val foreground get() = if (night) Color.WHITE else 0xFF132C45.toInt()
    private val secondary get() = if (night) 0xFFC0D7EF.toInt() else 0xFF425B76.toInt()
    private var lastKey: DashboardVisualKey? = null
    private var pendingSnapshot: Snapshot? = null
    private var lastPoll = -1L
    private lateinit var canvas: Canvas
    private var railBitmap: Bitmap? = null
    private var panelBitmap: Bitmap? = null
    private var progressBitmap: Bitmap? = null
    private var navigationBitmap: Bitmap? = null
    private var p = -1
    private var t = -1
    private var sampler = -1
    var uploadedPixels = 0L
        private set
    var textureUpdates = 0L
        private set
    private val navigationOwner = Any()
    private var displayedNavigation: ProjectionNavigationNotice? = null
    private var displayedCall: ProjectionCallNotice? = null

    private data class Snapshot(
        val key: DashboardVisualKey,
        val now: MediaSessionsState.NowPlaying?,
        val navigation: ProjectionNavigationNotice?,
        val call: ProjectionCallNotice?,
    )

    // Include the antialiased edges of the progress track, without touching title/controls.
    private val progressBounds get() =
        layout.panel.let { r ->
            val x = r.left + r.width * .09f
            val y = r.top + r.height * .66f
            ProjectionRect(
                (x - 2).toInt(),
                (y - 2).toInt(),
                kotlin.math.ceil(x + r.width * .82f + 2).toInt(),
                kotlin.math.ceil(r.top + r.height * .715f).toInt(),
            )
        }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val positions = buffer(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val uv = buffer(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f)
    private val chinese = Locale.getDefault().language == "zh"
    private val clock = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val date = SimpleDateFormat("EEE, MMM d", Locale.getDefault())

    fun start() {
        val maximum = IntArray(1)
        GL.glGetIntegerv(GL.GL_MAX_TEXTURE_SIZE, maximum, 0)
        check(layout.width <= maximum[0] && layout.height <= maximum[0]) { "dashboard texture exceeds GL limit" }
        val vs = compile(GL.GL_VERTEX_SHADER, ProjectionGlass.VERTEX)
        var fs = 0
        try {
            fs =
                compile(
                    GL.GL_FRAGMENT_SHADER,
                    ProjectionGlass.FRAGMENT,
                )
            program = GL.glCreateProgram()
            GL.glAttachShader(program, vs)
            GL.glAttachShader(program, fs)
            GL.glLinkProgram(program)
            val status = IntArray(1)
            GL.glGetProgramiv(program, GL.GL_LINK_STATUS, status, 0)
            check(status[0] != 0) { GL.glGetProgramInfoLog(program) }
        } finally {
            GL.glDeleteShader(vs)
            if (fs != 0) GL.glDeleteShader(fs)
        }
        val ids = IntArray(1)
        GL.glGenTextures(1, ids, 0)
        texture = ids[0]
        check(texture != 0)
        GL.glBindTexture(GL.GL_TEXTURE_2D, texture)
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR)
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR)
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE)
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE)
        p = GL.glGetAttribLocation(program, "p")
        t = GL.glGetAttribLocation(program, "t")
        sampler = GL.glGetUniformLocation(program, "s")
        brightness = GL.glGetUniformLocation(program, "reveal")
        wallpaperSampler = GL.glGetUniformLocation(program, "wall")
        aspectLoc = GL.glGetUniformLocation(program, "aspect")
        pixelLoc = GL.glGetUniformLocation(program, "pixel")
        darkLoc = GL.glGetUniformLocation(program, "dark")
        pressRectLoc = GL.glGetUniformLocation(program, "pressed")
        pressureLoc = GL.glGetUniformLocation(program, "pressure")
        focusLoc = GL.glGetUniformLocation(program, "focused")
        cardLocations = IntArray(3) { GL.glGetUniformLocation(program, "card$it") }
        GL.glGenTextures(1, ids, 0)
        wallpaper = ids[0]
        check(wallpaper != 0)
        GL.glActiveTexture(GL.GL_TEXTURE1)
        GL.glBindTexture(GL.GL_TEXTURE_2D, wallpaper)
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR)
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR)
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE)
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE)
        night = isNight()
        desiredNight = night
        uploadWallpaper()
        GL.glActiveTexture(GL.GL_TEXTURE0)
        GL.glBindTexture(GL.GL_TEXTURE_2D, texture)
        val initial = snapshot()
        val full = Bitmap.createBitmap(layout.width, layout.height, Bitmap.Config.ARGB_8888)
        try {
            canvas = Canvas(full)
            renderBase()
            renderRail(initial)
            renderPage(initial)
            GLUtils.texImage2D(GL.GL_TEXTURE_2D, 0, full, 0)
            check(GL.glGetError() == GL.GL_NO_ERROR) { "dashboard initial upload failed" }
            uploadedPixels += layout.width.toLong() * layout.height
            textureUpdates++
            lastKey = initial.key
            displayedNavigation = initial.navigation
            displayedCall = initial.call
            displayedMedia = initial.now.takeIf { layout.showsMedia }
            displayedCapabilities = initial.key.capabilities
        } finally {
            canvas = Canvas()
            full.recycle()
        }
        if (layout.shell && !layout.fullContent) {
            projectionNavigationNotices.attach(navigationOwner)
            projectionCallNotices.attach(navigationOwner)
        }
    }

    private fun isNight(): Boolean =
        appearanceSource().night(
            ProjectionThemePolicy.isNight(
                runCatching { systemNight() }.getOrNull(),
                java.util.Calendar
                    .getInstance()
                    .get(java.util.Calendar.HOUR_OF_DAY),
            ),
        )

    fun animating(): Boolean = transitionStart >= 0 || pressMoving

    private fun updatePress(
        target: ProjectionRect?,
        now: Long,
    ) {
        if (target != pressTarget) {
            pressFrom = if (target != null && target != pressRect) 0f else pressAmount
            if (target != null) pressRect = target
            pressTarget = target
            pressStart = now
            pressMoving = true
        }
        val f = ProjectionMotion.pressEase(now - pressStart)
        pressAmount = pressFrom + ((if (pressTarget == null) 0f else 1f) - pressFrom) * f
        if (f >= 1f) {
            pressMoving = false
            if (pressTarget == null) pressRect = null
        }
    }

    fun needsRefresh(
        next: ProjectedDashboardLayout,
        nowMs: Long,
        nextSourceStatus: ProjectionSourceStatus,
        pressed: ProjectionRect?,
        focused: ProjectionRect?,
    ): Boolean {
        if (next !== layout ||
            nextSourceStatus != sourceStatus ||
            pressed != pressTarget ||
            focused != focusBounds ||
            animating()
        ) {
            return true
        }
        if (lastPoll < 0 || nowMs - lastPoll >= 250) {
            lastPoll = nowMs
            pendingSnapshot = snapshot()
            desiredNight = isNight()
        }
        if (desiredNight != night || appearanceSource() != wallpaperAppearance) return true
        val key = pendingSnapshot?.key ?: return false
        val dirty = key.changesFrom(lastKey)
        val widgetsDirty = layout.page == ProjectionPage.WIDGETS && key.widgetsChangedFrom(lastKey)
        val navigationDirty = layout.navigationStatus != null && pendingSnapshot?.navigation != displayedNavigation
        val callDirty = pendingSnapshot?.call != displayedCall
        return dirty.rail || callDirty || (layout.showsMedia && (dirty.panel || dirty.progress)) || widgetsDirty || navigationDirty
    }

    fun draw(
        next: ProjectedDashboardLayout,
        nextSourceStatus: ProjectionSourceStatus,
        pressed: ProjectionRect?,
        focused: ProjectionRect?,
    ) {
        GL.glViewport(0, 0, layout.width, layout.height)
        GL.glUseProgram(program)
        GL.glActiveTexture(GL.GL_TEXTURE0)
        GL.glBindTexture(GL.GL_TEXTURE_2D, texture)
        val now = SystemClock.uptimeMillis()
        val pageChanged = layout !== next
        needsRefresh(next, now, nextSourceStatus, pressed, focused)
        val nightNow = desiredNight
        val nightChanged = nightNow != night
        if (pageChanged || nightNow != night) {
            layout = next
            if (pageChanged) cardUniforms = panelUniforms()
            if (nightNow != night) {
                night = nightNow
                GL.glActiveTexture(GL.GL_TEXTURE0)
                GL.glBindTexture(GL.GL_TEXTURE_2D, texture)
            }
            if (pageChanged) {
                pressRect = null
                pressTarget = null
                pressAmount = 0f
                pressFrom = 0f
                pressMoving = false
            }
            sourceStatus = nextSourceStatus
            if (pageChanged) transitionStart = now
            railBitmap?.recycle()
            railBitmap = null
            panelBitmap?.recycle()
            panelBitmap = null
            progressBitmap?.recycle()
            progressBitmap = null
            navigationBitmap?.recycle()
            navigationBitmap = null
            val current = snapshot()
            val pixels = Bitmap.createBitmap(layout.width, layout.height, Bitmap.Config.ARGB_8888)
            try {
                canvas = Canvas(pixels)
                renderBase()
                renderRail(current)
                renderPage(current)
                GLUtils.texSubImage2D(GL.GL_TEXTURE_2D, 0, 0, 0, pixels)
                check(GL.glGetError() == GL.GL_NO_ERROR) { "shell upload failed" }
                uploadedPixels += layout.width.toLong() * layout.height
                textureUpdates++
                lastKey = current.key
                displayedNavigation = current.navigation
                displayedCall = current.call
                displayedMedia = current.now.takeIf { layout.showsMedia }
                displayedCapabilities = current.key.capabilities
            } finally {
                canvas = Canvas()
                pixels.recycle()
            }
            pendingSnapshot = null
        } else {
            val sourceChanged = sourceStatus != nextSourceStatus
            sourceStatus = nextSourceStatus
            needsRefresh(layout, now, nextSourceStatus, pressed, focused)
            val current = pendingSnapshot ?: if (sourceChanged) snapshot() else null
            current?.let {
                val dirty = it.key.changesFrom(lastKey)
                if (dirty.rail || sourceChanged || current.call != displayedCall) {
                    val r = layout.rail
                    val pixels = railBitmap ?: Bitmap.createBitmap(r.width, r.height, Bitmap.Config.ARGB_8888).also { railBitmap = it }
                    uploadRegion(r, pixels) { renderRail(current) }
                }
                if (sourceChanged || it.navigation != displayedNavigation) {
                    layout.navigationStatus?.let { r ->
                        val pixels =
                            navigationBitmap ?: Bitmap
                                .createBitmap(r.width, r.height, Bitmap.Config.ARGB_8888)
                                .also { navigationBitmap = it }
                        uploadRegion(r, pixels) { renderNavigationStatus(current.navigation) }
                    }
                }
                val widgetsDirty = layout.page == ProjectionPage.WIDGETS && it.key.widgetsChangedFrom(lastKey)
                if ((layout.showsMedia && dirty.panel) || widgetsDirty) {
                    val r =
                        if (layout.page == ProjectionPage.WIDGETS || layout.page == ProjectionPage.MUSIC) {
                            layout.workspace
                        } else {
                            layout.panel
                        }
                    val pixels = panelBitmap ?: Bitmap.createBitmap(r.width, r.height, Bitmap.Config.ARGB_8888).also { panelBitmap = it }
                    uploadRegion(r, pixels) { renderPage(current) }
                    displayedMedia = current.now.takeIf { layout.showsMedia }
                    displayedCapabilities = current.key.capabilities
                } else if (layout.showsMedia && dirty.progress) {
                    val r = progressBounds
                    val pixels =
                        progressBitmap ?: Bitmap
                            .createBitmap(r.width, r.height, Bitmap.Config.ARGB_8888)
                            .also { progressBitmap = it }
                    uploadRegion(r, pixels) { renderProgress(current) }
                }
                lastKey = current.key
                displayedNavigation = current.navigation
                displayedCall = current.call
                pendingSnapshot = null
            }
        }
        val accent = if (layout.page == ProjectionPage.MUSIC) accentFor(displayedMedia?.art) else null
        val appearance = appearanceSource()
        if (nightChanged || accent != wallpaperAccent || appearance != wallpaperAppearance) {
            wallpaperAccent = accent
            wallpaperAppearance = appearance
            uploadWallpaper()
            GL.glActiveTexture(GL.GL_TEXTURE0)
            GL.glBindTexture(GL.GL_TEXTURE_2D, texture)
        }
        val fraction = if (transitionStart < 0) 1f else ProjectionMotion.ease(now - transitionStart, ProjectionMotion.PAGE_MS)
        if (fraction >= 1f) transitionStart = -1L
        updatePress(pressed.takeUnless { pageChanged }, now)
        GL.glUniform1f(brightness, .25f + .75f * fraction)
        GL.glActiveTexture(GL.GL_TEXTURE1)
        GL.glBindTexture(GL.GL_TEXTURE_2D, wallpaper)
        GL.glUniform1i(wallpaperSampler, 1)
        GL.glActiveTexture(GL.GL_TEXTURE0)
        GL.glUniform1f(aspectLoc, layout.width.toFloat() / layout.height)
        GL.glUniform1f(pixelLoc, 1f / layout.height)
        GL.glUniform1f(darkLoc, if (night) 1f else 0f)
        for (i in cardLocations.indices) {
            GL.glUniform4fv(cardLocations[i], 1, cardUniforms[i], 0)
        }
        if (lastPressUniformRect != pressRect) {
            lastPressUniformRect = pressRect
            pressUniform = ProjectionGlass.normalized(pressRect, layout.height)
        }
        GL.glUniform4fv(pressRectLoc, 1, pressUniform, 0)
        GL.glUniform1f(pressureLoc, pressAmount)
        if (focused != focusBounds) {
            focusBounds = focused
            focusUniform = ProjectionGlass.normalized(focused, layout.height)
        }
        GL.glUniform4fv(focusLoc, 1, focusUniform, 0)
        GL.glEnableVertexAttribArray(p)
        GL.glEnableVertexAttribArray(t)
        positions.position(0)
        uv.position(0)
        GL.glVertexAttribPointer(p, 2, GL.GL_FLOAT, false, 0, positions)
        GL.glVertexAttribPointer(t, 2, GL.GL_FLOAT, false, 0, uv)
        GL.glUniform1i(sampler, 0)
        GL.glDrawArrays(GL.GL_TRIANGLE_STRIP, 0, 4)
        GL.glDisableVertexAttribArray(p)
        GL.glDisableVertexAttribArray(t)
    }

    private fun snapshot(): Snapshot {
        val access = MediaSessionsState.accessGranted
        val now = MediaSessionsState.nowPlaying.takeIf { access }
        val at = Date()
        val zone = java.util.TimeZone.getDefault()
        clock.timeZone = zone
        date.timeZone = zone
        val widgets =
            if (layout.page == ProjectionPage.WIDGETS) {
                widgetSampler.sample(SystemClock.elapsedRealtime(), runtimeFps(), readPhone)
            } else {
                null
            }
        val duration = now?.durationMs ?: 0L
        val position = now?.displayPositionAt(SystemClock.elapsedRealtime()) ?: 0L
        val playbackTime =
            if (access && now != null && now.positionMs >= 0L) {
                ProjectionPlaybackTime.from(position, duration)
            } else {
                null
            }
        val progress =
            if (playbackTime != null) {
                (position.toDouble() / duration * (layout.panel.width * .82f)).toInt()
            } else {
                -1
            }
        return Snapshot(
            DashboardVisualKey(
                clock.format(at),
                date.format(at),
                now?.title,
                now?.artist,
                now?.playing == true,
                access,
                progress,
                now?.art,
                now?.sessionToken,
                widgets,
                playbackTime,
                now?.projectionCapabilities() ?: ProjectionMediaCapabilities.NONE,
            ),
            now,
            projectionNavigationNotices.snapshot(navigationOwner).takeIf { layout.navigationStatus != null },
            projectionCallNotices.snapshot(navigationOwner).takeIf { layout.shell && !layout.fullContent },
        )
    }

    private fun uploadRegion(
        bounds: ProjectionRect,
        pixels: Bitmap,
        render: () -> Unit,
    ) {
        canvas = Canvas(pixels)
        canvas.translate(-bounds.left.toFloat(), -bounds.top.toFloat())
        try {
            renderBase()
            render()
            GLUtils.texSubImage2D(GL.GL_TEXTURE_2D, 0, bounds.left, bounds.top, pixels)
            check(GL.glGetError() == GL.GL_NO_ERROR) { "dashboard region upload failed" }
            uploadedPixels += bounds.width.toLong() * bounds.height
            textureUpdates++
        } finally {
            canvas = Canvas()
        }
    }

    private fun rect(r: ProjectionRect) = RectF(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat())

    private fun label(
        value: String,
        x: Float,
        baseline: Float,
        size: Float,
        maxWidth: Float,
        color: Int = foreground,
        bold: Boolean = false,
    ) {
        textPaint.textSize = size
        textPaint.color = color
        textPaint.typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
        canvas.drawText(
            TextUtils.ellipsize(value, textPaint, maxWidth.coerceAtLeast(1f), TextUtils.TruncateAt.END).toString(),
            x,
            baseline,
            textPaint,
        )
    }

    // UI uploads contain only premultiplied foreground pixels. Clearing dirty regions is essential.
    private fun renderBase() {
        canvas.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
    }

    private fun accentFor(art: Bitmap?): Int? {
        if (sampledArt === art) return albumAccent
        sampledArt = art
        albumAccent =
            if (art == null || art.isRecycled) {
                null
            } else {
                runCatching {
                    val samples =
                        IntArray(25) { index ->
                            art.getPixel((art.width - 1) * (index % 5) / 4, (art.height - 1) * (index / 5) / 4)
                        }
                    ProjectionAlbumPalette.accent(samples)
                }.getOrNull()
            }
        return albumAccent
    }

    private fun uploadWallpaper() {
        val w = (layout.width / 4).coerceAtLeast(1)
        val h = (layout.height / 4).coerceAtLeast(1)
        val image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            wallpaperAppearance.draw(Canvas(image), w, h, night, wallpaperAccent)
            GL.glActiveTexture(GL.GL_TEXTURE1)
            GL.glBindTexture(GL.GL_TEXTURE_2D, wallpaper)
            GLUtils.texImage2D(GL.GL_TEXTURE_2D, 0, image, 0)
            check(GL.glGetError() == GL.GL_NO_ERROR) { "wallpaper upload failed" }
            uploadedPixels += w.toLong() * h
            textureUpdates++
        } finally {
            image.recycle()
        }
    }

    private fun renderRail(snapshot: Snapshot) {
        val h = layout.height.toFloat()
        val rail = layout.rail
        val railX = rail.left + rail.width * .10f
        label(snapshot.key.clock, railX, rail.top + h * .085f, rail.width * .26f, rail.width * .8f, bold = true)
        // Connection indicator is local composition status, not claimed GPS or phone signal.
        paint.color = sourceColor()
        canvas.drawCircle(rail.left + rail.width * .5f, rail.top + h * .13f, rail.width * .065f, paint)
        val call = ProjectionCallNoticePolicy.visible(snapshot.call, sourceStatus)
        val status =
            when (call) {
                ProjectionCallNotice.INCOMING -> if (chinese) "来电" else "CALL"
                ProjectionCallNotice.ONGOING -> if (chinese) "通话" else "ON CALL"
                null -> sourceLabel()
            }
        val statusColor =
            if (call == null) {
                foreground
            } else if (night) {
                0xFF71E6B2.toInt()
            } else {
                0xFF217C53.toInt()
            }
        label(status, railX, rail.top + h * .20f, rail.width * .19f, rail.width * .8f, statusColor, call != null)
        for ((page, bounds) in layout.dock) icon(page, bounds, page == layout.page)
    }

    private fun pageName(page: ProjectionPage): String =
        when (page) {
            ProjectionPage.DASHBOARD -> if (chinese) "仪表盘" else "Dashboard"
            ProjectionPage.HOME -> if (chinese) "主页" else "Home"
            ProjectionPage.NAVIGATION -> if (chinese) "导航画面" else "Navigation feed"
            ProjectionPage.MUSIC -> if (chinese) "音乐" else "Music"
            ProjectionPage.WIDGETS -> if (chinese) "小组件" else "Widgets"
        }

    private fun blendWhite(color: Int): Int =
        Color.rgb(
            Color.red(color) + (255 - Color.red(color)) / 3,
            Color.green(color) + (255 - Color.green(color)) / 3,
            Color.blue(color) + (255 - Color.blue(color)) / 3,
        )

    private fun icon(
        page: ProjectionPage,
        bounds: ProjectionRect,
        active: Boolean,
        tile: Boolean = false,
    ) {
        val b = rect(bounds)
        val size = minOf(b.width() * .76f, b.height() * (if (tile) .62f else .86f))
        val cx = b.centerX()
        val cy = if (tile) b.top + b.height() * .39f else b.centerY()
        val d = size / 2
        val r = RectF(cx - d, cy - d, cx + d, cy + d)
        paint.color =
            when (page) {
                ProjectionPage.NAVIGATION -> 0xFF187CF3.toInt()
                ProjectionPage.MUSIC -> 0xFFCF3865.toInt()
                ProjectionPage.WIDGETS -> 0xFF387D8E.toInt()
                else -> if (night) 0xFF56728F.toInt() else 0xFF587B9C.toInt()
            }
        val iconColor = paint.color
        paint.shader =
            LinearGradient(
                r.left,
                r.top,
                r.right,
                r.bottom,
                intArrayOf(blendWhite(iconColor), iconColor),
                null,
                Shader.TileMode.CLAMP,
            )
        canvas.drawRoundRect(r, d * .38f, d * .38f, paint)
        paint.shader = null
        if (active) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = (d * .08f).coerceAtLeast(1f)
            paint.color = Color.WHITE
            canvas.drawRoundRect(r, d * .38f, d * .38f, paint)
            paint.style = Paint.Style.FILL
        }
        paint.color = Color.WHITE
        when (page) {
            ProjectionPage.NAVIGATION -> {
                val path =
                    android.graphics.Path().apply {
                        moveTo(cx, cy - d * .65f)
                        lineTo(cx + d * .55f, cy + d * .52f)
                        lineTo(cx, cy + d * .27f)
                        lineTo(cx - d * .55f, cy + d * .52f)
                        close()
                    }
                canvas.drawPath(path, paint)
            }
            ProjectionPage.MUSIC -> {
                canvas.drawRect(cx + d * .12f, cy - d * .55f, cx + d * .27f, cy + d * .36f, paint)
                canvas.drawOval(RectF(cx - d * .40f, cy + d * .12f, cx + d * .27f, cy + d * .57f), paint)
                canvas.drawRect(cx + d * .12f, cy - d * .55f, cx + d * .65f, cy - d * .38f, paint)
            }
            else -> {
                val n = if (page == ProjectionPage.DASHBOARD) 1 else 2
                if (n == 1) {
                    canvas.drawRoundRect(cx - d * .64f, cy - d * .55f, cx + d * .12f, cy + d * .55f, d * .13f, d * .13f, paint)
                    for (i in 0..1) {
                        canvas.drawRoundRect(
                            cx + d * .25f,
                            cy - d * .55f + i * d * .62f,
                            cx + d * .65f,
                            cy - d * .04f + i * d * .62f,
                            d * .10f,
                            d * .10f,
                            paint,
                        )
                    }
                } else {
                    for (i in 0..3) {
                        val x = cx - d * .62f + (i % 2) * d * .70f
                        val y = cy - d * .62f + (i / 2) * d * .70f
                        canvas.drawRoundRect(x, y, x + d * .53f, y + d * .53f, d * .14f, d * .14f, paint)
                    }
                }
            }
        }
        if (tile) {
            val name = pageName(page)
            val sizeText = minOf(layout.height * .045f, b.width() * .15f)
            textPaint.textSize = sizeText
            label(
                name,
                b.left + (b.width() - textPaint.measureText(name)).coerceAtLeast(0f) / 2,
                b.bottom - b.height() * .12f,
                sizeText,
                b.width(),
            )
        }
    }

    private fun renderPage(snapshot: Snapshot) {
        val w = layout.workspace
        val h = layout.height.toFloat()
        when (layout.page) {
            ProjectionPage.DASHBOARD, ProjectionPage.MUSIC -> renderPanel(snapshot)
            ProjectionPage.NAVIGATION -> {
                if (layout.showsMedia) renderPanel(snapshot)
                renderNavigationStatus(snapshot.navigation)
            }
            ProjectionPage.HOME -> {
                label(pageName(layout.page), w.left + h * .06f, w.top + h * .12f, h * .065f, w.width - h * .12f, bold = true)
                for ((page, bounds) in layout.tiles) icon(page, bounds, false, true)
            }
            ProjectionPage.WIDGETS -> {
                renderWidgets(snapshot)
            }
        }
    }

    private fun sourceColor(): Int =
        when (sourceStatus) {
            ProjectionSourceStatus.UPDATING -> if (night) 0xFF71E6B2.toInt() else 0xFF217C53.toInt()
            ProjectionSourceStatus.RECOVERING -> if (night) 0xFFFFC56A.toInt() else 0xFF995700.toInt()
            else -> if (night) 0xFFC0D7EF.toInt() else 0xFF425B76.toInt()
        }

    private fun sourceLabel(): String =
        when (sourceStatus) {
            ProjectionSourceStatus.WAITING -> if (chinese) "等待" else "WAIT"
            ProjectionSourceStatus.UPDATING -> if (chinese) "更新" else "FRAME"
            ProjectionSourceStatus.STILL -> if (chinese) "静止" else "STILL"
            ProjectionSourceStatus.RECOVERING -> if (chinese) "恢复中" else "SYNC"
        }

    private fun renderNavigationStatus(notice: ProjectionNavigationNotice?) {
        val r = layout.navigationStatus ?: return
        val pad = r.height * .18f
        val x = r.left + pad
        val radius = r.height * .22f
        paint.color = if (night) 0xB229405D.toInt() else 0xB2FFFFFF.toInt()
        canvas.drawRoundRect(rect(r), radius, radius, paint)
        paint.color = sourceColor()
        canvas.drawCircle(x + r.height * .06f, r.top + r.height * .32f, r.height * .045f, paint)
        if (notice != null && (sourceStatus == ProjectionSourceStatus.UPDATING || sourceStatus == ProjectionSourceStatus.STILL)) {
            val provider = notice.provider.substringBefore(" / ").takeIf { chinese } ?: notice.provider.substringAfter(" / ")
            val content = listOf(notice.title, notice.body).filter { it.isNotEmpty() }.joinToString(" · ")
            val title = if (chinese) "$provider · 导航通知" else "$provider · Navigation notice"
            label(
                title,
                x + r.height * .19f,
                r.top + r.height * .34f,
                r.height * .20f,
                r.width - pad * 2 - r.height * .19f,
                bold = true,
            )
            label(content, x, r.top + r.height * .75f, r.height * .29f, r.width - pad * 2)
            return
        }
        val titleX = x + r.height * .19f
        val title = if (chinese) "导航源 · ${sourceLabel()}" else "Source · ${sourceLabel()}"
        label(title, titleX, r.top + r.height * .43f, r.height * .24f, r.right - titleX - pad, bold = true)
        label(layout.sourceResolution, x, r.top + r.height * .79f, r.height * .23f, r.width - pad * 2, secondary)
    }

    private fun renderWidgets(snapshot: Snapshot) {
        val cards = layout.widgetCards
        if (cards.size != 2) return
        val h = layout.height.toFloat()
        val left = cards[0]
        val right = cards[1]
        val status = snapshot.key.widgets
        val phone = status?.phone
        val percent = phone?.batteryPercent
        val pad = h * .045f
        val lx = left.left + pad
        val rx = right.left + pad
        val lw = left.width - pad * 2
        val rw = right.width - pad * 2

        fun y(
            card: ProjectionRect,
            fraction: Float,
        ) = card.top + card.height * fraction
        label(if (chinese) "本地时间" else "LOCAL TIME", lx, y(left, .12f), h * .04f, lw, secondary, true)
        label(snapshot.key.clock, lx, y(left, .38f), minOf(h * .17f, lw * .27f), lw, bold = true)
        label(if (chinese) "日历" else "CALENDAR", lx, y(left, .60f), h * .04f, lw, secondary, true)
        label(snapshot.key.date, lx, y(left, .76f), minOf(h * .085f, lw * .14f), lw, bold = true)
        label(if (chinese) "手机电量" else "PHONE BATTERY", rx, y(right, .12f), h * .04f, rw, secondary, true)
        label(percent?.let { "$it%" } ?: "—", rx, y(right, .34f), h * .13f, rw, bold = true)
        val barTop = y(right, .39f)
        val barBottom = barTop + h * .018f
        paint.color = if (night) 0xFF526985.toInt() else 0xFFA9BED3.toInt()
        canvas.drawRoundRect(rx, barTop, rx + rw, barBottom, h * .009f, h * .009f, paint)
        if (percent != null && percent > 0) {
            paint.color = if (percent <= 15) 0xFFDA7955.toInt() else 0xFF35A777.toInt()
            canvas.drawRoundRect(rx, barTop, rx + rw * percent / 100f, barBottom, h * .009f, h * .009f, paint)
        }
        val charge =
            when (phone?.charging) {
                true -> if (chinese) "充电中" else "Charging"
                false -> if (chinese) "未充电" else "Not charging"
                null -> if (chinese) "状态未知" else "Unavailable"
            }
        label(charge, rx, y(right, .49f), h * .04f, rw, secondary)
        label(if (chinese) "投屏调度目标" else "PACING TARGET", rx, y(right, .65f), h * .04f, rw, secondary, true)
        label(status?.targetFps?.let { "$it FPS" } ?: "—", rx, y(right, .85f), minOf(h * .12f, rw * .19f), rw, bold = true)
    }

    private fun renderPanel(snapshot: Snapshot) {
        val h = layout.height.toFloat()
        val radius = h * .035f
        val p = layout.panel
        val x = p.left + p.width * .09f
        val available = p.width * .82f
        val now = snapshot.now
        val title =
            now?.title?.takeIf { it.isNotBlank() } ?: when {
                !snapshot.key.hasAccess -> if (chinese) "媒体信息不可用" else "Media info unavailable"
                now != null -> if (chinese) "曲目信息不可用" else "Track details unavailable"
                else -> if (chinese) "暂无播放" else "No active media"
            }
        label(
            if (chinese) "正在播放" else "NOW PLAYING",
            x,
            p.top + p.height * .09f,
            minOf(p.width * .072f, h * .05f),
            available,
            secondary,
            true,
        )
        val independentMusic = layout.musicArt
        val artSize = independentMusic?.width?.toFloat() ?: minOf(p.width * .62f, p.height * .30f)
        val artX = independentMusic?.left?.toFloat() ?: (p.left + (p.width - artSize) / 2)
        val artY = independentMusic?.top?.toFloat() ?: (p.top + p.height * .14f)
        val artRect = RectF(artX, artY, artX + artSize, artY + artSize)
        paint.color = 0xFF354F78.toInt()
        canvas.drawRoundRect(artRect, radius, radius, paint)
        val art = now?.art
        if (art != null && !art.isRecycled) {
            canvas.save()
            val clip = android.graphics.Path().apply { addRoundRect(artRect, radius, radius, android.graphics.Path.Direction.CW) }
            canvas.clipPath(clip)
            try {
                runCatching { canvas.drawBitmap(art, null, artRect, paint) }
            } finally {
                canvas.restore()
            }
        } else {
            label("♪", artX + artSize * .31f, artY + artSize * .70f, artSize * .55f, artSize * .65f)
        }
        val titleY = if (independentMusic != null) .38f else .53f
        val artistY = if (independentMusic != null) .48f else .61f
        label(title, x, p.top + p.height * titleY, minOf(p.width * .085f, h * .065f), available, bold = true)
        label(now?.artist.orEmpty(), x, p.top + p.height * artistY, minOf(p.width * .067f, h * .045f), available, secondary)
        renderProgress(snapshot)
        for ((action, bounds) in layout.controls) {
            val b = rect(bounds)
            val cx = b.centerX()
            val cy = b.centerY()
            val r = minOf(b.width(), b.height()) * .37f
            val enabled = snapshot.key.capabilities.allows(action)
            paint.color =
                if (!enabled) {
                    0xFF8793A1.toInt()
                } else if (action == DashboardAction.PLAY_PAUSE) {
                    0xFFEDF5FF.toInt()
                } else {
                    0xFF385477.toInt()
                }
            canvas.drawCircle(cx, cy, r, paint)
            paint.color =
                if (!enabled) {
                    0xFF465463.toInt()
                } else if (action == DashboardAction.PLAY_PAUSE) {
                    0xFF18304D.toInt()
                } else {
                    Color.WHITE
                }
            val d = r * .45f
            if (action == DashboardAction.PLAY_PAUSE && now?.playing == true) {
                canvas.drawRect(cx - d, cy - d, cx - d * .35f, cy + d, paint)
                canvas.drawRect(cx + d * .35f, cy - d, cx + d, cy + d, paint)
            } else {
                val direction = if (action == DashboardAction.PREVIOUS) -1 else 1
                val triangle =
                    android.graphics.Path().apply {
                        moveTo(cx - direction * d * .75f, cy - d)
                        lineTo(cx + direction * d, cy)
                        lineTo(cx - direction * d * .75f, cy + d)
                        close()
                    }
                canvas.drawPath(triangle, paint)
                if (action != DashboardAction.PLAY_PAUSE) {
                    val bar = cx + direction * d * 1.15f
                    canvas.drawRect(bar - d * .12f, cy - d, bar + d * .12f, cy + d, paint)
                }
            }
        }
        label(snapshot.key.date, x, p.top + p.height * .96f, minOf(p.width * .061f, h * .04f), available, secondary)
    }

    private fun renderProgress(snapshot: Snapshot) {
        val progress = snapshot.key.progressPixels
        if (progress < 0) return
        val p = layout.panel
        val x = p.left + p.width * .09f
        val y = p.top + p.height * .66f
        val available = p.width * .82f
        paint.color = if (night) 0xFF72839E.toInt() else 0xFFB6C9DC.toInt()
        canvas.drawRoundRect(x, y, x + available, y + layout.height * .008f, 3f, 3f, paint)
        if (progress > 0) {
            paint.color = if (night) Color.WHITE else 0xFF1261AC.toInt()
            canvas.drawRoundRect(x, y, x + progress.coerceAtMost(available.toInt()), y + layout.height * .008f, 3f, 3f, paint)
        }
        snapshot.key.playbackTime?.let { time ->
            val size = minOf(layout.height * .024f, p.height * .034f)
            val baseline = p.top + p.height * .705f
            val halfWidth = available * .48f
            label(time.elapsed, x, baseline, size, halfWidth, secondary)
            textPaint.textSize = size
            val duration = TextUtils.ellipsize(time.duration, textPaint, halfWidth, TextUtils.TruncateAt.END).toString()
            label(duration, x + available - textPaint.measureText(duration), baseline, size, halfWidth, secondary)
        }
    }

    fun release() {
        projectionNavigationNotices.detach(navigationOwner)
        projectionCallNotices.detach(navigationOwner)
        displayedNavigation = null
        displayedCall = null
        pendingSnapshot = null
        if (texture != 0) GL.glDeleteTextures(1, intArrayOf(texture), 0)
        if (wallpaper != 0) GL.glDeleteTextures(1, intArrayOf(wallpaper), 0)
        if (program != 0) GL.glDeleteProgram(program)
        railBitmap?.recycle()
        panelBitmap?.recycle()
        progressBitmap?.recycle()
        navigationBitmap?.recycle()
        navigationBitmap = null
        railBitmap = null
        panelBitmap = null
        progressBitmap = null
    }

    private fun compile(
        type: Int,
        source: String,
    ): Int {
        val id = GL.glCreateShader(type)
        GL.glShaderSource(id, source)
        GL.glCompileShader(id)
        val ok = IntArray(1)
        GL.glGetShaderiv(id, GL.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val message = GL.glGetShaderInfoLog(id)
            GL.glDeleteShader(id)
            error(message)
        }
        return id
    }

    private fun buffer(vararg values: Float) =
        ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(values)
            position(0)
        }
}
