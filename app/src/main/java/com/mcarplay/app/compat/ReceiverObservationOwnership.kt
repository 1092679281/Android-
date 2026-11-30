package com.mcarplay.app.compat

/** Serializes epoch changes and monotonic observation claims for one receiver runtime. */
internal class ReceiverObservationOwnership {
    private val lock = Any()
    private var epoch = 0L
    private var claimed: ReceiverObservation? = null

    fun beginEpoch(
        nextEpoch: Long,
        onEpochStarted: () -> Unit = {},
    ) {
        synchronized(lock) {
            epoch = nextEpoch
            claimed = null
            onEpochStarted()
        }
    }

    fun isCurrent(observation: ReceiverObservation?): Boolean = observation == null || synchronized(lock) { isCurrentLocked(observation) }

    /** The claim is committed only if the downstream state machine accepts the observation. */
    fun claim(
        observation: ReceiverObservation,
        attach: () -> Boolean,
    ): Boolean =
        synchronized(lock) {
            if (!isCurrentLocked(observation) || !attach()) return@synchronized false
            val current = claimed
            if (current == null || observation.session >= current.session) claimed = observation
            true
        }

    private fun isCurrentLocked(observation: ReceiverObservation): Boolean =
        observation.epoch == epoch && observation.session >= (claimed?.session ?: 0L)
}
