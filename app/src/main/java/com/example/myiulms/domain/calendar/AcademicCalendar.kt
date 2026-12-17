package com.example.myiulms.domain.calendar

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Public Iqra University academic calendar.
 *
 * The calendar is a public web page (`iqra.edu.pk/academic-calendar/`), not an
 * authenticated portal page: fetching and parsing it must never involve portal
 * cookies, credentials, or a signed-in session.
 *
 * Everything in this file is pure JVM code (no Android imports) so parsing and
 * date logic can be unit tested directly.
 */

const val ACADEMIC_CALENDAR_URL = "https://iqra.edu.pk/academic-calendar/"
const val ACADEMIC_CALENDAR_SOURCE = "iqra.edu.pk"

/** Parsed calendars are reused for one day before a background refresh is attempted. */
const val ACADEMIC_CALENDAR_CACHE_TTL_MS = 24L * 60L * 60L * 1000L

enum class TermSeason(val displayName: String) {
    SPRING("Spring"),
    SUMMER("Summer"),
    FALL("Fall");

    companion object {
        fun fromLabel(raw: String): TermSeason? = when (raw.trim().lowercase(Locale.ENGLISH)) {
            "spring" -> SPRING
            "summer" -> SUMMER
            "fall", "autumn" -> FALL
            else -> null
        }
    }
}

enum class CalendarEventStatus {
    PASSED,
    ONGOING,
    NEXT_UPCOMING,
    UPCOMING
}

data class AcademicCalendarEvent(
    val title: String,
    val startDate: LocalDate,
    val endDate: LocalDate? = null
) {
    /** Single-date events end on their start date. */
    val resolvedEndDate: LocalDate
        get() = endDate ?: startDate

    val isDateRange: Boolean
        get() = resolvedEndDate.isAfter(startDate)

    fun status(today: LocalDate): CalendarEventStatus = when {
        today.isAfter(resolvedEndDate) -> CalendarEventStatus.PASSED
        today.isBefore(startDate) -> CalendarEventStatus.UPCOMING
        else -> CalendarEventStatus.ONGOING
    }

    /**
     * Whole days from [today] until the relevant milestone:
     * - future event: days until it starts,
     * - ongoing event: days until it ends (0 on its final day),
     * - passed event: 0 (nothing remains).
     */
    fun daysRemaining(today: LocalDate): Long = when {
        today.isBefore(startDate) -> ChronoUnit.DAYS.between(today, startDate)
        today.isAfter(resolvedEndDate) -> 0L
        else -> ChronoUnit.DAYS.between(today, resolvedEndDate)
    }
}

data class ClassifiedCalendarEvent(
    val event: AcademicCalendarEvent,
    val status: CalendarEventStatus,
    val daysRemaining: Long
)

data class AcademicTerm(
    val season: TermSeason,
    val year: Int,
    val label: String,
    val events: List<AcademicCalendarEvent>
) {
    val key: String
        get() = "${season.name.lowercase(Locale.ROOT)}-$year"

    val shortLabel: String
        get() = "${season.displayName} $year"

    val startDate: LocalDate?
        get() = events.minOfOrNull { it.startDate }

    val endDate: LocalDate?
        get() = events.maxOfOrNull { it.resolvedEndDate }

    /**
     * Overall term completion in `0f..1f`, measured from the earliest event to
     * the latest event end date. Dates outside the term clamp to 0 or 1.
     */
    fun progressFraction(today: LocalDate): Float {
        val start = startDate ?: return 0f
        val end = endDate ?: return 0f
        val span = ChronoUnit.DAYS.between(start, end)
        if (span <= 0L) return if (today.isBefore(start)) 0f else 1f
        val elapsed = ChronoUnit.DAYS.between(start, today).toFloat()
        return (elapsed / span.toFloat()).coerceIn(0f, 1f)
    }

    /**
     * Classifies every event relative to [today]. The chronologically first
     * future event becomes [CalendarEventStatus.NEXT_UPCOMING]; later future
     * events stay [CalendarEventStatus.UPCOMING]. All events in progress are
     * [CalendarEventStatus.ONGOING].
     */
    fun classifiedEvents(today: LocalDate): List<ClassifiedCalendarEvent> {
        val nextIndex = events.indices
            .filter { events[it].startDate.isAfter(today) }
            .minWithOrNull(compareBy<Int> { events[it].startDate }.thenBy { it })

        return events.mapIndexed { index, event ->
            val base = event.status(today)
            val status = if (index == nextIndex && base == CalendarEventStatus.UPCOMING) {
                CalendarEventStatus.NEXT_UPCOMING
            } else {
                base
            }
            ClassifiedCalendarEvent(
                event = event,
                status = status,
                daysRemaining = event.daysRemaining(today)
            )
        }
    }

    /**
     * The event the hero card highlights: something happening now if there is
     * one, otherwise the next upcoming milestone. Null once every event passed.
     */
    fun highlightedEvent(today: LocalDate): ClassifiedCalendarEvent? {
        val classified = classifiedEvents(today)
        return classified.firstOrNull { it.status == CalendarEventStatus.ONGOING }
            ?: classified.firstOrNull { it.status == CalendarEventStatus.NEXT_UPCOMING }
    }
}

