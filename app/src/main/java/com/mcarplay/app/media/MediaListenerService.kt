package com.mcarplay.app.media

import android.app.Notification
import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager
import com.mcarplay.app.carlife.CarLifeLauncher
import com.mcarplay.app.carlife.CarWithNotificationProbe
import com.mcarplay.app.video.ProjectionArtworkBudget
import com.mcarplay.app.video.ProjectionArtworkGate
import com.mcarplay.app.video.ProjectionCallNoticePolicy
import com.mcarplay.app.video.ProjectionMediaCapabilities
import com.mcarplay.app.video.ProjectionMediaClock
import com.mcarplay.app.video.ProjectionNavigationNoticePolicy
import com.mcarplay.app.video.projectionCallNotices
import com.mcarplay.app.video.projectionNavigationNotices

/**
 * 通知监听服务：借通知使用权枚举系统活跃媒体会话，向应用提供「正在播放」状态
 * （歌名/歌手/播放中）。音乐卡片（仪表盘）据此渲染与控制；同一通知监听器也只读
 * 观察 CarWith 是否出现通知；导航通知仅在用户单独开启后读取，不持久化。
 *
 * **为什么必须有通知使用权**：`MediaSessionManager.getActiveSessions()` 在未授权时
 * 仍会返回会话（所以播放状态拿得到），但 `metadata` 恒为 null——表现为「播放状态在变、
 * 歌名歌手却始终为空」。这个组合最容易误判成解析 bug，实际是权限没给（2026-10-18 实测）。
 *
 * 授权路径：系统设置「通知使用权」，或 Shizuku（shell）执行
 * `cmd notification allow_listener <本组件>`（见 [NotificationAccess]）。
 */
class MediaListenerService : NotificationListenerService() {
    companion object {
        internal var onCarWithForegroundStarted: (() -> Unit)? = null

        fun componentName(context: android.content.Context): ComponentName = ComponentName(context, MediaListenerService::class.java)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        // 已连上即代表系统认可本应用的通知使用权（此时 metadata 才会可读）。
        // 两个状态都置位：NotificationAccess 供「是否要再试授权」判断，
        // MediaSessionsState 供 UI 文案区分「没在播放」与「读不到信息」。
        if (connected) return
        connected = true
        NotificationAccess.markGranted()
        NotificationAccess.markConnected()
        MediaSessionsState.accessGranted = true
        CarWithNotificationProbe.onListenerConnected(runCatching { activeNotifications }.getOrNull())
        projectionNavigationNotices.setConnected(true)
        projectionCallNotices.setConnected(true)
        refreshNavigationNotices()
        refreshCallNotices()
        try {
            manager.addOnActiveSessionsChangedListener(
                sessionListener,
                componentName(this),
                mainHandler,
            )
            MediaSessionsState.resyncHook = { mainHandler.post { refresh() } }
            MediaSessionsState.projectedMediaHook = { token, key ->
                val controller = manager.getActiveSessions(componentName(this)).firstOrNull { it.sessionToken == token }
                controller != null && MediaSessionsState.nowPlaying?.sessionToken == token && dispatchProjectedKey(controller, key)
            }
            update(manager.getActiveSessions(componentName(this)))
            mainHandler.post(periodicRefresh)
        } catch (_: SecurityException) {
            // 通知使用权被撤销：静默（授权后系统会重新绑定本服务）
            disconnectMedia()
        }
    }

