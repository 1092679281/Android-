package com.mcarplay.app.session

import com.mcarplay.app.compat.ReceiverObservation
import com.mcarplay.app.diagnostics.DiagnosticCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class LegacyAttemptScopeTest {
    @Test
    fun legacyFlagsRemainTheSourceOfActivityTruth() {
        val cancelled = AtomicBoolean(false)
        val current = AtomicBoolean(true)
        val observation = ReceiverObservation("binding", 4L, 9L)
        val scope = LegacyAttemptScope("attempt-1", observation, cancelled::get, { current.get() })

        assertTrue(scope.isActive)
        current.set(false)
        assertFalse(scope.isActive)
        current.set(true)
        cancelled.set(true)
        assertFalse(scope.isActive)
    }

    @Test
    fun cancelIsIdempotentClosesOwnedResourcesInReverseOrderAndKeepsFirstReason() {
        val closed = mutableListOf<Int>()
        var cancelCalls = 0
        val scope =
            LegacyAttemptScope(
                id = "attempt-2",
                observation = null,
                legacyCancelled = { false },
                observationIsCurrent = { true },
                onCancel = { cancelCalls++ },
            )
        val first = AutoCloseable { closed += 1 }
        val second = AutoCloseable { closed += 2 }
        scope.own(first)
        scope.own(second)

        scope.cancel(DiagnosticCode.USER_STOP)
        scope.cancel(DiagnosticCode.SUPERSEDED)

        assertEquals(listOf(2, 1), closed)
        assertEquals(1, cancelCalls)
        assertEquals(DiagnosticCode.USER_STOP, scope.cancelReason)
        assertFalse(scope.isActive)
        val late = AutoCloseable { closed += 3 }
        assertSame(late, scope.own(late))
        assertEquals(listOf(2, 1, 3), closed)
    }

    @Test
    fun cancellationMakesAwaitReturnFalse() {
        val scope = LegacyAttemptScope("attempt-3", null, { false }, { true })
        val started = CountDownLatch(1)
        val result = CountDownLatch(1)
        val awaitResult = AtomicBoolean(true)
        val worker =
            Thread {
                started.countDown()
                awaitResult.set(scope.await(CountDownLatch(1), 5_000L))
                result.countDown()
            }
        worker.start()
        assertTrue(started.await(1, TimeUnit.SECONDS))
        scope.cancel(DiagnosticCode.USER_STOP)

        assertTrue(result.await(500, TimeUnit.MILLISECONDS))
        assertFalse(awaitResult.get())
        worker.join(500)
    }

    @Test
    fun cancellationWakesSleepAndThrows() {
        val scope = LegacyAttemptScope("attempt-sleep", null, { false }, { true })
        val started = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val cancelled = AtomicBoolean(false)
        val worker =
            Thread {
                started.countDown()
                try {
                    scope.sleep(5_000L)
                } catch (_: AttemptCancelled) {
                    cancelled.set(true)
                } finally {
                    finished.countDown()
                }
            }
        worker.start()
        assertTrue(started.await(1, TimeUnit.SECONDS))
        scope.cancel(DiagnosticCode.USER_STOP)

        assertTrue(finished.await(500, TimeUnit.MILLISECONDS))
        assertTrue(cancelled.get())
        worker.join(500)
    }

    @Test
    fun checkActiveThrowsStacklessCancellationWithReason() {
        val scope = LegacyAttemptScope("attempt-4", null, { false }, { true })
        scope.cancel(DiagnosticCode.BT_LINK_CLOSED)

        try {
            scope.checkActive()
            throw AssertionError("Expected AttemptCancelled")
        } catch (cancelled: AttemptCancelled) {
            assertEquals(DiagnosticCode.BT_LINK_CLOSED, cancelled.reason)
            assertTrue(cancelled.stackTrace.isEmpty())
        }
    }
}
