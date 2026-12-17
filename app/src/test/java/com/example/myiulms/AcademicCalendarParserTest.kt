package com.example.myiulms

import com.example.myiulms.data.decodeAcademicCalendarCache
import com.example.myiulms.data.encodeAcademicCalendarCache
import com.example.myiulms.data.isAcademicCalendarCacheFresh
import com.example.myiulms.data.toDomain
import com.example.myiulms.domain.calendar.AcademicCalendar
import com.example.myiulms.domain.calendar.AcademicCalendarEvent
import com.example.myiulms.domain.calendar.AcademicTerm
import com.example.myiulms.domain.calendar.CalendarEventStatus
import com.example.myiulms.domain.calendar.TermSeason
import com.example.myiulms.domain.calendar.parseAcademicCalendar
import com.example.myiulms.domain.calendar.parseCalendarDate
import com.example.myiulms.domain.calendar.parseCalendarDateRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AcademicCalendarParserTest {

    private val sampleHtml = """
        <html><body>
          <h1>Academic Calendar</h1>
          <div class="elementor-widget-heading">
            <h2>Tentative Academic Calendar for the Spring
            Semester 2026</h2>
          </div>
          <div class="table-wrapper">
            <table class="custom-table">
              <thead><tr><th>EVENTS</th><th>DATES</th></tr></thead>
              <tbody>
                <tr><td>Commencement of Classes</td><td>Mon, February 23, 2026</td></tr>
                <tr><td>Midterm Examinations</td><td>Mon, April 27, 2026 – Tue, May 05, 2026</td></tr>
                <tr><td>Final Examination</td><td>Mon, June 29, 2026 – Tue, July 07, 2026</td></tr>
                <tr><td>Announcement of Results</td><td>Mon, July 13, 2026</td></tr>
              </tbody>
            </table>
          </div>
          <h2>Tentative Academic Calendar for the Summer Semester 2026</h2>
          <table>
            <tr><th>EVENTS</th><th>DATES</th></tr>
            <tr><td>Commencement of Classes</td><td>Mon, July 20, 2026</td></tr>
            <tr><td>Final Examination</td><td>Mon, September 14, 2026 – Sun, September 20, 2026</td></tr>
            <tr><td>Announcement of Results</td><td>Fri, September 25, 2026</td></tr>
          </table>
          <h2>Tentative Academic Calendar for the Fall Semester 2026</h2>
          <table>
            <thead><tr><th>EVENTS</th><th>DATES</th></tr></thead>
            <tbody>
              <tr><td>Commencement of Classes</td><td>Mon, October 5, 2026</td></tr>
              <tr><td>Midterm Examinations</td><td>Sun, November 22, 2026 – Sun, November 29, 2026</td></tr>
              <tr><td>Final Examination</td><td>Fri, January 29, 2027 – Sat, February 6, 2027</td></tr>
              <tr><td>Announcement of Results</td><td>Fri, February 12, 2027</td></tr>
            </tbody>
          </table>
        </body></html>
    """.trimIndent()

    @Test
    fun `parses dynamic semester tables with titles and dates`() {
        val calendar = parseAcademicCalendar(sampleHtml)

        assertEquals(3, calendar.terms.size)
        assertEquals(listOf(TermSeason.SPRING, TermSeason.SUMMER, TermSeason.FALL), calendar.terms.map { it.season })
        assertEquals(listOf(2026, 2026, 2026), calendar.terms.map { it.year })
        assertEquals(
            listOf("Spring Semester 2026", "Summer Semester 2026", "Fall Semester 2026"),
            calendar.terms.map { it.label }
        )

        val spring = calendar.terms[0]
        assertEquals(4, spring.events.size)
        assertEquals("Commencement of Classes", spring.events[0].title)
        assertEquals(LocalDate.of(2026, 2, 23), spring.events[0].startDate)
        assertNull(spring.events[0].endDate)
        assertFalse(spring.events[0].isDateRange)

        val midterm = spring.events[1]
        assertEquals("Midterm Examinations", midterm.title)
        assertEquals(LocalDate.of(2026, 4, 27), midterm.startDate)
        assertEquals(LocalDate.of(2026, 5, 5), midterm.endDate)
        assertTrue(midterm.isDateRange)

        val fall = calendar.terms[2]
        assertEquals("Final Examination", fall.events[2].title)
        assertEquals(LocalDate.of(2027, 1, 29), fall.events[2].startDate)
        assertEquals(LocalDate.of(2027, 2, 6), fall.events[2].endDate)
    }

    @Test
    fun `parses any dynamic year and heading wording without hardcoded dates`() {
        val html = """
            <html><body>
              <h3>SPRING semester 2031 tentative calendar</h3>
              <table>
                <tr><th>Events</th><th>Dates</th></tr>
                <tr><td>Orientation</td><td>Mon, Jan 6, 2031</td></tr>
                <tr><td>Final Exams</td><td>March 1, 2031 - March 4, 2031</td></tr>
              </table>
            </body></html>
        """.trimIndent()

        val calendar = parseAcademicCalendar(html)

        assertEquals(1, calendar.terms.size)
        val term = calendar.terms.single()
        assertEquals(TermSeason.SPRING, term.season)
        assertEquals(2031, term.year)
        assertEquals("Spring Semester 2031", term.label)
        assertEquals(LocalDate.of(2031, 1, 6), term.events[0].startDate)
        assertEquals(LocalDate.of(2031, 3, 1), term.events[1].startDate)
        assertEquals(LocalDate.of(2031, 3, 4), term.events[1].endDate)
    }

    @Test
    fun `parses single dates and date ranges robustly`() {
        assertEquals(LocalDate.of(2026, 10, 6), parseCalendarDate("Mon, October 6, 2025".replace("2025", "2026")))
        assertEquals(LocalDate.of(2026, 2, 23), parseCalendarDate("Mon, February 23, 2026"))
        assertEquals(LocalDate.of(2025, 10, 6), parseCalendarDate("Mon, October 6th, 2025"))
        assertEquals(LocalDate.of(2026, 7, 13), parseCalendarDate("July 13, 2026"))
        assertNull(parseCalendarDate("not a date"))
        assertNull(parseCalendarDate(""))

        val single = parseCalendarDateRange("Mon, October 5, 2026")
        assertNotNull(single)
        assertEquals(LocalDate.of(2026, 10, 5), single!!.start)
        assertNull(single.end)

        val enDash = parseCalendarDateRange("Mon, November 24, 2025 – Mon, December 01, 2025")
        assertEquals(LocalDate.of(2025, 11, 24), enDash!!.start)
        assertEquals(LocalDate.of(2025, 12, 1), enDash.end)

        val emDash = parseCalendarDateRange("Sun, January 25, 2026 — Mon, February 02, 2026")
        assertEquals(LocalDate.of(2026, 1, 25), emDash!!.start)
        assertEquals(LocalDate.of(2026, 2, 2), emDash.end)

        val hyphen = parseCalendarDateRange("March 1, 2031 - March 4, 2031")
        assertEquals(LocalDate.of(2031, 3, 1), hyphen!!.start)
        assertEquals(LocalDate.of(2031, 3, 4), hyphen.end)

        assertNull(parseCalendarDateRange("Mon, February 30, 2026"))
        assertNull(parseCalendarDateRange("Mon, February 23, 2031 – Mon, February 20, 2031"))
    }

    @Test
    fun `selects active term based on today's date`() {
        val calendar = AcademicCalendar(
            listOf(
                term("Spring", 2026, "2026-02-23", "2026-07-13"),
                term("Summer", 2026, "2026-07-20", "2026-09-25"),
                term("Fall", 2026, "2026-10-05", "2027-02-12")
            )
        )

        assertEquals("Fall 2026", calendar.activeTerm(LocalDate.of(2026, 12, 18))?.shortLabel)
        assertEquals("Spring 2026", calendar.activeTerm(LocalDate.of(2026, 4, 1))?.shortLabel)
        assertEquals("Summer 2026", calendar.activeTerm(LocalDate.of(2026, 7, 22))?.shortLabel)
        // Gaps between terms pick the nearest future term.
        assertEquals("Summer 2026", calendar.activeTerm(LocalDate.of(2026, 7, 15))?.shortLabel)
        assertEquals("Fall 2026", calendar.activeTerm(LocalDate.of(2026, 9, 28))?.shortLabel)
        // Before the first / after the last term clamp to the nearest term.
        assertEquals("Spring 2026", calendar.activeTerm(LocalDate.of(2026, 1, 1))?.shortLabel)
        assertEquals("Fall 2026", calendar.activeTerm(LocalDate.of(2027, 3, 1))?.shortLabel)
        assertNull(AcademicCalendar(emptyList()).activeTerm(LocalDate.of(2026, 12, 18)))
    }

    @Test
    fun `classifies events as passed ongoing next upcoming and upcoming`() {
        val fall = term("Fall", 2026, "2026-10-05", "2027-02-12").copy(
            events = listOf(
                AcademicCalendarEvent("Commencement of Classes", LocalDate.of(2026, 10, 5)),
                AcademicCalendarEvent(
                    "Midterm Examinations",
                    LocalDate.of(2026, 11, 22),
                    LocalDate.of(2026, 11, 29)
                ),
                AcademicCalendarEvent(
                    "Final Examination",
                    LocalDate.of(2027, 1, 29),
                    LocalDate.of(2027, 2, 6)
                ),
                AcademicCalendarEvent("Announcement of Results", LocalDate.of(2027, 2, 12))
            )
        )

        val duringMidterms = fall.classifiedEvents(LocalDate.of(2026, 11, 25))
        assertEquals(CalendarEventStatus.PASSED, duringMidterms[0].status)
        assertEquals(0L, duringMidterms[0].daysRemaining)
        assertEquals(CalendarEventStatus.ONGOING, duringMidterms[1].status)
        assertEquals(4L, duringMidterms[1].daysRemaining)
        assertEquals(CalendarEventStatus.NEXT_UPCOMING, duringMidterms[2].status)
        assertEquals(65L, duringMidterms[2].daysRemaining)
        assertEquals(CalendarEventStatus.UPCOMING, duringMidterms[3].status)
        assertEquals(79L, duringMidterms[3].daysRemaining)
        assertEquals("Midterm Examinations", fall.highlightedEvent(LocalDate.of(2026, 11, 25))?.event?.title)

        val betweenEvents = fall.classifiedEvents(LocalDate.of(2026, 12, 18))
        assertEquals(CalendarEventStatus.PASSED, betweenEvents[0].status)
        assertEquals(CalendarEventStatus.PASSED, betweenEvents[1].status)
        assertEquals(CalendarEventStatus.NEXT_UPCOMING, betweenEvents[2].status)
        assertEquals(42L, betweenEvents[2].daysRemaining)
        assertEquals(CalendarEventStatus.UPCOMING, betweenEvents[3].status)
        assertEquals("Final Examination", fall.highlightedEvent(LocalDate.of(2026, 12, 18))?.event?.title)

        // On the last day of a range the event is still ongoing, with 0 days left.
        val lastDay = fall.classifiedEvents(LocalDate.of(2026, 11, 29))
        assertEquals(CalendarEventStatus.ONGOING, lastDay[1].status)
        assertEquals(0L, lastDay[1].daysRemaining)

        // Every event passed.
        val afterTerm = fall.classifiedEvents(LocalDate.of(2027, 3, 1))
        assertTrue(afterTerm.all { it.status == CalendarEventStatus.PASSED })
        assertNull(fall.highlightedEvent(LocalDate.of(2027, 3, 1)))
    }

    @Test
    fun `computes overall term progress fraction within zero to one`() {
        val term = AcademicTerm(
            season = TermSeason.FALL,
            year = 2026,
            label = "Fall Semester 2026",
            events = listOf(
                AcademicCalendarEvent("Start", LocalDate.of(2026, 10, 5)),
                AcademicCalendarEvent("End", LocalDate.of(2027, 2, 12))
            )
        )
        val start = LocalDate.of(2026, 10, 5)
        val end = LocalDate.of(2027, 2, 12)
        val span = java.time.temporal.ChronoUnit.DAYS.between(start, end)

        assertEquals(0f, term.progressFraction(start), 0.0001f)
        assertEquals(1f, term.progressFraction(end), 0.0001f)
        assertEquals(0f, term.progressFraction(start.minusDays(30)), 0.0001f)
        assertEquals(1f, term.progressFraction(end.plusDays(30)), 0.0001f)
        assertEquals(0.5f, term.progressFraction(start.plusDays(span / 2)), 0.0001f)
        assertTrue(term.progressFraction(LocalDate.of(2026, 12, 18)) in 0f..1f)
    }

    @Test
    fun `malformed or empty html falls back to an empty calendar`() {
        assertTrue(parseAcademicCalendar("").isEmpty)
        assertTrue(parseAcademicCalendar("   ").isEmpty)
        assertTrue(parseAcademicCalendar("<html><body>No tables here</body></html>").isEmpty)
        assertTrue(parseAcademicCalendar("<html><body><h2>Academic Calendar</h2><table><tr><td>x</td></tr></table></body></html>").isEmpty)

        // Term heading but completely malformed / empty rows.
        val emptyTable = """
            <html><body>
              <h2>Tentative Academic Calendar for the Spring Semester 2026</h2>
              <table><tr><th>EVENTS</th><th>DATES</th></tr></table>
            </body></html>
        """.trimIndent()
        assertTrue(parseAcademicCalendar(emptyTable).isEmpty)

        val badRows = """
            <html><body>
              <h2>Tentative Academic Calendar for the Fall Semester 2026</h2>
              <table>
                <tr><th>EVENTS</th><th>DATES</th></tr>
                <tr><td>Bad Date</td><td>sometime in October</td></tr>
                <tr><td></td><td>Mon, October 5, 2026</td></tr>
                <tr><td>Valid Event</td><td>Mon, October 12, 2026</td></tr>
              </table>
            </body></html>
        """.trimIndent()
        val parsed = parseAcademicCalendar(badRows)
        assertEquals(1, parsed.terms.size)
        assertEquals(1, parsed.terms.single().events.size)
        assertEquals("Valid Event", parsed.terms.single().events.single().title)

        // Table without a term heading is ignored.
        val headingless = """
            <html><body>
              <table>
                <tr><th>EVENTS</th><th>DATES</th></tr>
                <tr><td>Orphan</td><td>Mon, October 5, 2026</td></tr>
              </table>
            </body></html>
        """.trimIndent()
        assertTrue(parseAcademicCalendar(headingless).isEmpty)
    }

    @Test
    fun `cache envelope round trips and expires after ttl`() {
        val calendar = parseAcademicCalendar(sampleHtml)
        val fetchedAt = 1_700_000_000_000L
        val encoded = encodeAcademicCalendarCache(calendar, fetchedAt)
        val decoded = decodeAcademicCalendarCache(encoded)

        assertNotNull(decoded)
        assertEquals(fetchedAt, decoded!!.fetchedAt)
        val restored = decoded.calendar.toDomain()
        assertEquals(3, restored.terms.size)
        assertEquals("Final Examination", restored.terms[2].events[2].title)
        assertEquals(LocalDate.of(2027, 2, 6), restored.terms[2].events[2].endDate)

        val hour = 60L * 60L * 1000L
        assertTrue(isAcademicCalendarCacheFresh(fetchedAt, fetchedAt))
        assertTrue(isAcademicCalendarCacheFresh(fetchedAt, fetchedAt + 23 * hour))
        assertFalse(isAcademicCalendarCacheFresh(fetchedAt, fetchedAt + 24 * hour))
        assertFalse(isAcademicCalendarCacheFresh(fetchedAt, fetchedAt - 1L))
        assertNull(decodeAcademicCalendarCache("not json"))
        assertNull(decodeAcademicCalendarCache("{}"))
    }

    private fun term(season: String, year: Int, start: String, end: String): AcademicTerm {
        val termSeason = requireNotNull(TermSeason.fromLabel(season))
        return AcademicTerm(
            season = termSeason,
            year = year,
            label = "${termSeason.displayName} Semester $year",
            events = listOf(
                AcademicCalendarEvent("Commencement of Classes", LocalDate.parse(start)),
                AcademicCalendarEvent("Announcement of Results", LocalDate.parse(end))
            )
        )
    }
}