    private fun dispatchProjectedKey(
        controller: android.media.session.MediaController,
        key: Int,
    ): Boolean {
        val state = controller.playbackState ?: return false
        val actions = state.actions
        val playing = state.state == PlaybackState.STATE_PLAYING
        val controls = controller.transportControls

        fun supports(action: Long) = actions and action != 0L
        when (key) {
            android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                if (!supports(PlaybackState.ACTION_SKIP_TO_PREVIOUS)) return false
                controls.skipToPrevious()
            }
            android.view.KeyEvent.KEYCODE_MEDIA_NEXT -> {
                if (!supports(PlaybackState.ACTION_SKIP_TO_NEXT)) return false
                controls.skipToNext()
            }
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (playing && supports(PlaybackState.ACTION_PAUSE)) {
                    controls.pause()
                } else if (!playing && supports(PlaybackState.ACTION_PLAY)) {
                    controls.play()
                } else if (supports(PlaybackState.ACTION_PLAY_PAUSE)) {
                    val down = controller.dispatchMediaButtonEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, key))
                    val up = controller.dispatchMediaButtonEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, key))
                    return down && up
                } else {
                    return false
                }
            }
            else -> return false
        }
        return true
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        disconnectMedia()
    }

    override fun onNotificationPosted(notification: StatusBarNotification?) {
        super.onNotificationPosted(notification)
        val carWithStarting =
            notification?.packageName == CarLifeLauncher.CARWITH_PACKAGE &&
                notification.notification.flags and Notification.FLAG_FOREGROUND_SERVICE != 0 &&
                CarWithNotificationProbe.snapshot().activeForegroundNotifications == 0
        CarWithNotificationProbe.onNotificationPosted(notification)
        if (carWithStarting && connected) onCarWithForegroundStarted?.invoke()
        if (notification?.notification?.category == Notification.CATEGORY_NAVIGATION) refreshNavigationNotices()
        if (notification?.notification?.category == Notification.CATEGORY_CALL) refreshCallNotices()
    }

    override fun onNotificationRemoved(notification: StatusBarNotification?) {
        super.onNotificationRemoved(notification)
        CarWithNotificationProbe.onNotificationRemoved(notification)
        if (notification != null &&
            notification.notification.category == Notification.CATEGORY_NAVIGATION
        ) {
            refreshNavigationNotices(notification.key)
        }
        if (notification?.notification?.category == Notification.CATEGORY_CALL) refreshCallNotices(notification.key)
    }

    private fun refreshNavigationNotices(excludeKey: String? = null) {
        projectionNavigationNotices.setEnabled(ProjectionNoticePreferences.navigation(this))
        if (!connected) return
        val epoch = projectionNavigationNotices.requestEpoch() ?: return
        val notice =
            runCatching {
                activeNotifications
                    .orEmpty()
                    .filter { it.key != excludeKey && it.notification.category == Notification.CATEGORY_NAVIGATION }
                    .sortedByDescending { it.postTime }
                    .firstNotNullOfOrNull { entry ->
                        val n = entry.notification
                        val provider =
                            ProjectionNavigationNoticePolicy.provider(
                                entry.packageName,
                                n.category,
                                entry.isOngoing,
                                n.visibility == Notification.VISIBILITY_SECRET,
                                n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
                            ) ?: return@firstNotNullOfOrNull null
                        ProjectionNavigationNoticePolicy.notice(
                            provider,
                            n.extras.getCharSequence(Notification.EXTRA_TITLE),
                            n.extras.getCharSequence(Notification.EXTRA_TEXT),
                        )
                    }
            }.getOrNull()
        projectionNavigationNotices.publish(epoch, notice)
    }

    private fun refreshCallNotices(excludeKey: String? = null) {
        projectionCallNotices.setEnabled(ProjectionNoticePreferences.call(this))
        if (!connected || Build.VERSION.SDK_INT < 34) return
        val epoch = projectionCallNotices.requestEpoch() ?: return
        val notice =
            runCatching {
                val dialer =
                    getSystemService(TelecomManager::class.java)?.defaultDialerPackage
                        ?: return@runCatching null
                val statuses =
                    activeNotifications.orEmpty().mapNotNull { entry ->
                        val n = entry.notification
                        if (entry.key == excludeKey || entry.packageName != dialer || n.category != Notification.CATEGORY_CALL) {
                            return@mapNotNull null
                        }
                        ProjectionCallNoticePolicy.classify(
                            entry.packageName,
                            dialer,
                            n.category,
                            n.extras.getInt(Notification.EXTRA_CALL_TYPE, Notification.CallStyle.CALL_TYPE_UNKNOWN),
                            entry.isOngoing,
                            n.visibility == Notification.VISIBILITY_SECRET,
                            n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
                        )
                    }
                ProjectionCallNoticePolicy.prioritize(statuses)
            }.getOrNull()
        projectionCallNotices.publish(epoch, notice)
    }

    override fun onDestroy() {
        disconnectMedia()
        artExecutor.shutdownNow()
        super.onDestroy()
    }

    private val manager by lazy {
        getSystemService(android.content.Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
    }

    private val sessionListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            update(controllers ?: emptyList())
        }

    private data class Watch(
        val controller: MediaController,
        val callback: MediaController.Callback,
    )

    private val watched = mutableMapOf<MediaSession.Token, Watch>()
    private var connected = false

    private fun disconnectMedia() {
        connected = false
        projectionNavigationNotices.setConnected(false)
        projectionCallNotices.setConnected(false)
        mainHandler.removeCallbacks(periodicRefresh)
        MediaSessionsState.accessGranted = false
        MediaSessionsState.resyncHook = null
        MediaSessionsState.projectedMediaHook = null
        runCatching { manager.removeOnActiveSessionsChangedListener(sessionListener) }
        watched.values.forEach { runCatching { it.controller.unregisterCallback(it.callback) } }
        watched.clear()
        clearArt()
        NotificationAccess.markDisconnected()
        CarWithNotificationProbe.onListenerDisconnected()
        MediaSessionsState.publish(null)
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /** 兜底轮询：部分播放器不触发回调/回调丢失时保证卡片信息更新。 */
    private val periodicRefresh =
        object : Runnable {
            override fun run() {
                if (!connected) return
                refresh()
                refreshNavigationNotices()
                refreshCallNotices()
                if (connected) mainHandler.postDelayed(this, 1_000)
            }
        }

    /** 上次封面提取键（会话+歌名+封面 uri）——getBitmap 每次反序列化，1s 轮询不能重复做。 */
    private data class ArtKey(
        val token: MediaSession.Token,
        val mediaId: String?,
        val title: String?,
        val artist: String?,
        val album: String?,
        val uri: String?,
    )

    private val artGate = ProjectionArtworkGate<ArtKey>()
    private var pendingArtTicket: Long? = null

    private fun clearArt() {
        artGate.clear()
        pendingArtTicket = null
        artExecutor.queue.clear()
        cachedArt = null
        artEmptyAt = 0L
    }

    /** 封面位图缓存（键不变时复用同一实例，保证 NowPlaying 的 equals 判稳）。 */
    private var cachedArt: android.graphics.Bitmap? = null

    /** 上次「键匹配但封面为空」的时刻：切歌瞬间 metadata 常不完整（歌名先到、
     *  封面字段滞后），空结果只保持 2 秒，之后重试直到封面就绪。 */
    private var artEmptyAt = 0L

    /** At most one running and one queued artwork request. The latest queued request wins. */
    private val artExecutor =
        java.util.concurrent.ThreadPoolExecutor(
            1,
            1,
            0L,
            java.util.concurrent.TimeUnit.MILLISECONDS,
            java.util.concurrent.ArrayBlockingQueue<Runnable>(1),
            { task -> Thread(task, "media-art").apply { isDaemon = true } },
            java.util.concurrent.ThreadPoolExecutor
                .DiscardOldestPolicy(),
        )

    private fun update(controllers: List<MediaController>) {
        if (!connected) return
        reconcileWatches(controllers)
        refresh()
    }

    private fun reconcileWatches(controllers: List<MediaController>) {
        val live = controllers.mapTo(HashSet()) { it.sessionToken }
        val iterator = watched.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in live) {
                runCatching { entry.value.controller.unregisterCallback(entry.value.callback) }
                iterator.remove()
            }
        }
        for (controller in controllers) {
            val token = controller.sessionToken
            if (token in watched) continue
            val callback =
                object : MediaController.Callback() {
                    override fun onPlaybackStateChanged(state: PlaybackState?) {
                        if (connected && watched[token]?.callback === this) refresh()
                    }

                    override fun onMetadataChanged(metadata: MediaMetadata?) {
                        if (connected && watched[token]?.callback === this) refresh()
                    }

                    override fun onSessionDestroyed() {
                        if (connected && watched[token]?.callback === this) refresh()
                    }
                }
            if (runCatching { controller.registerCallback(callback, mainHandler) }.isSuccess) {
                watched[token] = Watch(controller, callback)
            }
        }
    }

    /** 从活跃会话提取正在播放态：优先 PLAYING 的会话，否则保留第一个有元数据的。 */
    private fun refresh() {
        if (!connected) return
        val controllers =
            try {
                manager.getActiveSessions(componentName(this))
            } catch (_: SecurityException) {
                disconnectMedia()
                return
            }
        reconcileWatches(controllers)
        val picked =
            controllers.firstOrNull {
                it.playbackState?.state == PlaybackState.STATE_PLAYING
            } ?: controllers.firstOrNull { it.metadata != null }
        val syncArtwork = MediaSessionsState.shouldProjectArtwork()
        if (!syncArtwork || picked == null) clearArt()
        val now =
            picked?.let { controller ->
                val meta = controller.metadata
                val state = controller.playbackState
                val playing = state?.state == PlaybackState.STATE_PLAYING
                val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
                MediaSessionsState.NowPlaying(
                    title = title,
                    artist =
                        meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST),
                    playing = playing,
                    art = if (syncArtwork) artFor(controller, meta, title) else null,
                    pkg = controller.packageName,
                    positionMs = state?.position ?: -1L,
                    playbackSpeed = if (playing) (state?.playbackSpeed ?: 1f) else 0f,
                    durationMs = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
                    anchoredAtMs = state?.lastPositionUpdateTime ?: 0L,
                    sessionToken = controller.sessionToken,
                    supportedActions = state?.actions ?: 0L,
                )
            }
        MediaSessionsState.publish(now)
    }

    /**
     * 封面提取（带缓存）：仅「会话+歌名+封面 uri」变化时重新提取——位图键直接从
     * metadata 取；uri 型封面（content:// 等）经后台线程解码，完成前先给无封面态。
     */
    private fun artFor(
        controller: android.media.session.MediaController,
        meta: MediaMetadata?,
        title: String?,
    ): android.graphics.Bitmap? {
        val artUri =
            meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
                ?: meta?.getString(MediaMetadata.METADATA_KEY_ART_URI)
        val key =
            ArtKey(
                controller.sessionToken,
                meta?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID),
                title,
                meta?.getString(MediaMetadata.METADATA_KEY_ARTIST),
                meta?.getString(MediaMetadata.METADATA_KEY_ALBUM),
                artUri,
            )
        val now = android.os.SystemClock.elapsedRealtime()
        if (artGate.select(key)) {
            cachedArt = null
            pendingArtTicket = null
            artExecutor.queue.clear()
        } else {
            cachedArt?.let { return it }
            if (pendingArtTicket != null || now - artEmptyAt < 2_000) return null
        }
        val ticket = artGate.issue()
        artEmptyAt = now
        val direct =
            meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        if (direct != null) {
            cachedArt = runCatching { scaleArt(direct) }.getOrNull()
            return cachedArt
        }
        if (artUri != null) {
            pendingArtTicket = ticket
            artExecutor.execute {
                val bmp = runCatching { decodeArtwork(artUri) }.getOrNull()
                // Publish only on the service's main thread; a disconnect or A-B-A switch invalidates this ticket.
                mainHandler.post {
                    if (pendingArtTicket == ticket) pendingArtTicket = null
                    if (connected && artGate.accepts(ticket) && bmp != null) {
                        cachedArt = bmp
                    } else {
                        bmp?.recycle()
                    }
                }
            }
        }
        return null
    }

    /** Bound transfer size and decoded bitmap allocation before reading external artwork. */
    private fun decodeArtwork(uri: String): android.graphics.Bitmap? {
        val parsed = android.net.Uri.parse(uri)
        val input =
            when (parsed.scheme?.lowercase(java.util.Locale.ROOT)) {
                "http", "https" ->
                    java.net
                        .URL(uri)
                        .openConnection()
                        .apply {
                            connectTimeout = 3_000
                            readTimeout = 3_000
                        }.getInputStream()
                "content", "android.resource" -> contentResolver.openInputStream(parsed)
                else -> null
            } ?: return null
        val bytes =
            input.use { stream ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                val started = android.os.SystemClock.elapsedRealtime()
                while (true) {
                    if (Thread.currentThread().isInterrupted || android.os.SystemClock.elapsedRealtime() - started > 8_000L) return null
                    val count = stream.read(buffer)
                    if (count < 0) break
                    if (count == 0) return null
                    if (!ProjectionArtworkBudget.acceptsBytes(out.size(), count)) return null
                    out.write(buffer, 0, count)
                }
                out.toByteArray()
            }
        val options =
            android.graphics.BitmapFactory
                .Options()
                .apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        options.inSampleSize = ProjectionArtworkBudget.sampleSize(options.outWidth, options.outHeight) ?: return null
        options.inJustDecodeBounds = false
        val decoded = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val scaled =
            runCatching { scaleArt(decoded) }.getOrElse {
                decoded.recycle()
                return null
            }
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    /** 封面缩到 ≤512px（卡片显示 ~120dp，控制内存）。 */
    private fun scaleArt(src: android.graphics.Bitmap): android.graphics.Bitmap {
        val maxSide = maxOf(src.width, src.height)
        if (maxSide <= 512) return src
        val sample = generateSequence(1) { it * 2 }.first { (maxSide.toLong() + it - 1) / it <= 512 }
        return android.graphics.Bitmap
            .createScaledBitmap(src, (src.width / sample).coerceAtLeast(1), (src.height / sample).coerceAtLeast(1), true)
    }
}

