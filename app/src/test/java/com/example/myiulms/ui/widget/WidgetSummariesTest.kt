package com.example.myiulms.ui.widget

import com.example.myiulms.ExamScheduleEntry
import com.example.myiulms.ExamScheduleSnapshot
import com.example.myiulms.ui.dashboard.CampusZone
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
            ExamScheduleEntry("Sunday, Nov 22nd, 2026", "9:00 AM - 10:00 AM", "Course A", "", "", "")
        )
        val now = today.atTime(10, 0).atZone(CampusZone).toInstant().toEpochMilli()
        val summary = examWidgetSummary(ExamScheduleSnapshot(exams, now), now)
        assertEquals("Course A", summary.title)
        assertTrue(summary.subtitle.contains("2 days left"))
    }

    @Test fun examNeverPresentsUnknownOrPastDateAsNext() {
        val exams = listOf(
            ExamScheduleEntry("Unknown", "", "Unknown date", "", "", ""),
            ExamScheduleEntry("Thursday, Nov 19th, 2026", "", "Past course", "", "", "")
        )
        val now = today.atTime(10, 0).atZone(CampusZone).toInstant().toEpochMilli()
        assertEquals("Schedule unavailable", examWidgetSummary(ExamScheduleSnapshot(exams, now), now).title)
        assertEquals("Schedule unavailable", examWidgetSummary(ExamScheduleSnapshot(emptyList(), now), now).title)
        assertEquals("Schedule unavailable", examWidgetSummary(null, now).title)
    }

    @Test fun examWidgetShowsLiveAndCompletedFromSharedStatus() {
        val now = today.atTime(9, 0).atZone(CampusZone).toInstant().toEpochMilli()
        val entry = ExamScheduleEntry("Friday, Nov 20th, 2026", "9:00 AM - 10:00 AM", "Example", "", "", "")
        val snapshot = ExamScheduleSnapshot(listOf(entry), now)
        assertTrue(examWidgetSummary(snapshot, now).subtitle.contains("In progress"))
        assertEquals("Schedule completed", examWidgetSummary(snapshot, now + 60 * 60 * 1000L).title)
    }

    @Test fun olderButFreshScheduleRemainsCompletedAfterRefreshFailure() {
        val now = today.atTime(10, 0).atZone(CampusZone).toInstant().toEpochMilli()
        val entry = ExamScheduleEntry("Sunday, Nov 1st, 2026", "9:00 AM - 10:00 AM", "Example", "", "", "")
        val snapshot = ExamScheduleSnapshot(listOf(entry), now, reliable = false)
        val summary = examWidgetSummary(snapshot, now)
        assertEquals("Schedule completed", summary.title)
        assertTrue(summary.subtitle.contains("latest unavailable"))
        val saved = examWidgetSummary(snapshot.copy(fetchedAtMillis = now - 2 * 24 * 60 * 60 * 1000L, reliable = true), now)
        assertEquals("Schedule completed", saved.title)
        assertTrue(saved.subtitle.contains("Previous schedule"))
    }

    @Test fun withdrawnFutureExamIsUnavailableButNetworkFailureKeepsReference() {
        val now = today.atTime(10, 0).atZone(CampusZone).toInstant().toEpochMilli()
        val exam = ExamScheduleEntry("Sunday, Nov 22nd, 2026", "9:00 AM - 10:00 AM", "Example", "", "", "")
        val snapshot = ExamScheduleSnapshot(listOf(exam), now, reliable = false)
        assertEquals("Schedule unavailable", examWidgetSummary(snapshot.copy(portalUnavailable = true), now).title)
        val offline = examWidgetSummary(snapshot, now)
        assertEquals("Example", offline.title)
        assertTrue(offline.subtitle.contains("refresh failed"))
    }
}
