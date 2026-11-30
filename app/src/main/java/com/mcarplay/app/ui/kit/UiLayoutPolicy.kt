package com.mcarplay.app.ui.kit

/** Pure policy for the fixed landscape hero; the measured overflow guard is in MainActivity. */
internal object UiLayoutPolicy {
    fun useFixedHero(
        landscape: Boolean,
        heightDp: Int,
        fontScale: Float,
    ): Boolean = landscape && heightDp >= 360 && fontScale <= 1.3f
}
