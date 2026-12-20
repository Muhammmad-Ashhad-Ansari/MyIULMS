package com.example.myiulms.ui.policy

/**
 * Read-only academic policy reference for Iqra University, Main Campus.
 *
 * DISPLAY ONLY. Nothing here may be used to compute pass/fail, degree
 * eligibility, or scholarship entitlement. Iqra University is the sole authority
 * on these rules and the portal result is the source of truth for a student's
 * record.
 *
 * Grading tables transcribe the linked 2025 undergraduate handbook. That
 * publication may have been superseded; applicability must be confirmed with
 * the Registrar. This type has no Compose imports so it stays unit-testable.
 */

enum class PolicyConfidence { VERIFIED, CONTESTED, UNVERIFIED }

enum class GradeTone { STRONG, AVERAGE, WEAK, CRITICAL, NEUTRAL }

enum class PolicyBadgeTone { SUCCESS, CAUTION }

data class GradeBand(
    val letter: String,
    val range: String,
    val points: String,
    val tone: GradeTone,
    val confidence: PolicyConfidence = PolicyConfidence.VERIFIED
)

data class PolicySection(
    val id: String,
    val title: String,
    val subtitle: String,
    val badge: String? = null,
    val badgeTone: PolicyBadgeTone = PolicyBadgeTone.CAUTION,
    val bands: List<GradeBand> = emptyList(),
    val notes: List<String> = emptyList()
)

data class PolicySource(
    val label: String,
    val url: String,
    val isPrimary: Boolean = false
)

object AcademicPolicy {

    const val CAMPUS = "Main Campus"
    const val CAMPUS_LABEL = "Iqra University, $CAMPUS"

    const val OFFICIAL_POLICIES_URL = "https://iqra.edu.pk/iu-policies/"
    const val HANDBOOK_URL = "https://iqra.edu.pk/wp-content/uploads/2026/04/IU-UG-Handbook-11.06.2025-v14.0-2.pdf#page=41"
    const val OFFICIAL_SCHOLARSHIP_URL = "https://iqra.edu.pk/admission-hub/"
    const val REGISTRAR_EMAIL = "registrar@iqra.edu.pk"

    // ---- Passing marks ----------------------------------------------------

    // F below this, per course (official policy: 75%, i.e. up to 25% absences).
    // Also drives the Attendance screen's absence limits.
    const val ATTENDANCE_MIN_PERCENT = 75

    val sources = listOf(
        PolicySource(
            label = "2025 Undergraduate Handbook · grading",
            url = HANDBOOK_URL,
            isPrimary = true
        ),
        PolicySource(
            label = "IU Policies",
            url = OFFICIAL_POLICIES_URL
        ),
        PolicySource(
            label = "Admissions and scholarships",
            url = OFFICIAL_SCHOLARSHIP_URL
        )
    )

    // ---- New scheme -------------------------------------------------------

    val newScheme = PolicySection(
        id = "new",
        title = "Revised grading scheme",
        subtitle = "The 2025 handbook says this scheme applies to newly admitted students from Spring 2025. Confirm your applicable scheme.",
        badge = "2025 handbook",
        badgeTone = PolicyBadgeTone.CAUTION,
        bands = listOf(
            GradeBand("A", "90% - 100%", "4.0", GradeTone.STRONG),
            GradeBand("A-", "85% - 89%", "3.67", GradeTone.STRONG),
            GradeBand("B+", "80% - 84%", "3.33", GradeTone.AVERAGE),
            GradeBand("B", "75% - 79%", "3.0", GradeTone.AVERAGE),
            GradeBand("B-", "70% - 74%", "2.67", GradeTone.AVERAGE),
            GradeBand("C+", "65% - 69%", "2.33", GradeTone.WEAK),
            GradeBand("C", "60% - 64%", "2.0", GradeTone.WEAK),
            GradeBand("C-", "56% - 59%", "1.67", GradeTone.WEAK),
            GradeBand("D+", "53% - 55%", "1.33", GradeTone.CRITICAL),
            GradeBand("D", "50% - 52%", "1.0", GradeTone.CRITICAL),
            GradeBand("F", "Below 50%", "0.0", GradeTone.CRITICAL)
        ),
        notes = listOf(
            "These bands reproduce the 2025 handbook. They do not determine your result or eligibility."
        )
    )

    // ---- Previous scheme --------------------------------------------------

    val oldScheme = PolicySection(
        id = "old",
        title = "Earlier grading scheme",
        subtitle = "The 2025 handbook describes this scheme as applying through Fall 2024. Confirm your applicable scheme.",
        badge = "2025 handbook",
        badgeTone = PolicyBadgeTone.CAUTION,
        bands = listOf(
            GradeBand("A", "88% - 100%", "4.0", GradeTone.STRONG),
            GradeBand("B+", "81% - 87%", "3.5", GradeTone.STRONG),
            GradeBand("B", "74% - 80%", "3.0", GradeTone.AVERAGE),
            GradeBand("C+", "67% - 73%", "2.5", GradeTone.AVERAGE),
            GradeBand("C", "60% - 66%", "2.0", GradeTone.WEAK),
            GradeBand("F", "Below 60%", "0.0", GradeTone.CRITICAL)
        ),
        notes = listOf(
            "These bands reproduce the 2025 handbook. Ask the Registrar which rules apply to you."
        )
    )

    // ---- Scholarship -------------------------------------------------------

    val scholarship = PolicySection(
        id = "scholarship",
        title = "Scholarships",
        subtitle = "Requirements can vary by programme and scholarship.",
        badge = "Confirm current rules"
    )

    val scholarshipNote = "Current award amounts, grade requirements and eligibility could not be verified for your programme. Consult the university's scholarship information and confirm the applicable rules with the Registrar."
}
