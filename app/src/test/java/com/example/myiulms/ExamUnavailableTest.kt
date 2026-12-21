package com.example.myiulms

import com.example.myiulms.data.ExamScheduleFetch
import com.example.myiulms.data.ExamScheduleUpdate
import com.example.myiulms.data.Timestamped
import com.example.myiulms.data.classifyExamSchedulePage
import com.example.myiulms.data.examScheduleFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExamUnavailableTest {
    private val notice = "<html><body><p>This portion of the website is not available at the moment.</p></body></html>"
    private val empty = ExamSchedule("Exam schedule", null, emptyList())

    @Test fun `portal notice is recognized and unrelated pages remain inconclusive`() {
        assertEquals(ExamScheduleFetch.TemporarilyUnavailable, classifyExamSchedulePage(notice, empty))
        assertEquals(ExamScheduleFetch.Inconclusive, classifyExamSchedulePage("<p>Not available</p>", empty))
    }

    @Test fun `temporary notice follows the previously cached schedule without replacing it`() = runBlocking {
        val past = ExamSchedule("Midterm exam", null, listOf(
            ExamScheduleEntry("Monday, Jan 1st, 2024", "09:00 - 11:00", "Sample course", "", "", "")
        ))
        val previous = Timestamped(past, 123L, fromCache = true)
        val updates = examScheduleFlow(cached = { previous }, refresh = { null }).toList()
        assertEquals(listOf(ExamScheduleUpdate.Schedule(previous), ExamScheduleUpdate.TemporarilyUnavailable), updates)
    }

    @Test fun `temporary notice without a cache emits no invented schedule`() = runBlocking {
        val updates = examScheduleFlow(cached = { null }, refresh = { null }).toList()
        assertEquals(listOf(ExamScheduleUpdate.TemporarilyUnavailable), updates)
    }

    @Test fun `a subsequently published schedule is emitted as fresh data`() = runBlocking {
        val published = ExamSchedule("Final exam", null, listOf(
            ExamScheduleEntry("Monday, Jan 1st, 2029", "09:00 - 11:00", "Sample course", "", "", "")
        ))
        val updates = examScheduleFlow(cached = { null }, refresh = { published }).toList()
        val update = updates.single() as ExamScheduleUpdate.Schedule
        assertEquals(published, update.value.value)
        assertEquals(false, update.value.fromCache)
    }

    @Test fun `weekly and exam errors are selected independently`() {
        val states = mapOf(
            scheduleScreenIndex(false) to screenStateSuccess(),
            scheduleScreenIndex(true) to screenStateError("Exam refresh failed")
        )
        assertNull(states.getValue(scheduleScreenIndex(false)).error)
        assertEquals("Exam refresh failed", states.getValue(scheduleScreenIndex(true)).error)

        val weeklyFailed = mapOf(
            scheduleScreenIndex(false) to screenStateError("Weekly refresh failed"),
            scheduleScreenIndex(true) to screenStateSuccess()
        )
        assertNull(weeklyFailed.getValue(scheduleScreenIndex(true)).error)
        assertEquals("Weekly refresh failed", weeklyFailed.getValue(scheduleScreenIndex(false)).error)
    }
}
