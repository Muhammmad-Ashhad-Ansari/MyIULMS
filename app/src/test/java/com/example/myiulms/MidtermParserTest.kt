package com.example.myiulms

import com.example.myiulms.domain.result.MidtermCourseRow
import com.example.myiulms.domain.result.MidtermParseOutcome
import com.example.myiulms.domain.result.MidtermResult
import com.example.myiulms.domain.result.parseMidtermResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MidtermParserTest {

    @Test
    fun recognizesMidtermPageAndParsesTermLabelAndRows() {
        val html = """
            <html>
              <body id="sic-ExamResultMid" class="sic course-1">
                <h1>EXAM RESULT (SAMPLE-27)</h1>
                <table class="tblAttendance">
                  <tr class="tableHeaderStyle">
                    <td>COURSE(S)</td>
                    <td>MIDTERM</td>
                    <td>QUIZES / ASSIGNMENTS</td>
                    <td>PROJECT</td>
                  </tr>
                  <tr>
                    <td>  SYNTHETIC COURSE A  </td>
                    <td> 16 </td>
                    <td> 18 / 20 </td>
                    <td> 12 </td>
                  </tr>
                  <tr>
                    <td>DEMO LAB B</td>
                    <td>0</td>
                    <td>-</td>
                    <td></td>
                  </tr>
                </table>
              </body>
            </html>
        """.trimIndent()

        val outcome = parseMidtermResult(html)

        assertTrue(outcome is MidtermParseOutcome.Recognized)
        val result = (outcome as MidtermParseOutcome.Recognized).result
        assertEquals("EXAM RESULT (SAMPLE-27)", result.title)
        assertEquals("SAMPLE-27", result.termLabel)
        assertEquals(
            listOf(
                MidtermCourseRow("SYNTHETIC COURSE A", "16", "18 / 20", "12"),
                MidtermCourseRow("DEMO LAB B", "0", "-", "")
            ),
            result.rows
        )
    }

    @Test
    fun recognizedTableWithNoDataRowsYieldsEmptyRows() {
        val html = """
            <html>
              <body id="sic-ExamResultMid" class="sic course-1">
                <h1>EXAM RESULT (SAMPLE-28)</h1>
                <table class="tblAttendance">
                  <tr class="tableHeaderStyle">
                    <td>COURSE(S)</td>
                    <td>MIDTERM</td>
                    <td>QUIZES / ASSIGNMENTS</td>
                    <td>PROJECT</td>
                  </tr>
                </table>
              </body>
            </html>
        """.trimIndent()

        val outcome = parseMidtermResult(html)

        assertTrue(outcome is MidtermParseOutcome.Recognized)
        val result = (outcome as MidtermParseOutcome.Recognized).result
        assertEquals("EXAM RESULT (SAMPLE-28)", result.title)
        assertEquals("SAMPLE-28", result.termLabel)
        assertTrue(result.rows.isEmpty())
    }

    @Test
    fun recognizesFourColumnTableEvenWithoutBodyId() {
        val html = """
            <html>
              <body class="sic course-1">
                <h1>EXAM RESULT (SAMPLE-29)</h1>
                <table class="tblAttendance">
                  <tr class="tableHeaderStyle">
                    <td>COURSE(S)</td>
                    <td>MIDTERM</td>
                    <td>QUIZES / ASSIGNMENTS</td>
                    <td>PROJECT</td>
                  </tr>
                  <tr>
                    <td>SAMPLE COURSE C</td>
                    <td>14</td>
                    <td>10 / 10</td>
                    <td>8</td>
                  </tr>
                </table>
              </body>
            </html>
        """.trimIndent()

        val outcome = parseMidtermResult(html)

        assertTrue(outcome is MidtermParseOutcome.Recognized)
        val result = (outcome as MidtermParseOutcome.Recognized).result
        assertEquals("SAMPLE-29", result.termLabel)
        assertEquals(
            listOf(MidtermCourseRow("SAMPLE COURSE C", "14", "10 / 10", "8")),
            result.rows
        )
    }

    @Test
    fun missingHeadingFallsBackToDefaultTitleAndNullTerm() {
        val html = """
            <html>
              <body id="sic-ExamResultMid" class="sic course-1">
                <table class="tblAttendance">
                  <tr class="tableHeaderStyle">
                    <td>COURSE(S)</td>
                    <td>MIDTERM</td>
                    <td>QUIZES / ASSIGNMENTS</td>
                    <td>PROJECT</td>
                  </tr>
                  <tr>
                    <td>SAMPLE COURSE D</td>
                    <td>9</td>
                    <td>5</td>
                    <td>6</td>
                  </tr>
                </table>
              </body>
            </html>
        """.trimIndent()

        val outcome = parseMidtermResult(html)

        assertTrue(outcome is MidtermParseOutcome.Recognized)
        val result = (outcome as MidtermParseOutcome.Recognized).result
        assertEquals("Exam Result", result.title)
        assertNull(result.termLabel)
        assertEquals(1, result.rows.size)
    }

    @Test
    fun headingWithoutParenthesesHasNullTermLabel() {
        val html = """
            <html>
              <body id="sic-ExamResultMid" class="sic course-1">
                <h1>EXAM RESULT</h1>
                <table class="tblAttendance">
                  <tr class="tableHeaderStyle">
                    <td>COURSE(S)</td>
                    <td>MIDTERM</td>
                    <td>QUIZES / ASSIGNMENTS</td>
                    <td>PROJECT</td>
                  </tr>
                </table>
              </body>
            </html>
        """.trimIndent()

        val outcome = parseMidtermResult(html)

        assertTrue(outcome is MidtermParseOutcome.Recognized)
        val result = (outcome as MidtermParseOutcome.Recognized).result
        assertEquals("EXAM RESULT", result.title)
        assertNull(result.termLabel)
    }

    @Test
    fun skipsMalformedRowsBlankCoursesAndSummaryRows() {
        val html = """
            <html>
              <body id="sic-ExamResultMid" class="sic course-1">
                <h1>EXAM RESULT (SAMPLE-30)</h1>
                <table class="tblAttendance">
                  <tr class="tableHeaderStyle">
                    <td>COURSE(S)</td>
                    <td>MIDTERM</td>
                    <td>QUIZES / ASSIGNMENTS</td>
                    <td>PROJECT</td>
                  </tr>
                  <tr>
                    <td>SAMPLE COURSE E</td>
                    <td>11</td>
                    <td>7</td>
                    <td>9</td>
                  </tr>
                  <tr>
                    <td>ONLY THREE CELLS</td>
                    <td>1</td>
                    <td>2</td>
                  </tr>
                  <tr>
                    <td>TOO MANY CELLS</td>
                    <td>1</td>
                    <td>2</td>
                    <td>3</td>
                    <td>4</td>
                  </tr>
                  <tr>
                    <td>   </td>
                    <td>1</td>
                    <td>2</td>
                    <td>3</td>
                  </tr>
                  <tr>
                    <td>SUMMARY</td>
                  </tr>
                </table>
              </body>
            </html>
        """.trimIndent()

        val outcome = parseMidtermResult(html)

        assertTrue(outcome is MidtermParseOutcome.Recognized)
        val result = (outcome as MidtermParseOutcome.Recognized).result
        assertEquals(
            listOf(MidtermCourseRow("SAMPLE COURSE E", "11", "7", "9")),
            result.rows
        )
    }

    @Test
    fun unrelatedHtmlIsUnrecognized() {
        val maintenance = """
            <html>
              <body>
                <h1>Portal maintenance</h1>
                <p>Please try again later.</p>
              </body>
            </html>
        """.trimIndent()
        assertEquals(MidtermParseOutcome.Unrecognized, parseMidtermResult(maintenance))

        val loginPage = """
            <html>
              <body>
                <form action="login.php"><input name="username"><input name="password"></form>
              </body>
            </html>
        """.trimIndent()
        assertEquals(MidtermParseOutcome.Unrecognized, parseMidtermResult(loginPage))
    }

    @Test
    fun legacyEightColumnSemesterResultIsUnrecognized() {
        val html = """
            <html>
              <body class="sic course-1">
                <h1>EXAM RESULT (SAMPLE-31)</h1>
                <table class="tblAttendance">
                  <tr class="tableHeaderStyle">
                    <td>COURSE(S)</td>
                    <td>MIDTERM</td>
                    <td>QUIZES / ASSIGNMENTS</td>
                    <td>PROJECT</td>
                    <td>FINAL</td>
                    <td>TOTAL</td>
                    <td>GRADE</td>
                    <td>POINTS</td>
                  </tr>
                  <tr>
                    <td>SAMPLE COURSE F</td>
                    <td>10</td>
                    <td>8</td>
                    <td>7</td>
                    <td>30</td>
                    <td>55</td>
                    <td>B</td>
                    <td>3.0</td>
                  </tr>
                </table>
              </body>
            </html>
        """.trimIndent()

        assertEquals(MidtermParseOutcome.Unrecognized, parseMidtermResult(html))
    }

    @Test
    fun unlabeledExamHeadingWithoutMidtermTableIsUnrecognized() {
        val html = """
            <html>
              <body>
                <h1>EXAM RESULT (SAMPLE-32)</h1>
                <table class="other"><tr><td>SAMPLE COURSE G</td><td>1</td><td>2</td><td>3</td></tr></table>
              </body>
            </html>
        """.trimIndent()

        assertEquals(MidtermParseOutcome.Unrecognized, parseMidtermResult(html))
    }

    @Test
    fun midtermParseOutcomeCarriesResultValuesVerbatim() {
        val html = """
            <html>
              <body id="sic-ExamResultMid" class="sic course-1">
                <h1>EXAM RESULT (SAMPLE-33)</h1>
                <table class="tblAttendance">
                  <tr class="tableHeaderStyle">
                    <td>COURSE(S)</td>
                    <td>MIDTERM</td>
                    <td>QUIZES / ASSIGNMENTS</td>
                    <td>PROJECT</td>
                  </tr>
                  <tr>
                    <td>SAMPLE COURSE H</td>
                    <td></td>
                    <td>-</td>
                    <td>0</td>
                  </tr>
                </table>
              </body>
            </html>
        """.trimIndent()

        val outcome = parseMidtermResult(html)

        assertEquals(
            MidtermParseOutcome.Recognized(
                MidtermResult(
                    title = "EXAM RESULT (SAMPLE-33)",
                    termLabel = "SAMPLE-33",
                    rows = listOf(MidtermCourseRow("SAMPLE COURSE H", "", "-", "0"))
                )
            ),
            outcome
        )
    }

    @Test
    fun theoryLabAndAcronymCourseBadgesStayDistinct() {
        val labels = midtermBadgeLabels(
            listOf(
                "ARTIFICIAL INTELLIGENCE",
                "ARTIFICIAL INTELLIGENCE (LAB)",
                "HCI & COMPUTER GRAPHICS",
                "HCI & COMPUTER GRAPHICS LABORATORY",
                "ARTIFICIAL NEURAL NETWORKS"
            )
        )

        assertEquals(listOf("AI", "AI-L", "HCG", "HCGL", "ANN"), labels)
        assertEquals(labels.size, labels.toSet().size)
        assertTrue(labels.all { it.length in 2..4 })
    }

    @Test
    fun trailingLabWordsKeepLabMarker() {
        assertEquals(
            listOf("AI-L"),
            midtermBadgeLabels(listOf("ARTIFICIAL INTELLIGENCE LAB"))
        )
        assertEquals(
            listOf("AI-L"),
            midtermBadgeLabels(listOf("ARTIFICIAL INTELLIGENCE LABORATORY"))
        )
    }

    @Test
    fun duplicateCourseBadgesGetUniqueCompactSuffixes() {
        val labels = midtermBadgeLabels(
            listOf(
                "ARTIFICIAL INTELLIGENCE",
                "ARTIFICIAL INTELLIGENCE",
                "ARTIFICIAL INTELLIGENCE (LAB)",
                "ARTIFICIAL INTELLIGENCE (LAB)",
                "ARTIFICIAL NEURAL NETWORKS",
                "ARTIFICIAL NEURAL NETWORKS"
            )
        )

        assertEquals(listOf("AI", "AI-2", "AI-L", "AIL2", "ANN", "ANN2"), labels)
        assertEquals(labels.size, labels.toSet().size)
        assertTrue(labels.all { it.length <= 4 })
    }
}
