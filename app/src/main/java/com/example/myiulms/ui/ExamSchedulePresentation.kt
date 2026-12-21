package com.example.myiulms.ui

import com.example.myiulms.EXAM_STATUS_MAX_AGE_MILLIS
import com.example.myiulms.ExamScheduleSnapshot
import com.example.myiulms.ExamScheduleStatus
import com.example.myiulms.ScreenLoadState
import com.example.myiulms.data.isExamScheduleExpired
import com.example.myiulms.ui.dashboard.CampusZone
import java.time.Instant

internal data class UnavailableExamPresentation(val message: String, val referenceOnly: Boolean)

/** Only an explicit portal notice with no schedule or a completed schedule gets the collapsed view. */
internal fun showExamUnavailableCard(
    portalUnavailable: Boolean,
    hasSchedule: Boolean,
    status: ExamScheduleStatus,
    state: ScreenLoadState
): Boolean = portalUnavailable && state.error == null && !state.portalActionRequired &&
    state.portalNotice == null && (!hasSchedule || status == ExamScheduleStatus.Completed)

/** Describes the evidence available without changing the shared exam status. */
internal fun unavailableExamPresentation(
    snapshot: ExamScheduleSnapshot?,
    fromCache: Boolean,
    refreshing: Boolean,
    nowMillis: Long
): UnavailableExamPresentation {
    val today = Instant.ofEpochMilli(nowMillis).atZone(CampusZone).toLocalDate()
    val old = snapshot != null && isExamScheduleExpired(snapshot.entries, today)
    val justFetched = snapshot != null && snapshot.reliable && !fromCache &&
        snapshot.fetchedAtMillis <= nowMillis &&
        nowMillis - snapshot.fetchedAtMillis < EXAM_STATUS_MAX_AGE_MILLIS
    val message = when {
        refreshing -> "Unavailable · Checking the portal…"
        snapshot != null && !snapshot.reliable && old -> "Unavailable · Refresh failed; older schedule shown for reference"
        snapshot != null && !snapshot.reliable -> "Unavailable · Refresh failed; schedule could not be confirmed"
        old && justFetched -> "Unavailable · Portal schedule has incomplete details"
        old -> "Unavailable · Older schedule; refresh to check for updates"
        else -> "Unavailable · Schedule details could not be confirmed"
    }
    return UnavailableExamPresentation(message, old)
}
