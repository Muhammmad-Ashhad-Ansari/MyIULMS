package com.example.myiulms

import org.junit.Assert.assertEquals
import org.junit.Test

class ErrorStateHeadingTest {
    @Test fun unreadablePortalPagesDoNotBlameTheConnection() {
        assertEquals("Couldn't read portal page", errorStateHeading("Couldn't read the portal page. Pull down to try again."))
        assertEquals("Couldn't read portal page", errorStateHeading("Couldn't read midterm results. The portal page was not recognized. Pull down to try again."))
    }

    @Test fun networkErrorsKeepConnectionHeading() {
        assertEquals("Connection problem", errorStateHeading("Couldn't load attendance. Check your connection and try again."))
    }
}
