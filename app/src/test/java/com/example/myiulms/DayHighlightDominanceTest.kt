package com.example.myiulms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Guards the scroll-driven chip highlight in [dominantDay] / [rowForKey].
 *
 * This logic runs inside a scroll callback on every frame the list moves, and
 * its only visible symptom is a chip that highlights the wrong day — which
 * looks identical to the highlight simply not working. Keeping it as a pure
 * function over visible rows means the arithmetic is pinned here rather than
 * discovered by flicking the list on a device.
 *
 * Rows carry the geometry `LazyList` reports — offset from the viewport start
 * and laid-out pixel height — because dominance weighs the pinned day header
 * and on-screen coverage rather than raw row count.
 */
class DayHighlightDominanceTest {

    private val labelHeight = 100
    private val cardHeight = 250

    private fun entry(day: String, courseCode: String) = WeeklyScheduleEntry(
        day = day,
        time = "08:00 - 09:00",
        courseTitle = "Course $courseCode",
        faculty = "Dr. Q",
        location = "E-806",
        edpCode = "CS-201",
        courseCode = courseCode
    )

    /** Builds a groups map with `count` entries per named day. */
    private fun groups(vararg spec: Pair<String, Int>): Map<String, List<WeeklyScheduleEntry>> =
        spec.toMap().mapValues { (day, count) ->
            (0 until count).map { entry(day, "$day-$it") }
        }

    private fun labelRow(day: String, offset: Int): VisibleScheduleRow =
        VisibleScheduleRow(dayLabelKey(day), offset, labelHeight)

    private fun cardRow(day: String, index: Int, offset: Int): VisibleScheduleRow =
        VisibleScheduleRow(entryKey(day, entry(day, "$day-$index")), offset, cardHeight)

    /** A whole day group laid out from [start]: label first, then its cards. */
    private fun dayRows(day: String, start: Int, cards: Int): List<VisibleScheduleRow> =
        buildList {
            add(labelRow(day, start))
            var y = start + labelHeight
            repeat(cards) { index ->
                add(cardRow(day, index, y))
                y += cardHeight
            }
        }

    private fun dominant(
        rows: List<VisibleScheduleRow>,
        groups: Map<String, List<WeeklyScheduleEntry>>,
        classDays: Set<String>,
        end: Int
    ): String? = dominantDay(rows, groups, classDays, viewportStart = 0, viewportEnd = end)

    // --- Fixture 1: first day ------------------------------------------------

    @Test
    fun `first day of the week resolves to itself when its group fills the viewport`() {
        val groups = groups("MON" to 2)
        val rows = dayRows("MON", start = 0, cards = 2)

        assertEquals("MON", dominant(rows, groups, setOf("MON"), end = 600))
    }

    @Test
    fun `the first day wins over a leading day label alone`() {
        // Mid-fling off the top of the list: MON's label is leaving while its
        // first card is arriving. A partly pushed header still owns the chip.
        val groups = groups("MON" to 3)
        val rows = listOf(
            labelRow("MON", offset = -40),
            cardRow("MON", 0, offset = 60)
        )

        assertEquals("MON", dominant(rows, groups, setOf("MON"), end = 400))
    }

    // --- Fixture 2: middle day ----------------------------------------------

    @Test
    fun `a single-class day keeps the chip while its header is pinned`() {
        // THU has one class, FRI has three, and FRI covers more pixels. The
        // pinned THU header still owns the section; counting rows used to skip
        // THU entirely and jump straight to FRI. FRI's last card runs past the
        // viewport end, so this is mid-list, not the end-of-list case.
        val groups = groups("WED" to 2, "THU" to 1, "FRI" to 3)
        val classDays = setOf("WED", "THU", "FRI")

        val rows = buildList {
            add(cardRow("WED", 1, offset = -150))
            add(labelRow("THU", offset = 0))
            add(cardRow("THU", 0, offset = 100))
            add(labelRow("FRI", offset = 350))
            var y = 450
            repeat(3) { index ->
                add(cardRow("FRI", index, y))
                y += cardHeight
            }
        }

        assertEquals("THU", dominant(rows, groups, classDays, end = 1100))
    }

