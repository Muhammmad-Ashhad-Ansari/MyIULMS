package com.example.myiulms.data

import android.content.Context
import com.example.myiulms.ExamSchedule
import com.example.myiulms.ExamScheduleEntry
import com.example.myiulms.IulmsClient
import com.example.myiulms.IulmsSession
import com.example.myiulms.domain.portal.PortalNoticeException
import com.example.myiulms.domain.portal.detectPortalNotice
import com.example.myiulms.parseExamSchedule
import com.example.myiulms.parsePortalDate
import com.example.myiulms.ui.dashboard.CampusZone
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

/** How long past the last exam a saved schedule may still be shown offline. */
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
    val heading = Jsoup.parse(html).select(".label-head-text").text()
    if (!heading.contains("exam", ignoreCase = true)) return ExamScheduleFetch.Inconclusive
    return if (parsed.entries.isEmpty()) {
        ExamScheduleFetch.ConfirmedEmpty
    } else {
        ExamScheduleFetch.Published
    }
}

/**
 * True when every exam date parses and the last one is more than [graceDays]
 * behind [today] in campus time. Entries with any unparsable date are never
 * expired: a date we cannot read is not evidence that the schedule is stale.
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

    /**
     * The saved exam schedule, but only if it belongs to [username]. An expired
     * copy (every exam more than [EXAM_CACHE_GRACE_DAYS] past) is deleted and
     * reads as a miss, so last term's dates are never shown offline.
     */
    suspend fun cachedExamScheduleFor(username: String): CacheEnvelope<CachedExamSchedule>? =
        withContext(Dispatchers.IO) {
            synchronized(ownerLock) {
                val envelope = readEnvelope() ?: return@synchronized null
                if (envelope.ownerHash != ownerHashOf(username)) return@synchronized null
                if (isExamScheduleExpired(envelope.payload.toModel().entries, LocalDate.now(CampusZone))) {
                    cache.delete(EXAM_SCHEDULE)
                    return@synchronized null
                }
                envelope
            }
        }

    /**
     * Cache-then-network: emits [username]'s saved exam schedule first (if any),
     * then fetches and emits the portal copy. A failure is thrown after the
     * cached emission, so the caller keeps what is already on screen.
     */
    fun examScheduleUpdates(username: String?): Flow<Timestamped<ExamSchedule>> = flow {
        if (username != null) {
            cachedExamScheduleFor(username)?.let {
                emit(Timestamped(it.payload.toModel(), it.fetchedAt, fromCache = true))
            }
        }
        emit(Timestamped(refreshExamSchedule(), System.currentTimeMillis(), fromCache = false))
    }.flowOn(Dispatchers.IO)

    /**
     * Fetches and classifies the portal page. Published rows are saved for the
     * active owner; a positively identified empty page deletes the saved copy;
     * anything inconclusive throws and leaves the cache untouched.
     */
    suspend fun refreshExamSchedule(): ExamSchedule = withContext(Dispatchers.IO) {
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
