package com.mcarplay.app.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionLogTest {
    @Test
    fun appendSanitizesNulAndDeliversOnlyTheNewLine() {
        val logcat = mutableListOf<String>()
        val persisted = mutableListOf<String>()
        val rendered = mutableListOf<String>()
        val log = SessionLog({ "12:34:56.789" }, logcat::add, persisted::add)
        log.listener = { rendered += it }

        log.append("frame\u0000marker")

        assertEquals(listOf("frame␀marker"), logcat)
        assertEquals(logcat, persisted)
        assertEquals(listOf("[12:34:56.789] frame␀marker\n"), rendered)
        assertEquals(rendered.single(), log.text())
    }

    @Test
    fun disablingUiLogKeepsLogcatAndPrivatePersistence() {
        val logcat = mutableListOf<String>()
        val persisted = mutableListOf<String>()
        val rendered = mutableListOf<String>()
        val log = SessionLog({ "t" }, logcat::add, persisted::add)
        log.listener = { rendered += it }
        log.enabled = false

        log.append("still diagnostic")

        assertEquals(listOf("still diagnostic"), logcat)
        assertEquals(logcat, persisted)
        assertTrue(rendered.isEmpty())
        assertTrue(log.text().isEmpty())
    }

    @Test
    fun clearIsSilentAndBufferRemainsBounded() {
        val rendered = mutableListOf<String>()
        val log = SessionLog({ "t" }, {}, {})
        log.listener = { rendered += it }

        log.append("x".repeat(40_001))
        assertEquals(1, rendered.size)
        assertTrue(log.text().length <= 20_000)

        log.clear()
        assertTrue(log.text().isEmpty())
        assertEquals(1, rendered.size)
    }

    @Test
    fun listenerCanBeDetachedWithoutChangingTheBuffer() {
        val rendered = mutableListOf<String>()
        val log = SessionLog({ "t" }, {}, {})
        log.listener = { rendered += it }
        log.append("first")
        log.listener = null
        log.append("second")

        assertEquals(1, rendered.size)
        assertTrue(log.text().contains("first"))
        assertTrue(log.text().contains("second"))
        assertFalse(log.text().isEmpty())
    }
}
