package com.mcarplay.app

import android.app.Application
import android.util.Log
import com.mcarplay.app.compat.ReceiverDetectionRuntime
import com.mcarplay.app.diagnostics.ConnectionDiagnostics
import com.mcarplay.app.i18n.AppLanguage
import com.mcarplay.app.media.MediaListenerService
import com.mcarplay.app.media.MediaSessionsState
import com.mcarplay.app.service.CarPlayService
import com.mcarplay.app.service.WifiLowLatencyForce
import com.mcarplay.app.settings.MediaPrefs
import com.mcarplay.app.settings.WallpaperPrefs
import com.mcarplay.app.util.DebugFileLog
import com.mcarplay.app.util.UncaughtFailurePolicy

/**
 * 进程级安全网：普通未捕获异常记录并结束故障线程；致命 JVM Error 交还 Android 原处理器，
 * 避免进程在内存、链接或断言不变量已经损坏后继续运行。可恢复异常应优先在具体任务边界处理。
 */
open class SenderApp : Application() {
    override fun onCreate() {
        super.onCreate()
        WallpaperPrefs.load(this)
        MediaListenerService.onCarWithForegroundStarted = { CarPlayService.requestCarWithAutoConnection(this) }
        MediaSessionsState.shouldProjectArtwork = { MediaPrefs.syncAlbumArt(this) }
        // 会话日志起点标记：日志文件跨进程累积（2MB 上限），导出默认只取本次启动
        // 之后的部分。必须在这里写（Application 是进程最早入口），晚于任何业务日志
        // 都会让它被算进「历史」。
        DebugFileLog.markSessionStart(this)
        ConnectionDiagnostics.initialize(this)
        // Load the private receiver binding store at process start, before the first BT session.
        ReceiverDetectionRuntime.initialize(this)
        // 上次进程被系统杀死时可能没走到 StreamingWifiLock.release()；Shizuku 就绪后恢复。
        WifiLowLatencyForce.restoreAfterCrash(this)
        // 界面语言：未选过时落到默认中文（不跟随系统语言）
        AppLanguage.applyAtStartup(this)
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (UncaughtFailurePolicy.shouldDelegate(throwable)) {
                // VM/linkage/assertion Errors can leave process-wide state corrupted; never keep running.
                if (previousHandler != null) {
                    previousHandler.uncaughtException(thread, throwable)
                } else {
                    android.os.Process.killProcess(android.os.Process.myPid())
                    kotlin.system.exitProcess(10)
                }
            } else {
                runCatching { ConnectionDiagnostics.uncaught(thread, throwable) }
                Log.e(TAG, "未捕获异常（线程 ${thread.name}，已记录并保留进程）", throwable)
            }
        }
    }

    companion object {
        private const val TAG = "CarPlaySender"
    }
}