data class AcademicCalendar(
    val terms: List<AcademicTerm>
) {
    val isEmpty: Boolean
        get() = terms.isEmpty()

    /**
     * The term containing [today]. If terms do not overlap that is the single
     * active semester; between terms the nearest future term wins, and after
     * the last term the most recent term is returned so its progress reads 1.
     */
    fun activeTerm(today: LocalDate): AcademicTerm? {
        if (terms.isEmpty()) return null
        val dated = terms.filter { it.startDate != null && it.endDate != null }
        if (dated.isEmpty()) return terms.firstOrNull()

        val containing = dated.filter { term ->
            val start = term.startDate!!
            val end = term.endDate!!
            !today.isBefore(start) && !today.isAfter(end)
        }
        if (containing.isNotEmpty()) {
            return containing.maxByOrNull { it.startDate!! }
        }

        val next = dated
            .filter { it.startDate!!.isAfter(today) }
            .minByOrNull { it.startDate!! }
        return next ?: dated.maxByOrNull { it.endDate!! }
    }
}

data class CalendarDateRange(
    val start: LocalDate,
    val end: LocalDate?
)

/**
 * Fetches and parses the public academic calendar page.
 *
 * Returns an empty [AcademicCalendar] for blank, malformed, or unrecognised
 * HTML instead of throwing. The repository treats an empty result as a failed
 * refresh so a stale cached copy survives a site redesign.
 */
fun parseAcademicCalendar(html: String): AcademicCalendar {
    if (html.isBlank()) return AcademicCalendar(emptyList())
    val document = runCatching { Jsoup.parse(html) }.getOrNull()
        ?: return AcademicCalendar(emptyList())
    val body = document.body() ?: return AcademicCalendar(emptyList())
    if (body.text().isBlank()) return AcademicCalendar(emptyList())

    val termsByKey = LinkedHashMap<String, AcademicTerm>()
    var pendingTerm: ParsedTermLabel? = null

    // Document order keeps each table paired with the nearest preceding term
    // heading, even when the page wraps headings and tables in different divs.
    for (element in body.select("h1, h2, h3, h4, h5, h6, table")) {
        if (element.tagName() != "table") {
            parseTermHeading(element.text())?.let { pendingTerm = it }
            continue
        }
        val table = element
        val label = pendingTerm
            ?: parseTermHeading(table.selectFirst("caption")?.text().orEmpty())
            ?: continue
        val events = parseEventRows(table)
        if (events.isEmpty()) continue

        val existing = termsByKey[label.key]
        if (existing == null) {
            termsByKey[label.key] = AcademicTerm(
                season = label.season,
                year = label.year,
                label = label.label,
                events = events.sortedWith(eventOrder)
            )
        } else {
            val merged = (existing.events + events)
                .distinctBy { eventKey(it) }
                .sortedWith(eventOrder)
            if (merged.size > existing.events.size) {
                termsByKey[label.key] = existing.copy(events = merged)
            }
        }
    }

    val terms = termsByKey.values
        .filter { it.events.isNotEmpty() }
        .sortedWith(
            compareBy<AcademicTerm>(
                { it.startDate ?: LocalDate.MAX },
                { it.year },
                { it.season.ordinal }
            )
        )
    return AcademicCalendar(terms)
}

/** Parses a single calendar date such as "Mon, October 6, 2025". */
fun parseCalendarDate(raw: String): LocalDate? {
    val cleaned = normalizeText(raw)
    if (cleaned.isEmpty()) return null
    val withoutOrdinal = OrdinalSuffix.replace(cleaned) { it.groupValues[1] }
    val noWeekday = WeekdayPrefix.replace(withoutOrdinal, "").trim()

    val candidates = buildList {
        add(withoutOrdinal)
        if (noWeekday != withoutOrdinal && noWeekday.isNotEmpty()) add(noWeekday)
    }
    for (candidate in candidates) {
        for (formatter in CalendarDateFormatters) {
            try {
                return LocalDate.parse(candidate, formatter)
            } catch (_: DateTimeParseException) {
                // Try the next supported layout.
            }
        }
    }
    return null
}

/**
 * Parses either a single date ("Mon, October 6, 2025") or a date range
 * ("Mon, November 24, 2025 – Mon, December 01, 2025").
 */