/** 全局「正在播放」状态（本进程内共享）。 */
object MediaSessionsState {
    @Volatile
    internal var shouldProjectArtwork: () -> Boolean = { true }

    /** 日志出口（界面启动时接到主界面日志）。 */
    @Volatile
    var logSink: ((String) -> Unit)? = null

    data class NowPlaying(
        val title: String?,
        val artist: String?,
        val playing: Boolean,
        val art: android.graphics.Bitmap? = null,
        /** 媒体会话所属应用（点击封面拉回正在播放的应用）。 */
        val pkg: String? = null,
        /** 采样时刻的播放位置（ms）。 */
        val positionMs: Long = 0L,
        /** 播放速度（暂停时 0——不外推）。 */
        val playbackSpeed: Float = 1f,
        val durationMs: Long = 0L,
        /** 位置采样的 SystemClock.elapsedRealtime 锚点。 */
        val anchoredAtMs: Long = 0L,
        val sessionToken: android.media.session.MediaSession.Token? = null,
        val supportedActions: Long = 0L,
    ) {
        internal fun projectionCapabilities(): ProjectionMediaCapabilities {
            if (sessionToken == null) return ProjectionMediaCapabilities.NONE

            fun supports(action: Long) = supportedActions and action != 0L
            return ProjectionMediaCapabilities(
                previous = supports(PlaybackState.ACTION_SKIP_TO_PREVIOUS),
                playPause =
                    supports(PlaybackState.ACTION_PLAY_PAUSE) ||
                        supports(if (playing) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY),
                next = supports(PlaybackState.ACTION_SKIP_TO_NEXT),
            )
        }

        /** 渲染时刻的推算播放位置（播放中按速度外推，钳制在时长内）。 */
        fun displayPositionAt(elapsedRealtimeMs: Long): Long =
            ProjectionMediaClock.positionAt(positionMs, durationMs, playing, playbackSpeed, anchoredAtMs, elapsedRealtimeMs)
    }

