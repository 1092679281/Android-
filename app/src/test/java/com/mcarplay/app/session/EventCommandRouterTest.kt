package com.mcarplay.app.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EventCommandRouterTest {
    @Test
    fun dispatchesEachSupportedCommandToItsDedicatedHandler() {
        val observed = mutableListOf<String>()
        val router = router({ true }, observed)

        listOf("hidSendReport", "iAPSendMessage", "forceKeyFrame", "changeModes", "requestUI").forEach { type ->
            router.route(mapOf("type" to type))
        }

        assertEquals(
            listOf("hidSendReport", "iAPSendMessage", "forceKeyFrame", "changeModes", "requestUI"),
            observed,
        )
    }

    @Test
    fun unknownAndMissingTypesUseTheDiagnosticFallback() {
        val observed = mutableListOf<String>()
        val router = router({ true }, observed)

        router.route(mapOf("type" to "privateReceiverCommand", "params" to mapOf("value" to 7)))
        router.route(emptyMap<String, Any?>())

        assertEquals(listOf("unknown", "unknown"), observed)
    }

    @Test
    fun staleAttemptDropsEveryCommandBeforeCallingHandlers() {
        val observed = mutableListOf<String>()
        var currentChecks = 0
        val router =
            router({
                currentChecks++
                false
            }, observed)

        listOf("hidSendReport", "iAPSendMessage", "forceKeyFrame", "changeModes", "requestUI", "unknown")
            .forEach { router.route(mapOf("type" to it)) }

        assertTrue(observed.isEmpty())
        assertEquals(6, currentChecks)
    }

    @Test
    fun preservesExactTypeMatchingInsteadOfStringifyingUnknownValues() {
        val observed = mutableListOf<String>()
        val router = router({ true }, observed)

        router.route(
            mapOf(
                "type" to
                    object {
                        override fun toString() = "requestUI"
                    },
            ),
        )

        assertEquals(listOf("unknown"), observed)
    }

    private fun router(
        isCurrentAttempt: () -> Boolean,
        observed: MutableList<String>,
    ) = EventCommandRouter(
        isCurrentAttempt = isCurrentAttempt,
        onHidSendReport = { observed += "hidSendReport" },
        onIapSendMessage = { observed += "iAPSendMessage" },
        onForceKeyFrame = { observed += "forceKeyFrame" },
        onChangeModes = { observed += "changeModes" },
        onRequestUi = { observed += "requestUI" },
        onUnknown = { observed += "unknown" },
    )
}
