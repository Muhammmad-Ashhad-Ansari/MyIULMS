package com.example.myiulms.ui.calendar

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myiulms.data.AcademicCalendarSnapshot
import com.example.myiulms.domain.calendar.ACADEMIC_CALENDAR_SOURCE
import com.example.myiulms.domain.calendar.AcademicCalendarEvent
import com.example.myiulms.domain.calendar.AcademicTerm
import com.example.myiulms.domain.calendar.CalendarEventStatus
import com.example.myiulms.domain.calendar.ClassifiedCalendarEvent
import com.example.myiulms.ui.dashboard.CampusZone
import com.example.myiulms.ui.dashboard.formatLastUpdated
import com.example.myiulms.ui.theme.AppRadius
import com.example.myiulms.ui.theme.AppSpacing
import com.example.myiulms.ui.theme.WarningContainerDark
import com.example.myiulms.ui.theme.WarningContainerLight
import com.example.myiulms.ui.theme.WarningForegroundDark
import com.example.myiulms.ui.theme.WarningForegroundLight
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private val FullDateFormat = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.ENGLISH)
private val MonthDayFormat = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)
private val MonthDayYearFormat = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH)

private val TimelineRailWidth = 24.dp
private val TimelineDotSize = 18.dp
private val TimelineDotCenterY = 28.dp
private val TimelineCardVerticalGap = 6.dp

