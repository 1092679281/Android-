package com.mcarplay.app.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkBindingClosureTest {
    @Test
    fun replacementMustNotBindWhenOldNetworkCannotBeReleased() {
        var releaseAllowed = false
        val binding =
            NetworkBinding<Int, Any>(
                bindProcess = { value -> value != null || releaseAllowed },
                isUsable = { true },
            )
        val old = Any()
        val next = Any()
        binding.replaceRequest(old)
        assertTrue(binding.bind(old, 1))
        binding.replaceRequest(next)
        assertFalse(binding.bind(next, 2))
        assertNull(binding.current())
        releaseAllowed = true
        assertTrue(binding.bind(next, 2))
    }
}
