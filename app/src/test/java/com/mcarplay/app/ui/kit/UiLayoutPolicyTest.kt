package com.mcarplay.app.ui.kit

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiLayoutPolicyTest {
    @Test
    fun compactOrLargeTextUsesScrollableHero() {
        assertFalse(UiLayoutPolicy.useFixedHero(false, 800, 1f))
        assertFalse(UiLayoutPolicy.useFixedHero(true, 359, 1f))
        assertFalse(UiLayoutPolicy.useFixedHero(true, 500, 1.31f))
        assertTrue(UiLayoutPolicy.useFixedHero(true, 360, 1.3f))
        assertTrue(UiLayoutPolicy.useFixedHero(true, 600, 1f))
    }
}