@Composable
fun AcademicCalendarHost() {
    val calendarState = LocalAcademicCalendarState.current
    if (calendarState.visible) {
        AcademicCalendarSheet(
            state = calendarState,
            onDismissRequest = calendarState::dismiss
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AcademicCalendarSheet(
    state: AcademicCalendarState,
    onDismissRequest: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // Resolved against the window, not the sheet's own constraints: a fractional
    // fillMaxHeight inside a sheet feeds back into its measured height.
    val windowHeight = LocalWindowInfo.current.containerSize.height
    val maxSheetHeight = with(LocalDensity.current) { (windowHeight * 0.92f).toDp() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val today = remember { LocalDate.now(CampusZone) }

    LaunchedEffect(Unit) { state.start() }

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(
            topStart = AppRadius.Hero,
            topEnd = AppRadius.Hero
        ),
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxSheetHeight)
        ) {
            SheetHeader(onDismissRequest = onDismissRequest)

            val snapshot = state.snapshot
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                if (snapshot == null || snapshot.calendar.isEmpty) {
                    CalendarUnavailableOrLoading(
                        modifier = Modifier.fillMaxSize(),
                        loading = state.loading || state.errorMessage == null,
                        errorMessage = state.errorMessage,
                        onRetry = { scope.launch { state.refresh() } },
                        onOpenBrowser = { openAcademicCalendarInBrowser(context) }
                    )
                } else {
                    CalendarBody(
                        state = state,
                        snapshot = snapshot,
                        today = today,
                        scope = scope,
                        onOpenBrowser = { openAcademicCalendarInBrowser(context) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SheetHeader(onDismissRequest: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AppSpacing.Lg, vertical = AppSpacing.Md),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = "Academic Calendar",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Iqra University · Tentative dates",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(
            onClick = onDismissRequest,
            modifier = Modifier.size(48.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Close academic calendar"
            )
        }
    }
}

@Composable
private fun CalendarBody(
    state: AcademicCalendarState,
    snapshot: AcademicCalendarSnapshot,
    today: LocalDate,
    scope: CoroutineScope,
    onOpenBrowser: () -> Unit
) {
    val calendar = snapshot.calendar
    val activeTerm = remember(calendar, today) { calendar.activeTerm(today) }
    var selectedTermKey by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedTerm = calendar.terms.firstOrNull { it.key == selectedTermKey }
        ?: activeTerm
        ?: calendar.terms.firstOrNull()
        ?: return
    val classified = remember(selectedTerm, today) { selectedTerm.classifiedEvents(today) }
    val highlighted = remember(selectedTerm, today) { selectedTerm.highlightedEvent(today) }
    val progress = remember(selectedTerm, today) { selectedTerm.progressFraction(today) }
    val context = LocalContext.current

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = AppSpacing.Lg,
            end = AppSpacing.Lg,
            top = 0.dp,
            bottom = 0.dp
        )
    ) {
        item(key = "term_switcher") {
            TermSwitcher(
                terms = calendar.terms,
                selectedKey = selectedTerm.key,
                activeKey = activeTerm?.key,
                onSelect = { selectedTermKey = it }
            )
        }

        item(key = "hero") {
            Spacer(Modifier.height(AppSpacing.Md))
            HeroProgressCard(
                term = selectedTerm,
                progress = progress,
                highlighted = highlighted,
                isActiveTerm = activeTerm?.key == selectedTerm.key
            )
        }

        item(key = "timeline_heading") {
            TimelineHeading(count = classified.size)
        }

        itemsIndexed(
            items = classified,
            key = { index, item ->
                "${selectedTerm.key}-$index-${item.event.title}-${item.event.startDate}"
            }
        ) { index, item ->
            TimelineEventRow(
                item = item,
                isFirst = index == 0,
                isLast = index == classified.lastIndex,
                onAddToCalendar = { addEventToCalendar(context, item.event, selectedTerm) }
            )
        }

        state.errorMessage?.let { message ->
            item(key = "refresh_error") {
                Spacer(Modifier.height(AppSpacing.Md))
                CalendarErrorNote(message = message)
            }
        }

        item(key = "footer") {
            CalendarFooter(
                snapshot = snapshot,
                loading = state.loading,
                onRefresh = { scope.launch { state.refresh() } },
                onOpenBrowser = onOpenBrowser
            )
        }

        item(key = "bottom_inset") {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(AppSpacing.Md)
                    .navigationBarsPadding()
            )
        }
    }
}

@Composable
private fun TermSwitcher(
    terms: List<AcademicTerm>,
    selectedKey: String,
    activeKey: String?,
    onSelect: (String) -> Unit
) {
    val listState = rememberLazyListState()
    LaunchedEffect(selectedKey, terms) {
        val index = terms.indexOfFirst { it.key == selectedKey }
        if (index >= 0) listState.animateScrollToItem(index)
    }
    LazyRow(
        state = listState,
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.Sm)
    ) {
        items(terms, key = { it.key }) { term ->
            TermChip(
                label = term.shortLabel,
                selected = term.key == selectedKey,
                isActive = term.key == activeKey,
                onClick = { onSelect(term.key) }
            )
        }
    }
}

@Composable
private fun TermChip(
    label: String,
    selected: Boolean,
    isActive: Boolean,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val background by animateColorAsState(
        targetValue = if (selected) colors.primary else colors.surfaceContainerHigh,
        label = "termChipBackground"
    )
    val content by animateColorAsState(
        targetValue = if (selected) colors.onPrimary else colors.onSurfaceVariant,
        label = "termChipContent"
    )
    val borderColor = if (selected) Color.Transparent else colors.outline.copy(alpha = 0.3f)
    Row(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .background(background)
            .border(1.dp, borderColor, CircleShape)
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.Tab
            )
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isActive) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(if (selected) colors.onPrimary else colors.primary)
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = content,
            maxLines = 1
        )
    }
}

