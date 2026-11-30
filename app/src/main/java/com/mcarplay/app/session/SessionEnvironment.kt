package com.mcarplay.app.session

import android.content.Context
import com.mcarplay.app.bt.BtSessionGate
import com.mcarplay.app.diagnostics.ConnectionDiagnostics
import com.mcarplay.app.diagnostics.ConnectionMilestone
import com.mcarplay.app.diagnostics.ConnectionTimeline
import com.mcarplay.app.diagnostics.DiagnosticCode
import com.mcarplay.app.service.ScreenLockMonitor
import com.mcarplay.app.service.StreamingWifiLock
import com.mcarplay.app.shizuku.CarInputClient
import com.mcarplay.app.ui.ScreenDimmer

/** Process dependencies for session orchestration. Ports preserve the existing owners and ordering. */
internal interface SessionEnvironment {
    val diagnostics: SessionDiagnostics
    val bluetoothGate: SessionBluetoothGate
    val dimmer: SessionDimmer
    val screenMonitor: SessionScreenMonitor
    val streamingLock: SessionStreamingLock

    fun setPhysicalScreenPower(on: Boolean): Boolean
}

internal interface SessionDiagnostics {
    val timeline: ConnectionTimeline

    fun begin(source: String): String

    fun receiverAttempt(): String

    fun finishCurrent(
        code: DiagnosticCode,
        failed: Boolean,
        detail: String = "",
    )

    fun issueCurrent(code: DiagnosticCode)

    fun milestoneCurrent(
        milestone: ConnectionMilestone,
        detail: String = "",
    )

    fun runtimeLog(message: String)
}

internal interface SessionBluetoothGate {
    var sessionActive: Boolean
}

internal interface SessionDimmer {
    fun isAttached(): Boolean

    fun enterDimNow()

    fun exitPanelOff()

    fun setSessionActive(active: Boolean)
}

internal interface SessionScreenMonitor {
    fun start(
        context: Context,
        log: (String) -> Unit,
        note: (String) -> Unit,
    )

    fun stop(context: Context)
}

internal interface SessionStreamingLock {
    fun acquire(
        context: Context,
        sender: Any,
        isCurrent: () -> Boolean,
    )

    fun release(sender: Any? = null)
}

internal object ProductionSessionEnvironment : SessionEnvironment {
    override val diagnostics: SessionDiagnostics =
        object : SessionDiagnostics {
            override val timeline: ConnectionTimeline
                get() = ConnectionDiagnostics.timeline

            override fun begin(source: String): String = ConnectionDiagnostics.begin(source)

            override fun receiverAttempt(): String = ConnectionDiagnostics.receiverAttempt()

            override fun finishCurrent(
                code: DiagnosticCode,
                failed: Boolean,
                detail: String,
            ) = ConnectionDiagnostics.finishCurrent(code, failed, detail)

            override fun issueCurrent(code: DiagnosticCode) = ConnectionDiagnostics.issueCurrent(code)

            override fun milestoneCurrent(
                milestone: ConnectionMilestone,
                detail: String,
            ) = ConnectionDiagnostics.milestoneCurrent(milestone, detail)

            override fun runtimeLog(message: String) = ConnectionDiagnostics.runtimeLog(message)
        }

    override val bluetoothGate: SessionBluetoothGate =
        object : SessionBluetoothGate {
            override var sessionActive: Boolean
                get() = BtSessionGate.sessionActive
                set(value) {
                    BtSessionGate.sessionActive = value
                }
        }

    override val dimmer: SessionDimmer =
        object : SessionDimmer {
            override fun isAttached(): Boolean = ScreenDimmer.isAttached()

            override fun enterDimNow() = ScreenDimmer.enterDimNow()

            override fun exitPanelOff() = ScreenDimmer.exitPanelOff()

            override fun setSessionActive(active: Boolean) = ScreenDimmer.setSessionActive(active)
        }

    override val screenMonitor: SessionScreenMonitor =
        object : SessionScreenMonitor {
            override fun start(
                context: Context,
                log: (String) -> Unit,
                note: (String) -> Unit,
            ) = ScreenLockMonitor.start(context, log, note)

            override fun stop(context: Context) = ScreenLockMonitor.stop(context)
        }

    override val streamingLock: SessionStreamingLock =
        object : SessionStreamingLock {
            override fun acquire(
                context: Context,
                sender: Any,
                isCurrent: () -> Boolean,
            ) = StreamingWifiLock.acquire(context, sender, isCurrent)

            override fun release(sender: Any?) = StreamingWifiLock.release(sender)
        }

    override fun setPhysicalScreenPower(on: Boolean): Boolean = CarInputClient.setPhysicalScreenPower(on)
}

/** Round reset only: release the old sender's lock, stop monitoring, then remove the dimmer. */
internal fun SessionEnvironment.releaseRoundScreenResources(
    sender: Any?,
    context: () -> Context?,
) {
    sender?.let { streamingLock.release(it) }
    context()?.let(screenMonitor::stop)
    dimmer.setSessionActive(false)
}
