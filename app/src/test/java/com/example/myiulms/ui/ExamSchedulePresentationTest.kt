package com.example.myiulms.ui

import com.example.myiulms.EXAM_STATUS_MAX_AGE_MILLIS
import com.example.myiulms.ExamScheduleEntry
import com.example.myiulms.ExamScheduleSnapshot
import com.example.myiulms.ui.dashboard.CampusZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ExamSchedulePresentationTest {
    private val now = LocalDate.of(2026, 12, 20).atTime(12, 0).atZone(CampusZone).toInstant().toEpochMilli()
    private val old = ExamScheduleSnapshot(listOf(
        ExamScheduleEntry("Sunday, Nov 22nd, 2026", "9:00 AM - 10:00 AM", "Example", "", "", "")
    ), now)

    @Test fun freshIncompletePortalResponseDoesNotClaimTheScheduleIsUnavailableBecauseItIsOld() {
        val incomplete = old.copy(entries = listOf(old.entries.first().copy(time = "")))
        val result = unavailableExamPresentation(incomplete, fromCache = false, refreshing = false, nowMillis = now)
        assertEquals("Unavailable · Portal schedule has incomplete details", result.message)
        assertTrue(result.referenceOnly)
    }

    @Test fun cachedAndFailedRefreshHaveDifferentMessages() {
        val cached = unavailableExamPresentation(old, fromCache = true, refreshing = false, nowMillis = now)
        val failed = unavailableExamPresentation(old.copy(reliable = false), fromCache = false, refreshing = false, nowMillis = now)
        assertEquals("Unavailable · Older schedule; refresh to check for updates", cached.message)
        assertEquals("Unavailable · Refresh failed; older schedule shown for reference", failed.message)
        assertTrue(cached.referenceOnly && failed.referenceOnly)
        val stale = unavailableExamPresentation(old.copy(fetchedAtMillis = now - EXAM_STATUS_MAX_AGE_MILLIS), false, false, now)
        assertEquals(cached.message, stale.message)
    }

    @Test fun incompleteDataIsNotCalledOldAndRefreshingIsClear() {
        val unknown = old.copy(entries = listOf(ExamScheduleEntry("TBA", "", "Example", "", "", "")))
        val result = unavailableExamPresentation(unknown, false, false, now)
        assertEquals("Unavailable · Schedule details could not be confirmed", result.message)
        assertFalse(result.referenceOnly)
        assertEquals("Unavailable · Checking the portal…", unavailableExamPresentation(old, false, true, now).message)
    }
}
