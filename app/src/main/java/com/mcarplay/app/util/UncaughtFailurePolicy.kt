package com.mcarplay.app.util

/** Fatal JVM Errors must be delegated to Android's process-terminating handler. */
internal object UncaughtFailurePolicy {
    fun shouldDelegate(throwable: Throwable): Boolean = throwable is Error
}
