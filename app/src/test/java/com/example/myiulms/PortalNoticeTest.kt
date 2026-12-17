package com.example.myiulms

import com.example.myiulms.domain.portal.PortalNoticeKind
import com.example.myiulms.domain.portal.detectPortalNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contract tests for dynamic portal-notice detection.
 *
 * Every fixture here is synthetic and sanitized: no real names, registration
 * numbers, credentials, cookies or captured account pages.
 */
class PortalNoticeTest {

    @Test
    fun blockedMessageInAlertIsExtractedVerbatim() {
        val html = """
            <html><body>
            <div class="logininfo"><a href="/login/logout.php">Logout</a></div>
            <div class="alert alert-danger">
              <strong>Your IULMS has been blocked, please contact FAU Department.</strong>
            </div>
            <table><tr><td>Some other page content</td></tr></table>
            </body></html>
        """.trimIndent()

        val notice = detectPortalNotice(html)
        assertNotNull(notice)
        assertEquals(
            "Your IULMS has been blocked, please contact FAU Department.",
            notice!!.message
        )
        assertEquals(PortalNoticeKind.Blocked, notice.kind)
    }

    @Test
    fun holdMessageKeepsRestrictionAndContactSentenceTogether() {
        val html = """
            <html><body>
            <div class="notice">Your account is on hold. Please contact the Registrar's Office.</div>
            </body></html>
        """.trimIndent()

        val notice = detectPortalNotice(html)
        assertNotNull(notice)
        assertEquals(
            "Your account is on hold. Please contact the Registrar's Office.",
            notice!!.message
        )
        assertEquals(PortalNoticeKind.Blocked, notice.kind)
    }

    @Test
    fun plainParagraphWithoutNoticeClassesIsStillDetected() {
        val html = """
            <html><body>
            <p>Your IULMS account is suspended until the fee clearance is completed. Contact the Accounts Office.</p>
            </body></html>
        """.trimIndent()

        val notice = detectPortalNotice(html)
        assertNotNull(notice)
        assertEquals(
            "Your IULMS account is suspended until the fee clearance is completed. Contact the Accounts Office.",
            notice!!.message
        )
        assertEquals(PortalNoticeKind.Blocked, notice.kind)
    }

    @Test
    fun roleAlertAccessDeniedIsDetected() {
        val notice = detectPortalNotice("""<div role="alert">Access denied</div>""")
        assertNotNull(notice)
        assertEquals("Access denied", notice!!.message)
        assertEquals(PortalNoticeKind.Blocked, notice.kind)
    }

    @Test
    fun dynamicDepartmentWordingIsNotHardcoded() {
        val html = """
            <html><body>
            <div role="alertdialog">
              Portal access for your registration is restricted. Please contact the Student Affairs Office.
            </div>
            </body></html>
        """.trimIndent()

        val notice = detectPortalNotice(html)
        assertNotNull(notice)
        assertTrue(notice!!.message.contains("Student Affairs Office"))
        assertTrue(notice.message.contains("registration is restricted"))
        assertEquals(PortalNoticeKind.Blocked, notice.kind)
    }

    @Test
    fun maintenanceNoticeIsClassifiedAsServiceNotice() {
        val html = """
            <html><body>
            <div class="alert alert-warning">The portal is under maintenance. Please try again later.</div>
            </body></html>
        """.trimIndent()

        val notice = detectPortalNotice(html)
        assertNotNull(notice)
        assertTrue(notice!!.message.contains("under maintenance"))
        assertEquals(PortalNoticeKind.Notice, notice.kind)
    }

    @Test
    fun contactOnlyMessageIsAcceptedInNoticeContainer() {
        val html = """
            <html><body>
            <table><tr><td>Results table placeholder</td></tr></table>
            <div class="loginerrors">Please contact the Examinations Office for further assistance.</div>
            </body></html>
        """.trimIndent()

        val notice = detectPortalNotice(html)
        assertNotNull(notice)
        assertEquals(
            "Please contact the Examinations Office for further assistance.",
            notice!!.message
        )
        assertEquals(PortalNoticeKind.Restricted, notice.kind)
    }

    @Test
    fun contactOnlyMessageIsAcceptedOnSparseNoticePage() {
        val html = """
            <html><body>
            <p>Please contact the Student Affairs Office.</p>
            </body></html>
        """.trimIndent()

        val notice = detectPortalNotice(html)
        assertNotNull(notice)
        assertEquals("Please contact the Student Affairs Office.", notice!!.message)
        assertEquals(PortalNoticeKind.Restricted, notice.kind)
    }

    @Test
    fun normalSchedulePageWithRestrictedElectiveIsNotANotice() {
        val html = """
            <html><body>
            <div class="logininfo"><a href="/login/logout.php">Logout</a></div>
            <div class="label-head-text">Fall 2026 Weekly Schedule</div>
            <table>
              <tr>
                <td class="dateStyle">Monday 09:00 AM</td>
                <td class="detailsStyle">
                  Course Title : Restricted Elective
                  Course Code : REST101
                  Faculty : [FACULTY]
                  Location : Room 101
                </td>
              </tr>
            </table>
            </body></html>
        """.trimIndent()

        assertNull(detectPortalNotice(html))
    }

    @Test
    fun scriptAndStyleTextIsIgnored() {
        val html = """
            <html>
            <head>
              <style>.notice:after { content: "Your account is blocked"; }</style>
              <script>var message = "Your IULMS account is suspended";</script>
            </head>
            <body><p>Welcome to IULMS</p></body>
            </html>
        """.trimIndent()

        assertNull(detectPortalNotice(html))
    }

    @Test
    fun whitespaceAndHtmlEntitiesAreNormalized() {
        val html = """
            <div class="alert">
              Your&nbsp;IULMS&nbsp;has been&nbsp;blocked.<br>Please&nbsp;contact the&nbsp;FAU&nbsp;Department.
            </div>
        """.trimIndent()

        val notice = detectPortalNotice(html)
        assertNotNull(notice)
        assertEquals(
            "Your IULMS has been blocked. Please contact the FAU Department.",
            notice!!.message
        )
    }

    @Test
    fun longNoticeIsTruncatedToLimit() {
        val longMessage = "Your account is blocked " +
            "due to a synthetic portal condition ".repeat(30) + "end"
        val html = """<div class="alert">$longMessage</div>"""

        val notice = detectPortalNotice(html)
        assertNotNull(notice)
        assertTrue(notice!!.message.length <= 500)
        assertTrue(notice.message.length >= 480)
        assertTrue(notice.message.endsWith("…"))
    }

    @Test
    fun blankHtmlIsNotANotice() {
        assertNull(detectPortalNotice(""))
        assertNull(detectPortalNotice("   \n  "))
    }
}
