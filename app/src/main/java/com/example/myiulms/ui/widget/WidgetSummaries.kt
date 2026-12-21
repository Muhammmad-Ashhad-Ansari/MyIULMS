package com.example.myiulms.ui.widget

import com.example.myiulms.ExamScheduleSnapshot
import com.example.myiulms.ExamScheduleStatus
import com.example.myiulms.EXAM_STATUS_MAX_AGE_MILLIS
import com.example.myiulms.examScheduleStatus
import com.example.myiulms.domain.calendar.AcademicCalendar
import com.example.myiulms.domain.calendar.CalendarEventStatus
import com.example.myiulms.examCountdown
import com.example.myiulms.parsePortalDate
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

internal data class WidgetSummary(val title: String, val subtitle: String, val detail: String)

internal fun calendarWidgetSummary(calendar: AcademicCalendar?, today: LocalDate): WidgetSummary {
    val term = calendar?.activeTerm(today)
        ?: return WidgetSummary("Academic calendar", "Open the public calendar", "PUBLIC CALENDAR")
    val selected = term.highlightedEvent(today)
        ?: return WidgetSummary("No upcoming milestones", term.shortLabel, "TENTATIVE DATES")
    val date = selected.event.startDate.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))
    val status = when {
        selected.status == CalendarEventStatus.ONGOING -> "Happening now"
        selected.daysRemaining == 1L -> "Tomorrow"
        else -> "In ${selected.daysRemaining} days"
    }
    return WidgetSummary(selected.event.title, "Tentative · $date · $status", term.shortLabel)
}

internal fun examWidgetSummary(snapshot: ExamScheduleSnapshot?, nowMillis: Long): WidgetSummary {
    val status = examScheduleStatus(snapshot, nowMillis)
    if (status == ExamScheduleStatus.Unavailable) return WidgetSummary("Schedule unavailable", "Open Exam Schedule to check", "UNAVAILABLE")
    if (status == ExamScheduleStatus.Completed) return WidgetSummary("Schedule completed", when {
        snapshot?.reliable == false -> "Previous schedule · latest unavailable"
        snapshot != null && nowMillis - snapshot.fetchedAtMillis >= EXAM_STATUS_MAX_AGE_MILLIS -> "Previous schedule · refresh to check"
        else -> "Exams in this schedule have ended"
    }, "COMPLETED")
    status as ExamScheduleStatus.Upcoming
    val exam = snapshot!!.entries[status.index]
    val today = java.time.Instant.ofEpochMilli(nowMillis).atZone(com.example.myiulms.ui.dashboard.CampusZone).toLocalDate()
    val date = parsePortalDate(exam.dayAndDate)!!
    val days = ChronoUnit.DAYS.between(today, date)
    val formatted = date.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))
    return WidgetSummary(exam.courseTitle, "$formatted · ${if (status.inProgress) "In progress" else examCountdown(days)}${if (!snapshot.reliable) " · refresh failed" else ""}", "UPCOMING · ${exam.time}")
}
