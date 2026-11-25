package com.example.myiulms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contract tests for the silent expired-session recovery. A load the portal
 * answers logged-out may sign in again only from a complete remembered login,
 * and it must reuse a session that another load already re-established instead
 * of logging in a second time (no login storms, no sign-out with Remember me on).
 */
class SessionRecoveryTest {

    @Test
    fun completeRememberedLoginCanRecover() {
        assertEquals(
            "FA22-BCS-001" to "remembered-secret",
            rememberedLogin("FA22-BCS-001", "remembered-secret")
        )
    }

    @Test
    fun noRememberedLoginCannotRecover() {
        // Remember me off: the sign-in screen is the honest result.
        assertNull(rememberedLogin(null, null))
    }

    @Test
    fun halfRememberedLoginCannotRecover() {
        assertNull(rememberedLogin("FA22-BCS-001", null))
        assertNull(rememberedLogin(null, "remembered-secret"))
    }

    @Test
    fun loadRetriesWhenAnotherLoadAlreadySignedIn() {
        assertTrue(
            "a sign-in between the failed request and the decision is reused",
            sessionRecoveredElsewhere(observedEpoch = 4, currentEpoch = 5)
        )
    }

    @Test
    fun firstFailureSignsInAgain() {
        assertFalse(
            "nothing signed in in the meantime, so this load must start the login",
            sessionRecoveredElsewhere(observedEpoch = 4, currentEpoch = 4)
        )
    }
}
