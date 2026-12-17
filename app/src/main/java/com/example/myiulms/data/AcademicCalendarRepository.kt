package com.example.myiulms.data

import android.content.Context
import android.util.AtomicFile
import com.example.myiulms.domain.calendar.ACADEMIC_CALENDAR_CACHE_TTL_MS
import com.example.myiulms.domain.calendar.ACADEMIC_CALENDAR_URL
import com.example.myiulms.domain.calendar.AcademicCalendar
import com.example.myiulms.domain.calendar.AcademicCalendarEvent
import com.example.myiulms.domain.calendar.AcademicTerm
import com.example.myiulms.domain.calendar.TermSeason
import com.example.myiulms.domain.calendar.parseAcademicCalendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * Public, unauthenticated academic calendar cache and network bridge.
 *
 * Privacy / auth contract:
 * - The calendar lives on the public `iqra.edu.pk` site. It is fetched with a
 *   dedicated OkHttp client that has NO cookie jar and NO interceptors, so no
 *   portal cookies, session state, or student credentials can ever be sent.
 * - The cache is plain public data in the app's files directory, independent of
 *   the encrypted portal cache and of sign-out / account switches. It therefore
 *   works offline and for students whose portal account is blocked.
 */

const val ACADEMIC_CALENDAR_CACHE_VERSION = 1
const val ACADEMIC_CALENDAR_CACHE_FILE = "academic_calendar.json"

@Serializable
data class CachedCalendarEvent(
    val title: String,
    val startDate: String,
    val endDate: String? = null
)

@Serializable
data class CachedAcademicTerm(
    val season: String,
    val year: Int,
    val label: String,
    val events: List<CachedCalendarEvent>
)

@Serializable
data class CachedAcademicCalendar(
    val terms: List<CachedAcademicTerm>
)

@Serializable
data class AcademicCalendarCacheEnvelope(
    val version: Int,
    val fetchedAt: Long,
    val calendar: CachedAcademicCalendar
)

data class AcademicCalendarSnapshot(
    val calendar: AcademicCalendar,
    val fetchedAt: Long,
    val fromCache: Boolean,
    val isFresh: Boolean
)

fun AcademicCalendar.toCached(): CachedAcademicCalendar = CachedAcademicCalendar(
    terms = terms.map { term ->
        CachedAcademicTerm(
            season = term.season.name,
            year = term.year,
            label = term.label,
            events = term.events.map { event ->
                CachedCalendarEvent(
                    title = event.title,
                    startDate = event.startDate.toString(),
                    endDate = event.endDate?.toString()
                )
            }
        )
    }
)

fun CachedAcademicCalendar.toDomain(): AcademicCalendar = AcademicCalendar(
    terms = terms.mapNotNull { term ->
        val season = runCatching { TermSeason.valueOf(term.season) }.getOrNull()
            ?: return@mapNotNull null
        val events = term.events.mapNotNull { event ->
            val start = runCatching { LocalDate.parse(event.startDate) }.getOrNull()
                ?: return@mapNotNull null
            val end = if (event.endDate == null) {
                null
            } else {
                runCatching { LocalDate.parse(event.endDate) }.getOrNull()
                    ?: return@mapNotNull null
            }
            AcademicCalendarEvent(
                title = event.title,
                startDate = start,
                endDate = end
            )
        }
        if (events.isEmpty()) {
            null
        } else {
            AcademicTerm(
                season = season,
                year = term.year,
                label = term.label,
                events = events
            )
        }
    }
)

private val CalendarCacheJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

fun encodeAcademicCalendarCache(calendar: AcademicCalendar, fetchedAt: Long): String =
    CalendarCacheJson.encodeToString(
        AcademicCalendarCacheEnvelope.serializer(),
        AcademicCalendarCacheEnvelope(
            version = ACADEMIC_CALENDAR_CACHE_VERSION,
            fetchedAt = fetchedAt,
            calendar = calendar.toCached()
        )
    )

fun decodeAcademicCalendarCache(raw: String): AcademicCalendarCacheEnvelope? =
    runCatching {
        CalendarCacheJson.decodeFromString(AcademicCalendarCacheEnvelope.serializer(), raw)
    }.getOrNull()?.takeIf {
        it.version == ACADEMIC_CALENDAR_CACHE_VERSION && it.calendar.terms.isNotEmpty()
    }

