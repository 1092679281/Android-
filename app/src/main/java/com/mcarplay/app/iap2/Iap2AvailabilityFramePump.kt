package com.mcarplay.app.iap2

/** Retains a single 0x4301 while returning unrelated control frames to the deferred queue. */
internal class Iap2AvailabilityFramePump(
    initialStartSession: Iap2Csm.Frame?,
    private val deferFrame: (Iap2Csm.Frame) -> Unit,
    private val log: (String) -> Unit,
) {
    var startSession: Iap2Csm.Frame? = initialStartSession
        private set

    fun accept(frame: Iap2Csm.Frame) {
        if (frame.messageId != Iap2MessageIds.CARPLAY_START_SESSION) {
            deferFrame(frame)
            return
        }
        if (startSession == null) {
            startSession = frame
            log("iap2 late 0x4301 received while waiting for exact 0x4300 ACK")
        } else {
            log("iap2 duplicate 0x4301 ignored while waiting for exact 0x4300 ACK")
        }
    }
}
