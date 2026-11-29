package com.mcarplay.app.session

import android.content.Context
import android.content.ContextWrapper
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionEnvironmentTest {
    @Test
    fun roundResetReleasesOnlyTheRetiringSenderBeforeRemovingDimmer() {
        val events = mutableListOf<String>()
        val retiringSender = Any()
        val environment = recordingEnvironment(events, retiringSender)

        environment.releaseRoundScreenResources(retiringSender) {
            events += "context"
            ContextWrapper(null)
        }

        assertEquals(listOf("release", "context", "monitor", "dimmer:false"), events)
    }

    @Test
    fun roundResetWithoutSenderDoesNotReleaseAnotherOwnersLock() {
        val events = mutableListOf<String>()
        val environment = recordingEnvironment(events, Any())

        environment.releaseRoundScreenResources(null) { null }

        assertEquals(listOf("dimmer:false"), events)
    }

    private fun recordingEnvironment(
        events: MutableList<String>,
        retiringSender: Any,
    ): SessionEnvironment =
        object : SessionEnvironment by ProductionSessionEnvironment {
            override val streamingLock: SessionStreamingLock =
                object : SessionStreamingLock {
                    override fun acquire(
                        context: Context,
                        sender: Any,
                        isCurrent: () -> Boolean,
                    ) = error("Unexpected lock acquisition during reset")

                    override fun release(sender: Any?) {
                        check(sender === retiringSender)
                        events += "release"
                    }
                }

            override val dimmer: SessionDimmer =
                object : SessionDimmer {
                    override fun isAttached(): Boolean = error("Unexpected dimmer query")

                    override fun enterDimNow() = error("Unexpected dimmer entry")

                    override fun exitPanelOff() = error("Unexpected panel change")

                    override fun setSessionActive(active: Boolean) {
                        events += "dimmer:$active"
                    }
                }

            override val screenMonitor: SessionScreenMonitor =
                object : SessionScreenMonitor {
                    override fun start(
                        context: Context,
                        log: (String) -> Unit,
                        note: (String) -> Unit,
                    ) = error("Unexpected monitor start")

                    override fun stop(context: Context) {
                        events += "monitor"
                    }
                }
        }
}
