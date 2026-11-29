package com.mcarplay.app.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AttemptEndCoordinatorTest {
    @Test
    fun roundResetPreservesLegacyResourceOrderAndNeverDetachesBluetooth() {
        assertEquals(
            listOf(
                AttemptEndStep.BEGIN_ORDERLY_STOP,
                AttemptEndStep.CLEAR_SCREEN_STREAM_RECOVERY,
                AttemptEndStep.STOP_AUTO_PLAY_WATCH,
                AttemptEndStep.DETACH_VIDEO_SENDER,
                AttemptEndStep.STOP_OR_QUIESCE_VIDEO_SENDER,
                AttemptEndStep.RELEASE_ROUND_SCREEN_RESOURCES,
                AttemptEndStep.RESTORE_PHONE_SCREEN,
                AttemptEndStep.STOP_AUDIO_SENDER,
                AttemptEndStep.STOP_NATIVE_AUDIO_BRIDGE,
                AttemptEndStep.CLEAR_AUDIO_SESSION_STATE,
                AttemptEndStep.STOP_FORMAL_CARLIFE,
                AttemptEndStep.CANCEL_CLIENT,
                AttemptEndStep.CLOSE_CLIENT_IF_REQUESTED,
                AttemptEndStep.CLEAR_CURRENT_CLIENT,
                AttemptEndStep.DEACTIVATE_BLUETOOTH_GATE,
            ),
            AttemptEndCoordinator.steps(AttemptEndReason.ROUND_RESET),
        )
        assertFalse(
            AttemptEndCoordinator.steps(AttemptEndReason.ROUND_RESET).contains(AttemptEndStep.DETACH_BLUETOOTH),
        )
    }

    @Test
    fun terminalAttemptUsesSameOrderedResourcesAndLeavesBluetoothTeardownToConnectionSession() {
        assertEquals(
            AttemptEndCoordinator.steps(AttemptEndReason.ROUND_RESET),
            AttemptEndCoordinator.steps(AttemptEndReason.TERMINAL),
        )
        assertFalse(
            AttemptEndCoordinator.steps(AttemptEndReason.TERMINAL).contains(AttemptEndStep.DETACH_BLUETOOTH),
        )
    }

    @Test
    fun receiverEndedPreservesLegacyOrderAndDoesNotStopAudioSenderOrCloseAirplayClient() {
        assertEquals(
            listOf(
                AttemptEndStep.RELEASE_SENDER_WIFI_LOCK,
                AttemptEndStep.CHECK_CURRENT_SENDER,
                AttemptEndStep.LOG_INTERACTION_STATS,
                AttemptEndStep.RESET_ENVIRONMENT_SAMPLE,
                AttemptEndStep.RECORD_VIDEO_ENDED,
                AttemptEndStep.MARK_RECEIVER_MEDIA_ENDED,
                AttemptEndStep.STOP_CALLBACK_CARLIFE,
                AttemptEndStep.CLEAR_CARLIFE_OUTPUT_IF_OWNED,
                AttemptEndStep.STOP_SCREEN_MONITOR,
                AttemptEndStep.STOP_NATIVE_AUDIO_BRIDGE,
                AttemptEndStep.LOG_SESSION_ENDED,
                AttemptEndStep.ARM_BLUETOOTH_AFTER_SESSION_END,
                AttemptEndStep.DEACTIVATE_BLUETOOTH_GATE,
                AttemptEndStep.DEACTIVATE_DIMMER,
                AttemptEndStep.RESTORE_PHONE_SCREEN_FOR_RECEIVER_END,
                AttemptEndStep.CLEANUP_SHELL_FALLBACK_NETWORK,
                AttemptEndStep.ATTRIBUTE_AUDIO_TEARDOWN,
                AttemptEndStep.RECORD_AUTO_RECONNECT_OUTCOME,
            ),
            AttemptEndCoordinator.steps(AttemptEndReason.RECEIVER_ENDED),
        )
        val steps = AttemptEndCoordinator.steps(AttemptEndReason.RECEIVER_ENDED)
        assertFalse(steps.contains(AttemptEndStep.STOP_AUDIO_SENDER))
        assertFalse(steps.contains(AttemptEndStep.CLOSE_CLIENT_IF_REQUESTED))
    }

    @Test
    fun staleSenderGuardStopsAllLaterCleanupAfterReleasingItsOwnLock() {
        val observed = mutableListOf<AttemptEndStep>()
        val completed =
            AttemptEndCoordinator.execute(AttemptEndReason.RECEIVER_ENDED) { step ->
                observed += step
                step != AttemptEndStep.CHECK_CURRENT_SENDER
            }

        assertFalse(completed)
        assertEquals(
            listOf(AttemptEndStep.RELEASE_SENDER_WIFI_LOCK, AttemptEndStep.CHECK_CURRENT_SENDER),
            observed,
        )
    }

    @Test
    fun activeSenderExecutesEveryReceiverEndedStepInOrder() {
        val observed = mutableListOf<AttemptEndStep>()
        val completed =
            AttemptEndCoordinator.execute(AttemptEndReason.RECEIVER_ENDED) { step ->
                observed += step
                true
            }

        assertTrue(completed)
        assertEquals(AttemptEndCoordinator.steps(AttemptEndReason.RECEIVER_ENDED), observed)
    }
}
