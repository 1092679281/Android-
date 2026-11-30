package com.mcarplay.app.compat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class ReceiverObservationOwnershipTest {
    @Test
    fun newerObservationCannotBeReplacedByAnOlderConcurrentCandidate() {
        val ownership = ReceiverObservationOwnership()
        ownership.beginEpoch(4)
        val older = ReceiverObservation("receiver", epoch = 4, session = 10)
        val newer = ReceiverObservation("receiver", epoch = 4, session = 11)

        assertTrue(ownership.claim(newer) { true })
        assertFalse(ownership.claim(older) { true })
        assertFalse(ownership.isCurrent(older))
        assertTrue(ownership.isCurrent(newer))
    }

    @Test
    fun concurrentOlderClaimCannotOverwriteANewerClaim() {
        val ownership = ReceiverObservationOwnership()
        ownership.beginEpoch(8)
        val older = ReceiverObservation("receiver", epoch = 8, session = 30)
        val newer = ReceiverObservation("receiver", epoch = 8, session = 31)
        val newerAttachEntered = CountDownLatch(1)
        val allowNewerAttach = CountDownLatch(1)
        val newerDone = CountDownLatch(1)
        val olderStarted = CountDownLatch(1)
        val olderDone = CountDownLatch(1)
        val olderAttachCalled = AtomicBoolean(false)
        val newerResult = AtomicBoolean(false)
        val olderResult = AtomicBoolean(true)

        Thread {
            newerResult.set(
                ownership.claim(newer) {
                    newerAttachEntered.countDown()
                    allowNewerAttach.await(2, TimeUnit.SECONDS)
                },
            )
            newerDone.countDown()
        }.start()
        assertTrue(newerAttachEntered.await(2, TimeUnit.SECONDS))

        val olderThread =
            Thread {
                olderStarted.countDown()
                olderResult.set(
                    ownership.claim(older) {
                        olderAttachCalled.set(true)
                        true
                    },
                )
                olderDone.countDown()
            }
        olderThread.start()
        assertTrue(olderStarted.await(2, TimeUnit.SECONDS))
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        while (olderThread.isAlive && olderThread.state != Thread.State.BLOCKED && System.nanoTime() < deadline) {
            Thread.yield()
        }
        assertTrue("older claim must wait behind the in-progress newer claim", olderThread.state == Thread.State.BLOCKED)
        assertFalse(olderAttachCalled.get())

        allowNewerAttach.countDown()
        assertTrue(newerDone.await(2, TimeUnit.SECONDS))
        assertTrue(olderDone.await(2, TimeUnit.SECONDS))
        assertTrue(newerResult.get())
        assertFalse(olderResult.get())
        assertFalse(olderAttachCalled.get())
        assertFalse(ownership.isCurrent(older))
    }

    @Test
    fun rejectedStateMachineAttachDoesNotClaimTheObservation() {
        val ownership = ReceiverObservationOwnership()
        ownership.beginEpoch(7)
        val observation = ReceiverObservation("receiver", epoch = 7, session = 12)
        var attachCalled = false

        assertFalse(
            ownership.claim(observation) {
                attachCalled = true
                false
            },
        )
        assertTrue(attachCalled)
        assertTrue("rejected observations must not become owners", ownership.isCurrent(observation))
    }

    @Test
    fun beginningANewEpochInvalidatesEveryPreviousObservation() {
        val ownership = ReceiverObservationOwnership()
        ownership.beginEpoch(2)
        val old = ReceiverObservation("receiver", epoch = 2, session = 20)
        assertTrue(ownership.claim(old) { true })

        ownership.beginEpoch(3)
        val current = ReceiverObservation("receiver", epoch = 3, session = 1)
        assertFalse(ownership.isCurrent(old))
        assertTrue(ownership.isCurrent(current))
        assertTrue(ownership.claim(current) { true })
    }
}
