package com.mcarplay.app.video

/** Passive, identity-free status from a classified default-dialer notification. */
internal enum class ProjectionCallNotice { INCOMING, ONGOING }

internal object ProjectionCallNoticePolicy {
    fun classify(
        packageName: String,
        defaultDialer: String?,
        category: String?,
        callType: Int,
        ongoing: Boolean,
        secret: Boolean,
        summary: Boolean,
    ): ProjectionCallNotice? {
        if (defaultDialer.isNullOrBlank() || packageName != defaultDialer || category != "call" || secret || summary) return null
        return when (callType) {
            1 -> ProjectionCallNotice.INCOMING
            2 -> ProjectionCallNotice.ONGOING.takeIf { ongoing }
            else -> null
        }
    }

    fun prioritize(notices: Iterable<ProjectionCallNotice>): ProjectionCallNotice? {
        var ongoing = false
        for (notice in notices) {
            if (notice == ProjectionCallNotice.INCOMING) return notice
            ongoing = true
        }
        return ProjectionCallNotice.ONGOING.takeIf { ongoing }
    }

    // The existing source-recovery warning must never be hidden by a call indication.
    fun visible(
        notice: ProjectionCallNotice?,
        source: ProjectionSourceStatus,
    ): ProjectionCallNotice? = notice.takeUnless { source == ProjectionSourceStatus.RECOVERING }
}

internal val projectionCallNotices = ProjectionNoticeStore<ProjectionCallNotice>()
