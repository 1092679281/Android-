package com.mcarplay.app.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class UncaughtFailurePolicyTest {
    @Test
    fun recoverableExceptionsCanBeRecordedWithoutTerminatingTheProcess() {
        assertFalse(UncaughtFailurePolicy.shouldDelegate(IOException("socket closed")))
        assertFalse(UncaughtFailurePolicy.shouldDelegate(IllegalStateException("session ended")))
    }

    @Test
    fun fatalErrorsAreDelegatedToThePlatformHandler() {
        assertTrue(UncaughtFailurePolicy.shouldDelegate(AssertionError("invariant broken")))
        assertTrue(UncaughtFailurePolicy.shouldDelegate(OutOfMemoryError("allocation failed")))
    }
}
