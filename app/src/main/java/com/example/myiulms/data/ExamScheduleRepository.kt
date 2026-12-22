package com.example.myiulms.data

import android.content.Context
import com.example.myiulms.ExamSchedule
import com.example.myiulms.ExamScheduleEntry
import com.example.myiulms.IulmsClient
import com.example.myiulms.IulmsSession
import com.example.myiulms.domain.portal.PortalNoticeException
import com.example.myiulms.domain.portal.detectPortalNotice
import com.example.myiulms.parseExamSchedule
import com.example.myiulms.ui.dashboard.parseScheduleInterval
import com.example.myiulms.parsePortalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import java.io.IOException
import java.time.LocalDate

/*
 * Exam schedule cache, built the same way as the weekly schedule's
 * (PortalRepository): an envelope in the shared encrypted directory, owner
 * scoped, cache-then-network. One difference: the portal can withdraw an exam
 * schedule after exams end, so an empty schedule from a page we positively
 * identify as the exam-schedule page wipes the saved copy instead of keeping it.
 */

/** Exam cache has its own version, so a weekly shape change never invalidates it. */
const val EXAM_CACHE_SCHEMA_VERSION = 1

/** Age after which old dates can be labeled as historical in the UI. */
const val EXAM_CACHE_GRACE_DAYS = 14L

@Serializable
data class CachedExamEntry(
    val dayAndDate: String,
    val time: String,
    val courseTitle: String,
    val faculty: String,
    val location: String,
    val edpCode: String
)

@Serializable
data class CachedExamSchedule(
    val title: String,
    val notice: String?,
    val entries: List<CachedExamEntry>
)

fun ExamSchedule.toCached(): CachedExamSchedule = CachedExamSchedule(
    title = title,
    notice = notice,
    entries = entries.map {
        CachedExamEntry(
            dayAndDate = it.dayAndDate,
            time = it.time,
            courseTitle = it.courseTitle,
            faculty = it.faculty,
            location = it.location,
            edpCode = it.edpCode
        )
    }
)

fun CachedExamSchedule.toModel(): ExamSchedule = ExamSchedule(
    title = title,
    notice = notice,
    entries = entries.map {
        ExamScheduleEntry(
            dayAndDate = it.dayAndDate,
            time = it.time,
            courseTitle = it.courseTitle,
            faculty = it.faculty,
            location = it.location,
            edpCode = it.edpCode
        )
    }
)

/** What an authenticated exam-schedule response means for the saved copy. */
enum class ExamScheduleFetch {
    /** Rows parsed: save this copy. */
    Published,

    /** The exam-schedule page, but with no rows: the portal has withdrawn it. */
    ConfirmedEmpty,

    /** The portal explicitly says this portion is temporarily unavailable. */
    TemporarilyUnavailable,

    /** Not enough evidence either way: keep the saved copy untouched. */
    Inconclusive
}

/**
 * Both portal schedule pages share the same table classes, so layout alone is
 * not evidence that a page is the exam schedule: a redirect to the weekly page
 * parses into plausible "exam" rows. Only the exam page's own heading
 * ("... Exam ...") identifies it. Anything else is [ExamScheduleFetch.Inconclusive]
 * and must never overwrite or wipe a good saved copy.
 */
fun classifyExamSchedulePage(html: String, parsed: ExamSchedule): ExamScheduleFetch {
    val doc = Jsoup.parse(html)
    if (doc.body()?.text()?.contains(
            "This portion of the website is not available at the moment.",
            ignoreCase = true
        ) == true
    ) return ExamScheduleFetch.TemporarilyUnavailable
    val heading = doc.select(".label-head-text").text()
    if (!heading.contains("exam", ignoreCase = true)) return ExamScheduleFetch.Inconclusive
    val dates = doc.select("td.dateStyle").size
    val details = doc.select("td.detailsStyle").size
    if (dates != details || dates != parsed.entries.size) return ExamScheduleFetch.Inconclusive
    // A heading alone is not evidence that the portal intentionally withdrew a
    // schedule. No verified empty-page contract is available, so preserve it.
    if (parsed.entries.isEmpty() || parsed.entries.any {
            parsePortalDate(it.dayAndDate) == null || parseScheduleInterval(it.time) == null || it.courseTitle.isBlank()
        }
    ) return ExamScheduleFetch.Inconclusive
    return ExamScheduleFetch.Published
}

sealed interface ExamScheduleUpdate {
    data class Schedule(val value: Timestamped<ExamSchedule>) : ExamScheduleUpdate
    data object TemporarilyUnavailable : ExamScheduleUpdate
}

internal fun examScheduleFlow(
    cached: suspend () -> Timestamped<ExamSchedule>?,
    refresh: suspend () -> ExamSchedule?
): Flow<ExamScheduleUpdate> = flow {
    cached()?.let { emit(ExamScheduleUpdate.Schedule(it)) }
    val schedule = refresh()
    emit(if (schedule == null) ExamScheduleUpdate.TemporarilyUnavailable else
        ExamScheduleUpdate.Schedule(Timestamped(schedule, System.currentTimeMillis(), fromCache = false)))
}

/**
 * True when every exam date parses and the last one is more than [graceDays]
 * behind [today] in campus time. This identifies historical dates for presentation,
 * not whether a loaded schedule is valid. Unknown dates cannot establish age.
 */
