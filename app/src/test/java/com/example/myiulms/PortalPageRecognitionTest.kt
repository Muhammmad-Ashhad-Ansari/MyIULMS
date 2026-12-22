package com.example.myiulms

import com.example.myiulms.data.ExamScheduleFetch
import com.example.myiulms.data.classifyExamSchedulePage
import com.example.myiulms.domain.portal.*
import org.junit.Assert.*
import org.junit.Test

class PortalPageRecognitionTest {
    private fun rejected(block: () -> Unit) {
        try { block(); fail("Expected unrecognized page") } catch (_: UnrecognizedPortalPageException) { }
    }

    private val weekly = """<div class="label-head-text">Weekly Schedule</div><table><tr>
        <td class="dateStyle"><span class="dayStyle">Monday</span><table><tr><td>x</td></tr><tr><td>09:00 - 10:00</td></tr></table></td>
        <td class="detailsStyle"><table><tr><td>Course Title : Computing</td></tr></table></td>
        </tr></table>"""

    @Test fun weeklyRequiresCompletePairedRows() {
        requireWeeklyPage(weekly, parseWeeklySchedule(weekly))
        val broken = weekly.replace("detailsStyle", "changedStyle")
        rejected { requireWeeklyPage(broken, parseWeeklySchedule(broken)) }
        val partial = weekly.replace("Course Title : Computing", "Course Title :")
        rejected { requireWeeklyPage(partial, parseWeeklySchedule(partial)) }
        rejected { requireWeeklyPage("<h1>Home</h1>", parseWeeklySchedule("<h1>Home</h1>")) }
    }

    @Test fun examRejectsIncompleteRowsAndKeepsTemporaryNotice() {
        val heading = "<div class='label-head-text'>Exam Schedule</div>"
        val empty = ExamSchedule("Exam Schedule", null, emptyList())
        assertEquals(ExamScheduleFetch.Inconclusive, classifyExamSchedulePage(heading, empty))
        val row = "<table><tr><td class='dateStyle'></td><td class='detailsStyle'></td></tr></table>"
        val incomplete = ExamSchedule("Exam Schedule", null, listOf(ExamScheduleEntry("Monday", "", "Course", "", "", "")))
        assertEquals(ExamScheduleFetch.Inconclusive, classifyExamSchedulePage(heading + row, incomplete))
        assertEquals(ExamScheduleFetch.TemporarilyUnavailable, classifyExamSchedulePage("<p>This portion of the website is not available at the moment.</p>", empty))
    }

    @Test fun attendanceRequiresRecognizedNumbers() {
        val html = """<table class="attendance-table"><tr class="attendanceRow"><td class="attendanceRowCourse">Course</td><td class="attendanceRowStat">4</td><td class="attendanceRowStat">3</td><td class="attendanceRowStat">1</td></tr></table>"""
        requireAttendancePage(html, parseAttendance(html))
        val changed = html.replace(">3<", ">unknown<")
        rejected { requireAttendancePage(changed, parseAttendance(changed)) }
        rejected { requireAttendancePage("<h1>Home</h1>", parseAttendance("<h1>Home</h1>")) }
    }

    @Test fun resultRequiresItsHeadingAndTable() {
        val html = "<h1>EXAM RESULT</h1><table class='tblAttendance'><tr class='tableHeaderStyle'><th>Course</th></tr></table>"
        requireSemesterResultPage(html, parseExamResult(html))
        val changed = html.replace("tblAttendance", "unknown")
        rejected { requireSemesterResultPage(changed, parseExamResult(changed)) }
        val partial = html.replace("</table>", "<tr><td>Course</td><td>?</td></tr></table>")
        rejected { requireSemesterResultPage(partial, parseExamResult(partial)) }
    }

    @Test fun vouchersRequireTheirTableAndCompleteRows() {
        val empty = "<table id='voucherTable'><tr><th>Number</th></tr></table>"
        requireVoucherPage(empty, parseVouchers(empty))
        rejected { requireVoucherPage("<h1>Home</h1>", emptyList()) }
        val partial = "<table id='voucherTable'><tr><td>1.</td><td>Incomplete</td></tr></table>"
        rejected { requireVoucherPage(partial, parseVouchers(partial)) }
    }

    @Test fun onlyExplicitAccountRestrictionsAreShared() {
        assertTrue(isAccountWideNotice(PortalNotice("Your account is blocked.", PortalNoticeKind.Blocked)))
        assertFalse(isAccountWideNotice(PortalNotice("Access denied to this page.", PortalNoticeKind.Blocked)))
        assertFalse(isAccountWideNotice(PortalNotice("Exam schedule temporarily unavailable.", PortalNoticeKind.Notice)))
    }
}
