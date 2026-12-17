package com.example.myiulms.ui.calendar

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import android.widget.Toast
import androidx.core.net.toUri
import com.example.myiulms.domain.calendar.ACADEMIC_CALENDAR_URL
import com.example.myiulms.domain.calendar.AcademicCalendarEvent
import com.example.myiulms.domain.calendar.AcademicTerm
import java.time.ZoneId

/**
 * Builds the standard calendar-insert intent. Handing an event to the user's
 * calendar app this way needs no runtime calendar permission: the calendar app
 * owns the final confirmation and write.
 */
fun buildAddToCalendarIntent(
    event: AcademicCalendarEvent,
    term: AcademicTerm,
    zone: ZoneId = ZoneId.systemDefault()
): Intent {
    val startMillis = event.startDate.atStartOfDay(zone).toInstant().toEpochMilli()
    // All-day end is exclusive, so cover the whole final day.
    val endMillis = event.resolvedEndDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    return Intent(Intent.ACTION_INSERT)
        .setData(CalendarContract.Events.CONTENT_URI)
        .putExtra(
            CalendarContract.Events.TITLE,
            "${event.title} · ${term.shortLabel}"
        )
        .putExtra(
            CalendarContract.Events.DESCRIPTION,
            "Iqra University tentative academic calendar (iqra.edu.pk)"
        )
        .putExtra(CalendarContract.Events.EVENT_TIMEZONE, zone.id)
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMillis)
        .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true)
}

fun addEventToCalendar(context: Context, event: AcademicCalendarEvent, term: AcademicTerm) {
    val intent = buildAddToCalendarIntent(event, term)
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
        .onFailure {
            Toast.makeText(context, "No calendar app available", Toast.LENGTH_SHORT).show()
        }
}

fun openAcademicCalendarInBrowser(context: Context) {
    val intent = Intent(Intent.ACTION_VIEW, ACADEMIC_CALENDAR_URL.toUri())
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
        .onFailure {
            Toast.makeText(context, "No browser available", Toast.LENGTH_SHORT).show()
        }
}
