package com.mcarplay.app.media

import android.content.Context
import com.mcarplay.app.video.projectionCallNotices
import com.mcarplay.app.video.projectionNavigationNotices

/** Shared persisted consent, independent of settings UI. Existing keys are preserved. */
internal object ProjectionNoticePreferences {
    private const val PREFS = "settings"
    private const val NAVIGATION = "projection_navigation_notices"
    private const val CALL = "projection_call_notices"

    fun navigation(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(NAVIGATION, false)

    fun call(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(CALL, false)

    fun setNavigation(
        context: Context,
        enabled: Boolean,
    ) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(NAVIGATION, enabled)
            .apply()
        projectionNavigationNotices.setEnabled(enabled)
    }

    fun setCall(
        context: Context,
        enabled: Boolean,
    ) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(CALL, enabled)
            .apply()
        projectionCallNotices.setEnabled(enabled)
    }
}
