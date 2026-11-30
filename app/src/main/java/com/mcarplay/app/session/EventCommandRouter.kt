package com.mcarplay.app.session

/** Routes event-channel commands only while the owning connection attempt is still current. */
internal class EventCommandRouter(
    private val isCurrentAttempt: () -> Boolean,
    private val onHidSendReport: (Map<*, *>) -> Unit,
    private val onIapSendMessage: (Map<*, *>) -> Unit,
    private val onForceKeyFrame: (Map<*, *>) -> Unit,
    private val onChangeModes: (Map<*, *>) -> Unit,
    private val onRequestUi: (Map<*, *>) -> Unit,
    private val onUnknown: (Map<*, *>) -> Unit,
) {
    fun route(command: Map<*, *>) {
        if (!isCurrentAttempt()) return

        when (command["type"]) {
            "hidSendReport" -> onHidSendReport(command)
            "iAPSendMessage" -> onIapSendMessage(command)
            "forceKeyFrame" -> onForceKeyFrame(command)
            "changeModes" -> onChangeModes(command)
            "requestUI" -> onRequestUi(command)
            else -> onUnknown(command)
        }
    }
}
