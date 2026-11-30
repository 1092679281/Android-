package com.mcarplay.app.video

/** Shared pixel geometry for rendering and single-pointer input. Coordinates are top-left based. */
internal data class ProjectionRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width get() = right - left
    val height get() = bottom - top

    fun contains(
        x: Int,
        y: Int,
    ) = x in left until right && y in top until bottom
}

internal enum class DashboardAction { PREVIOUS, PLAY_PAUSE, NEXT }

internal enum class ProjectionPage { DASHBOARD, HOME, NAVIGATION, MUSIC, WIDGETS }

/** Track the local frame that was actually written to the video socket, not a receiver ACK. */
internal class ProjectionPageState<T>(
    initial: ProjectedDashboardLayout,
) {
    @Volatile var requested = initial
        private set

    data class RenderState(
        val layout: ProjectedDashboardLayout,
        val focus: ProjectionFocusTarget?,
        val generation: Long,
    )

    enum class Confirmation { CURRENT, OBSOLETE, UNKNOWN }

    private data class Frame<T>(
        val state: RenderState,
        val media: T?,
        val capabilities: ProjectionMediaCapabilities,
    )

    private var generation = 0L
    private var focus: ProjectionFocusTarget? = null

    @Synchronized fun renderState() = RenderState(requested, focus, generation)

    @Synchronized fun clearFocus(): Boolean {
        if (focus == null) return false
        focus = null
        return true
    }

    @Synchronized fun moveFocus(direction: ProjectionDirection): Boolean {
        if (requested.fullContent || !requested.shell || sent?.state?.layout !== requested) return false
        val next = ProjectionFocus.move(requested, focus, direction, sentCapabilities()) ?: return false
        if (next == focus) return false
        focus = next
        return true
    }

    @Synchronized fun confirmedFocus(): ProjectionFocusTarget? =
        focus?.takeIf { target ->
            sent?.state?.layout === requested &&
                sent?.state?.focus == target &&
                (target.action?.let { sentCapabilities().allows(it) } != false)
        }

    private val frames = LinkedHashMap<Long, Frame<T>>()
    private var sent: Frame<T>? = null
    private var lastSentPts = Long.MIN_VALUE

    @Synchronized fun select(page: ProjectionPage): Boolean {
        if (requested.fullContent || requested.page == page || sent?.state?.layout !== requested) return false
        requested = requested.withPage(page)
        focus = null
        return true
    }

    @Synchronized
    fun submit(
        state: RenderState,
        ptsUs: Long,
        media: T?,
        capabilities: ProjectionMediaCapabilities = ProjectionMediaCapabilities.ALL,
    ) {
        // Preserve the generation captured before GL drawing, including obsolete frames.
        frames[ptsUs] = Frame(state, media, capabilities)
        while (frames.size > 64) frames.remove(frames.keys.first())
    }

    @Synchronized
    fun confirmSent(ptsUs: Long): Confirmation {
        if (ptsUs <= lastSentPts) return Confirmation.OBSOLETE
        lastSentPts = ptsUs
        val frame = frames[ptsUs]
        frames.entries.removeAll { it.key <= ptsUs }
        sent = frame?.takeIf { it.state.generation == generation }
        if (focus?.action?.let { !sentCapabilities().allows(it) } == true) focus = null
        return when {
            frame == null -> Confirmation.UNKNOWN
            sent == null -> Confirmation.OBSOLETE
            else -> Confirmation.CURRENT
        }
    }

    @Synchronized
    fun invalidate() {
        generation++
        sent = null
        // Keep bounded metadata for old outputs so they are not mistaken for rewritten PTS.
        focus = null
    }

    @Synchronized
    fun touchLayout(): ProjectedDashboardLayout? = sent?.state?.layout?.takeIf { it === requested }

    @Synchronized
    fun sentMedia(): T? = sent?.takeIf { it.state.layout === requested }?.media

    @Synchronized
    fun sentCapabilities(): ProjectionMediaCapabilities =
        sent?.takeIf { it.state.layout === requested }?.capabilities ?: ProjectionMediaCapabilities.NONE
}

