package com.example.myiulms.ui.widget

import android.content.Context
import android.content.Intent
import android.appwidget.AppWidgetManager
import androidx.core.net.toUri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.LaunchedEffect
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.ColorFilter
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.material3.ColorProviders
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myiulms.MainActivity
import com.example.myiulms.ExamScheduleSnapshot
import com.example.myiulms.R
import com.example.myiulms.appContainer
import com.example.myiulms.data.toModel
import com.example.myiulms.ui.dashboard.CampusZone
import com.example.myiulms.ui.dashboard.minuteOfDay
import com.example.myiulms.ui.theme.DarkColors
import com.example.myiulms.ui.theme.LightColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.update
import java.time.LocalDate

const val EXTRA_OPEN_EXAM_SCHEDULE = "com.example.myiulms.extra.OPEN_EXAM_SCHEDULE"

/** Public, cache-only: never reads the portal session or schedules network work. */
class AcademicCalendarWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            val tick by NextClassRefresh.ticks.collectAsState()
            val calendar by produceState<com.example.myiulms.domain.calendar.AcademicCalendar?>(null, tick) {
                val repository = context.appContainer.academicCalendarRepo
                val cached = runCatching { repository.cachedSnapshot() }.getOrNull()
                value = cached?.calendar
                if (cached == null || !cached.isFresh) {
                    runCatching { repository.fetchFresh() }.getOrNull()?.let { value = it.calendar }
                }
            }
            GlanceTheme(colors = ColorProviders(light = LightColors, dark = DarkColors)) {
                SummaryWidget("ACADEMIC CALENDAR", calendarWidgetSummary(calendar, LocalDate.now(CampusZone)), publicCalendar = true)
            }
        }
    }
}

/** Reads only the remembered account's owner-checked encrypted exam cache. */
class ExamCountdownWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val session = NextClassWidgetSession.signedIn(context)
        provideContent {
            val signedIn by session.collectAsState()
            val liveSnapshot by NextClassWidgetSession.examSnapshot().collectAsState()
            val tick by NextClassRefresh.ticks.collectAsState()
            val cachedSnapshot by produceState<ExamScheduleSnapshot?>(null, tick, signedIn, liveSnapshot) {
                value = null
                if (signedIn && liveSnapshot == null) {
                    value = withContext(Dispatchers.IO) {
                        runCatching {
                            val user = context.appContainer.secureStore.load()?.first
                            if (user == null) null else context.appContainer.examScheduleRepo
                                .cachedExamScheduleFor(user)?.let {
                                    ExamScheduleSnapshot(it.payload.toModel().entries, it.fetchedAt,
                                        NextClassWidgetSession.examCacheReliable(context),
                                        NextClassWidgetSession.examPortalUnavailable(context))
                                }
                        }.getOrNull()
                    }
                }
            }
            val now = System.currentTimeMillis()
            LaunchedEffect(signedIn, liveSnapshot, cachedSnapshot, tick) {
                ExamWidgetRefresh.schedule(context, if (signedIn) liveSnapshot ?: cachedSnapshot else null)
            }
            val summary = if (!signedIn) WidgetSummary("Schedule unavailable", "Open MyIULMS to sign in", "UNAVAILABLE")
                else examWidgetSummary(liveSnapshot ?: cachedSnapshot, now)
            GlanceTheme(colors = ColorProviders(light = LightColors, dark = DarkColors)) {
                SummaryWidget("EXAM COUNTDOWN", summary)
            }
        }
    }
}

/** A focused agenda for classes still to come today; no private data while signed out. */
class TodayClassesWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val session = NextClassWidgetSession.signedIn(context)
        provideContent {
            val signedIn by session.collectAsState()
            val tick by NextClassRefresh.ticks.collectAsState()
            val cached by produceState<com.example.myiulms.data.CacheEnvelope<com.example.myiulms.WeeklySchedule>?>(null, tick, signedIn) {
                value = if (signedIn) runCatching { context.appContainer.portal.cachedWeeklySchedule() }.getOrNull() else null
            }
            val state = if (signedIn) widgetStateFor(cached?.payload?.entries, System.currentTimeMillis()) else NextClassUiState.SignedOut
            val summary = when (state) {
                is NextClassUiState.Today -> WidgetSummary(state.hero.course, "${state.hero.start} – ${state.hero.end}${state.hero.room?.let { " · $it" }.orEmpty()}", if (state.live) "IN CLASS NOW" else "UP NEXT TODAY")
                is NextClassUiState.NoClassesLeft -> {
                    val next = state.nextDay
                    val first = next?.classes?.firstOrNull()
                    WidgetSummary(if (state.finishedToday) "Classes complete" else "No classes today", if (first != null) "Next: ${next.shortName} · ${first.start}" else "No classes scheduled this week", first?.course ?: "WEEKLY SCHEDULE")
                }
                is NextClassUiState.NoSchedule -> WidgetSummary("Schedule unavailable", "Open MyIULMS to check your classes", "WEEKLY SCHEDULE")
                NextClassUiState.SignedOut -> WidgetSummary("Signed out", "Open MyIULMS to sign in", "WEEKLY SCHEDULE")
            }
            GlanceTheme(colors = ColorProviders(light = LightColors, dark = DarkColors)) {
                SummaryWidget("TODAY'S CLASSES", summary, if (state is NextClassUiState.Today) state.later else emptyList())
            }
        }
    }
}

