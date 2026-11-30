package com.mcarplay.app.session

/** Process-lifetime log buffer with incremental UI delivery and bounded memory use. */
internal class SessionLog(
    private val timestamp: () -> String,
    private val logcat: (String) -> Unit,
    private val persist: (String) -> Unit,
) {
    private val lock = Any()
    private val builder = StringBuilder()

    @Volatile
    var enabled: Boolean = true

    @Volatile
    var listener: ((String) -> Unit)? = null

    /** Logcat and private-file diagnostics remain enabled even when UI buffering is hidden. */
    fun append(message: String) {
        val clean = if (message.indexOf('\u0000') >= 0) message.replace("\u0000", "␀") else message
        logcat(clean)
        persist(clean)
        if (!enabled) return
        val line =
            synchronized(lock) {
                val stamped = "[${timestamp()}] $clean\n"
                builder.append(stamped)
                if (builder.length > MAX_BUFFER_CHARS) builder.delete(0, builder.length - TRIM_TO_CHARS)
                stamped
            }
        listener?.invoke(line)
    }

    fun text(): String = synchronized(lock) { builder.toString() }

    /** Clearing is intentionally silent: the caller explicitly refreshes the rendered console. */
    fun clear() {
        synchronized(lock) { builder.setLength(0) }
    }

    private companion object {
        const val MAX_BUFFER_CHARS = 40_000
        const val TRIM_TO_CHARS = 20_000
    }
}