fun parseCalendarDateRange(raw: String): CalendarDateRange? {
    val cleaned = normalizeText(raw)
    if (cleaned.isEmpty()) return null
    val parts = cleaned.split(RangeSeparator, limit = 2)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    if (parts.isEmpty()) return null
    if (parts.size == 1) {
        val single = parseCalendarDate(parts[0]) ?: return null
        return CalendarDateRange(single, null)
    }
    val start = parseCalendarDate(parts[0]) ?: return null
    val end = parseCalendarDate(parts[1]) ?: return null
    if (end.isBefore(start)) return null
    return CalendarDateRange(start, end)
}

// ---------------- Internal parsing helpers ----------------

private data class ParsedTermLabel(
    val season: TermSeason,
    val year: Int,
    val label: String
) {
    val key: String get() = "${season.name.lowercase(Locale.ROOT)}-$year"
}

private val SeasonToken = Regex("""\b(Spring|Summer|Fall|Autumn)\b""", RegexOption.IGNORE_CASE)
private val YearToken = Regex("""\b(\d{4})\b""")
private val Whitespace = Regex("""\s+""")
private val OrdinalSuffix = Regex("""(?i)\b(\d{1,2})(st|nd|rd|th)\b""")
private val WeekdayPrefix = Regex(
    """(?i)^(mon|monday|tue|tues|tuesday|wed|wednesday|thu|thur|thurs|thursday|fri|friday|sat|saturday|sun|sunday)\.?,?\s+"""
)
private val RangeSeparator = Regex("""\s*(?:\u2013|\u2014|\u2212|\s+-\s+|\s+to\s+)\s*""", RegexOption.IGNORE_CASE)
private val CalendarDateFormatters: List<DateTimeFormatter> = listOf(
    "MMM d, uuuu",
    "MMMM d, uuuu",
    "MMM d uuuu",
    "MMMM d uuuu",
    "d MMM uuuu",
    "d MMMM uuuu",
    "uuuu-MM-dd",
    "uuuu/MM/dd",
    "M/d/uuuu"
).map { pattern ->
    DateTimeFormatterBuilder()
        .parseCaseInsensitive()
        .appendPattern(pattern)
        .toFormatter(Locale.ENGLISH)
        .withResolverStyle(ResolverStyle.STRICT)
}

private val eventOrder = compareBy<AcademicCalendarEvent>(
    { it.startDate },
    { it.resolvedEndDate },
    { it.title.lowercase(Locale.ENGLISH) }
)

private fun eventKey(event: AcademicCalendarEvent): Triple<String, LocalDate, LocalDate?> =
    Triple(event.title.lowercase(Locale.ENGLISH), event.startDate, event.endDate)

private fun normalizeText(raw: String): String =
    raw.replace('\u00A0', ' ').replace(Whitespace, " ").trim()

private fun parseTermHeading(raw: String): ParsedTermLabel? {
    val text = normalizeText(raw)
    if (text.isEmpty()) return null
    val season = SeasonToken.find(text)
        ?.let { TermSeason.fromLabel(it.value) }
        ?: return null
    val year = YearToken.find(text)?.groupValues?.get(1)?.toIntOrNull() ?: return null
    return ParsedTermLabel(
        season = season,
        year = year,
        label = "${season.displayName} Semester $year"
    )
}

private fun parseEventRows(table: Element): List<AcademicCalendarEvent> {
    val rows = table.select("tr")
    var eventsColumn = 0
    var datesColumn = 1
    var headerRow: Element? = null

    for (row in rows) {
        val cells = row.children().filter { it.tagName() == "td" || it.tagName() == "th" }
        if (cells.size < 2) continue
        val headers = cells.map { normalizeText(it.text()).uppercase(Locale.ENGLISH) }
        val eventIndex = headers.indexOfFirst { it.contains("EVENT") }
        val dateIndex = headers.indexOfFirst { it.contains("DATE") }
        if (eventIndex >= 0 && dateIndex >= 0) {
            eventsColumn = eventIndex
            datesColumn = dateIndex
            headerRow = row
            break
        }
    }

    val events = mutableListOf<AcademicCalendarEvent>()
    for (row in rows) {
        if (row === headerRow) continue
        val cells = row.children().filter { it.tagName() == "td" }
        if (cells.size <= maxOf(eventsColumn, datesColumn)) continue
        val title = normalizeText(cells[eventsColumn].text())
        val dateText = normalizeText(cells[datesColumn].text())
        if (title.isEmpty() || dateText.isEmpty()) continue
        val range = parseCalendarDateRange(dateText) ?: continue
        val end = range.end
        if (end != null && end.isBefore(range.start)) continue
        events += AcademicCalendarEvent(
            title = title,
            startDate = range.start,
            endDate = end
        )
    }
    return events.distinctBy { eventKey(it) }
}