internal class ProjectedDashboardLayout(
    val width: Int,
    val height: Int,
    private val sourceWidth: Int,
    private val sourceHeight: Int,
    private val wideReceiver: Boolean = false,
    val fullContent: Boolean = false,
    val page: ProjectionPage = ProjectionPage.DASHBOARD,
    val shell: Boolean = false,
) {
    init {
        require(supports(width, height) && sourceWidth > 0 && sourceHeight > 0)
    }

    companion object {
        fun supports(
            width: Int,
            height: Int,
        ): Boolean =
            width >= 640 &&
                height >= 360 &&
                width.toLong() * height <= 3_000_000L &&
                width.toDouble() / height in 1.2..3.5
    }

    fun withPage(next: ProjectionPage) =
        ProjectedDashboardLayout(width, height, sourceWidth, sourceHeight, wideReceiver, fullContent, next, shell)

    val showsVideo = fullContent || page == ProjectionPage.DASHBOARD || page == ProjectionPage.NAVIGATION
    val showsMedia get() = !fullContent && (page == ProjectionPage.DASHBOARD || page == ProjectionPage.MUSIC || miniPanel != null)
    private val gap = (height * 0.025).toInt().coerceAtLeast(4)
    private val railWidth = (height * if (wideReceiver) 0.15 else 0.12).toInt().coerceAtLeast(28)
    val rail = ProjectionRect(gap, gap, railWidth + gap, height - gap)
    private val panelLeft =
        if (wideReceiver) {
            // Keep media controls readable while reserving more width for the live content on ultra-wide displays.
            width - gap - minOf((width * 0.28).toInt(), (height * 0.65).toInt())
        } else {
            (width * 0.72).toInt()
        }
    val workspace = ProjectionRect(rail.right + gap, gap, width - gap, height - gap)
    val widgetCards: List<ProjectionRect> =
        if (page == ProjectionPage.WIDGETS && !fullContent) {
            val middle = workspace.left + workspace.width / 2
            listOf(
                ProjectionRect(workspace.left, workspace.top, middle - gap / 2, workspace.bottom),
                ProjectionRect(middle + gap / 2, workspace.top, workspace.right, workspace.bottom),
            )
        } else {
            emptyList()
        }
    val panel: ProjectionRect
    val miniPanel: ProjectionRect?
    val navigationStatus: ProjectionRect?
    val sourceResolution get() = "$sourceWidth × $sourceHeight"
    val musicArt: ProjectionRect?
    val content = if (page == ProjectionPage.NAVIGATION) workspace else ProjectionRect(rail.right + gap, gap, panelLeft - gap, height - gap)
    val dock =
        if (shell && !fullContent) {
            ProjectionPage.entries.mapIndexed { i, dest ->
                val top = rail.top + rail.height * 22 / 100
                val span = rail.bottom - top - gap
                dest to ProjectionRect(rail.left, top + span * i / 5, rail.right, top + span * (i + 1) / 5)
            }
        } else {
            emptyList()
        }
    val tiles =
        if (shell && page == ProjectionPage.HOME) {
            val destinations = listOf(ProjectionPage.DASHBOARD, ProjectionPage.NAVIGATION, ProjectionPage.MUSIC, ProjectionPage.WIDGETS)
            val cols = if (workspace.width >= workspace.height * 1.6) 4 else 2
            val rows = (destinations.size + cols - 1) / cols
            val top = workspace.top + workspace.height / 5
            val span = workspace.bottom - top - gap
            destinations.mapIndexed { i, dest ->
                val c = i % cols
                val r = i / cols
                dest to
                    ProjectionRect(
                        workspace.left + workspace.width * c / cols + gap,
                        top + span * r / rows + gap,
                        workspace.left + workspace.width * (c + 1) / cols - gap,
                        top + span * (r + 1) / rows - gap,
                    )
            }
        } else {
            emptyList()
        }

    fun pageAt(
        x: Int,
        y: Int,
    ): ProjectionPage? = (dock + tiles).firstOrNull { it.second.contains(x, y) }?.first

    val video: ProjectionRect
    val controls: List<Pair<DashboardAction, ProjectionRect>>

    init {
        val inset = gap / 2
        val area =
            if (fullContent) {
                ProjectionRect(0, 0, width, height)
            } else {
                ProjectionRect(content.left + inset, content.top + inset, content.right - inset, content.bottom - inset)
            }
        val fit = minOf(area.width.toDouble() / sourceWidth, area.height.toDouble() / sourceHeight)
        val w = (sourceWidth * fit).toInt().coerceIn(1, area.width)
        val h = (sourceHeight * fit).toInt().coerceIn(1, area.height)
        val spare = area.width - w
        val useMini = shell && !fullContent && page == ProjectionPage.NAVIGATION && spare >= height * .45f + gap * 2
        val x = if (useMini) area.left else area.left + spare / 2
        val y = area.top + (area.height - h) / 2
        video = ProjectionRect(x, y, x + w, y + h)
        miniPanel =
            if (useMini) {
                val left = video.right + gap
                val cardW = minOf(workspace.right - left - gap, (height * .70f).toInt())
                val cardH = minOf(workspace.height - gap * 2, (height * .76f).toInt())
                val cardX = left + (workspace.right - left - cardW) / 2
                val cardY = workspace.top + (workspace.height - cardH) / 2
                ProjectionRect(cardX, cardY, cardX + cardW, cardY + cardH)
            } else {
                null
            }
        navigationStatus =
            if (shell && !fullContent && page == ProjectionPage.NAVIGATION) {
                ProjectionNavigationStatus.card(workspace, video, miniPanel, gap / 2, height)
            } else {
                null
            }
        musicArt =
            if (page == ProjectionPage.MUSIC && !fullContent) {
                val artArea = workspace.width * 43 / 100
                val size = minOf(artArea - gap * 3, (workspace.height * .70f).toInt()).coerceAtLeast(1)
                val artX = workspace.left + (artArea - size) / 2
                val artY = workspace.top + (workspace.height - size) / 2
                ProjectionRect(artX, artY, artX + size, artY + size)
            } else {
                null
            }
        panel = miniPanel ?: if (page == ProjectionPage.MUSIC) {
            ProjectionRect(workspace.left + workspace.width * 43 / 100 + gap, workspace.top, workspace.right, workspace.bottom)
        } else {
            ProjectionRect(panelLeft, gap, width - gap, height - gap)
        }
        val top = panel.top + (panel.height * 0.72).toInt()
        val bottom = panel.top + (panel.height * 0.90).toInt()
        controls =
            if (!showsMedia) {
                emptyList()
            } else {
                DashboardAction.entries.mapIndexed { index, action ->
                    val l = panel.left + panel.width * index / 3
                    val r = panel.left + panel.width * (index + 1) / 3
                    action to ProjectionRect(l, top, r, bottom)
                }
            }
    }

    fun displayPoint(
        x: Int,
        y: Int,
        displayWidth: Int,
        displayHeight: Int,
    ): Pair<Int, Int>? {
        if (displayWidth <= 0 || displayHeight <= 0) return null

        // Preserve outside coordinates so a dock gesture crossing the boundary is cancelled.
        fun scale(
            value: Int,
            target: Int,
            source: Int,
        ): Int =
            when {
                value < 0 -> -1
                value >= source -> target
                else -> (value.toLong() * target / source).toInt()
            }
        return scale(x, width, displayWidth) to scale(y, height, displayHeight)
    }

    fun actionAt(
        x: Int,
        y: Int,
    ): DashboardAction? = controls.firstOrNull { it.second.contains(x, y) }?.first

    fun sourcePoint(
        x: Int,
        y: Int,
        targetWidth: Int,
        targetHeight: Int,
    ): Pair<Int, Int>? {
        if (!showsVideo || targetWidth <= 0 || targetHeight <= 0) return null
        return ((x.coerceIn(video.left, video.right - 1) - video.left).toLong() * targetWidth / video.width).toInt() to
            ((y.coerceIn(video.top, video.bottom - 1) - video.top).toLong() * targetHeight / video.height).toInt()
    }
}