@Composable
private fun HeroProgressCard(
    term: AcademicTerm,
    progress: Float,
    highlighted: ClassifiedCalendarEvent?,
    isActiveTerm: Boolean
) {
    val colors = MaterialTheme.colorScheme
    val container = colors.primaryContainer
    val onContainer = colors.onPrimaryContainer
    val shape = RoundedCornerShape(AppRadius.Hero)
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 650),
        label = "termProgress"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        container,
                        container.copy(alpha = 0.74f)
                    )
                )
            )
            .border(1.dp, onContainer.copy(alpha = 0.10f), shape)
            .padding(AppSpacing.Lg)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (isActiveTerm) "ACTIVE TERM" else "TERM",
                    style = MaterialTheme.typography.labelSmall,
                    letterSpacing = 0.8.sp,
                    color = onContainer.copy(alpha = 0.72f)
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = term.label,
                    style = MaterialTheme.typography.headlineSmall,
                    color = onContainer
                )
            }
            Surface(
                shape = CircleShape,
                color = onContainer.copy(alpha = 0.10f)
            ) {
                Text(
                    text = "${(animatedProgress * 100f).roundToInt()}%",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = onContainer
                )
            }
        }

        Spacer(Modifier.height(AppSpacing.Lg))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(onContainer.copy(alpha = 0.14f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(animatedProgress)
                    .clip(CircleShape)
                    .background(colors.primary)
            )
        }

        Spacer(Modifier.height(AppSpacing.Sm))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = term.startDate?.let { MonthDayYearFormat.format(it) }.orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                color = onContainer.copy(alpha = 0.74f)
            )
            Text(
                text = term.endDate?.let { MonthDayYearFormat.format(it) }.orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                color = onContainer.copy(alpha = 0.74f)
            )
        }

        Spacer(Modifier.height(AppSpacing.Lg))

        if (highlighted != null) {
            MilestoneHighlight(
                highlighted = highlighted,
                onContainer = onContainer
            )
        } else {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(AppRadius.Medium),
                color = colors.surface.copy(alpha = 0.72f),
                border = BorderStroke(1.dp, onContainer.copy(alpha = 0.10f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(AppSpacing.Md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.EventAvailable,
                        contentDescription = null,
                        tint = onContainer,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "All milestones for ${term.shortLabel} have passed.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = onContainer
                    )
                }
            }
        }
    }
}

@Composable
private fun MilestoneHighlight(
    highlighted: ClassifiedCalendarEvent,
    onContainer: Color
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AppRadius.Medium),
        color = colors.surface.copy(alpha = 0.78f),
        border = BorderStroke(1.dp, onContainer.copy(alpha = 0.10f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSpacing.Md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(colors.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Event,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = highlighted.event.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = onContainer,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = formatEventDate(highlighted.event),
                    style = MaterialTheme.typography.labelMedium,
                    color = onContainer.copy(alpha = 0.74f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(AppSpacing.Sm))
            StatusPill(
                status = highlighted.status,
                daysRemaining = highlighted.daysRemaining
            )
        }
    }
}