fun isExamScheduleExpired(
    entries: List<ExamScheduleEntry>,
    today: LocalDate,
    graceDays: Long = EXAM_CACHE_GRACE_DAYS
): Boolean {
    if (entries.isEmpty()) return false
    val dates = entries.map { parsePortalDate(it.dayAndDate) }
    if (dates.any { it == null }) return false
    return dates.maxOf { it!! }.plusDays(graceDays).isBefore(today)
}

/**
 * Bridge between the exam schedule and the encrypted cache. Same owner rules as
 * [PortalRepository]: writes only happen for an active owner (Remember me on),
 * and a fetch still in flight at sign-out can never re-create the file.
 */
class ExamScheduleRepository(
    context: Context,
    clientProvider: () -> IulmsClient = { IulmsSession.client }
) {
    private val cache = PortalCache(context)
    private val client by lazy(clientProvider)
    private val ownerLock = Any()

    @Volatile
    private var activeOwnerHash: String? = null

    /**
     * Called on successful sign-in. With [persist] false (Remember me off) the
     * saved exam schedule is deleted; a copy belonging to another account is
     * deleted too. Blocking: call off the main thread.
     */
    fun setActiveOwner(username: String, persist: Boolean) = synchronized(ownerLock) {
        val owner = if (persist) ownerHashOf(username) else null
        activeOwnerHash = owner
        val cachedOwner = readEnvelope()?.ownerHash
        if (owner == null || (cachedOwner != null && cachedOwner != owner)) {
            cache.delete(EXAM_SCHEDULE)
        }
    }

    /** Sign-out: stop all writes and delete the saved exam schedule. */
    fun clear() = synchronized(ownerLock) {
        activeOwnerHash = null
        cache.delete(EXAM_SCHEDULE)
    }

    /** The saved exam schedule, but only if it belongs to [username].
     * Freshness and whether its exams have ended are evaluated separately by the UI. */
    suspend fun cachedExamScheduleFor(username: String): CacheEnvelope<CachedExamSchedule>? =
        withContext(Dispatchers.IO) {
            synchronized(ownerLock) {
                val envelope = readEnvelope() ?: return@synchronized null
                if (envelope.ownerHash != ownerHashOf(username)) return@synchronized null
                envelope
            }
        }

    /**
     * Cache-then-network: emits [username]'s saved exam schedule first (if any),
     * then fetches and emits the portal copy. A failure is thrown after the
     * cached emission, so the caller keeps what is already on screen.
     */
    fun examScheduleUpdates(username: String?): Flow<ExamScheduleUpdate> = examScheduleFlow(
        cached = {
            username?.let { cachedExamScheduleFor(it) }?.let {
                Timestamped(it.payload.toModel(), it.fetchedAt, fromCache = true)
            }
        },
        refresh = { refreshExamSchedule() }
    ).flowOn(Dispatchers.IO)

    /**
     * Fetches and classifies the portal page. Published rows are saved for the
     * active owner; a positively identified empty page deletes the saved copy.
     * The temporary notice returns null and preserves the cache; an inconclusive
     * response throws and also leaves it untouched.
     */
    suspend fun refreshExamSchedule(): ExamSchedule? = withContext(Dispatchers.IO) {
        val owner = activeOwnerHash
        val html = client.getHtml(EXAM_SCHEDULE_PATH)
        // A block/hold page must not be classified as a withdrawn exam schedule
        // and wipe the saved copy. Leave the cache untouched and let the UI show
        // the portal's own notice instead.
        detectPortalNotice(html)?.let { throw PortalNoticeException(it) }
        val parsed = parseExamSchedule(html)
        when (classifyExamSchedulePage(html, parsed)) {
            ExamScheduleFetch.Published -> {
                if (owner != null) {
                    val bytes = encodeEnvelope(
                        CachedExamSchedule.serializer(),
                        CacheEnvelope(
                            EXAM_CACHE_SCHEMA_VERSION,
                            owner,
                            System.currentTimeMillis(),
                            parsed.toCached()
                        )
                    )
                    // A sign-out or account switch during the fetch wins over this write.
                    synchronized(ownerLock) {
                        if (activeOwnerHash == owner) cache.write(EXAM_SCHEDULE, bytes)
                    }
                }
            }
            ExamScheduleFetch.ConfirmedEmpty -> synchronized(ownerLock) {
                // Same guard: a fetch from a previous session must not delete
                // the next account's saved copy.
                if (activeOwnerHash == owner) cache.delete(EXAM_SCHEDULE)
            }
            ExamScheduleFetch.TemporarilyUnavailable -> return@withContext null
            ExamScheduleFetch.Inconclusive ->
                throw IOException("Unexpected exam schedule page")
        }
        parsed
    }

    private fun readEnvelope(): CacheEnvelope<CachedExamSchedule>? =
        cache.read(EXAM_SCHEDULE)
            ?.let { decodeEnvelope(CachedExamSchedule.serializer(), it, EXAM_CACHE_SCHEMA_VERSION) }

    private companion object {
        const val EXAM_SCHEDULE = "exam_schedule.bin"
        const val EXAM_SCHEDULE_PATH = "/sic/examschedule.php"
    }
}