/** Capture one gesture on its original target; never forward a dock press as an app touch. */
internal class DashboardTouchRouter {
    data class Result(
        val point: Pair<Int, Int>? = null,
        val action: DashboardAction? = null,
        val cancelSource: Boolean = false,
        val page: ProjectionPage? = null,
        val mediaIdentity: Any? = null,
    )

    private var active = false
    private var source = false
    private var action: DashboardAction? = null
    private var cancelled = false
    private var page: ProjectionPage? = null
    private var pressBounds: ProjectionRect? = null
    private var capturedLayout: ProjectedDashboardLayout? = null
    private var swipeStart: Pair<Int, Int>? = null
    private var swipeOutside = false

    @Synchronized fun pressedBounds(): ProjectionRect? = pressBounds.takeIf { active && !cancelled && !source }

    @Synchronized
    fun reset(): Boolean {
        val cancelSource = active && source
        active = false
        source = false
        action = null
        page = null
        cancelled = false
        pressBounds = null
        capturedLayout = null
        swipeStart = null
        swipeOutside = false
        return cancelSource
    }

    @Synchronized
    fun route(
        layout: ProjectedDashboardLayout,
        x: Int,
        y: Int,
        down: Boolean,
        targetWidth: Int,
        targetHeight: Int,
    ): Result {
        if (active && capturedLayout !== layout) return Result(cancelSource = reset())
        if (down && !active) {
            active = true
            capturedLayout = layout
            page = layout.pageAt(x, y)
            source = page == null && layout.showsVideo && layout.video.contains(x, y)
            action = layout.actionAt(x, y)
            pressBounds = (layout.dock + layout.tiles).firstOrNull { it.second.contains(x, y) }?.second
                ?: layout.controls.firstOrNull { it.second.contains(x, y) }?.second
            cancelled = false
            swipeOutside = false
            swipeStart =
                if (layout.shell &&
                    !layout.fullContent &&
                    !layout.showsVideo &&
                    page == null &&
                    action == null &&
                    layout.workspace.contains(x, y)
                ) {
                    x to y
                } else {
                    null
                }
        }
        if (!active) return Result()
        swipeStart?.let { start ->
            if (!layout.workspace.contains(x, y)) swipeOutside = true
            if (down) return Result()
            val dest = if (swipeOutside) null else ProjectionFocus.swipe(layout, start, x to y)
            reset()
            return Result(page = dest)
        }
        if (source) {
            val point = layout.sourcePoint(x, y, targetWidth, targetHeight)
            if (!down) reset()
            return Result(point = point)
        }
        if (layout.actionAt(x, y) != action || layout.pageAt(x, y) != page || pressBounds?.contains(x, y) == false) cancelled = true
        if (down) return Result()
        val result = Result(action = action.takeUnless { cancelled }, page = page.takeUnless { cancelled })
        reset()
        return result
    }
}
