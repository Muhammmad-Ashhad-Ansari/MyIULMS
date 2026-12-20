package com.example.myiulms.ui.widget

import com.example.myiulms.ExamScheduleEntry
import com.example.myiulms.domain.calendar.AcademicCalendar
import com.example.myiulms.domain.calendar.CalendarEventStatus
import com.example.myiulms.examCountdown
import com.example.myiulms.nextExamIndex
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

internal fun examWidgetSummary(entries: List<ExamScheduleEntry>?, today: LocalDate, minute: Int): WidgetSummary {
    if (entries == null) return WidgetSummary("No saved exam schedule", "Open Exam Schedule to check", "SAVED EXAMS")
    val index = nextExamIndex(entries, today, minute)
        ?: return if (entries.any { parsePortalDate(it.dayAndDate) == null }) {
            WidgetSummary("Exam dates unavailable", "Open Exam Schedule to check", "SAVED EXAMS")
        } else WidgetSummary("No upcoming exams", "Check the app for updates", "SAVED EXAMS")
    val exam = entries[index]
    val date = parsePortalDate(exam.dayAndDate)!!
    val days = ChronoUnit.DAYS.between(today, date)
    val formatted = date.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))
    return WidgetSummary(exam.courseTitle.ifBlank { "Upcoming exam" }, "$formatted · ${examCountdown(days)}", exam.time.ifBlank { "SAVED EXAMS" })
}