@Composable
private fun SummaryWidget(label: String, summary: WidgetSummary, later: List<TimelineClass> = emptyList(), publicCalendar: Boolean = false) {
    val colors = GlanceTheme.colors
    val tight = LocalSize.current.height < 85.dp
    val context = LocalContext.current
    val intent = if (publicCalendar) {
        Intent(Intent.ACTION_VIEW, com.example.myiulms.domain.calendar.ACADEMIC_CALENDAR_URL.toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    } else {
        Intent(context, MainActivity::class.java).putExtra(EXTRA_OPEN_TAB, SCHEDULE_TAB)
            .putExtra(EXTRA_OPEN_EXAM_SCHEDULE, label == "EXAM COUNTDOWN")
            .setAction(if (label == "EXAM COUNTDOWN") "com.example.myiulms.OPEN_EXAMS" else "com.example.myiulms.OPEN_TODAY")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
    val open = actionStartActivity(intent)
    Column(
        modifier = GlanceModifier.fillMaxSize().appWidgetBackground().widgetSurface()
            .clickable(open).padding(horizontal = 16.dp, vertical = if (tight) 6.dp else 12.dp),
        verticalAlignment = if (LocalSize.current.height >= 140.dp) Alignment.Top else Alignment.CenterVertically
    ) {
        if (!tight) {
            Text(label, style = TextStyle(color = colors.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold), maxLines = 1)
            Spacer(GlanceModifier.height(6.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                provider = ImageProvider(if (label == "EXAM COUNTDOWN") R.drawable.ic_widget_exam else R.drawable.ic_widget_calendar),
                contentDescription = null,
                colorFilter = ColorFilter.tint(colors.primary),
                modifier = GlanceModifier.width(24.dp).height(24.dp)
            )
            Spacer(GlanceModifier.width(10.dp))
            Column(modifier = GlanceModifier.defaultWeight()) {
                Text(summary.title, style = TextStyle(color = colors.onSurface, fontSize = if (tight) 14.sp else 16.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                Text(summary.subtitle, style = TextStyle(color = colors.onSurfaceVariant, fontSize = 12.sp), maxLines = 1)
            }
        }
        if (LocalSize.current.height >= 140.dp) {
            if (LocalSize.current.height < 190.dp || later.isEmpty()) Spacer(GlanceModifier.defaultWeight())
            else Spacer(GlanceModifier.height(8.dp))
            Text(summary.detail, style = TextStyle(color = colors.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold), maxLines = 1)
            if (LocalSize.current.height >= 190.dp && later.isNotEmpty()) {
                LazyColumn(modifier = GlanceModifier.defaultWeight().fillMaxWidth()) {
                    items(later) { item ->
                        Text("${item.start}  ·  ${item.course}", modifier = GlanceModifier.fillMaxWidth().clickable(open).padding(top = 4.dp, bottom = 4.dp), style = TextStyle(color = colors.onSurfaceVariant, fontSize = 12.sp), maxLines = 1)
                    }
                }
            }
        }
    }
}

abstract class RefreshingWidgetReceiver : GlanceAppWidgetReceiver() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        NextClassRefresh.ticks.update { it + 1 }
        super.onUpdate(context, appWidgetManager, appWidgetIds)
    }
}

class AcademicCalendarWidgetReceiver : RefreshingWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = AcademicCalendarWidget()
}

class ExamCountdownWidgetReceiver : RefreshingWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ExamCountdownWidget()
    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        ExamWidgetRefresh.schedule(context, null)
    }
}

class TodayClassesWidgetReceiver : RefreshingWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayClassesWidget()
    override fun onEnabled(context: Context) { super.onEnabled(context); NextClassWidgetSession.rescheduleAlarms(context) }
    override fun onDisabled(context: Context) { super.onDisabled(context); NextClassWidgetSession.rescheduleAlarms(context) }
}
