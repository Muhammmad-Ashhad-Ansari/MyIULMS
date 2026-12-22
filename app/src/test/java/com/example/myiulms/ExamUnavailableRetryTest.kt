package com.example.myiulms

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

class ExamUnavailableRetryTest {
    @Test fun `transient errors preserve an existing portal notice and its polling condition`() {
        assertTrue(retainExamUnavailableAfterFailure(true, SocketTimeoutException()))
        assertTrue(retainExamUnavailableAfterFailure(true, IOException("Network unavailable")))
        assertFalse(retainExamUnavailableAfterFailure(false, IOException("Network unavailable")))
    }

    @Test fun `authentication and other non IO errors do not create or retain polling`() {
        assertFalse(retainExamUnavailableAfterFailure(true, NotLoggedInException()))
        assertFalse(retainExamUnavailableAfterFailure(true, EvaluationRequiredException()))
        assertFalse(retainExamUnavailableAfterFailure(true, IllegalStateException()))
    }
}
