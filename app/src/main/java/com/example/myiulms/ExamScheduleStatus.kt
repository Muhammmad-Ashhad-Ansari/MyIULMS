package com.example.myiulms

import com.example.myiulms.ui.dashboard.CampusZone
import com.example.myiulms.ui.dashboard.parseScheduleInterval
import java.time.Instant

/** A conservative confidence window for an unversioned portal schedule. */
const val EXAM_STATUS_MAX_AGE_MILLIS = 24 * 60 * 60 * 1000L

data class ExamScheduleSnapshot(
    val entries: List<ExamScheduleEntry>,
    val fetchedAtMillis: Long,
    val reliable: Boolean = true,
    /** The portal explicitly withdrew the current schedule; unlike a network failure. */
    val portalUnavailable: Boolean = false
)

sealed interface ExamScheduleStatus {
    data class Upcoming(val index: Int, val inProgress: Boolean) : ExamScheduleStatus
    data object Completed : ExamScheduleStatus
    data object Unavailable : ExamScheduleStatus
}

/** Complete past schedules can be shown as ended; upcoming data must also be fresh. */
fun examScheduleStatus(snapshot: ExamScheduleSnapshot?, nowMillis: Long): ExamScheduleStatus {
    if (snapshot == null || snapshot.fetchedAtMillis > nowMillis || snapshot.entries.isEmpty())
        return ExamScheduleStatus.Unavailable
    val now = Instant.ofEpochMilli(nowMillis).atZone(CampusZone)
    val today = now.toLocalDate()
    val minute = now.hour * 60 + now.minute
    val entries = snapshot.entries
    if (entries.any { it.courseTitle.isBlank() || parsePortalDate(it.dayAndDate) == null || parseScheduleInterval(it.time) == null })
        return ExamScheduleStatus.Unavailable
    val index = nextExamIndex(entries, today, minute)
        ?: return ExamScheduleStatus.Completed
    if (snapshot.portalUnavailable) return ExamScheduleStatus.Unavailable
    if (nowMillis - snapshot.fetchedAtMillis >= EXAM_STATUS_MAX_AGE_MILLIS)
        return ExamScheduleStatus.Unavailable
    return ExamScheduleStatus.Upcoming(index, examPhase(entries[index], today, minute) == ExamPhase.InProgress)
}
