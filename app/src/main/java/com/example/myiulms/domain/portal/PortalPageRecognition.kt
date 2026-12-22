package com.example.myiulms.domain.portal

import com.example.myiulms.AttendanceSummary
import com.example.myiulms.ExamResult
import com.example.myiulms.Voucher
import com.example.myiulms.WeeklySchedule
import java.io.IOException
import org.jsoup.Jsoup

internal class UnrecognizedPortalPageException : IOException("Unrecognized portal page")

internal fun requireWeeklyPage(html: String, schedule: WeeklySchedule) {
    val doc = Jsoup.parse(html)
    val dates = doc.select("td.dateStyle")
    val details = doc.select("td.detailsStyle")
    if (!doc.select(".label-head-text").text().contains("weekly", true) ||
        dates.isEmpty() || dates.size != details.size || dates.size != schedule.entries.size ||
        dates.indices.any { dates[it].parent() != details[it].parent() } ||
        schedule.entries.any { it.day.isBlank() || it.time.isBlank() || it.courseTitle.isBlank() }
    ) throw UnrecognizedPortalPageException()
}

internal fun requireAttendancePage(html: String, summary: AttendanceSummary) {
    val table = Jsoup.parse(html).selectFirst("table.attendance-table")
        ?: throw UnrecognizedPortalPageException()
    val rows = table.select("tr.attendanceRow")
    if ((rows.isEmpty() && table.select("td").isNotEmpty()) || rows.size != summary.courses.size || rows.any { row ->
            val stats = row.select("td.attendanceRowStat")
            row.selectFirst(".attendanceRowCourse")?.text().isNullOrBlank() ||
                stats.size < 3 || stats.take(3).any { it.text().trim().toIntOrNull() == null }
        }
    ) throw UnrecognizedPortalPageException()
}

internal fun requireSemesterResultPage(html: String, result: ExamResult) {
    val doc = Jsoup.parse(html)
    if (doc.select("h1").none { it.text().startsWith("EXAM RESULT") }) throw UnrecognizedPortalPageException()
    val table = doc.selectFirst("table.tblAttendance") ?: throw UnrecognizedPortalPageException()
    val rows = table.select("tr").filterNot { it.hasClass("tableHeaderStyle") }
    val data = rows.filter { it.select("td").size == 8 }
    if (data.size != result.rows.size || data.any { it.select("td").first()?.text().isNullOrBlank() } ||
        rows.any { row ->
            val cells = row.select("td")
            cells.isNotEmpty() && cells.size != 8 && !(cells.size == 1 && cells[0].text().startsWith("GPA"))
        }
    ) throw UnrecognizedPortalPageException()
}

internal fun requireVoucherPage(html: String, vouchers: List<Voucher>) {
    val table = Jsoup.parse(html).selectFirst("table#voucherTable") ?: throw UnrecognizedPortalPageException()
    val rows = table.select("tr").filter { it.select("td").isNotEmpty() }
    if (rows.size != vouchers.size || rows.any { row ->
            val cells = row.select("td")
            cells.size < 7 || !cells[0].text().endsWith(".")
        }
    ) throw UnrecognizedPortalPageException()
}

/** Only explicit account-level restrictions can be shared across unrelated screens. */
internal fun isAccountWideNotice(notice: PortalNotice): Boolean =
    notice.kind == PortalNoticeKind.Blocked &&
        Regex("(?i)\\b(account|profile|registration|iulms)\\b").containsMatchIn(notice.message)