@Composable
private fun StatusPill(
    status: CalendarEventStatus,
    daysRemaining: Long
) {
    if (status != CalendarEventStatus.ONGOING && status != CalendarEventStatus.NEXT_UPCOMING) return
    val label = when (status) {
        CalendarEventStatus.ONGOING -> "Happening now"
        else -> if (daysRemaining == 1L) "In 1 day" else "In $daysRemaining days"
    }
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (status == CalendarEventStatus.ONGOING) {
                LivePulseDot(color = MaterialTheme.colorScheme.onPrimary)
                Spacer(Modifier.width(5.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun LivePulseDot(color: Color) {
    val transition = rememberInfiniteTransition(label = "livePulse")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850),
            repeatMode = RepeatMode.Reverse
        ),
        label = "livePulseAlpha"
    )
    Box(
        modifier = Modifier
            .size(6.dp)
            .clip(CircleShape)
            .background(color.copy(alpha = alpha))
    )
}

@Composable
private fun TimelineHeading(count: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = AppSpacing.Lg, bottom = AppSpacing.Xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Semester timeline",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = if (count == 1) "1 milestone" else "$count milestones",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun TimelineEventRow(
    item: ClassifiedCalendarEvent,
    isFirst: Boolean,
    isLast: Boolean,
    onAddToCalendar: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
    ) {
        TimelineRail(
            status = item.status,
            isFirst = isFirst,
            isLast = isLast
        )
        Spacer(Modifier.width(4.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(
                    top = TimelineCardVerticalGap,
                    bottom = TimelineCardVerticalGap
                )
        ) {
            TimelineEventCard(
                item = item,
                onAddToCalendar = onAddToCalendar
            )
        }
    }
}

@Composable
private fun TimelineRail(
    status: CalendarEventStatus,
    isFirst: Boolean,
    isLast: Boolean
) {
    val colors = MaterialTheme.colorScheme
    val lineColor = when (status) {
        CalendarEventStatus.PASSED -> colors.outline.copy(alpha = 0.45f)
        CalendarEventStatus.ONGOING,
        CalendarEventStatus.NEXT_UPCOMING -> colors.primary.copy(alpha = 0.65f)
        CalendarEventStatus.UPCOMING -> colors.outline.copy(alpha = 0.45f)
    }
    Box(
        modifier = Modifier
            .width(TimelineRailWidth)
            .fillMaxHeight()
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val x = size.width / 2f
            val centerY = TimelineDotCenterY.toPx()
            val startY = if (isFirst) centerY else 0f
            val endY = if (isLast) centerY else size.height
            if (endY > startY) {
                drawLine(
                    color = lineColor,
                    start = Offset(x, startY),
                    end = Offset(x, endY),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }
        TimelineDot(
            status = status,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = TimelineDotCenterY - TimelineDotSize / 2f)
        )
    }
}

@Composable
private fun TimelineDot(
    status: CalendarEventStatus,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    when (status) {
        CalendarEventStatus.PASSED -> Box(
            modifier = modifier
                .size(TimelineDotSize)
                .clip(CircleShape)
                .background(colors.surfaceContainerHigh)
                .border(1.5.dp, colors.outline.copy(alpha = 0.55f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = colors.onSurfaceVariant.copy(alpha = 0.75f),
                modifier = Modifier.size(11.dp)
            )
        }

        CalendarEventStatus.ONGOING,
        CalendarEventStatus.NEXT_UPCOMING -> Box(
            modifier = modifier
                .size(TimelineDotSize)
                .clip(CircleShape)
                .background(colors.primary),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(colors.onPrimary)
            )
        }

        CalendarEventStatus.UPCOMING -> Box(
            modifier = modifier
                .size(TimelineDotSize)
                .clip(CircleShape)
                .background(colors.surface)
                .border(2.dp, colors.primary.copy(alpha = 0.55f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(colors.primary.copy(alpha = 0.6f))
            )
        }
    }
}

@Composable
private fun TimelineEventCard(
    item: ClassifiedCalendarEvent,
    onAddToCalendar: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val status = item.status
    val highlighted = status == CalendarEventStatus.ONGOING ||
        status == CalendarEventStatus.NEXT_UPCOMING
    val passed = status == CalendarEventStatus.PASSED

    val container = if (highlighted) colors.primaryContainer else colors.surfaceContainerLow
    val border = when {
        highlighted -> BorderStroke(1.dp, colors.primary.copy(alpha = 0.45f))
        passed -> BorderStroke(1.dp, colors.outline.copy(alpha = 0.16f))
        else -> BorderStroke(1.dp, colors.outline.copy(alpha = 0.24f))
    }
    val titleColor = when {
        highlighted -> colors.onPrimaryContainer
        passed -> colors.onSurfaceVariant.copy(alpha = 0.72f)
        else -> colors.onSurface
    }
    val metaColor = when {
        highlighted -> colors.onPrimaryContainer.copy(alpha = 0.76f)
        passed -> colors.onSurfaceVariant.copy(alpha = 0.62f)
        else -> colors.onSurfaceVariant
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AppRadius.Medium),
        color = container,
        border = border,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppSpacing.Md, vertical = AppSpacing.Md)
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    text = item.event.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
                    color = titleColor,
                    modifier = Modifier.weight(1f)
                )
                if (highlighted) {
                    Spacer(Modifier.width(AppSpacing.Sm))
                    StatusPill(
                        status = status,
                        daysRemaining = item.daysRemaining
                    )
                }
            }
            Spacer(Modifier.height(AppSpacing.Xs))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.CalendarToday,
                    contentDescription = null,
                    tint = metaColor,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = formatEventDate(item.event),
                    style = MaterialTheme.typography.labelMedium,
                    color = metaColor
                )
            }
            if (!passed) {
                Spacer(Modifier.height(AppSpacing.Xs))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = onAddToCalendar,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CalendarMonth,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Add to calendar",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarErrorNote(message: String) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val background = if (dark) WarningContainerDark else WarningContainerLight
    val foreground = if (dark) WarningForegroundDark else WarningForegroundLight
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AppRadius.Medium),
        color = background
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSpacing.Md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = foreground,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.labelMedium,
                color = foreground,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CalendarFooter(
    snapshot: AcademicCalendarSnapshot,
    loading: Boolean,
    onRefresh: () -> Unit,
    onOpenBrowser: () -> Unit
) {
    val now = remember(snapshot.fetchedAt, snapshot.fromCache, loading) {
        System.currentTimeMillis()
    }
    val updated = remember(snapshot.fetchedAt, now) {
        formatLastUpdated(snapshot.fetchedAt, now)
    }
    val freshness = when {
        loading -> "Refreshing…"
        snapshot.fromCache -> "Saved copy · updated $updated"
        else -> "Updated $updated"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = AppSpacing.Lg),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.22f))
        Spacer(Modifier.height(AppSpacing.Md))
        Text(
            text = "Tentative · Source: $ACADEMIC_CALENDAR_SOURCE",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = freshness,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(AppSpacing.Xs))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalArrangement = Arrangement.Center
        ) {
            TextButton(
                onClick = onRefresh,
                enabled = !loading
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (loading) "Refreshing…" else "Refresh",
                    style = MaterialTheme.typography.labelMedium
                )
            }
            TextButton(onClick = onOpenBrowser) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Open in browser",
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}

