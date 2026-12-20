package com.example.myiulms.ui.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.example.myiulms.EXAM_STATUS_MAX_AGE_MILLIS
import com.example.myiulms.ExamScheduleSnapshot
import com.example.myiulms.alarms.ClassAlertPermissions
import com.example.myiulms.parsePortalDate
import com.example.myiulms.ui.dashboard.CampusZone
import com.example.myiulms.ui.dashboard.parseScheduleInterval

/** A non-wakeup refresh at the next exam boundary or confidence expiry. */
internal object ExamWidgetRefresh {
    fun schedule(context: Context, snapshot: ExamScheduleSnapshot?) {
        val app = context.applicationContext
        val manager = AppWidgetManager.getInstance(app)
        val ids = manager.getAppWidgetIds(ComponentName(app, ExamCountdownWidgetReceiver::class.java))
        val alarm = app.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(app, 17,
            Intent(app, ExamCountdownWidgetReceiver::class.java).setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        alarm.cancel(intent)
        if (ids.isEmpty() || snapshot == null) return
        val now = System.currentTimeMillis()
        val candidates = mutableListOf(snapshot.fetchedAtMillis + EXAM_STATUS_MAX_AGE_MILLIS)
        snapshot.entries.forEach { entry ->
            val date = parsePortalDate(entry.dayAndDate) ?: return@forEach
            val interval = parseScheduleInterval(entry.time) ?: return@forEach
            val startOfDay = date.atStartOfDay(CampusZone)
            candidates.add(startOfDay.plusMinutes(interval.startMinuteOfDay.toLong()).toInstant().toEpochMilli())
            candidates.add(startOfDay.plusMinutes(interval.endMinuteOfDay.toLong()).toInstant().toEpochMilli())
        }
        val next = candidates.filter { it > now }.minOrNull() ?: return
        runCatching {
            if (ClassAlertPermissions.canScheduleExact(app)) alarm.setExact(AlarmManager.RTC, next, intent)
            else alarm.setWindow(AlarmManager.RTC, next, 10 * 60_000L, intent)
        }.onFailure {
            runCatching { alarm.setWindow(AlarmManager.RTC, next, 10 * 60_000L, intent) }
        }
    }
}
