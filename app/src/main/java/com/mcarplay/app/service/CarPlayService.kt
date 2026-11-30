package com.mcarplay.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import com.mcarplay.app.MainActivity
import com.mcarplay.app.R
import com.mcarplay.app.SessionController
import com.mcarplay.app.audio.SilentProjectionActivity
import com.mcarplay.app.bt.AutoConnectPrefs
import com.mcarplay.app.bt.AutoReconnectGuard
import com.mcarplay.app.bt.QuickConnectPrefs
import com.mcarplay.app.bt.TargetDevicePrefs
import com.mcarplay.app.carlife.CarLifeDiagnostics
import com.mcarplay.app.carlife.CarLifeLauncher
import com.mcarplay.app.compat.ReceiverCompatibility
import com.mcarplay.app.diagnostics.DiagnosticCode
import com.mcarplay.app.i18n.AppLanguage
import com.mcarplay.app.util.Bg
import com.mcarplay.app.util.DebugFileLog
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * 前台保活服务：连接建立期间以 connectedDevice 类型常驻，
 * 防止 app 退到后台后被系统/MagicOS 省电策略杀死导致断连。
 * 连接逻辑仍运行在 MainActivity 派生的线程里——本服务负责保住进程。
 */
class CarPlayService : Service() {
    private var wakeLock: android.os.PowerManager.WakeLock? = null
    private var ownedProjection: MediaProjection? = null

