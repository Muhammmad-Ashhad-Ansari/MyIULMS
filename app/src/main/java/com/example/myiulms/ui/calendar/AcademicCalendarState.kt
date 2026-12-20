package com.example.myiulms.ui.calendar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.example.myiulms.appContainer
import com.example.myiulms.data.AcademicCalendarRepository
import com.example.myiulms.data.AcademicCalendarSnapshot
import kotlinx.coroutines.CancellationException
import com.example.myiulms.ui.widget.NextClassWidgetSession

/**
 * Hoisted state for the single public academic calendar sheet.
 *
 * Mirrors [com.example.myiulms.ui.policy.AcademicPolicyState]: visibility and
 * cached data live outside the auth/session ViewModel because the calendar is
 * public read-only information that must outlive sign-out and blocked accounts.
 */
@Stable
class AcademicCalendarState internal constructor(
    private val repository: AcademicCalendarRepository,
    private val onCalendarChanged: () -> Unit = {}
) {
    var visible by mutableStateOf(false)
        private set

    var snapshot by mutableStateOf<AcademicCalendarSnapshot?>(null)
        private set

    var loading by mutableStateOf(false)
        private set

    var errorMessage by mutableStateOf<String?>(null)
        private set

    private var started = false

    fun open() {
        visible = true
    }

    fun dismiss() {
        visible = false
    }

    /**
     * First load: show the cached copy immediately when present, and only hit
     * the network when there is no cache or the cache is older than its TTL.
     */
    suspend fun start() {
        if (started) return
        started = true
        load(forceFresh = false)
    }

    /** Manual refresh: always retries the public page, keeping stale cache on failure. */
    suspend fun refresh() {
        load(forceFresh = true)
    }

    private suspend fun load(forceFresh: Boolean) {
        if (loading) return
        loading = true
        try {
            val cached = repository.cachedSnapshot()
            if (cached != null) {
                snapshot = cached
                if (!forceFresh && cached.isFresh) {
                    errorMessage = null
                    return
                }
            }
            val fresh = repository.fetchFresh()
            snapshot = fresh
            errorMessage = null
            onCalendarChanged()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            errorMessage = if (snapshot?.calendar?.isEmpty == false) {
                "Couldn't refresh. Showing the saved calendar."
            } else {
                "Couldn't load the academic calendar. Check your connection or open it in your browser."
            }
        } finally {
            loading = false
        }
    }
}

@Composable
fun rememberAcademicCalendarState(): AcademicCalendarState {
    val context = LocalContext.current
    val repository = remember(context) { context.appContainer.academicCalendarRepo }
    return remember(repository) {
        AcademicCalendarState(repository) { NextClassWidgetSession.onCalendarChanged(context.applicationContext) }
    }
}

val LocalAcademicCalendarState = staticCompositionLocalOf<AcademicCalendarState> {
    error(
        "AcademicCalendarState not provided. Wrap the call site in " +
            "CompositionLocalProvider(LocalAcademicCalendarState provides ...)."
    )
}
