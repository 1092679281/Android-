package com.mcarplay.app.session

import com.mcarplay.app.SessionController

/** UI boundary for the process-owned session controller; the Activity remains a replaceable sink. */
internal interface SessionUiPort {
    var phaseHint: String?
    var ssidSink: ((String) -> Unit)?
    var uiHintSink: ((String) -> Unit)?
    var dialogSink: ((SessionController.DialogSpec, onChoice: (Boolean?) -> Unit) -> Unit)?
}

/** Keeps the existing public SessionController properties source-compatible during extraction. */
internal class LegacySessionUiPort : SessionUiPort {
    @Volatile
    override var phaseHint: String? = null

    @Volatile
    override var ssidSink: ((String) -> Unit)? = null

    @Volatile
    override var uiHintSink: ((String) -> Unit)? = null

    @Volatile
    override var dialogSink: ((SessionController.DialogSpec, onChoice: (Boolean?) -> Unit) -> Unit)? = null
}