fun isAcademicCalendarCacheFresh(
    fetchedAt: Long,
    now: Long,
    ttlMillis: Long = ACADEMIC_CALENDAR_CACHE_TTL_MS
): Boolean = fetchedAt > 0L && now >= fetchedAt && now - fetchedAt < ttlMillis

/**
 * Dedicated client for the public university website. Deliberately does not
 * reuse [com.example.myiulms.IulmsSession] or [com.example.myiulms.IulmsClient]:
 * no cookie jar, no portal interceptor, no login credentials.
 */
private val PublicCalendarHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
}

/** Performs the anonymous HTTP GET for the public calendar page. */
suspend fun fetchPublicAcademicCalendarHtml(): String = withContext(Dispatchers.IO) {
    val request = Request.Builder()
        .url(ACADEMIC_CALENDAR_URL)
        .header("Accept", "text/html,application/xhtml+xml")
        .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) MyIULMS/1.0")
        .get()
        .build()
    PublicCalendarHttpClient.newCall(request).execute().use { response ->
        if (!response.isSuccessful) {
            throw IOException("Academic calendar request failed (${response.code})")
        }
        response.body?.string() ?: throw IOException("Empty academic calendar response")
    }
}

class AcademicCalendarRepository(
    context: Context,
    private val htmlFetcher: suspend () -> String = ::fetchPublicAcademicCalendarHtml,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMillis: Long = ACADEMIC_CALENDAR_CACHE_TTL_MS
) {
    private val cacheFile = File(context.applicationContext.filesDir, ACADEMIC_CALENDAR_CACHE_FILE)
    private val cacheLock = Any()

    /** Saved calendar, if readable, with a freshness flag based on [ttlMillis]. */
    suspend fun cachedSnapshot(): AcademicCalendarSnapshot? = withContext(Dispatchers.IO) {
        val envelope = readEnvelope() ?: return@withContext null
        val calendar = envelope.calendar.toDomain()
        if (calendar.isEmpty) return@withContext null
        val now = clock()
        AcademicCalendarSnapshot(
            calendar = calendar,
            fetchedAt = envelope.fetchedAt,
            fromCache = true,
            isFresh = isAcademicCalendarCacheFresh(envelope.fetchedAt, now, ttlMillis)
        )
    }

    /**
     * Fetches and parses the public page, saves the parsed result, and returns
     * it. Throws when the network fails or when the page yields no usable
     * tables, leaving any previous cached copy untouched.
     */
    suspend fun fetchFresh(): AcademicCalendarSnapshot = withContext(Dispatchers.IO) {
        val html = htmlFetcher()
        val calendar = parseAcademicCalendar(html)
        if (calendar.isEmpty) {
            throw IOException("Academic calendar page format unavailable")
        }
        val fetchedAt = clock()
        runCatching { writeCache(calendar, fetchedAt) }
        AcademicCalendarSnapshot(
            calendar = calendar,
            fetchedAt = fetchedAt,
            fromCache = false,
            isFresh = true
        )
    }

    private fun readEnvelope(): AcademicCalendarCacheEnvelope? = synchronized(cacheLock) {
        if (!cacheFile.exists()) return@synchronized null
        val raw = runCatching {
            AtomicFile(cacheFile).readFully().toString(Charsets.UTF_8)
        }.getOrNull() ?: return@synchronized null
        decodeAcademicCalendarCache(raw)
    }

    private fun writeCache(calendar: AcademicCalendar, fetchedAt: Long) {
        synchronized(cacheLock) {
            cacheFile.parentFile?.mkdirs()
            val atomic = AtomicFile(cacheFile)
            val bytes = encodeAcademicCalendarCache(calendar, fetchedAt).toByteArray(Charsets.UTF_8)
            val out = atomic.startWrite()
            try {
                out.write(bytes)
                atomic.finishWrite(out)
            } catch (e: Exception) {
                atomic.failWrite(out)
                throw IOException("Could not save academic calendar cache", e)
            }
        }
    }
}
