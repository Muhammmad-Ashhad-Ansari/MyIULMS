package com.example.myiulms

import com.example.myiulms.ui.dashboard.CampusZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.Instant

class ExamScheduleStatusTest {
    private val today = LocalDate.of(2026, 11, 22)
    private fun now(hour: Int) = today.atTime(hour, 0).atZone(CampusZone).toInstant().toEpochMilli()
    private fun exam(date: String = "Sunday, Nov 22nd, 2026", time: String = "9:00 AM - 10:00 AM") =
        ExamScheduleEntry(date, time, "Example course", "", "", "")
    private fun snapshot(entries: List<ExamScheduleEntry>, at: Long = now(8)) = ExamScheduleSnapshot(entries, at)

    @Test fun upcomingLiveAndCompletedUseCampusTime() {
        val data = snapshot(listOf(exam()))
        assertEquals(ExamScheduleStatus.Upcoming(0, false), examScheduleStatus(data, now(8)))
        assertEquals(ExamScheduleStatus.Upcoming(0, true), examScheduleStatus(data, now(9)))
        assertEquals(ExamScheduleStatus.Completed, examScheduleStatus(data, now(10)))
    }

    @Test fun missingEmptyMixedAndFailedDataAreUnavailable() {
        val bad = listOf(exam(), exam("TBA"))
        assertEquals(ExamScheduleStatus.Unavailable, examScheduleStatus(null, now(8)))
        assertEquals(ExamScheduleStatus.Unavailable, examScheduleStatus(snapshot(emptyList()), now(8)))
        assertEquals(ExamScheduleStatus.Unavailable, examScheduleStatus(snapshot(bad), now(8)))
        assertEquals(ExamScheduleStatus.Unavailable, examScheduleStatus(snapshot(listOf(exam(time = ""))), now(8)))
        assertEquals(ExamScheduleStatus.Unavailable, examScheduleStatus(snapshot(listOf(exam("Monday, Feb 30th, 2026"))), now(8)))
        assertEquals(ExamScheduleStatus.Unavailable, examScheduleStatus(snapshot(emptyList()).copy(reliable = false), now(8)))
    }

    @Test fun overnightExamIsNotCompletedAtMidnight() {
        val overnight = exam("Saturday, Nov 21st, 2026", "11:30 PM - 1:00 AM")
        val midnight = today.atStartOfDay(CampusZone).toInstant().toEpochMilli()
        val data = ExamScheduleSnapshot(listOf(overnight), midnight)
        assertEquals(ExamScheduleStatus.Upcoming(0, true), examScheduleStatus(data, midnight))
        assertEquals(ExamScheduleStatus.Completed, examScheduleStatus(data, midnight + 60 * 60 * 1000L))
    }

    @Test fun utcInstantUsesCampusCalendarAndClock() {
        val instant = Instant.parse("2026-11-22T04:30:00Z").toEpochMilli()
        val data = ExamScheduleSnapshot(listOf(exam()), instant)
        assertEquals(ExamScheduleStatus.Upcoming(0, true), examScheduleStatus(data, instant))
    }

    @Test fun staleSnapshotsAreUnavailableButFreshPastSchedulesAreCompleted() {
        val at = now(8)
        val future = snapshot(listOf(exam("Monday, Nov 30th, 2026")), at)
        assertEquals(ExamScheduleStatus.Unavailable, examScheduleStatus(future, at + EXAM_STATUS_MAX_AGE_MILLIS))
        assertEquals(ExamScheduleStatus.Unavailable, examScheduleStatus(future.copy(fetchedAtMillis = at + 1), at))
        val old = snapshot(listOf(exam("Sunday, Nov 1st, 2026")), at)
        assertEquals(ExamScheduleStatus.Completed, examScheduleStatus(old, at))
        assertEquals(ExamScheduleStatus.Completed, examScheduleStatus(old.copy(reliable = false), at))
        assertEquals(ExamScheduleStatus.Completed, examScheduleStatus(old.copy(fetchedAtMillis = at - EXAM_STATUS_MAX_AGE_MILLIS), at))
        assertTrue(examScheduleStatus(future, at) is ExamScheduleStatus.Upcoming)
    }

    @Test fun portalWithdrawalBlocksUpcomingButNotConfirmedPastOrOrdinaryRefreshFailure() {
        val future = snapshot(listOf(exam("Monday, Nov 30th, 2026")))
        assertEquals(ExamScheduleStatus.Unavailable,
            examScheduleStatus(future.copy(reliable = false, portalUnavailable = true), now(8)))
        assertEquals(ExamScheduleStatus.Upcoming(0, false),
            examScheduleStatus(future.copy(reliable = false), now(8)))
        val active = snapshot(listOf(exam()))
        assertEquals(ExamScheduleStatus.Unavailable,
            examScheduleStatus(active.copy(reliable = false, portalUnavailable = true), now(9)))
        val past = snapshot(listOf(exam("Sunday, Nov 1st, 2026")))
        assertEquals(ExamScheduleStatus.Completed,
            examScheduleStatus(past.copy(reliable = false, portalUnavailable = true), now(8)))
        assertEquals(ExamScheduleStatus.Upcoming(0, false),
            examScheduleStatus(future.copy(portalUnavailable = false), now(8)))
    }
}