    @Test
    fun `a two-row day between three-row neighbours wins when it covers the open viewport`() {
        // No header has pinned yet, so pixels decide: THU's label and card are
        // 350px on screen, while WED is a sliver and only FRI's header and the
        // top of its first card are inside the frame.
        val groups = groups("WED" to 3, "THU" to 1, "FRI" to 3)
        val classDays = setOf("WED", "THU", "FRI")

        val rows = buildList {
            add(cardRow("WED", 2, offset = -150))
            add(labelRow("THU", offset = 100))
            add(cardRow("THU", 0, offset = 200))
            add(labelRow("FRI", offset = 450))
            add(cardRow("FRI", 0, offset = 550))
        }

        assertEquals("THU", dominant(rows, groups, classDays, end = 600))
    }

    @Test
    fun `a tie in an open viewport resolves to the earlier day so the highlight never oscillates`() {
        // Exactly balanced coverage with no pinned header. If the tie-break
        // were not stable the chip would flicker between the two days on
        // sub-pixel scroll jitter.
        val groups = groups("MON" to 2, "TUE" to 2)
        val classDays = setOf("MON", "TUE")

        val rows = buildList {
            add(labelRow("MON", offset = 100))
            add(cardRow("MON", 0, offset = 200))
            add(labelRow("TUE", offset = 450))
            add(cardRow("TUE", 0, offset = 550))
        }

        assertEquals("MON", dominant(rows, groups, classDays, end = 1000))
    }

    @Test
    fun `zero-height rows never win the highlight`() {
        // A pinned label that measures nothing (or a day whose rows all
        // collapse) must not starve a day that is actually on screen.
        val groups = groups("THU" to 1, "FRI" to 1)
        val classDays = setOf("THU", "FRI")

        val rows = listOf(
            VisibleScheduleRow(dayLabelKey("THU"), 0, 0),
            VisibleScheduleRow(entryKey("THU", entry("THU", "THU-0")), 0, 0),
            labelRow("FRI", offset = 100),
            cardRow("FRI", 0, offset = 200)
        )

        assertEquals("FRI", dominant(rows, groups, classDays, end = 600))

        val allZero = listOf(
            VisibleScheduleRow(dayLabelKey("THU"), 0, 0),
            VisibleScheduleRow(entryKey("THU", entry("THU", "THU-0")), 0, 0)
        )
        assertNull(dominant(allZero, groups, classDays, end = 600))
    }

    // --- Fixture 3: last day ------------------------------------------------

    @Test
    fun `last day of the week resolves to itself at the bottom of the list`() {
        val groups = groups("SAT" to 2, "SUN" to 3)
        val classDays = setOf("SAT", "SUN")

        val rows = buildList {
            add(cardRow("SAT", 1, offset = -200))
            add(labelRow("SUN", offset = 0))
            var y = labelHeight
            repeat(3) { index ->
                add(cardRow("SUN", index, y))
                y += cardHeight
            }
        }

        assertEquals("SUN", dominant(rows, groups, classDays, end = 1000))
    }

    @Test
    fun `at the end of the list the trailing day takes the chip from a pinned header`() {
        // Real bottom of a timetable whose last group is taller than the
        // viewport: FRI's header is still pinned at the top, but the last SAT
        // card fits inside the viewport, so SAT's header can never reach the
        // top edge. Without this the last day would be unreachable by scroll.
        val groups = groups("FRI" to 4, "SAT" to 4)
        val classDays = setOf("FRI", "SAT")

        val rows = buildList {
            add(labelRow("FRI", offset = 0))
            add(cardRow("FRI", 3, offset = 100))
            add(labelRow("SAT", offset = 400))
            var y = 500
            repeat(4) { index ->
                add(cardRow("SAT", index, y))
                y += cardHeight
            }
        }

        assertEquals("SAT", dominant(rows, groups, classDays, end = 1700))
        // Mid-list, with FRI's card still clipped and more content below, the
        // pinned header keeps the chip.
        assertEquals("FRI", dominant(rows, groups, classDays, end = 1200))
    }

    @Test
    fun `a trailing single-class day takes the highlight when it covers the open viewport`() {
        // No header is pinned yet: SAT's last card is a sliver while SUN's
        // label and card fill most of the frame, so a one-class day still wins.
        val groups = groups("SAT" to 5, "SUN" to 1)
        val classDays = setOf("SAT", "SUN")

        val rows = listOf(
            cardRow("SAT", 4, offset = -200),
            labelRow("SUN", offset = 100),
            cardRow("SUN", 0, offset = 200)
        )

        assertEquals("SUN", dominant(rows, groups, classDays, end = 500))
    }

