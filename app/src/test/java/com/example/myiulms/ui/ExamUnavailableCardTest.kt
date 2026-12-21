package com.example.myiulms.ui

import com.example.myiulms.ExamScheduleStatus
import com.example.myiulms.ScreenLoadState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExamUnavailableCardTest {
    @Test fun `only explicit notice with completed or absent schedule uses the card`() {
        val ready = ScreenLoadState()
        assertTrue(showExamUnavailableCard(true, true, ExamScheduleStatus.Completed, ready))
        assertTrue(showExamUnavailableCard(true, false, ExamScheduleStatus.Unavailable, ready))
        assertFalse(showExamUnavailableCard(false, true, ExamScheduleStatus.Completed, ready))
        assertFalse(showExamUnavailableCard(true, true, ExamScheduleStatus.Upcoming(0, false), ready))
        assertFalse(showExamUnavailableCard(true, true, ExamScheduleStatus.Unavailable, ready))
    }

    @Test fun `network errors offline states and gate keep their existing presentation`() {
        assertFalse(showExamUnavailableCard(true, true, ExamScheduleStatus.Completed, ScreenLoadState(error = "Offline")))
        assertFalse(showExamUnavailableCard(true, true, ExamScheduleStatus.Completed, ScreenLoadState(portalActionRequired = true)))
    }
}
