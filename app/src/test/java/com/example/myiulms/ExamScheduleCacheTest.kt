package com.example.myiulms

import com.example.myiulms.data.CacheEnvelope
import com.example.myiulms.data.CachedExamSchedule
import com.example.myiulms.data.EXAM_CACHE_SCHEMA_VERSION
import com.example.myiulms.data.ExamScheduleFetch
import com.example.myiulms.data.classifyExamSchedulePage
import com.example.myiulms.data.decodeEnvelope
import com.example.myiulms.data.encodeEnvelope
import com.example.myiulms.data.isExamScheduleExpired
import com.example.myiulms.data.ownerHashOf
import com.example.myiulms.data.toCached
import com.example.myiulms.data.toModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ExamScheduleCacheTest {

    private val entries = listOf(
        ExamScheduleEntry(
            "Tuesday, Sep 15th, 2026", "12:00 - 14:30", "HCI & COMPUTER GRAPHICS",
            "DR. RIZWAN MUNIR", "503", "032607189"
        ),
        ExamScheduleEntry(
            "Thursday, Sep 17th, 2026", "12:00 - 14:30", "ADVANCE DATABASE MANAGEMENT SYSTEMS",
            "SHAHZAD AHMED", "704", "032607036"
        )
    )
    private val schedule = ExamSchedule(
        "Tentative Schedule for Final Exam",
        "This is a Tentative Examination Schedule and is subject to change.",
        entries
    )
    private val emptySchedule = ExamSchedule("Exam Schedule", null, emptyList())

    // ---------------- Envelope round trip + versioning ----------------

    @Test
    fun `exam cache envelope round trips`() {
        val envelope = CacheEnvelope(EXAM_CACHE_SCHEMA_VERSION, ownerHashOf("68669"), 42L, schedule.toCached())
        val bytes = encodeEnvelope(CachedExamSchedule.serializer(), envelope)

        assertEquals(
            envelope,
            decodeEnvelope(CachedExamSchedule.serializer(), bytes, EXAM_CACHE_SCHEMA_VERSION)
        )
    }

    @Test
    fun `exam cache reads as a miss under another schema version`() {
        val envelope = CacheEnvelope(EXAM_CACHE_SCHEMA_VERSION, ownerHashOf("68669"), 42L, schedule.toCached())
        val bytes = encodeEnvelope(CachedExamSchedule.serializer(), envelope)

        assertNull(
            decodeEnvelope(CachedExamSchedule.serializer(), bytes, EXAM_CACHE_SCHEMA_VERSION + 1)
        )
    }

    @Test
    fun `garbage exam cache reads as a miss`() {
        assertNull(
            decodeEnvelope(
                CachedExamSchedule.serializer(),
                "not json".toByteArray(),
                EXAM_CACHE_SCHEMA_VERSION
            )
        )
    }

    @Test
    fun `envelope owner scopes the saved schedule to one account`() {
        val envelope = CacheEnvelope(EXAM_CACHE_SCHEMA_VERSION, ownerHashOf("68669"), 42L, schedule.toCached())
        val decoded = decodeEnvelope(
            CachedExamSchedule.serializer(),
            encodeEnvelope(CachedExamSchedule.serializer(), envelope),
            EXAM_CACHE_SCHEMA_VERSION
        )

        assertEquals(ownerHashOf("68669"), decoded?.ownerHash)
        assertNotEquals(ownerHashOf("68670"), decoded?.ownerHash)
    }

    // ---------------- DTO mapping ----------------

    @Test
    fun `mapping preserves title notice and every entry field`() {
        assertEquals(schedule, schedule.toCached().toModel())
    }

    @Test
    fun `mapping keeps an absent notice absent`() {
        val withoutNotice = schedule.copy(notice = null)
        assertEquals(withoutNotice, withoutNotice.toCached().toModel())
    }

    // ---------------- Response classification ----------------

    @Test
    fun `parsed rows on the exam page mean the schedule is published`() {
        val html = """
            <html><body>
              <div class="label-head"><span class="label-head-text">Tentative Schedule for Final Exam</span></div>
              <table><tr><td class="dateStyle"></td><td class="detailsStyle"></td></tr>
              <tr><td class="dateStyle"></td><td class="detailsStyle"></td></tr></table>
            </body></html>
        """.trimIndent()
        assertEquals(ExamScheduleFetch.Published, classifyExamSchedulePage(html, schedule))
    }

    @Test
    fun `exam page with no rows is a confirmed withdrawal`() {
        val bannerOnly = """
            <html><body>
              <div class="label-head"><span class="label-head-text">Exam Schedule</span></div>
            </body></html>
        """.trimIndent()
        assertEquals(ExamScheduleFetch.ConfirmedEmpty, classifyExamSchedulePage(bannerOnly, emptySchedule))

        val emptyTable = """
            <html><body>
              <div class="label-head"><span class="label-head-text">Exam Schedule</span></div>
              <table><tr><td class="dateStyle"></td></tr></table>
            </body></html>
        """.trimIndent()
        assertEquals(ExamScheduleFetch.Inconclusive, classifyExamSchedulePage(emptyTable, emptySchedule))
    }

    @Test
    fun `pages that are not the exam schedule are inconclusive`() {
        // Home page / login page / proxy page: none of these may wipe the cache.
        assertEquals(
            ExamScheduleFetch.Inconclusive,
            classifyExamSchedulePage("<html><body><h1>Home</h1></body></html>", emptySchedule)
        )
        assertEquals(
            ExamScheduleFetch.Inconclusive,
            classifyExamSchedulePage("<html><body>Sign in</body></html>", emptySchedule)
        )

        // A redirect to the weekly page shares its table classes and even parses
        // into plausible rows, so only the heading can tell the two apart.
        val weeklyPage = """
            <html><body>
              <div class="label-head"><span class="label-head-text">Fall 2026 Weekly Schedule</span></div>
              <table><tr><td class="dateStyle">Monday</td><td class="detailsStyle"></td></tr></table>
            </body></html>
        """.trimIndent()
        assertEquals(ExamScheduleFetch.Inconclusive, classifyExamSchedulePage(weeklyPage, schedule))
        assertEquals(ExamScheduleFetch.Inconclusive, classifyExamSchedulePage(weeklyPage, emptySchedule))
    }

    // ---------------- Date-based expiry ----------------

    @Test
    fun `schedule far behind the grace window has expired`() {
        assertTrue(isExamScheduleExpired(entries, LocalDate.of(2027, 1, 15)))
    }

    @Test
    fun `schedule inside the grace window is still fresh`() {
        val lastExam = LocalDate.of(2026, 9, 17)
        assertFalse(isExamScheduleExpired(entries, lastExam.plusDays(14)))
        assertTrue(isExamScheduleExpired(entries, lastExam.plusDays(15)))
    }

    @Test
    fun `any future exam keeps the schedule alive`() {
        val upcoming = entries + ExamScheduleEntry(
            "Saturday, Mar 6th, 2027", "09:00 - 11:00", "OPERATING SYSTEMS", "DR. X", "101", "032600001"
        )
        assertFalse(isExamScheduleExpired(upcoming, LocalDate.of(2027, 1, 15)))
    }

    @Test
    fun `one unparsable date keeps the schedule alive`() {
        val undated = entries + ExamScheduleEntry("TBA", "", "PHYSICS", "", "", "")
        assertFalse(isExamScheduleExpired(undated, LocalDate.of(2030, 1, 1)))
    }

    @Test
    fun `an empty schedule never expires`() {
        assertFalse(isExamScheduleExpired(emptyList(), LocalDate.of(2030, 1, 1)))
    }
}
