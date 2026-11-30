package com.mcarplay.app.session

/** Why the current endpoint-to-stream attempt is being retired. */
internal enum class AttemptEndReason {
    ROUND_RESET,
    RECEIVER_ENDED,
    TERMINAL,
}

/** Ordered effects shared by all attempt-ending paths. */
internal enum class AttemptEndStep {
    BEGIN_ORDERLY_STOP,
    CLEAR_SCREEN_STREAM_RECOVERY,
    STOP_AUTO_PLAY_WATCH,
    DETACH_VIDEO_SENDER,
    STOP_OR_QUIESCE_VIDEO_SENDER,
    RELEASE_ROUND_SCREEN_RESOURCES,
    RESTORE_PHONE_SCREEN,
    STOP_AUDIO_SENDER,
    STOP_NATIVE_AUDIO_BRIDGE,
    CLEAR_AUDIO_SESSION_STATE,
    STOP_FORMAL_CARLIFE,
    CANCEL_CLIENT,
    CLOSE_CLIENT_IF_REQUESTED,
    CLEAR_CURRENT_CLIENT,
    DEACTIVATE_BLUETOOTH_GATE,
    RELEASE_SENDER_WIFI_LOCK,
    CHECK_CURRENT_SENDER,
    LOG_INTERACTION_STATS,
    RESET_ENVIRONMENT_SAMPLE,
    RECORD_VIDEO_ENDED,
    MARK_RECEIVER_MEDIA_ENDED,
    STOP_CALLBACK_CARLIFE,
    CLEAR_CARLIFE_OUTPUT_IF_OWNED,
    STOP_SCREEN_MONITOR,
    LOG_SESSION_ENDED,
    ARM_BLUETOOTH_AFTER_SESSION_END,
    DEACTIVATE_DIMMER,
    RESTORE_PHONE_SCREEN_FOR_RECEIVER_END,
    CLEANUP_SHELL_FALLBACK_NETWORK,
    ATTRIBUTE_AUDIO_TEARDOWN,
    RECORD_AUTO_RECONNECT_OUTCOME,
    DETACH_BLUETOOTH,
}

/**
 * One canonical order for the three historical cleanup paths.
 *
 * Terminal cleanup uses the same Attempt-resource order as round reset. Its caller passes
 * closeClient=false and preserveScreenSocket=true so iPhone-ordered TEARDOWN can finish before
 * the client and sender sockets close. Bluetooth detach remains ConnectionSession teardown.
 */
internal object AttemptEndCoordinator {
    private val roundResetSteps =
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
        )

    private val receiverEndedSteps =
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
        )

    fun steps(reason: AttemptEndReason): List<AttemptEndStep> =
        when (reason) {
            AttemptEndReason.ROUND_RESET -> roundResetSteps
            AttemptEndReason.RECEIVER_ENDED -> receiverEndedSteps
            AttemptEndReason.TERMINAL -> roundResetSteps
        }

    /** False stops the sequence (used when a callback belongs to an old sender). */
    fun execute(
        reason: AttemptEndReason,
        action: (AttemptEndStep) -> Boolean,
    ): Boolean {
        for (step in steps(reason)) {
            if (!action(step)) return false
        }
        return true
    }
}
