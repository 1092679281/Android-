package com.mcarplay.app.iap2

import com.mcarplay.app.compat.ReceiverFingerprint
import java.util.Locale

/**
 * Opt-in, E2LB-only 0x4300 wire-shape experiment. No other receiver is changed.
 * This is NOT known to make E2LB send 0x4301; tests are intentionally A/B.
 */
internal object E2lbAvailabilityBodyPolicy {
    enum class Shape { SINGLE_GROUP, DUAL_GROUP }

    fun select(
        model: String?,
        manufacturer: String?,
        bluetoothMac: String,
        experimentEnabled: Boolean,
    ): Shape {
        val isE2lb =
            model.equals("E2LB", ignoreCase = true) &&
                manufacturer.orEmpty().contains("general motors", ignoreCase = true)
        val macOk =
            Regex("[0-9a-fA-F]{2}(:[0-9a-fA-F]{2}){5}").matches(bluetoothMac) &&
                !bluetoothMac.equals("02:00:00:00:00:00", ignoreCase = true)
        return if (isE2lb && experimentEnabled && macOk) Shape.DUAL_GROUP else Shape.SINGLE_GROUP
    }

    fun body(
        shape: Shape,
        bluetoothMac: String,
    ): ByteArray =
        when (shape) {
            Shape.SINGLE_GROUP -> Iap2Csm.group(1, Iap2Csm.u8(0, 1), Iap2Csm.string(1, bluetoothMac))
            Shape.DUAL_GROUP -> {
                val compact = bluetoothMac.replace(":", "").uppercase(Locale.ROOT)
                val wiredId = "00008110${compact}0000"
                Iap2Csm.group(0, Iap2Csm.u8(0, 1), Iap2Csm.string(1, wiredId)) +
                    Iap2Csm.group(1, Iap2Csm.u8(0, 1), Iap2Csm.string(1, bluetoothMac.lowercase(Locale.ROOT)))
            }
        }
}

/**
 * One-way evidence gate for the E2LB 0x4300 A/B experiment.
 * A DUAL_GROUP attempt is only auto-fallen-back after its exact sequence was written and either
 * the peer restarted negotiation or that same sequence exhausted the reliable ACK retry budget
 * before 0x4301. This is an A/B compatibility probe, not proof that the body caused the failure.
 */
internal object E2lbAvailabilityFallbackPolicy {
    fun shouldUseRememberedSingleGroup(
        isE2lb: Boolean,
        experimentEnabled: Boolean,
        contextAvailable: Boolean,
        receiverFingerprint: String?,
        remembered: Boolean,
    ): Boolean =
        isE2lb &&
            experimentEnabled &&
            contextAvailable &&
            ReceiverFingerprint.isE2lbAvailabilityFingerprint(receiverFingerprint) &&
            remembered

    fun shouldFallbackToSingleGroup(
        isE2lb: Boolean,
        shape: E2lbAvailabilityBodyPolicy.Shape?,
        state: Iap2AvailabilityProgress.State,
        terminationReason: String?,
        receiptState: Iap2LinkEngine.ControlReceipt.State?,
        receiptEndedFrom: Iap2LinkEngine.ControlReceipt.State?,
        receiptLocalWriteCompleted: Boolean?,
        startSessionReceived: Boolean,
        receiptSequence: Int?,
    ): Boolean {
        val peerRestarted = terminationReason?.startsWith("peer restarted iAP2 negotiation") == true
        val availabilityRetryExhausted =
            receiptSequence != null && terminationReason == "packet $receiptSequence not acknowledged"
        return isE2lb &&
            receiptSequence != null &&
            shape == E2lbAvailabilityBodyPolicy.Shape.DUAL_GROUP &&
            state == Iap2AvailabilityProgress.State.LINK_ENDED &&
            (peerRestarted || availabilityRetryExhausted) &&
            receiptState == Iap2LinkEngine.ControlReceipt.State.ENDED &&
            receiptEndedFrom == Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED &&
            receiptLocalWriteCompleted == true &&
            !startSessionReceived
    }
}