    // --- Fixture 4: gap day -------------------------------------------------

    @Test
    fun `a week with missing days highlights across the gap`() {
        // Portal returned only WED and FRI. TUE and THU emit no rows at all, and
        // the jump must not reset or stall the highlight.
        val groups = groups("WED" to 2, "FRI" to 3)
        val classDays = setOf("WED", "FRI")

        val rows = buildList {
            add(cardRow("WED", 1, offset = -150))
            add(labelRow("FRI", offset = 100))
            add(cardRow("FRI", 0, offset = 200))
            add(cardRow("FRI", 1, offset = 450))
        }

        assertEquals("FRI", dominant(rows, groups, classDays, end = 800))
    }

    @Test
    fun `a day present in classDays but absent from groups is ignored not counted`() {
        // Partial-parse edge case: classDays advertises TUE but no TUE rows
        // exist. A stray unmatched key must not be attributed to TUE.
        val groups = groups("WED" to 2)
        val classDays = setOf("WED", "TUE")

        val rows = dayRows("WED", start = 0, cards = 2) +
            VisibleScheduleRow("tue-UNKNOWN-CS-101 10:00 - 11:00", 600, 50)

        assertEquals("WED", dominant(rows, groups, classDays, end = 700))
    }

    @Test
    fun `a dominating day missing from classDays is discarded`() {
        val groups = groups("MON" to 3, "TUE" to 1)

        // TUE's header is pinned, but classDays forgot TUE; the chip may only
        // light up for an advertised day, so MON's visible card takes over.
        val rows = listOf(
            labelRow("TUE", offset = 0),
            cardRow("TUE", 0, offset = 100),
            cardRow("MON", 2, offset = -150)
        )

        assertEquals("MON", dominant(rows, groups, setOf("MON"), end = 500))
    }

    // --- Structural-only viewport ------------------------------------------

    @Test
    fun `a viewport showing only structural rows resolves to no day`() {
        val groups = groups("MON" to 2, "TUE" to 1)
        val classDays = setOf("MON", "TUE")

        // Nothing should be highlighted while the heading, the pinned chips and
        // the countdown card still own the screen; the observer skips null.
        val structural = listOf(
            VisibleScheduleRow(ITEM_KEY_HEADING, 0, 100),
            VisibleScheduleRow(ITEM_KEY_DAY_CHIPS, 100, 100),
            VisibleScheduleRow(ITEM_KEY_DASHBOARD, 200, 400)
        )

        assertNull(dominant(structural, groups, classDays, end = 1000))
        assertNull(dominant(emptyList(), groups, classDays, end = 1000))
    }

    // --- key mapping --------------------------------------------------------

    @Test
    fun `structural keys map to their own row types`() {
        val groups = groups("MON" to 1)

        assertEquals(ScheduleRow.Heading, rowForKey(ITEM_KEY_HEADING, groups))
        assertEquals(ScheduleRow.DayChips, rowForKey(ITEM_KEY_DAY_CHIPS, groups))
        assertEquals(ScheduleRow.FocusCard, rowForKey(ITEM_KEY_DASHBOARD, groups))
    }

    @Test
    fun `day label keys round-trip through the shared prefix`() {
        val groups = groups("SUN" to 1)

        assertEquals(ScheduleRow.DayLabel("SUN"), rowForKey(dayLabelKey("SUN"), groups))
    }

    @Test
    fun `entry keys reverse-resolve back to their day`() {
        val groups = groups("THU" to 2)
        val key = entryKey("THU", entry("THU", "THU-1"))

        assertEquals(ScheduleRow.EntryCard("THU"), rowForKey(key, groups))
    }

    @Test
    fun `an unknown key degrades to a structural row instead of throwing`() {
        // A future row type must not crash the scroll callback.
        val groups = groups("MON" to 1)

        assertEquals(ScheduleRow.Heading, rowForKey("some-future-row", groups))
        assertEquals(ScheduleRow.Heading, rowForKey(42, groups))
    }
}