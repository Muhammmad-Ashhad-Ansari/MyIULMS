package com.example.myiulms.domain.result

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** One course row from `/sic/ExamResultMid.php`, values as displayed by the portal. */
data class MidtermCourseRow(
    val course: String,
    val midterm: String,
    val quizzesAssignments: String,
    val project: String
)

/** The parsed midterm result page; [termLabel] is the optional parenthesized label in the title. */
data class MidtermResult(
    val title: String,
    val termLabel: String?,
    val rows: List<MidtermCourseRow>
)

/**
 * Keeps a recognized page (even with zero published rows) distinct from any
 * other HTML (login/challenge/gate page, or the eight-column semester result
 * page), so an unrecognized page is never shown as "no marks published yet".
 */
sealed interface MidtermParseOutcome {
    data class Recognized(val result: MidtermResult) : MidtermParseOutcome
    data object Unrecognized : MidtermParseOutcome
}

private const val MIDTERM_BODY_ID = "sic-ExamResultMid"
private const val DEFAULT_TITLE = "Exam Result"
private const val TITLE_PREFIX = "EXAM RESULT"
private val WHITESPACE = Regex("\\s+")
private val TRAILING_PAREN_LABEL = Regex("\\(([^()]+)\\)\\s*$")

/**
 * Pure parser for `/sic/ExamResultMid.php`.
 *
 * Verified structure: body id `sic-ExamResultMid`, `<h1>EXAM RESULT (...)</h1>`,
 * and `table.tblAttendance` with a `tableHeaderStyle` header row of four columns:
 * `COURSE(S)`, `MIDTERM`, `QUIZES / ASSIGNMENTS`, `PROJECT`. Data rows carry
 * four cells. The older `/sic/examresult.php` table has eight columns and no
 * `sic-ExamResultMid` body id, so it is deliberately not recognized here.
 */
fun parseMidtermResult(html: String): MidtermParseOutcome {
    val doc = Jsoup.parse(html)
    val hasMidtermBody = doc.getElementById(MIDTERM_BODY_ID) != null
    val tables = doc.select("table.tblAttendance")
    val headerTable = tables.firstOrNull(::hasMidtermHeaderRow)
    if (!hasMidtermBody && headerTable == null) return MidtermParseOutcome.Unrecognized

    val table = headerTable ?: tables.firstOrNull()
    val headingText = findHeading(doc)
    val termLabel = headingText
        ?.let { TRAILING_PAREN_LABEL.find(it)?.groupValues?.get(1)?.trim() }
        ?.takeIf { it.isNotEmpty() }
    val rows = table?.let(::parseRows).orEmpty()
    return MidtermParseOutcome.Recognized(
        MidtermResult(
            title = headingText ?: DEFAULT_TITLE,
            termLabel = termLabel,
            rows = rows
        )
    )
}

private fun findHeading(doc: Document): String? =
    doc.select("h1")
        .firstOrNull { it.text().trim().startsWith(TITLE_PREFIX, ignoreCase = true) }
        ?.text()
        ?.replace(WHITESPACE, " ")
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

private fun hasMidtermHeaderRow(table: Element): Boolean {
    val header = table.selectFirst("tr.tableHeaderStyle") ?: return false
    val cells = header.select("th, td").map(::normalizeHeader)
    if (cells.size != 4) return false
    return cells[0].startsWith("COURSE") &&
        cells[1].contains("MIDTERM") &&
        cells[2].contains("QUIZ") &&
        cells[3].contains("PROJECT")
}

private fun normalizeHeader(cell: Element): String =
    cell.text().replace(WHITESPACE, " ").trim().uppercase()

private fun parseRows(table: Element): List<MidtermCourseRow> {
    val rows = mutableListOf<MidtermCourseRow>()
    for (tr in table.select("tr")) {
        if (tr.hasClass("tableHeaderStyle")) continue
        val cells = tr.select("td")
        if (cells.size != 4) continue
        val course = cells[0].text().trim()
        if (course.isEmpty()) continue
        rows.add(
            MidtermCourseRow(
                course = course,
                midterm = cells[1].text().trim(),
                quizzesAssignments = cells[2].text().trim(),
                project = cells[3].text().trim()
            )
        )
    }
    return rows
}
