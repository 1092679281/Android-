package com.mcarplay.app.bt

import java.io.Closeable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Exactly one Bluetooth iAP2 control owner at a time.
 *
 * Receiver-initiated (inbound) RFCOMM may replace an outgoing attempt that
 * has not delivered a session endpoint. It may never steal an already
 * confirmed session or another inbound session.
 *
 * The new owner MUST wait for old lease retirement before exchanging protocol
 * bytes. No network or Bluetooth APIs run under the arbitration lock.
 */
internal class BluetoothSessionArbiter {
    private val lock = Any()
    private var owner: Lease? = null

    /** Preempted sockets still cleaning up must block all new ownership after inbound timeout. */
    private val retiringLeases = LinkedHashSet<Lease>()
    private var activeSession: Boolean = false

    val inboundActive: Boolean get() = synchronized(lock) { owner?.inbound == true }
    val controlActive: Boolean get() = synchronized(lock) { owner != null || retiringLeases.isNotEmpty() }

    var sessionActive: Boolean
        get() = synchronized(lock) { activeSession }
        set(value) {
            synchronized(lock) { activeSession = value }
        }

    fun acquireOutbound(): Lease? =
        synchronized(lock) {
            if (activeSession || owner != null || retiringLeases.isNotEmpty()) {
                null
            } else {
                Lease(inbound = false, previous = null).also { owner = it }
            }
        }

    fun acquireInbound(): Lease? {
        val previous: Lease?
        val acquired: Lease
        synchronized(lock) {
            if (owner == null && retiringLeases.isNotEmpty()) return null
            previous = owner
            if (previous != null && (previous.inbound || previous.confirmed)) return null
            previous?.let {
                it.preempted = true
                retiringLeases += it
            }
            acquired = Lease(inbound = true, previous = previous)
            owner = acquired
        }
        // Closing the outgoing socket can block or trigger callbacks. Never
        // run this while holding the arbitration lock.
        previous?.deliverPreemption()
        return acquired
    }

    inner class Lease internal constructor(
        val inbound: Boolean,
        private var previous: Lease?,
    ) : Closeable {
        private val retired = CountDownLatch(1)
        private var preemptAction: (() -> Unit)? = null
        private var preemptNotified = false
        private var closed = false
        private var activeCallbacks = 0

        internal var confirmed = inbound
        internal var preempted = false

        val isCurrent: Boolean get() = synchronized(lock) { !closed && owner === this }
        val wasPreempted: Boolean get() = synchronized(lock) { preempted }

        /** Outbound must confirm only once legitimate iAP2 endpoint has arrived. */
        fun confirm(): Boolean =
            synchronized(lock) {
                if (closed || owner !== this) {
                    false
                } else {
                    confirmed = true
                    true
                }
            }

        /**
         * Start work only while this is the current owner. A callback started
         * just BEFORE preemption is allowed to finish; the new inbound owner
         * cannot begin iAP2 until ALL such callbacks and the old channel retire.
         * The callback is never run while holding [lock].
         */
        fun dispatchIfCurrent(action: () -> Unit): Boolean {
            synchronized(lock) {
                if (closed || owner !== this) return false
                activeCallbacks++
            }
            try {
                action()
            } finally {
                synchronized(lock) {
                    activeCallbacks--
                    signalRetiredIfCompleteLocked()
                }
            }
            return true
        }

        /** When a late callback is registered after preemption, invoke it once. */
        fun onPreempted(action: () -> Unit) {
            val invokeNow =
                synchronized(lock) {
                    if (preempted && !closed && !preemptNotified) {
                        preemptNotified = true
                        true
                    } else {
                        if (!preempted && !closed) preemptAction = action
                        false
                    }
                }
            if (invokeNow) runCatching { action() }
        }

        internal fun deliverPreemption() {
            val action =
                synchronized(lock) {
                    if (!preempted || closed || preemptNotified) {
                        null
                    } else {
                        preemptAction?.also {
                            preemptAction = null
                            preemptNotified = true
                        }
                    }
                }
            if (action != null) runCatching { action() }
        }

        /**
         * A preempting inbound channel cannot start its protocol negotiation
         * until the old outbound attempt has stopped (or the bounded timeout
         * has elapsed, in which case the inbound caller must abort).
         */
        fun awaitPreviousRetirement(timeoutMillis: Long): Boolean {
            if (timeoutMillis < 0) return false
            val old = synchronized(lock) { previous } ?: return isCurrent
            val complete =
                try {
                    old.retired.await(timeoutMillis, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    false
                }
            if (complete) {
                synchronized(lock) {
                    if (previous === old) previous = null
                }
            }
            return complete && isCurrent
        }

        private fun signalRetiredIfCompleteLocked() {
            if (closed && activeCallbacks == 0) {
                retiringLeases.remove(this)
                retired.countDown()
            }
        }

        override fun close() {
            synchronized(lock) {
                if (closed) return
                closed = true
                preemptAction = null
                previous = null
                if (owner === this) owner = null
                signalRetiredIfCompleteLocked()
            }
        }
    }
}
