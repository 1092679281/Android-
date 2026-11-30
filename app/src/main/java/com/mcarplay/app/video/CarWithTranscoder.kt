package com.mcarplay.app.video

import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * CarWith H.264 → 车机屏尺寸的手机端转码：硬解 → GL 拉伸 → 编码器输入 Surface。
 *
 * 帕萨特 2025（VW4211，屏 1280×720、maxFPS 40）收到 CarWith 原样透传的 1920×1140 流后，
 * 每 ~300ms 要一次关键帧、始终不出画（2026-10-31 23:52/23:59 两轮）。CarWith 不采纳请求尺寸，
 * 也不响应「要关键帧」，只能由手机把画面缩到车机声明的尺寸再编码。
 *
 * 拉伸铺满而非加黑边：触摸按「车机屏 → CarWith 画面」等比映射（mapCarLifeTouch），
 * 两边都铺满时点击位置才对得上；1.68 → 1.78 的横向拉伸约 5%。
 */
internal class CarWithTranscoder(
    private val encoderSurface: Surface,
    private val outWidth: Int,
    private val outHeight: Int,
    private val sourceWidth: Int,
    private val sourceHeight: Int,
    private val log: (String) -> Unit,
    val dashboardLayout: ProjectedDashboardLayout? = null,
    private val outputFps: Int = 30,
    private val runtimeFps: () -> Int = { outputFps },
    private val projectionPhoneStatus: () -> ProjectionPhoneStatus = { ProjectionPhoneStatus(null, null) },
    private val projectionSystemNight: () -> Boolean? = { null },
    private val projectionAppearance: () -> ProjectionAppearance = { ProjectionAppearance() },
    private val onRenderDuration: (Long) -> Unit = {},
    private val allowIdleDashboard: () -> Boolean = { true },
    /** 向 CarWith 要关键帧（解码输入断流后用；转码线程上调用，已限流）。 */
    private val requestSourceKeyFrame: () -> Unit = {},
) {
    private val running = AtomicBoolean(true)
    private val glThread = HandlerThread("carwith-transcode-gl").apply { start() }
    private val glHandler = Handler(glThread.looper)

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var dashboard: ProjectedDashboardRenderer? = null
    private val pages = dashboardLayout?.let { ProjectionPageState<com.mcarplay.app.media.MediaSessionsState.NowPlaying>(it) }

    fun touchLayout(): ProjectedDashboardLayout? = pages?.touchLayout()

    @Volatile private var pressedBounds: ProjectionRect? = null

    fun updateProjectedPress(bounds: ProjectionRect?) {
        if (pressedBounds == bounds) return
        pressedBounds = bounds
        glHandler.post { if (mayRefreshIdle()) scheduleRender() }
    }

    fun clearProjectedFocus() {
        if (pages?.clearFocus() == true) glHandler.post { if (mayRefreshIdle()) scheduleRender() }
    }

    fun moveProjectedFocus(direction: ProjectionDirection) {
        if (pages?.moveFocus(direction) == true) glHandler.post { if (mayRefreshIdle()) scheduleRender() }
    }

    fun confirmedProjectedFocus(): ProjectionFocusTarget? = pages?.confirmedFocus()

    fun selectPage(page: ProjectionPage) {
        if (pages?.select(page) == true) glHandler.post { if (mayRefreshIdle()) scheduleRender() }
    }

    fun mediaIdentity(): Any? = pages?.sentMedia()?.sessionToken

    fun mediaActionAllowed(action: DashboardAction): Boolean = pages?.sentCapabilities()?.allows(action) == true

    fun dispatchProjectedMedia(
        keyCode: Int,
        expected: Any?,
    ): Boolean {
        val media = pages?.sentMedia() ?: return false
        return expected != null &&
            expected == media.sessionToken &&
            com.mcarplay.app.media.MediaSessionsState
                .dispatchProjected(media, keyCode)
    }

    @Volatile private var inputSyncRetry = false
    private var unmatchedFrameCount = 0

    fun onProjectedFrameSent(ptsUs: Long): Boolean {
        when (pages?.confirmSent(ptsUs)) {
            ProjectionPageState.Confirmation.CURRENT -> {
                unmatchedFrameCount = 0
                return pages?.touchLayout() != null
            }
            ProjectionPageState.Confirmation.OBSOLETE -> {
                if (pages?.touchLayout() != null) return true
                inputSyncRetry = true
                glHandler.post { if (mayRefreshIdle()) scheduleRender() }
                return false
            }
            else -> Unit
        }
        updateProjectedPress(null)
        if (++unmatchedFrameCount >= 3) {
            fail("R39 encoder PTS mismatch; page input disabled")
        } else {
            inputSyncRetry = true
            log("VIDEO: R39 unmatched encoder PTS; requesting local UI resync")
            glHandler.post { if (mayRefreshIdle()) scheduleRender() }
        }
        return false
    }

    fun invalidateProjectedInput() {
        pages?.invalidate()
        inputSyncRetry = true
        updateProjectedPress(null)
    }

    private var program = 0
    private var aPositionLoc = -1
    private var aTexCoordLoc = -1
    private var uTexMatrixLoc = -1
    private var sTextureLoc = -1
    private var uTexStepXLoc = -1
    private var uTexStepYLoc = -1
    private var uUvBoundsLoc = -1
    private var uDownsampleLoc = -1
    private var textureId = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var decoderSurface: Surface? = null
    private val texMatrix = FloatArray(16)
    private val quad = floatBuffer(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val texCoords = floatBuffer(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
    private val pacer = ProjectionFramePacer(outputFps)
    private var renderScheduled = false
    private var lastTexturePts: Long? = null

    @Volatile private var lastSourceNs = 0L
    private val sourceMonitor = ProjectionSourceMonitor()

    @Volatile private var coalescedFrames = 0L

    @Volatile private var dashboardOnlyFrames = 0L

    @Volatile private var uploadedPixels = 0L

    @Volatile private var textureUpdates = 0L

    @Volatile private var maxRenderNs = 0L

    @Volatile private var fatalError: String? = null
    val failure: String? get() = fatalError
    private var renderErrors = 0
    private var latchErrors = 0
    private var decoderStartErrors = 0
    private var consecutiveInputErrors = 0
    private val renderTask =
        Runnable {
            renderScheduled = false
            try {
                renderIfDue()
            } catch (error: Exception) {
                fail("render scheduler: ${error.message}")
            }
        }
    private val idleTask =
        object : Runnable {
            override fun run() {
                if (!running.get() || failure != null) return
                if (mayRefreshIdle()) {
                    try {
                        if (needsDashboardRefresh()) scheduleRender()
                    } catch (error: Exception) {
                        fail("dashboard tick: ${error.message}")
                    }
                }
                if (running.get() && failure == null) glHandler.postDelayed(this, if (dashboard?.animating() == true) 16 else 100)
            }
        }

    private fun fail(reason: String) {
        synchronized(decoderLock) {
            if (!running.get() || fatalError != null) return
            fatalError = reason
        }
        log("VIDEO: R30 fatal transcode fault; ending stream for orderly recovery - $reason")
    }

    /** Called only by the external queue consumer, before the first post-gap access unit. */
    fun markInputDiscontinuity() {
        sourceMonitor.gap()
        resync.discontinuity()
    }

    private fun mayRefreshIdle(): Boolean =
        dashboard != null &&
            lastTexturePts != null &&
            runCatching { allowIdleDashboard() }.getOrDefault(false)

    private fun needsDashboardRefresh(): Boolean {
        val renderer = dashboard ?: return false
        if (inputSyncRetry) return true
        val now = android.os.SystemClock.uptimeMillis()
        val state = pages?.renderState() ?: return false
        return renderer.needsRefresh(
            state.layout,
            now,
            sourceMonitor.status(System.nanoTime()),
            pressedBounds,
            state.focus?.bounds,
        )
    }

    @Volatile
    private var decoder: MediaCodec? = null
    private var outputThread: Thread? = null

    /** 解码器发布与 [stop] 互斥：stop 之后才启动完的解码器由创建方自己释放，不再发布。 */
    private val decoderLock = Any()

    @Volatile
    var framesRendered = 0L
        private set
    private val inputDropped =
        java.util.concurrent.atomic
            .AtomicLong(0)
    private val inputDropsByReason =
        java.util.concurrent.atomic
            .AtomicLongArray(4)

    private enum class InputDropReason { NO_BUFFER, NULL_BUFFER, OVERSIZE, CODEC_ERROR }

    private val resync = IdrResync()
    private var framesSkippedForIdr = 0L

    @Volatile
    private var framesSubmitted = 0L

    @Volatile
    private var framesDecoded = 0L

    @Volatile
    private var decoderFormat: String? = null

    /**
     * 单调递增的解码输入 / 编码展示时间。CarLife 时间戳以秒计（同秒几十帧同值），
     * 直接沿用会让编码器把时间戳不递增的帧丢掉（2026-11-01 审查）。
     */
    private var lastInputPtsUs = 0L
    private var lastPresentationNs = 0L

    /** 在 GL 线程上建 EGL（输出到编码器 Surface）与外部纹理；失败抛出，由调用方回退透传。 */
    fun start() {
        val ready = CountDownLatch(1)
        var failure: Throwable? = null
        glHandler.post {
            try {
                setUpGl()
                if (dashboard != null && running.get()) glHandler.postDelayed(idleTask, 250)
            } catch (error: Throwable) {
                failure = error
            } finally {
                ready.countDown()
            }
        }
        check(ready.await(3, TimeUnit.SECONDS)) { "GL 初始化超时" }
        failure?.let { throw it }
        log("VIDEO: 转码管线就绪 ${sourceWidth}x$sourceHeight → ${outWidth}x$outHeight（等 CarWith 关键帧起解码）")
    }

    /**
     * 喂一个 CarWith 访问单元（Annex B）。解码器在首个关键帧到来时创建，参数集优先取帧内联的，
     * 缺的从解析器缓存补：CarLifeJoinGate 只在首次接入时补齐，中途切换后的 IDR 可能不带 PPS。
     */
    fun submit(frame: ExternalVideoFrame) {
        if (!running.get() || failure != null) return
        framesSubmitted++
        val codec =
            decoder ?: run {
                if (!frame.keyFrame) {
                    sourceMonitor.gap()
                    resync.discontinuity()
                    requestSourceKeyFrameIfDue()
                    return
                }
                val sets =
                    decoderParameterSets(frame) ?: run {
                        sourceMonitor.gap()
                        resync.discontinuity()
                        requestSourceKeyFrameIfDue()
                        return
                    }
                startDecoder(sets.first, sets.second) ?: run {
                    sourceMonitor.gap()
                    resync.discontinuity()
                    requestSourceKeyFrameIfDue()
                    return
                }
            }
        if (!resync.admit(frame.keyFrame)) {
            framesSkippedForIdr++
            requestSourceKeyFrameIfDue()
            return
        }
        try {
            val index = codec.dequeueInputBuffer(INPUT_TIMEOUT_US)
            if (index < 0) {
                dropped(InputDropReason.NO_BUFFER)
                return
            }
            val buffer =
                codec.getInputBuffer(index) ?: run {
                    // Return the dequeued slot even on an OEM null-buffer response.
                    runCatching { codec.queueInputBuffer(index, 0, 0, lastInputPtsUs, 0) }
                    dropped(InputDropReason.NULL_BUFFER)
                    return
                }
            buffer.clear()
            if (frame.data.size > buffer.capacity()) {
                codec.queueInputBuffer(index, 0, 0, lastInputPtsUs, 0)
                log("VIDEO: 转码输入帧 ${frame.data.size}B 超出解码缓冲 ${buffer.capacity()}B，丢弃")
                dropped(InputDropReason.OVERSIZE)
                return
            }
            buffer.put(frame.data)
            lastInputPtsUs = maxOf(lastInputPtsUs + 1, System.nanoTime() / 1_000L)
            if (frame.keyFrame) sourceMonitor.keyFrameQueued(lastInputPtsUs)
            codec.queueInputBuffer(index, 0, frame.data.size, lastInputPtsUs, 0)
            consecutiveInputErrors = 0
        } catch (error: Exception) {
            if (running.get()) log("VIDEO: 转码解码输入异常 - ${error.message}")
            dropped(InputDropReason.CODEC_ERROR)
            if (++consecutiveInputErrors >= 3) fail("decoder input: ${error.message}")
        }
    }

    /** 丢了一个访问单元：后续 P 帧缺参考，等 IDR 并向 CarWith 要关键帧。 */
    private fun dropped(reason: InputDropReason) {
        val total = inputDropped.incrementAndGet()
        inputDropsByReason.incrementAndGet(reason.ordinal)
        if (total == 1L || total % 100 == 0L) {
            log(
                "VIDEO: 转码输入丢帧 total=$total busy=${inputDropsByReason.get(0)} " +
                    "null=${inputDropsByReason.get(1)} oversize=${inputDropsByReason.get(2)} " +
                    "codec=${inputDropsByReason.get(3)}（等下一 IDR）",
            )
        }
        sourceMonitor.gap()
        resync.discontinuity()
        requestSourceKeyFrameIfDue()
    }

    private fun requestSourceKeyFrameIfDue() {
        if (!resync.requestDue(android.os.SystemClock.uptimeMillis())) return
        runCatching { requestSourceKeyFrame() }
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        val codec: MediaCodec?
        val thread: Thread?
        synchronized(decoderLock) {
            codec = decoder
            thread = outputThread
            decoder = null
            outputThread = null
        }
        thread?.let {
            it.interrupt()
            runCatching { it.join(500) }
        }
        codec?.let(::releaseCodec)
        val released = CountDownLatch(1)
        glHandler.removeCallbacks(idleTask)
        glHandler.removeCallbacks(renderTask)
        glHandler.post {
            try {
                releaseGl()
            } finally {
                released.countDown()
            }
        }
        runCatching { released.await(1, TimeUnit.SECONDS) }
        glThread.quitSafely()
        log("VIDEO: 转码管线已停止（共渲染 $framesRendered 帧，输入丢弃 ${inputDropped.get()} 帧，等 IDR 跳过 $framesSkippedForIdr 帧）")
    }

    private fun startDecoder(
        sps: ByteArray,
        pps: ByteArray,
    ): MediaCodec? {
        val surface = decoderSurface ?: return null
        var created: MediaCodec? = null
        return try {
            fun buildDecoderFormat(
                lowLatency: Boolean,
                operatingRate: Int?,
            ): MediaFormat =
                MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, sourceWidth, sourceHeight).apply {
                    setByteBuffer("csd-0", ByteBuffer.wrap(START_CODE + sps))
                    setByteBuffer("csd-1", ByteBuffer.wrap(START_CODE + pps))
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_INPUT_SIZE)
                    setInteger(MediaFormat.KEY_PRIORITY, 0)
                    if (lowLatency) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                    operatingRate?.let { setInteger(MediaFormat.KEY_OPERATING_RATE, it) }
                }
            val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            created = codec
            val capabilities = runCatching { codec.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC) }.getOrNull()
            val lowLatency = capabilities?.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency) == true
            val operatingRate =
                outputFps.takeIf { fps ->
                    fps > 0 &&
                        runCatching {
                            capabilities?.videoCapabilities?.areSizeAndRateSupported(sourceWidth, sourceHeight, fps.toDouble()) == true
                        }.getOrDefault(false)
                }
            try {
                codec.configure(buildDecoderFormat(lowLatency, operatingRate), surface, null, 0)
                codec.start()
            } catch (error: Exception) {
                if (!lowLatency && operatingRate == null) throw error
                codec.reset()
                codec.configure(buildDecoderFormat(lowLatency = false, operatingRate = null), surface, null, 0)
                codec.start()
            }
            val published =
                synchronized(decoderLock) {
                    if (!running.get()) return@synchronized false
                    decoder = codec
                    outputThread =
                        Thread({ drainDecoder(codec) }, "carwith-transcode-decode").apply {
                            isDaemon = true
                            start()
                        }
                    true
                }
            if (!published) {
                releaseCodec(codec)
                return null
            }
            decoderStartErrors = 0
            log("VIDEO: 转码解码器已启动 ${sourceWidth}x$sourceHeight（${codec.name}）")
            codec
        } catch (error: Exception) {
            if (running.get()) log("VIDEO: 转码解码器启动失败 - ${error.message}")
            created?.takeIf { it !== decoder }?.let(::releaseCodec)
            if (++decoderStartErrors >= 3) fail("decoder initialization failed three times")
            null
        }
    }

    /** 一行转码管线统计（诊断）：CarWith 输入 → 解码 → 渲染进编码器。 */
    fun statsLine(): String =
        "输入 $framesSubmitted 帧 → 解码 $framesDecoded → 渲染 $framesRendered；输入丢弃 ${inputDropped.get()}、" +
            "等 IDR 跳过 $framesSkippedForIdr；解码器${if (decoder == null) "未启动" else "运行中"}" +
            "；R30 合并=$coalescedFrames UI独立帧=$dashboardOnlyFrames 上传次数=$textureUpdates " +
            "上传像素=$uploadedPixels 最长GL提交=${maxRenderNs / 1_000_000}ms " +
            "源帧年龄=${if (lastSourceNs == 0L) -1L else (System.nanoTime() - lastSourceNs) / 1_000_000}ms"

    private fun releaseCodec(codec: MediaCodec) {
        runCatching { codec.stop() }
        runCatching { codec.release() }
    }

    /** 解码输出直接渲染到 SurfaceTexture；GL 线程在 onFrameAvailable 里缩放写进编码器。 */
    private fun drainDecoder(codec: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (running.get()) {
            val index =
                try {
                    codec.dequeueOutputBuffer(info, OUTPUT_TIMEOUT_US)
                } catch (error: Exception) {
                    fail("decoder output: ${error.message}")
                    return
                }
            if (index >= 0) {
                if (info.size > 0) framesDecoded++
                try {
                    codec.releaseOutputBuffer(index, info.size > 0)
                } catch (error: Exception) {
                    fail("decoder release output: ${error.message}")
                    return
                }
            } else if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                decoderFormat = runCatching { codec.outputFormat.toString() }.getOrNull()
                log("VIDEO: 转码解码器输出格式 $decoderFormat")
            }
        }
    }

    private fun setUpGl() {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(eglDisplay != EGL14.EGL_NO_DISPLAY) { "eglGetDisplay" }
        check(EGL14.eglInitialize(eglDisplay, IntArray(2), 0, IntArray(2), 1)) { "eglInitialize" }
        val attribs =
            intArrayOf(
                EGL14.EGL_RED_SIZE,
                8,
                EGL14.EGL_GREEN_SIZE,
                8,
                EGL14.EGL_BLUE_SIZE,
                8,
                EGL14.EGL_RENDERABLE_TYPE,
                EGL14.EGL_OPENGL_ES2_BIT,
                EGL_RECORDABLE_ANDROID,
                1,
                EGL14.EGL_NONE,
            )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(eglDisplay, attribs, 0, configs, 0, 1, count, 0) && count[0] > 0) { "eglChooseConfig" }
        eglContext =
            EGL14.eglCreateContext(
                eglDisplay,
                configs[0],
                EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
                0,
            )
        check(eglContext != EGL14.EGL_NO_CONTEXT) { "eglCreateContext" }
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, configs[0], encoderSurface, intArrayOf(EGL14.EGL_NONE), 0)
        check(eglSurface != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface" }
        check(EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) { "eglMakeCurrent" }

        dashboardLayout?.takeUnless { it.fullContent }?.let { layout ->
            dashboard = ProjectedDashboardRenderer(layout, projectionPhoneStatus, runtimeFps, projectionSystemNight, projectionAppearance)
            dashboard?.start()
        }
        program = buildProgram()
        aPositionLoc = GLES20.glGetAttribLocation(program, "aPosition")
        aTexCoordLoc = GLES20.glGetAttribLocation(program, "aTexCoord")
        uTexMatrixLoc = GLES20.glGetUniformLocation(program, "uTexMatrix")
        sTextureLoc = GLES20.glGetUniformLocation(program, "sTexture")
        uTexStepXLoc = GLES20.glGetUniformLocation(program, "uTexStepX")
        uTexStepYLoc = GLES20.glGetUniformLocation(program, "uTexStepY")
        uUvBoundsLoc = GLES20.glGetUniformLocation(program, "uUvBounds")
        uDownsampleLoc = GLES20.glGetUniformLocation(program, "uDownsample")
        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        textureId = textures[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val texture = SurfaceTexture(textureId)
        texture.setDefaultBufferSize(sourceWidth, sourceHeight)
        texture.setOnFrameAvailableListener({ onSourceFrame() }, glHandler)
        surfaceTexture = texture
        decoderSurface = Surface(texture)
    }

    private fun onSourceFrame() {
        val texture = surfaceTexture ?: return
        if (!running.get() || failure != null) return
        try {
            texture.updateTexImage()
            val pts = texture.timestamp
            if (pts != 0L && lastTexturePts == pts) return
            lastTexturePts = pts
            lastSourceNs = System.nanoTime()
            sourceMonitor.frameLatched(pts, lastSourceNs)
            texture.getTransformMatrix(texMatrix)
            latchErrors = 0
            if (dashboardLayout == null) {
                drawFrame(source = true)
            } else if (pages?.requested?.showsVideo != false) {
                pacer.sourceArrived()
                coalescedFrames = pacer.coalesced
                scheduleRender()
            } else if (mayRefreshIdle() && needsDashboardRefresh()) {
                // Keep the decoder current, but do not encode identical local pages on each source frame.
                scheduleRender()
            }
        } catch (error: Exception) {
            if (++latchErrors >= 3) {
                fail("texture latch: ${error.message}")
            } else {
                log("VIDEO: texture latch failed - ${error.message}")
            }
        }
    }

    private fun scheduleRender() {
        if (renderScheduled || !running.get() || failure != null) return
        pacer.updateRate(runtimeFps().coerceIn(1, outputFps))
        renderScheduled = true
        glHandler.postDelayed(renderTask, pacer.delayMs(System.nanoTime()))
    }

    private fun renderIfDue() {
        if (!running.get() || failure != null) return
        val source = pacer.sourcePending
        if (!source && (!mayRefreshIdle() || !needsDashboardRefresh())) return
        val startNs = System.nanoTime()
        pacer.updateRate(runtimeFps().coerceIn(1, outputFps))
        if (pacer.delayMs(startNs) > 0) {
            scheduleRender()
            return
        }
        pacer.rendered(startNs)
        drawFrame(source)
        if (dashboard?.animating() == true && mayRefreshIdle()) scheduleRender()
    }

    private fun drawFrame(source: Boolean) {
        if (!running.get() || failure != null) return
        val startNs = System.nanoTime()
        inputSyncRetry = false
        try {
            if (dashboardLayout?.fullContent == true) {
                GLES20.glViewport(0, 0, outWidth, outHeight)
                GLES20.glClearColor(0f, 0f, 0f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            }
            val state = pages?.renderState()
            val currentLayout = state?.layout
            dashboard?.let { renderer ->
                renderer.draw(
                    currentLayout ?: error("missing dashboard layout"),
                    sourceMonitor.status(System.nanoTime()),
                    pressedBounds,
                    state?.focus?.bounds,
                )
            }
            val viewport = currentLayout?.video
            if (currentLayout == null || currentLayout.showsVideo) {
                val drawWidth = viewport?.width ?: outWidth
                val drawHeight = viewport?.height ?: outHeight
                GLES20.glViewport(viewport?.left ?: 0, viewport?.let { outHeight - it.bottom } ?: 0, drawWidth, drawHeight)
                GLES20.glUseProgram(program)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
                GLES20.glEnableVertexAttribArray(aPositionLoc)
                GLES20.glVertexAttribPointer(aPositionLoc, 2, GLES20.GL_FLOAT, false, 0, quad)
                GLES20.glEnableVertexAttribArray(aTexCoordLoc)
                GLES20.glVertexAttribPointer(aTexCoordLoc, 2, GLES20.GL_FLOAT, false, 0, texCoords)
                GLES20.glUniformMatrix4fv(uTexMatrixLoc, 1, false, texMatrix, 0)
                GLES20.glUniform1i(sTextureLoc, 0)
                val downscale = sourceWidth > drawWidth || sourceHeight > drawHeight
                GLES20.glUniform1i(uDownsampleLoc, if (downscale) 1 else 0)
                if (downscale) {
                    val safeSrcW = sourceWidth.coerceAtLeast(1).toFloat()
                    val safeSrcH = sourceHeight.coerceAtLeast(1).toFloat()
                    val du = (safeSrcW / drawWidth.coerceAtLeast(1).toFloat()) / safeSrcW
                    val dv = (safeSrcH / drawHeight.coerceAtLeast(1).toFloat()) / safeSrcH
                    GLES20.glUniform2f(uTexStepXLoc, texMatrix[0] * du, texMatrix[1] * du)
                    GLES20.glUniform2f(uTexStepYLoc, texMatrix[4] * dv, texMatrix[5] * dv)
                    val halfDu = 0.5f / safeSrcW
                    val halfDv = 0.5f / safeSrcH
                    var minU = Float.POSITIVE_INFINITY
                    var minV = Float.POSITIVE_INFINITY
                    var maxU = Float.NEGATIVE_INFINITY
                    var maxV = Float.NEGATIVE_INFINITY
                    for (i in 0 until 4) {
                        val cx = if ((i and 1) == 0) halfDu else 1f - halfDu
                        val cy = if ((i and 2) == 0) halfDv else 1f - halfDv
                        val tx = texMatrix[0] * cx + texMatrix[4] * cy + texMatrix[12]
                        val ty = texMatrix[1] * cx + texMatrix[5] * cy + texMatrix[13]
                        if (tx < minU) minU = tx
                        if (tx > maxU) maxU = tx
                        if (ty < minV) minV = ty
                        if (ty > maxV) maxV = ty
                    }
                    GLES20.glUniform4f(uUvBoundsLoc, minU, minV, maxU, maxV)
                }
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            }
            check(GLES20.glGetError() == GLES20.GL_NO_ERROR) { "GL composition failed" }
            lastPresentationNs = maxOf(lastPresentationNs + 1_000L, System.nanoTime())
            check(EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, lastPresentationNs)) { "eglPresentationTimeANDROID" }
            state?.let {
                pages?.submit(
                    it,
                    lastPresentationNs / 1_000L,
                    dashboard?.displayedMedia,
                    dashboard?.displayedCapabilities ?: ProjectionMediaCapabilities.NONE,
                )
            }
            check(EGL14.eglSwapBuffers(eglDisplay, eglSurface)) { "eglSwapBuffers" }
            framesRendered++
            if (!source) dashboardOnlyFrames++
            dashboard?.let {
                uploadedPixels = it.uploadedPixels
                textureUpdates = it.textureUpdates
            }
            val durationNs = System.nanoTime() - startNs
            maxRenderNs = maxOf(maxRenderNs, durationNs)
            onRenderDuration(durationNs)
            renderErrors = 0
            if (framesRendered == 1L) log("VIDEO: ✓ 转码首帧已写入编码器（${outWidth}x$outHeight）")
        } catch (error: Exception) {
            if (++renderErrors >= 3) {
                fail("GL render: ${error.message}")
            } else {
                log("VIDEO: 转码渲染异常 - ${error.message}")
            }
        }
    }

    private fun releaseGl() {
        runCatching { decoderSurface?.release() }
        decoderSurface = null
        runCatching { surfaceTexture?.release() }
        surfaceTexture = null
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            runCatching { dashboard?.release() }
            dashboard = null
            runCatching {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            }
            runCatching { EGL14.eglDestroySurface(eglDisplay, eglSurface) }
            runCatching { EGL14.eglDestroyContext(eglDisplay, eglContext) }
            runCatching { EGL14.eglTerminate(eglDisplay) }
        }
        eglDisplay = EGL14.EGL_NO_DISPLAY
    }

    private fun buildProgram(): Int {
        fun compile(
            type: Int,
            source: String,
        ): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
            val status = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
            check(status[0] != 0) { "shader 编译失败: ${GLES20.glGetShaderInfoLog(shader)}" }
            return shader
        }
        val id = GLES20.glCreateProgram()
        GLES20.glAttachShader(id, compile(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER))
        GLES20.glAttachShader(id, compile(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER))
        GLES20.glLinkProgram(id)
        val status = IntArray(1)
        GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, status, 0)
        check(status[0] != 0) { "program 链接失败: ${GLES20.glGetProgramInfoLog(id)}" }
        return id
    }

    companion object {
        /** EGL_RECORDABLE_ANDROID：EGL 窗口面要喂给 MediaCodec 编码器时必须声明。 */
        private const val EGL_RECORDABLE_ANDROID = 0x3142
        private const val INPUT_TIMEOUT_US = 20_000L
        private const val OUTPUT_TIMEOUT_US = 10_000L

        /** CarWith 1920×1140 关键帧实测最大约 370KB，留足余量。 */
        private const val MAX_INPUT_SIZE = 1_048_576
        private val START_CODE = byteArrayOf(0, 0, 0, 1)

        private const val VERTEX_SHADER =
            "attribute vec4 aPosition;\n" +
                "attribute vec4 aTexCoord;\n" +
                "uniform mat4 uTexMatrix;\n" +
                "varying vec2 vTexCoord;\n" +
                "void main() {\n" +
                "  gl_Position = aPosition;\n" +
                "  vTexCoord = (uTexMatrix * aTexCoord).xy;\n" +
                "}\n"

        private const val FRAGMENT_SHADER =
            "#extension GL_OES_EGL_image_external : require\n" +
                "#ifdef GL_FRAGMENT_PRECISION_HIGH\n" +
                "precision highp float;\n" +
                "#else\n" +
                "precision mediump float;\n" +
                "#endif\n" +
                "varying vec2 vTexCoord;\n" +
                "uniform samplerExternalOES sTexture;\n" +
                "uniform int uDownsample;\n" +
                "uniform vec2 uTexStepX;\n" +
                "uniform vec2 uTexStepY;\n" +
                "uniform vec4 uUvBounds;\n" +
                "void main() {\n" +
                "  if (uDownsample == 0) {\n" +
                "    gl_FragColor = texture2D(sTexture, vTexCoord);\n" +
                "    return;\n" +
                "  }\n" +
                "  vec2 lo = uUvBounds.xy;\n" +
                "  vec2 hi = uUvBounds.zw;\n" +
                "  vec2 o1 =  0.125 * uTexStepX + 0.375 * uTexStepY;\n" +
                "  vec2 o2 = -0.375 * uTexStepX + 0.125 * uTexStepY;\n" +
                "  vec2 o3 = -0.125 * uTexStepX - 0.375 * uTexStepY;\n" +
                "  vec2 o4 =  0.375 * uTexStepX - 0.125 * uTexStepY;\n" +
                "  vec3 c0 = texture2D(sTexture, clamp(vTexCoord, lo, hi)).rgb;\n" +
                "  vec3 c1 = texture2D(sTexture, clamp(vTexCoord + o1, lo, hi)).rgb;\n" +
                "  vec3 c2 = texture2D(sTexture, clamp(vTexCoord + o2, lo, hi)).rgb;\n" +
                "  vec3 c3 = texture2D(sTexture, clamp(vTexCoord + o3, lo, hi)).rgb;\n" +
                "  vec3 c4 = texture2D(sTexture, clamp(vTexCoord + o4, lo, hi)).rgb;\n" +
                "  vec3 filtered = (c1 + c2 + c3 + c4) * 0.25;\n" +
                "  vec3 mn = min(c0, min(min(c1, c2), min(c3, c4)));\n" +
                "  vec3 mx = max(c0, max(max(c1, c2), max(c3, c4)));\n" +
                "  vec3 sharp = clamp(filtered + (c0 - filtered) * 0.22, mn, mx);\n" +
                "  gl_FragColor = vec4(sharp, 1.0);\n" +
                "}\n"

        private fun floatBuffer(vararg values: Float): FloatBuffer =
            ByteBuffer
                .allocateDirect(values.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .apply {
                    put(values)
                    position(0)
                }

        /** 从 Annex B 访问单元里取 SPS/PPS（不含起始码）；缺任一返回 null。 */
        internal fun parameterSets(annexB: ByteArray): Pair<ByteArray, ByteArray>? {
            val (sps, pps) = inlineParameterSets(annexB)
            return if (sps != null && pps != null) sps to pps else null
        }

        /** 解码器起步用的参数集：内联优先，缺的取帧携带的解析器缓存；仍缺任一返回 null。 */
        internal fun decoderParameterSets(frame: ExternalVideoFrame): Pair<ByteArray, ByteArray>? {
            val (inlineSps, inlinePps) = inlineParameterSets(frame.data)
            val sps = inlineSps ?: frame.sps?.takeIf { it.isNotEmpty() }
            val pps = inlinePps ?: frame.pps?.takeIf { it.isNotEmpty() }
            return if (sps != null && pps != null) sps to pps else null
        }

        private fun inlineParameterSets(annexB: ByteArray): Pair<ByteArray?, ByteArray?> {
            var sps: ByteArray? = null
            var pps: ByteArray? = null
            for (nal in AnnexB.split(annexB)) {
                if (nal.isEmpty()) continue
                when (nal[0].toInt() and 0x1F) {
                    7 -> if (sps == null) sps = nal
                    8 -> if (pps == null) pps = nal
                }
            }
            return sps to pps
        }
    }
}
