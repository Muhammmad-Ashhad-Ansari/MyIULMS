package com.example.myiulms.ui.widget

import com.example.myiulms.ExamScheduleEntry
import com.example.myiulms.domain.calendar.AcademicCalendar
import com.example.myiulms.domain.calendar.AcademicCalendarEvent
import com.example.myiulms.domain.calendar.AcademicTerm
import com.example.myiulms.domain.calendar.TermSeason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class WidgetSummariesTest {
    private val today = LocalDate.of(2026, 11, 20)

    @Test fun calendarShowsOngoingBeforeFutureMilestone() {
        val calendar = AcademicCalendar(listOf(AcademicTerm(TermSeason.FALL, 2026, "Fall", listOf(
            AcademicCalendarEvent("Registration", today.minusDays(1), today.plusDays(1)),
            AcademicCalendarEvent("Classes", today.plusDays(5))
        ))))
        val summary = calendarWidgetSummary(calendar, today)
        assertEquals("Registration", summary.title)
        assertTrue(summary.subtitle.contains("Happening now"))
    }

    @Test fun calendarHandlesMissingAndFinishedData() {
        assertEquals("Academic calendar", calendarWidgetSummary(null, today).title)
        val calendar = AcademicCalendar(listOf(AcademicTerm(TermSeason.FALL, 2026, "Fall", listOf(
            AcademicCalendarEvent("Past event", today.minusDays(2))
        ))))
        assertEquals("No upcoming milestones", calendarWidgetSummary(calendar, today).title)
    }

    @Test fun examSelectsNearestDatedUpcomingEntry() {
        val exams = listOf(
            ExamScheduleEntry("Monday, Nov 30th, 2026", "9:00 AM - 10:00 AM", "Course B", "", "", ""),
            ExamScheduleEntry("Sunday, Nov 22nd, 2026", "9:00 AM - 10:00 AM", "Course A", "", "", ""),
            ExamScheduleEntry("Unknown", "", "Unknown date", "", "", "")
        )
        val summary = examWidgetSummary(exams, today, 600)
        assertEquals("Course A", summary.title)
        assertTrue(summary.subtitle.contains("2 days left"))
    }

    @Test fun examNeverPresentsUnknownOrPastDateAsNext() {
        val exams = listOf(
            ExamScheduleEntry("Unknown", "", "Unknown date", "", "", ""),
            ExamScheduleEntry("Thursday, Nov 19th, 2026", "", "Past course", "", "", "")
        )
        assertEquals("Exam dates unavailable", examWidgetSummary(exams, today, 600).title)
        assertEquals("No upcoming exams", examWidgetSummary(emptyList(), today, 600).title)
        assertEquals("No saved exam schedule", examWidgetSummary(null, today, 600).title)
    }
}