    @Volatile
    var nowPlaying: NowPlaying? = null
        private set

    /**
     * 通知使用权是否已授予。
     *
     * **未授权时 `metadata` 恒为 null**（会话本身仍可见、播放状态照常变化），
     * 卡片必须据此区分「真的没在播放」与「有播放但读不到信息」，
     * 否则文案会误导成「媒体信息未连接」。
     */
    @Volatile
    var accessGranted: Boolean = false

    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun publish(value: NowPlaying?) {
        val old = nowPlaying
        nowPlaying = value
        // 位置每秒都在变（1s 兜底轮询）——日志只看内容键，避免刷屏；
        // listeners 仍每次通知（UI 据此刷新进度文本）
        val contentChanged =
            old?.title != value?.title ||
                old?.artist != value?.artist ||
                old?.playing != value?.playing ||
                old?.art !== value?.art
        if (contentChanged) {
            logSink?.invoke(
                "MEDIA: " + (
                    value?.let { "${it.title ?: "?"} - ${it.artist ?: "?"} playing=${it.playing}" }
                        ?: "无活跃会话"
                ),
            )
        }
        // 内容未变（仅位置锚点随轮询更新）不通知：进度走秒由 UI 侧 mediaTick 每秒自刷新
        // ——此前 anchoredAtMs 恒变导致每秒全量通知监听者，与 mediaTick 形成双路重复渲染
        if (!contentChanged) return
        listeners.forEach { runCatching { it() } }
    }

    /** 重同步钩子（服务连接时安装）：UI 乐观更新后调用以拉取真实状态。 */
    @Volatile
    var resyncHook: (() -> Unit)? = null

    @Volatile
    internal var projectedMediaHook: ((android.media.session.MediaSession.Token, Int) -> Boolean)? = null

    /** Never route a visible card's action to a different player or to CarWith hardware keys. */
    internal fun dispatchProjected(
        expected: NowPlaying?,
        keyCode: Int,
    ): Boolean {
        val token = expected?.sessionToken ?: return false
        if (!accessGranted || nowPlaying?.sessionToken != token) return false
        return runCatching { projectedMediaHook?.invoke(token, keyCode) == true }.getOrDefault(false)
    }

    fun requestResync() {
        resyncHook?.invoke()
    }
}
