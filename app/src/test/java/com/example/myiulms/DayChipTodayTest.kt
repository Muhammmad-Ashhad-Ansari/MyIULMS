package com.example.myiulms

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the day chips' today marker: its TalkBack text, the jump target for a
 * faded today, and the once-a-day clock delay that moves the marker.
 *
 * The dot itself is Compose-only, so the decisions that can silently go wrong —
 * what a screen reader hears, where a group-less today scrolls to, and when the
 * clock next wakes — are kept as pure functions and pinned here.
 */
class DayChipTodayTest {

    private val weekDays = listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")

    private fun entry(courseCode: String) = WeeklyScheduleEntry(
        day = "MON",
        time = "08:00 - 09:00",
        courseTitle = "Course $courseCode",
        faculty = "Dr. Q",
        location = "E-806",
        edpCode = "CS-201",
        courseCode = courseCode
    )

    private fun groups(vararg spec: Pair<String, Int>): Map<String, List<WeeklyScheduleEntry>> =
        spec.toMap().mapValues { (day, count) ->
            (0 until count).map { entry("$day-$it") }
        }

    @Test
    fun `today is announced for class and faded chips`() {
        assertEquals(
            "TUE, today, classes scheduled",
            dayChipContentDescription("TUE", hasClasses = true, isToday = true)
        )
        assertEquals(
            "FRI, today, no classes scheduled",
            dayChipContentDescription("FRI", hasClasses = false, isToday = true)
        )
    }

    @Test
    fun `other chips keep the plain description`() {
        assertEquals(
            "MON, classes scheduled",
            dayChipContentDescription("MON", hasClasses = true, isToday = false)
        )
        assertEquals(
            "SUN, no classes scheduled",
            dayChipContentDescription("SUN", hasClasses = false, isToday = false)
        )
    }

    @Test
    fun `a class day jumps to its own label`() {
        val groups = groups("MON" to 2, "WED" to 1)
        val classDays = setOf("MON", "WED")
        val itemCount = weeklyRows(groups).size

        assertEquals(
            dayGroupLabelItemIndex("MON", weekDays, classDays, groups),
            todayJumpItemIndex("MON", weekDays, classDays, groups, itemCount)
        )
    }

    @Test
    fun `a faded today lands between neighbours when the slot exists`() {
        // MON label(2), MON entry(3), TUE's absent slot(4) -> WED label(4).
        val groups = groups("MON" to 1, "WED" to 1)
        val classDays = setOf("MON", "WED")
        val itemCount = weeklyRows(groups).size

        assertEquals(
            dayGroupLabelItemIndex("WED", weekDays, classDays, groups),
            todayJumpItemIndex("TUE", weekDays, classDays, groups, itemCount)
        )
    }

    @Test
    fun `a faded today at the end clamps to the last row`() {
        // MON contributes its label and entries; FRI has no group, so the raw
        // fallback is one past the list end.
        val groups = groups("MON" to 2)
        val classDays = setOf("MON")
        val itemCount = weeklyRows(groups).size
        val lastIndex = itemCount - 1

        assertEquals(
            lastIndex,
            todayJumpItemIndex("FRI", weekDays, classDays, groups, itemCount)
        )
        assertTrue(
            dayGroupLabelItemIndex("FRI", weekDays, classDays, groups) > lastIndex
        )
    }

    @Test
    fun `an empty list still yields an in-range index`() {
        val groups = emptyMap<String, List<WeeklyScheduleEntry>>()

        assertEquals(
            0,
            todayJumpItemIndex("TUE", weekDays, emptySet(), groups, itemCount = 0)
        )
    }

    @Test
    fun `the delay reaches the next campus midnight`() {
        // Karachi is UTC+5: 05:00 campus is 00:00Z, leaving 19 hours.
        val fiveAmCampus = Instant.parse("2026-11-25T00:00:00Z").toEpochMilli()
        assertEquals(19 * 60 * 60 * 1000L, millisUntilNextCampusMidnight(fiveAmCampus))
    }

    @Test
    fun `exactly at midnight the delay is a full day`() {
        val campusMidnight = Instant.parse("2026-11-24T19:00:00Z").toEpochMilli()
        assertEquals(24 * 60 * 60 * 1000L, millisUntilNextCampusMidnight(campusMidnight))
    }

    @Test
    fun `just before midnight the delay collapses to one millisecond`() {
        val justBefore = Instant.parse("2026-11-24T18:59:59.999Z").toEpochMilli()
        assertEquals(1L, millisUntilNextCampusMidnight(justBefore))
    }
}
