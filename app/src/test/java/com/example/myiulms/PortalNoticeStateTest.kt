package com.example.myiulms

import com.example.myiulms.domain.portal.PortalNotice
import com.example.myiulms.domain.portal.PortalNoticeKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * Contract tests for the portal-notice screen state. A notice page is an
 * actionable, non-error state: it must never combine with loading, a generic
 * error, or the evaluation gate, and it must not survive a retry/success.
 */
class PortalNoticeStateTest {

    private val notice = PortalNotice(
        message = "Synthetic portal notice for tests.",
        kind = PortalNoticeKind.Blocked
    )

    @Test
    fun defaultStateHasNoPortalNotice() {
        assertNull(ScreenLoadState().portalNotice)
    }

    @Test
    fun noticeStateIsActionableNotAnError() {
        val state = screenStateNotice(notice)
        assertSame(notice, state.portalNotice)
        assertFalse(state.loading)
        assertNull(state.error)
        assertFalse(state.portalActionRequired)
    }

    @Test
    fun loadingTransitionClearsPreviousNotice() {
        val state = screenStateLoading(screenStateNotice(notice))
        assertNull(state.portalNotice)
        assertEquals(true, state.loading)
        assertNull(state.error)
        assertFalse(state.portalActionRequired)
    }

    @Test
    fun successClearsPreviousNotice() {
        assertNull(screenStateSuccess().portalNotice)
    }

    @Test
    fun errorClearsPreviousNotice() {
        val state = screenStateError("Couldn't load result. Check your connection and try again.")
        assertNull(state.portalNotice)
        assertFalse(state.portalActionRequired)
    }

    @Test
    fun gateClearsPreviousNotice() {
        val state = screenStateGate()
        assertNull(state.portalNotice)
        assertFalse(state.loading)
        assertNull(state.error)
    }

    @Test
    fun noTransitionCombinesNoticeWithErrorLoadingOrGate() {
        val states = listOf(
            screenStateNotice(notice),
            screenStateLoading(screenStateNotice(notice)),
            screenStateSuccess(),
            screenStateError("boom"),
            screenStateGate()
        )
        for (state in states) {
            val hasNotice = state.portalNotice != null
            assertFalse(
                "notice and loading must be mutually exclusive: $state",
                hasNotice && state.loading
            )
            assertFalse(
                "notice and error must be mutually exclusive: $state",
                hasNotice && state.error != null
            )
            assertFalse(
                "notice and gate must be mutually exclusive: $state",
                hasNotice && state.portalActionRequired
            )
        }
    }
}
