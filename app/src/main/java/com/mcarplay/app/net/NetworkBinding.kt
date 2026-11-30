package com.mcarplay.app.net

/** Owns one request and its process binding; network values may be recreated by callbacks. */
internal class NetworkBinding<N : Any, R : Any>(
    private val bindProcess: (N?) -> Boolean,
    private val isUsable: (N) -> Boolean,
    private val onUnbindFailure: () -> Unit = {},
) {
    private var request: R? = null
    private var network: N? = null
    private var unbindPending = false

    /** current() 主动清掉、但同一请求的 onLost 尚未到达的网络；onLost 到达时仍需通知一次。 */
    private var invalidated: N? = null

    @Synchronized
    fun replaceRequest(next: R?): R? {
        val previous = request
        request = next
        clearNetwork()
        invalidated = null
        return previous
    }

    /** Cancel only this request. An obsolete callback cannot unbind its replacement. */
    @Synchronized
    fun releaseIfCurrent(owner: R): Boolean {
        if (request !== owner) return false
        replaceRequest(null)
        return true
    }

    @Synchronized
    fun isCurrent(owner: R): Boolean = request === owner

    @Synchronized
    fun hasPendingUnbind(): Boolean = unbindPending

    @Synchronized
    fun bind(
        owner: R,
        candidate: N,
        isCancelled: () -> Boolean = { false },
    ): Boolean {
        if (request !== owner || isCancelled()) return false
        if (unbindPending && !clearNetwork()) return false
        if (isCancelled() || !bindProcess(candidate)) return false
        network = candidate
        invalidated = null
        if (isCancelled()) {
            clearNetwork()
            return false
        }
        return true
    }

    @Synchronized
    fun lost(
        owner: R,
        lost: N,
    ): Boolean {
        if (request !== owner) return false
        if (network == lost) {
            clearNetwork()
            return true
        }
        if (invalidated == lost) {
            invalidated = null
            return true
        }
        return false
    }

    @Synchronized
    fun current(): N? {
        if (unbindPending) {
            clearNetwork()
            return null
        }
        val current = network ?: return null
        if (!isUsable(current)) {
            clearNetwork()
            invalidated = current
            return null
        }
        return current
    }

    private fun clearNetwork(): Boolean {
        if (network == null && !unbindPending) return true
        // Never expose a logically retired network, even if the OS refuses to unbind.
        network = null
        unbindPending = !runCatching { bindProcess(null) }.getOrDefault(false)
        if (unbindPending) runCatching { onUnbindFailure() }
        return !unbindPending
    }
}
