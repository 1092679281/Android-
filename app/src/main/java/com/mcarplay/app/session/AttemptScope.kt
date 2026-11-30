package com.mcarplay.app.session

import com.mcarplay.app.compat.ReceiverObservation
import com.mcarplay.app.diagnostics.DiagnosticCode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The eventual owner of one endpoint-to-stream attempt.
 *
 * Phase 1 deliberately keeps [LegacyAttemptScope] backed by the existing cancellation and
 * receiver-observation predicates. Call sites can adopt this contract before the legacy flags
 * are removed, without changing their current cancellation semantics.
 */
internal interface AttemptScope {
    val id: String
    val observation: ReceiverObservation?
    val isActive: Boolean
    val cancelReason: DiagnosticCode?

    fun cancel(reason: DiagnosticCode)

    fun checkActive()

    fun <T : AutoCloseable> own(resource: T): T

    /** Returns false on timeout or cancellation; true only when the latch opens while active. */
    fun await(
        latch: CountDownLatch,
        timeoutMs: Long,
    ): Boolean

    /** Sleeps for at most [ms], returning early by throwing [AttemptCancelled] on cancellation. */
    fun sleep(ms: Long)
}

internal class AttemptCancelled(
    val reason: DiagnosticCode?,
) : RuntimeException("Connection attempt cancelled: ${reason ?: "legacy cancellation"}", null, false, false)

/**
 * Compatibility implementation for the pre-AttemptScope controller.
 *
 * The old controller remains authoritative during Phase 1: cancellation is read from its existing
 * flag and receiver ownership from ReceiverDetectionRuntime. Local cancel/resource ownership is
 * available to newly extracted components, but does not manufacture a new connection generation.
 */
internal class LegacyAttemptScope(
    override val id: String,
    override val observation: ReceiverObservation?,
    private val legacyCancelled: () -> Boolean,
    private val observationIsCurrent: (ReceiverObservation?) -> Boolean,
    private val onCancel: (DiagnosticCode) -> Unit = {},
) : AttemptScope {
    private val lock = Any()
    private val cancelledSignal = CountDownLatch(1)
    private val ownedResources = mutableListOf<AutoCloseable>()
    private var localCancelReason: DiagnosticCode? = null

    override val cancelReason: DiagnosticCode?
        get() = synchronized(lock) { localCancelReason }

    override val isActive: Boolean
        get() =
            synchronized(lock) { localCancelReason == null } &&
                !legacyCancelled() &&
                observationIsCurrent(observation)

    override fun cancel(reason: DiagnosticCode) {
        val toClose =
            synchronized(lock) {
                if (localCancelReason != null) return
                localCancelReason = reason
                ownedResources.asReversed().toList().also { ownedResources.clear() }
            }
        cancelledSignal.countDown()
        runCatching { onCancel(reason) }
        toClose.forEach { resource -> runCatching { resource.close() } }
    }

    override fun checkActive() {
        if (!isActive) throw AttemptCancelled(cancelReason)
    }

    override fun <T : AutoCloseable> own(resource: T): T {
        val closeImmediately =
            !isActive ||
                synchronized(lock) {
                    if (localCancelReason != null) {
                        true
                    } else {
                        ownedResources += resource
                        false
                    }
                }
        if (closeImmediately) runCatching { resource.close() }
        return resource
    }

    override fun await(
        latch: CountDownLatch,
        timeoutMs: Long,
    ): Boolean {
        if (timeoutMs <= 0L) return latch.count == 0L && isActive
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (isActive) {
            val remainingNanos = deadline - System.nanoTime()
            if (remainingNanos <= 0L) return false
            val sliceMs = minOf(TimeUnit.NANOSECONDS.toMillis(remainingNanos).coerceAtLeast(1L), CANCEL_POLL_MS)
            if (latch.await(sliceMs, TimeUnit.MILLISECONDS)) return isActive
        }
        return false
    }

    override fun sleep(ms: Long) {
        if (ms <= 0L) {
            checkActive()
            return
        }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms)
        while (true) {
            checkActive()
            val remainingNanos = deadline - System.nanoTime()
            if (remainingNanos <= 0L) return
            val sliceMs = minOf(TimeUnit.NANOSECONDS.toMillis(remainingNanos).coerceAtLeast(1L), CANCEL_POLL_MS)
            try {
                cancelledSignal.await(sliceMs, TimeUnit.MILLISECONDS)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                throw AttemptCancelled(cancelReason)
            }
        }
    }

    private companion object {
        const val CANCEL_POLL_MS = 50L
    }
}
