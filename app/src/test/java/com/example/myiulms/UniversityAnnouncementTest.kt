package com.example.myiulms

import com.example.myiulms.domain.portal.*
import org.junit.Assert.*
import org.junit.Test

class UniversityAnnouncementTest {
    private val fixture = javaClass.getResource("/fixtures/sic-announcement.html")!!.readText()
    private val text = "Sample university announcement."

    @Test fun observedStructureAndDynamicText() {
        assertEquals(AnnouncementPage.Present(text), parseAnnouncementPage(fixture))
        val other = "A different notice with no date."
        assertEquals(AnnouncementPage.Present(other), parseAnnouncementPage(fixture.replace(text, other)))
        val held = "Registration will be held later."
        assertEquals(AnnouncementPage.Present(held), parseAnnouncementPage(fixture.replace(text, held)))
    }

    @Test fun onlyRecognizedEmptyPageClears() {
        val absent = fixture.replace("<div class=\"alert-student\">$text</div>", "")
        assertEquals(AnnouncementPage.Absent, parseAnnouncementPage(absent))
        assertEquals(AnnouncementPage.Unrecognized, parseAnnouncementPage("<html><body>Sign in</body></html>"))
        assertEquals(AnnouncementPage.Unrecognized, parseAnnouncementPage(fixture.replace("id=\"sic-sic\"", "id=\"other\"")))
        val shown = AnnouncementState(text, false)
        assertEquals(shown, applyAnnouncementPage(shown, AnnouncementPage.Unrecognized, "user", null))
        assertEquals(AnnouncementState(), applyAnnouncementPage(shown, AnnouncementPage.Absent, "user", null))
    }

    @Test fun unsupportedMultipleAndHiddenBannersAreInconclusive() {
        val node = "<div class=\"alert-student\">$text</div>"
        assertEquals(AnnouncementPage.Unrecognized, parseAnnouncementPage(fixture.replace(node, node + node)))
        assertEquals(AnnouncementPage.Unrecognized, parseAnnouncementPage(fixture.replace(node, "<div class=\"alert-student\" style=\"display:none\">$text</div>")))
        assertEquals(AnnouncementPage.Unrecognized, parseAnnouncementPage(fixture.replace(text, "<a href='/x'>message</a>")))
        assertEquals(AnnouncementPage.Unrecognized, parseAnnouncementPage(fixture.replace(node, "<span class=\"alert-student\">$text</span>")))
    }

    @Test fun restrictionsTakePrecedenceOverAnnouncements() {
        val page = fixture.replace(text, "Your account is blocked. Please contact the office.")
        assertEquals(AnnouncementPage.Restricted, parseAnnouncementPage(page))
        assertEquals(AnnouncementPage.Restricted, parseAnnouncementPage(fixture.replace("</body>", "<div class='alert'>Your account is on hold.</div></body>")))
        assertEquals(AnnouncementPage.Restricted, parseAnnouncementPage("<div class='alert'>Your account is blocked.</div>"))
        assertEquals(AnnouncementState(), applyAnnouncementPage(AnnouncementState(text, true), AnnouncementPage.Restricted, "user", null))
    }

    @Test fun seenMarkerIsAccountScopedAndDisappearanceMakesItFresh() {
        val seen = announcementMarker("account-one", text)
        assertNotEquals(seen, announcementMarker("account-two", text))
        assertEquals(AnnouncementState(text, false), applyAnnouncementPage(AnnouncementState(), AnnouncementPage.Present(text), "account-one", seen))
        assertEquals(AnnouncementState(text, true), applyAnnouncementPage(AnnouncementState(), AnnouncementPage.Present(text), "account-two", seen))
        assertTrue(applyAnnouncementPage(AnnouncementState(), AnnouncementPage.Present(text), "account-one", null).showPopup)
        assertTrue(applyAnnouncementPage(AnnouncementState(text, false), AnnouncementPage.Present("Changed"), "account-one", seen).showPopup)
        // A successful absence clears the owner's marker; an inconclusive fetch does not.
        var stored: String? = seen
        val absentPage = parseAnnouncementPage(fixture.replace("<div class=\"alert-student\">$text</div>", ""))
        if (absentPage == AnnouncementPage.Absent) stored = null
        assertTrue(applyAnnouncementPage(AnnouncementState(), AnnouncementPage.Present(text), "account-one", stored).showPopup)
    }
}