    @Volatile
    private var destroyed = false

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * 息屏保活：CPU 唤醒锁维持编码/协议线程与 TCP 存活探测的响应。
     * Wi‑Fi 低延迟锁不在这里拿：它会让入网所需的扫描失败，见 [StreamingWifiLock]。
     */
    private fun acquireLocks() {
        if (wakeLock?.isHeld == true) return
        val power = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        wakeLock =
            power.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "CarPlaySender:session").apply {
                setReferenceCounted(false)
                acquire()
            }
    }

    private fun releaseLocks() {
        runCatching { wakeLock?.release() }
        wakeLock = null
        StreamingWifiLock.release()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        // ACL 断开不一定是下车：WinPlay 在网络 iAP 接入后会释放蓝牙。
        // 已启动的 Wi-Fi 视频由媒体通道结束/网络失效负责收尾，不能被蓝牙交接误停。
        if (intent?.action == ACTION_AUTO_STOP_SESSION) {
            // 只处理本轮车机的 ACL 断开；另一台已配对车机的蓝牙动作不能收掉当前会话，
            // 也不能把 BT_LINK_CLOSED 记到当前接收端的熔断计数上。
            val stopPeer = intent?.getStringExtra(EXTRA_PEER_ADDRESS)?.takeIf { it.isNotBlank() }
            if (SessionController.isSessionRunning() && !SessionController.matchesActivePeer(stopPeer)) {
                fileLog("AUTO: 蓝牙断开的是非本轮车机（$stopPeer）——保留当前会话")
                return START_STICKY
            }
            if (SessionController.bluetoothDisconnectAction() == ReceiverCompatibility.BluetoothLossAction.KEEP_NETWORK_SESSION) {
                val frames = SessionController.videoSender?.framesSentTotal ?: 0
                Bg.run("bt-handoff-log") {
                    SessionController.appendLog("AUTO: 蓝牙已断开，兼容策略保留已接入的网络会话（已发送 $frames 帧）")
                }
                return START_STICKY
            }
            fileLog("SVC: 收到「下车自动结束」——收起会话")
            if (SessionController.isSessionRunning()) {
                SessionController.disconnect(applicationContext, DiagnosticCode.BT_LINK_CLOSED)
            } else {
                CarLifeDiagnostics.stop()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP_DIAGNOSTIC) {
            fileLog("SVC: 收到「停止 CarWith 自检」")
            CarLifeDiagnostics.stop()
            if (!SessionController.isSessionRunning()) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_AUTO_START_SESSION) {
            // startForegroundService() 投递的 Intent 必须先声明前台再退场，否则 Android 12+ 会抛
            // ForegroundServiceDidNotStartInTimeException；用 tryUpdateForeground 兜底权限异常。
            val promoted = tryUpdateForeground(withProjection = ownedProjection != null)
            val autoPeer =
                intent.getStringExtra(EXTRA_PEER_ADDRESS)?.takeIf { it.isNotBlank() }
                    ?: TargetDevicePrefs.get(applicationContext)?.address
            val rejectReason =
                when {
                    AutoConnectPrefs.isManualStopCoolingDown(applicationContext, autoPeer) ->
                        "AUTO: 手动断开后的冷却期——忽略服务队列中的自动启动"
                    AutoConnectPrefs.isMfiAutoConnectBlocked(applicationContext, autoPeer) ->
                        "AUTO: 目标车机 MFi 认证已被阻止自动重连——忽略服务队列中的自动启动（可在 App 内手动连接）"
                    else ->
                        AutoReconnectGuard.block(applicationContext, autoPeer)?.let { block ->
                            "AUTO: 连续 ${block.failures} 次会话在出画前被车机断开——暂停自动重连 ${block.remainingSeconds} 秒" +
                                "（可在 App 内手动连接）"
                        }
                }
            if (rejectReason != null || !promoted) {
                if (rejectReason != null) fileLog(rejectReason)
                if ((SessionController.isDisconnecting() || !SessionController.isSessionRunning()) && !CarLifeDiagnostics.isRunning()) {
                    runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                    stopSelfResult(startId)
                }
                return START_NOT_STICKY
            }
        }
        if (intent == null && !SessionController.isSessionRunning() && !CarLifeDiagnostics.isRunning()) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (!tryUpdateForeground(withProjection = ownedProjection != null)) {
            if (!SessionController.isSessionRunning() && !CarLifeDiagnostics.isRunning()) {
                stopSelfResult(startId)
            }
            return START_NOT_STICKY
        }
        acquireLocks()
        if (intent?.action == ACTION_ATTACH_PROJECTION) {
            val data = IntentCompat.getParcelableExtra(intent, EXTRA_PROJECTION_DATA, Intent::class.java)
            if (data != null) takeProjection(intent.getIntExtra(EXTRA_PROJECTION_CODE, 0), data)
        }
        // 上车自动连接：进程可能是被 ACL 广播冷启动的，先建会话对象（BT client/server、
        // WiFi 连接器、mDNS 广播器都在 ensureSessionObjects 里），再走与首页按钮相同的流程。
        // 放后台线程：冷启动时 ensure 要读偏好/绑定 UserService，别压在服务主线程上。
        if (intent?.action == ACTION_AUTO_START_SESSION) {
            fileLog("SVC: 收到「上车自动启动」——拉起会话")
            val app = applicationContext
            Bg.run("auto-session-start") {
                if (destroyed || AutoConnectPrefs.isManualStopCoolingDown(app)) return@run
                SessionController.ensure(app)
                // 自动连接默认带声音：CarWith 原生音频无需投屏授权；否则先静默领取投屏令牌，
                // 失败退回只推视频。（旧写法 `!isAvailable && …` 在 CarWith 可用时恒为 false，
                // 会覆盖用户刚选的「开启声音」——2026-10-27 WinPlay 实测第二次会话无声。）
                // 但会话已在运行时不得改写本次会话的选择：车主选「仅视频」后，车机蓝牙回连
                // 触发的自动连接曾把 audioEnabledForSession 重新置 true，下一次车机发起的
                // AirPlay 会话又带音频（issue #55）。
                automaticAudioDefault(SessionController.isSessionRunning()) {
                    CarLifeLauncher.isAvailable(app) ||
                        (
                            !QuickConnectPrefs.autoMatch(
                                app,
                            ) &&
                                QuickConnectPrefs.lastAudioEnabled(app) == true &&
                                acquireProjectionSilently()
                        )
                }?.let { if (!destroyed) SessionController.audioEnabledForSession = it }
                if (destroyed) return@run
                SessionController.startConnection(
                    app,
                    automatic = true,
                    automaticPeerAddress = intent?.getStringExtra(EXTRA_PEER_ADDRESS)?.takeIf { it.isNotBlank() },
                    onMissingBluetoothIdentity = {
                        if (!CarLifeDiagnostics.isRunning() && mediaProjection == null) stopSelfResult(startId)
                    },
                )
            }
        } else if (intent?.action == ACTION_START_DIAGNOSTIC) {
            fileLog("SVC: 收到「启动 CarWith 自检」")
            if (!CarLifeDiagnostics.start(applicationContext) && !SessionController.isSessionRunning()) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_STICKY
    }

    /** 授权请求在后台等待，前台类型和 MediaProjection 状态在服务主线程更新。 */
    private fun acquireProjectionSilently(): Boolean {
        if (mediaProjection != null) return true
        val grant = SilentProjectionActivity.request(applicationContext) ?: return false
        val task = FutureTask { !destroyed && takeProjection(grant.resultCode, grant.data) }
        mainExecutor.execute(task)
        return try {
            task.get(5, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            task.cancel(false)
            Thread.currentThread().interrupt()
            false
        } catch (error: Exception) {
            task.cancel(false)
            fileLog("SVC: 自动投影未就绪（${error.javaClass.simpleName}）")
            false
        }
    }

    private fun takeProjection(
        code: Int,
        data: Intent,
    ): Boolean {
        if (ownedProjection != null) return true
        var candidate: MediaProjection? = null
        return try {
            updateForeground(withProjection = true)
            val manager = getSystemService(MediaProjectionManager::class.java)
            val projection = checkNotNull(manager?.getMediaProjection(code, data))
            candidate = projection
            projection.registerCallback(
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        if (ownedProjection !== projection) return
                        clearProjection()
                        runCatching { updateForeground(withProjection = false) }
                        fileLog("SVC: MediaProjection 被系统停止（onStop）——音频/镜像需重新授权")
                    }
                },
                Handler(mainLooper),
            )
            ownedProjection = projection
            mediaProjection = projection
            fileLog("SVC: MediaProjection 就绪（投影创建成功）")
            true
        } catch (error: Exception) {
            clearProjection()
            runCatching { candidate?.stop() }
            runCatching { updateForeground(withProjection = false) }
            fileLog("SVC: getMediaProjection 失败 - ${error.javaClass.simpleName}")
            false
        }
    }

    private fun tryUpdateForeground(withProjection: Boolean): Boolean =
        try {
            updateForeground(withProjection)
            true
        } catch (error: Exception) {
            fileLog("SVC: 前台服务启动被系统拒绝（${error.javaClass.simpleName}: ${error.message}）")
            false
        }

    private fun updateForeground(withProjection: Boolean) {
        val connected = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        val types = if (withProjection) connected or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else connected
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), types)
    }

    private fun clearProjection(): MediaProjection? {
        val previous = ownedProjection
        ownedProjection = null
        if (mediaProjection === previous) mediaProjection = null
        previous?.let(SessionController::stopProjectionAudio)
        return previous
    }

    override fun onDestroy() {
        destroyed = true
        runCatching { clearProjection()?.stop() }
        CarLifeDiagnostics.stop()
        releaseLocks()
        super.onDestroy()
    }

    /** 投影生命周期等关键事件：logcat + 文件双写（HKS 环境下文件是唯一可读通道）。 */
    private fun fileLog(message: String) {
        android.util.Log.i("CarPlayService", message)
        DebugFileLog
            .append(this, message)
    }

    companion object {
        internal fun requestCarWithAutoConnection(context: Context) {
            if (!AutoConnectPrefs.carWithEnabled(context) ||
                SessionController.isSessionRunning() ||
                SessionController.sessionStarting.get()
            ) {
                return
            }
            val target = TargetDevicePrefs.get(context) ?: return
            if (AutoConnectPrefs.isManualStopCoolingDown(context, target.address) ||
                AutoConnectPrefs.isMfiAutoConnectBlocked(context, target.address) ||
                AutoReconnectGuard.block(context, target.address) != null
            ) {
                return
            }
            runCatching {
                context.startForegroundService(
                    Intent(context, CarPlayService::class.java)
                        .setAction(ACTION_AUTO_START_SESSION)
                        .putExtra(EXTRA_PEER_ADDRESS, target.address),
                )
            }.onFailure {
                DebugFileLog.append(context, "AUTO: CarWith 自动车联启动被系统拒绝（${it.javaClass.simpleName}）")
            }
        }

        private const val CHANNEL_ID = "carplay_connection"
        private const val NOTIFICATION_ID = 1

        /** 上车自动连接：车机蓝牙 ACL 连上时由 CarBluetoothReceiver 投递。 */
        const val ACTION_AUTO_START_SESSION = "com.mcarplay.app.action.AUTO_START"

        /** 触发自动连接的那台车机的 ACL 地址（熔断按它隔离，默认自动模式也有效）。 */
        const val EXTRA_PEER_ADDRESS = "com.mcarplay.app.extra.AUTO_PEER_ADDRESS"

        /** 目标蓝牙 ACL 断开时检查是否自动收摊；Wi-Fi 视频已启动时保留会话。 */
        const val ACTION_AUTO_STOP_SESSION = "com.mcarplay.app.action.AUTO_STOP"

        /** CarWith-only connectivity self-test; keeps the process alive without CarPlay. */
        const val ACTION_START_DIAGNOSTIC = "com.mcarplay.app.action.START_CARLIFE_DIAGNOSTIC"

        const val ACTION_STOP_DIAGNOSTIC = "com.mcarplay.app.action.STOP_CARLIFE_DIAGNOSTIC"

        /** 镜像模式：授权后由 MainActivity 写入；服务重声明 FGS 类型后方可创建虚拟屏。 */
        @Volatile
        var mediaProjection: MediaProjection? = null
            private set

        private const val ACTION_ATTACH_PROJECTION = "com.mcarplay.app.action.ATTACH_PROJECTION"
        private const val EXTRA_PROJECTION_CODE = "projectionResultCode"
        private const val EXTRA_PROJECTION_DATA = "projectionResultData"

        fun startWithProjection(
            context: Context,
            code: Int,
            data: Intent,
        ) {
            context.startForegroundService(
                Intent(context, CarPlayService::class.java)
                    .setAction(ACTION_ATTACH_PROJECTION)
                    .putExtra(EXTRA_PROJECTION_CODE, code)
                    .putExtra(EXTRA_PROJECTION_DATA, data),
            )
        }

        fun start(context: Context) {
            context.startForegroundService(Intent(context, CarPlayService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CarPlayService::class.java))
        }

        fun startDiagnostic(context: Context) {
            context.startForegroundService(
                Intent(context, CarPlayService::class.java).setAction(ACTION_START_DIAGNOSTIC),
            )
        }

        fun stopDiagnostic(context: Context) {
            CarLifeDiagnostics.stop()
            if (!SessionController.isSessionRunning()) {
                context.stopService(Intent(context, CarPlayService::class.java))
            }
        }
    }

    private fun buildNotification(): Notification {
        val text = AppLanguage.localized(this)
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    text.getString(R.string.notif_channel_connection),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = text.getString(R.string.notif_channel_connection_desc)
                    setShowBadge(false)
                },
            )
        }
        // 点击通知 → 打开 App 主界面（此前缺 setContentIntent，点击无反应）
        val contentIntent =
            android.app.PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
            )
        return NotificationCompat
            .Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(text.getString(R.string.notif_running_title))
            .setContentText(text.getString(R.string.notif_running_text))
            .setContentIntent(contentIntent)
            .setAutoCancel(false)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }
}

/**
 * 自动连接（车机蓝牙 ACL 回连）的音频选择。
 *
 * 返回 null 表示会话已在运行：沿用本次会话已有的选择，既不重新打开声音，也不为默认值
 * 申请投屏授权。否则返回自动连接的默认值（CarWith 可用或能静默领取投屏）。
 *
 * issue #55 车主报告：已选「仅视频」后会话仍在运行，ACL 回连触发的自动连接把
 * `audioEnabledForSession` 重新置为 true，车机随后发起的 AirPlay 会话又带音频并被拆链。
 */
internal fun automaticAudioDefault(
    sessionRunning: Boolean,
    default: () -> Boolean,
): Boolean? = if (sessionRunning) null else default()
