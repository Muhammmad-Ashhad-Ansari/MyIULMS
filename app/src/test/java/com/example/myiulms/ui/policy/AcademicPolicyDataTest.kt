package com.example.myiulms.ui.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AcademicPolicyDataTest {
    @Test fun revisedBandsMatchThePublished2025UndergraduateHandbook() {
        val bands = AcademicPolicy.newScheme.bands.associateBy { it.letter }
        assertEquals("56% - 59%" to "1.67", bands.getValue("C-").let { it.range to it.points })
        assertEquals("53% - 55%" to "1.33", bands.getValue("D+").let { it.range to it.points })
        assertEquals("50% - 52%" to "1.0", bands.getValue("D").let { it.range to it.points })
        assertTrue(AcademicPolicy.newScheme.subtitle.contains("Spring 2025"))
        assertTrue(AcademicPolicy.newScheme.subtitle.contains("Confirm"))
        assertFalse(AcademicPolicy.newScheme.title.contains("Fall 2024"))
    }

    @Test fun earlierBandsAndSourceAreExplicitlyDated() {
        assertEquals("60% - 66%", AcademicPolicy.oldScheme.bands.first { it.letter == "C" }.range)
        assertTrue(AcademicPolicy.oldScheme.subtitle.contains("2025 handbook"))
        assertTrue(AcademicPolicy.sources.any { it.url == AcademicPolicy.HANDBOOK_URL })
        assertEquals("registrar@iqra.edu.pk", AcademicPolicy.REGISTRAR_EMAIL)
    }

    @Test fun scholarshipGuidanceDoesNotInventAmountsOrEligibility() {
        assertTrue(AcademicPolicy.scholarshipNote.contains("could not be verified"))
        assertFalse(AcademicPolicy.scholarshipNote.any(Char::isDigit))
        assertEquals("https://iqra.edu.pk/admission-hub/", AcademicPolicy.OFFICIAL_SCHOLARSHIP_URL)
    }
}