@Composable
private fun CalendarUnavailableOrLoading(
    modifier: Modifier = Modifier,
    loading: Boolean,
    errorMessage: String?,
    onRetry: () -> Unit,
    onOpenBrowser: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .padding(horizontal = AppSpacing.Xl, vertical = AppSpacing.Xl)
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(28.dp),
                strokeWidth = 3.dp
            )
            Spacer(Modifier.height(AppSpacing.Md))
            Text(
                text = "Loading academic calendar…",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
        } else {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(colors.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.EventAvailable,
                    contentDescription = null,
                    tint = colors.onPrimaryContainer,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(Modifier.height(AppSpacing.Lg))
            Text(
                text = "Calendar unavailable",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(AppSpacing.Sm))
            Text(
                text = errorMessage
                    ?: "Couldn't load the academic calendar right now.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(AppSpacing.Lg))
            Row(
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.Sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onRetry) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Retry", style = MaterialTheme.typography.labelMedium)
                }
                FilledTonalButton(onClick = onOpenBrowser) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Open in browser", style = MaterialTheme.typography.labelMedium)
                }
            }
            Spacer(Modifier.height(AppSpacing.Lg))
            Text(
                text = "Tentative · Source: $ACADEMIC_CALENDAR_SOURCE",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

private fun formatEventDate(event: AcademicCalendarEvent): String {
    val end = event.resolvedEndDate
    return if (event.isDateRange) {
        if (event.startDate.year == end.year) {
            "${MonthDayFormat.format(event.startDate)} – ${MonthDayYearFormat.format(end)}"
        } else {
            "${MonthDayYearFormat.format(event.startDate)} – ${MonthDayYearFormat.format(end)}"
        }
    } else {
        FullDateFormat.format(event.startDate)
    }
}
