package com.mcarplay.app.transport

import com.mcarplay.app.iap2.Iap2LinkEngine
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 链路通道：一个读线程 + 一个节奏线程驱动 [Iap2LinkEngine]，向会话层暴露
 * 阻塞式的 sendControl/recvControl 与 awaitReady。
 */
class Iap2LinkChannel(
    private val stream: DuplexStream,
    name: String = "iap2-link",
    private val log: (String) -> Unit = {},
) : Closeable {
    private val engine = Iap2LinkEngine()
    private val lock = Object()
    private val controls = ArrayDeque<ByteArray>()
    private val readyLatch = CountDownLatch(1)
    private val terminatedLatch = CountDownLatch(1)

    @Volatile
    private var terminated = false

    @Volatile
    private var localCloseRequested = false
    private val streamCloseStarted = AtomicBoolean(false)
    private var readySignalled = false

    /** 链路被引擎终止时的原因；null = 正常 close 或仍在运行。 */
    @Volatile
    var terminationReason: String? = null
        private set

    /** 对端最后一帧（含纯 ACK）的单调时钟毫秒；从未收到为 -1。 */
    @Volatile
    private var lastPeerFrameAtMillis = -1L

    /** Incoming iAP2 frames (including bare ACK), not a count of accepted application messages. */
    private var receivedPeerFrameCount = 0L

    /** Non-SYN frames carrying payload; useful to distinguish protocol data from bare link ACKs. */
    private var receivedPeerPayloadFrameCount = 0L

    /** Pure ACK-only frames; these prove link-layer activity, never CarPlay application acceptance. */
    private var receivedPeerAckOnlyFrameCount = 0L

    /** 原始字节转储预算（每方向每连接），真车字节级对照用。 */
    private var rxDumpBudget = RAW_DUMP_LIMIT
    private var txDumpBudget = RAW_DUMP_LIMIT_TX

    /** 逐帧摘要日志预算（每方向每连接）。 */
    private var rxFrameLogs = 0
    private var txFrameLogs = 0

    val isAlive: Boolean get() = !terminated && !localCloseRequested

    init {
        engine.onPeerSynchronizationAdopted = { sync ->
            log(
                "LINK: 采纳对端会话表 maxOutgoing=${sync.maxOutgoing} maxLen=${sync.maxLength} " +
                    "sessions=" + sync.sessions.joinToString { "${it.id}/k${it.kind}/v${it.version}" },
            )
        }
        engine.onUnknownSessionData = { sessionId, size ->
            log("LINK: 丢弃未知会话 $sessionId 的数据帧（$size 字节）")
        }
        engine.onFrameReceived = { control, sequence, ack, sessionId, size ->
            lastPeerFrameAtMillis = nowMillis()
            receivedPeerFrameCount++
            val isSyn = control and 0x80 != 0
            val isAck = control and 0x40 != 0
            val isExtendedAck = control and 0x20 != 0
            if (!isSyn && isAck && !isExtendedAck && size > 0) {
                receivedPeerPayloadFrameCount++
            } else if (!isSyn && isAck && size == 0) {
                receivedPeerAckOnlyFrameCount++
            }
            // 真车调试关键观测：车机在识别阶段是否回帧、回什么（静默分歧全靠它定位）
            if (rxFrameLogs < FRAME_LOG_LIMIT) {
                rxFrameLogs++
                log(
                    "LINK rx: ctl=0x${"%02x".format(control)} seq=$sequence ack=$ack " +
                        "session=$sessionId len=$size",
                )
            }
        }
        engine.onFrameSent = { control, sequence, ack, sessionId, size ->
            if (txFrameLogs < FRAME_LOG_LIMIT) {
                txFrameLogs++
                log(
                    "LINK tx: ctl=0x${"%02x".format(control)} seq=$sequence ack=$ack " +
                        "session=$sessionId len=$size",
                )
            }
        }
        // RFCOMM/蓝牙通道由 BtSession 负责关闭 socket 并在车机重连后重建。
        engine.rebuildOnNewSyn = true
        Thread({ runReader() }, "$name-reader").apply {
            isDaemon = true
            start()
        }
        Thread({ runPacer() }, "$name-pacer").apply {
            isDaemon = true
            start()
        }
    }

    /** 等待链路协商完成（会话 10 可写）。 */
    fun awaitReady(timeoutMillis: Long): Boolean {
        if (!readyLatch.await(timeoutMillis, TimeUnit.MILLISECONDS)) return false
        return isAlive
    }

    /** 对端最后一帧距今的毫秒数；从未收到过对端帧返回 null。只用于诊断日志。 */
    fun millisSinceLastPeerFrame(): Long? = lastPeerFrameAtMillis.takeIf { it >= 0 }?.let { nowMillis() - it }

    /** Snapshot only. Can include ACK-only frames; never use as proof of CarPlay activation. */
    fun peerFrameCount(): Long = synchronized(lock) { receivedPeerFrameCount }

    fun parserStats(): Iap2LinkEngine.ParserStats = synchronized(lock) { engine.parserStats() }

    /** Scoped by the sender after matching the receiver identity. */
    fun enableConservativeStartup(replyToDetect: Boolean = true) =
        synchronized(lock) {
            if (isAlive) engine.enableConservativeStartup(replyToDetect)
        }

    data class LinkSnapshot(
        val peerFrames: Long,
        val parser: Iap2LinkEngine.ParserStats,
        val alive: Boolean,
        val receiptState: Iap2LinkEngine.ControlReceipt.State?,
        val receiptEndedFrom: Iap2LinkEngine.ControlReceipt.State? = null,
        val terminationReason: String? = null,
        val receiptLocalWriteCompleted: Boolean? = null,
        val peerPayloadFrames: Long = 0L,
        val peerAckOnlyFrames: Long = 0L,
        val receiptSequence: Int? = null,
    )

    /** Counters and receipt belong to the same reader/pacer lock acquisition. */
    fun snapshot(receipt: Iap2LinkEngine.ControlReceipt? = null): LinkSnapshot =
        synchronized(lock) {
            LinkSnapshot(
                receivedPeerFrameCount,
                engine.parserStats(),
                isAlive,
                receipt?.state,
                receipt?.endedFrom,
                terminationReason,
                receipt?.localWriteCompleted,
                receivedPeerPayloadFrameCount,
                receivedPeerAckOnlyFrameCount,
                receipt?.sequence,
            )
        }

    /** Recheck just before publishing an endpoint; never hold the monitor across external callbacks. */
    internal fun requireLiveForHandoff() {
        if (!isAlive) throw IOException("iAP2 endpoint handoff rejected: ${terminationReason ?: "closed"}")
    }

    /** Reliable observed control requires a negotiated non-zero peer retransmission budget. */
    fun supportsObservedControl(): Boolean =
        synchronized(lock) {
            isAlive && engine.state == Iap2LinkEngine.State.NORMAL && (engine.peerSynchronization?.maxRetransmissions ?: 0) > 0
        }

    /** Capture baseline and enqueue under one lock; no unobserved interval before submission. */
    fun submitObservedControl(bytes: ByteArray): Pair<LinkSnapshot, Iap2LinkEngine.ControlReceipt>? =
        synchronized(lock) {
            if (!isAlive) return@synchronized null
            val before = snapshot()
            val receipt = engine.sendObservedControl(bytes, nowMillis()) ?: return@synchronized null
            processEventsLocked()
            drainOutputLocked()
            // Preserve the receipt even if the synchronous write closed the channel.
            before to receipt
        }

    /** Remaining bounded time for this reliable request, measured from its first send (or queue time). */
    fun remainingObservedAckBudgetMillis(receipt: Iap2LinkEngine.ControlReceipt): Long =
        synchronized(lock) {
            if (receipt.state == Iap2LinkEngine.ControlReceipt.State.PEER_ACKED ||
                receipt.state == Iap2LinkEngine.ControlReceipt.State.ENDED
            ) {
                return@synchronized 0L
            }
            val start = maxOf(receipt.submittedAtMillis, receipt.firstSentAtMillis ?: receipt.submittedAtMillis)
            (start + engine.reliableControlAckBudgetMillis() - nowMillis()).coerceAtLeast(0L)
        }

    /** Wait for the exact observed control request to be cumulatively ACKed or the link to end. */
    fun awaitObservedAck(
        receipt: Iap2LinkEngine.ControlReceipt,
        timeoutMillis: Long,
    ): Iap2LinkEngine.ControlReceipt.State {
        val deadline = nowMillis() + timeoutMillis.coerceAtLeast(0L)
        synchronized(lock) {
            while (isAlive &&
                receipt.state != Iap2LinkEngine.ControlReceipt.State.PEER_ACKED &&
                receipt.state != Iap2LinkEngine.ControlReceipt.State.ENDED
            ) {
                val remaining = deadline - nowMillis()
                if (remaining <= 0L) break
                try {
                    lock.wait(remaining)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
            return receipt.state
        }
    }

    /**
     * 等待链路终结（[close] 或读写失败），最多 [timeoutMillis]；返回是否已终结。
     * 可被中断：调用方若需要在已中断状态下等待，先清除中断标志、等完再恢复。
     */
    fun awaitTerminated(timeoutMillis: Long): Boolean = terminatedLatch.await(timeoutMillis, TimeUnit.MILLISECONDS) || terminated

    /** 对端协商的最大控制载荷（已扣除帧头与校验和），协商前为 null。 */
    fun peerMaxControlPayload(): Int? = synchronized(lock) { engine.peerSynchronization?.maxLength?.minus(Iap2LinkEngine.HEADER_BYTES + 1) }

    /** 排入一个完整控制载荷；链路已死返回 false。窗口满时内部积压，由 ACK 驱动发出。 */
    fun sendControl(
        bytes: ByteArray,
        awaitAck: Boolean = true,
    ): Boolean {
        synchronized(lock) {
            if (!isAlive) return false
            val accepted = engine.sendControl(bytes, nowMillis(), awaitAck)
            processEventsLocked()
            drainOutputLocked()
            return accepted && isAlive
        }
    }

    /** 取下一个控制载荷；超时或链路结束返回 null。 */
    fun recvControl(timeoutMillis: Long): ByteArray? {
        val started = nowMillis()
        synchronized(lock) {
            while (isAlive && controls.isEmpty()) {
                val remaining = timeoutMillis - (nowMillis() - started)
                if (remaining <= 0) return null
                try {
                    lock.wait(remaining)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return null
                }
            }
            // Queue extraction and termination share one lock. Never drain a retired channel.
            return if (!isAlive) null else controls.removeFirstOrNull()
        }
    }

    override fun close() {
        localCloseRequested = true
        // The writer can hold lock while blocked in RFCOMM write. Close the underlying
        // transport first, without that lock, so cancellation can interrupt the I/O.
        closeStreamOnce()
        finish(null)
    }

    private fun closeStreamOnce() {
        if (streamCloseStarted.compareAndSet(false, true)) runCatching { stream.close() }
    }

    // ---- 内部 ----

    private fun runReader() {
        try {
            synchronized(lock) {
                if (!isAlive) return
                engine.start(nowMillis())
                drainOutputLocked()
            }
            val buffer = ByteArray(4096)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) {
                    finish(null)
                    return
                }
                if (count == 0) continue
                synchronized(lock) {
                    if (!isAlive) return
                    dumpInbound(buffer.copyOf(count))
                    val previousProbeReplies = engine.startupProbeReplies
                    engine.feed(buffer.copyOf(count), nowMillis())
                    if (engine.startupProbeReplies > previousProbeReplies) {
                        log("BT-LINK: E2LB bounded startup DETECT reply=${engine.startupProbeReplies}/2; not a session reset")
                    }
                    processEventsLocked()
                    drainOutputLocked()
                    signalReadyLocked()
                    lock.notifyAll()
                }
            }
        } catch (error: Throwable) {
            finish(error.message ?: error.javaClass.simpleName)
        }
    }

    /**
     * 原始字节抓包（真车字节级对照的唯一手段）：每方向仅转储前
     * [RAW_DUMP_LIMIT] 字节，防止长期会话日志爆炸。
     */
    private fun dumpInbound(bytes: ByteArray) {
        if (bytes.isEmpty() || rxDumpBudget <= 0) return
        val shown = minOf(bytes.size, rxDumpBudget)
        log("RAW rx: " + bytes.copyOf(shown).joinToString(" ") { "%02x".format(it) })
        rxDumpBudget -= shown
    }

    private fun runPacer() {
        while (isAlive) {
            val deadline: Long?
            synchronized(lock) {
                if (!isAlive) return
                engine.advanceTime(nowMillis())
                processEventsLocked()
                drainOutputLocked()
                signalReadyLocked()
                lock.notifyAll()
                deadline = engine.nextDeadlineMillis()
                if (deadline == null) {
                    try {
                        lock.wait(PACER_POLL_MILLIS)
                    } catch (_: InterruptedException) {
                        return
                    }
                }
            }
            if (deadline != null) {
                val sleep = (deadline - nowMillis()).coerceIn(1, PACER_POLL_MILLIS)
                try {
                    Thread.sleep(sleep)
                } catch (_: InterruptedException) {
                    return
                }
            }
        }
    }

    /** 持锁调用：抽取引擎事件并搬运输出。 */
    private fun processEventsLocked() {
        while (true) {
            when (val event = engine.pollEvent() ?: return) {
                is Iap2LinkEngine.Event.Control -> {
                    if (controls.size >= 256) {
                        finishLocked(IOException("control receive queue overflow"))
                        return
                    }
                    controls.add(event.bytes)
                    lock.notifyAll()
                }

                is Iap2LinkEngine.Event.Dead -> {
                    finishLocked(event.reason?.let { IOException(it) })
                    signalReadyLocked()
                    return
                }
            }
        }
    }

    private fun drainOutputLocked() {
        if (!isAlive) return
        val pendingReceipt = engine.pendingLocalWriteReceipt()
        val bytes = engine.takeOutput()
        if (bytes.isEmpty()) return
        dumpOutbound(bytes)
        try {
            stream.write(bytes)
            pendingReceipt?.markLocalWriteCompleted()
        } catch (error: IOException) {
            finishLocked(error)
        }
        signalReadyLocked()
    }

    private fun dumpOutbound(bytes: ByteArray) {
        if (txDumpBudget <= 0) return
        val shown = minOf(bytes.size, txDumpBudget)
        log("RAW tx: " + bytes.copyOf(shown).joinToString(" ") { "%02x".format(it) })
        txDumpBudget -= shown
    }

    private fun signalReadyLocked() {
        if (isAlive && !readySignalled && engine.state == Iap2LinkEngine.State.NORMAL) {
            readySignalled = true
            readyLatch.countDown()
        }
    }

    private fun finish(reason: String?) {
        synchronized(lock) { finishLocked(reason?.let { IOException(it) }) }
    }

    private fun finishLocked(failure: IOException?) {
        if (terminated) return
        terminated = true
        terminationReason = if (localCloseRequested) null else failure?.message
        engine.feedEof() // End observed reliable receipts and clear pending output even on local close/IO failure.
        controls.clear()
        readyLatch.countDown()
        lock.notifyAll()
        closeStreamOnce()
        terminatedLatch.countDown()
        val stats = engine.parserStats()
        log(
            "LINK-PARSER: rx DETECT=${stats.detectMarkers} badHeader=${stats.invalidHeaderChecksums} " +
                "badPayload=${stats.invalidPayloadChecksums} badLength=${stats.invalidLengths} " +
                "noiseBytes=${stats.discardedNoiseBytes} peerFrames=$receivedPeerFrameCount " +
                "(counters only, no raw wire payload)",
        )
        if (terminationReason != null) {
            log("LINK closed: $terminationReason")
        } else {
            log("LINK closed")
        }
    }

    private fun nowMillis(): Long = System.nanoTime() / 1_000_000L

    private companion object {
        const val PACER_POLL_MILLIS = 20L

        // 原始字节转储预算：rx 需覆盖车机全部协商帧（Audi 实测约 140B），给 512B 余量。

        // 预算按字节计。曾为 512/256：一次完整 bring-up 都盖不住（0x1D01 单帧即 565B），
        // 提取重放 fixture（tools/extract_car_fixtures.py）会缺尾部——提到 4096 覆盖
        // 整个识别/MFi/凭据交换，长会话靠预算封顶防日志爆炸
        const val RAW_DUMP_LIMIT = 4096
        const val RAW_DUMP_LIMIT_TX = 4096

        /** 逐帧摘要日志上限（每方向每连接）。 */
        const val FRAME_LOG_LIMIT = 40
    }
}
