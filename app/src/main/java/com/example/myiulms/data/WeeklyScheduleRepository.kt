package com.example.myiulms.data

import android.content.Context
import com.example.myiulms.IulmsClient
import com.example.myiulms.IulmsSession
import com.example.myiulms.WeeklySchedule
import com.example.myiulms.domain.portal.PortalNoticeException
import com.example.myiulms.domain.portal.detectPortalNotice
import com.example.myiulms.domain.portal.requireWeeklyPage
import com.example.myiulms.parseWeeklySchedule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/**
 * Notice-aware weekly schedule bridge, using the same owner-scoped cache file
 * format as [PortalRepository] so widgets and alarms keep reading the same
 * entry.
 *
 * A portal block/hold page must never be parsed as an empty timetable or
 * overwrite a good saved copy: [detectPortalNotice] runs before the parser and
 * throws [PortalNoticeException] while leaving the cache untouched.
 */
class WeeklyScheduleRepository(
    context: Context,
    clientProvider: () -> IulmsClient = { IulmsSession.client }
) {
    private val cache = PortalCache(context)
    private val client by lazy(clientProvider)
    private val ownerLock = Any()

    @Volatile
    private var activeOwnerHash: String? = null

    /**
     * Active write owner for Remember me sessions. Global cache wipes stay
     * owned by [PortalRepository.setActiveOwner]/[PortalRepository.clear]; this
     * only mirrors which account may save the weekly schedule.
     */
    fun setActiveOwner(username: String, persist: Boolean) = synchronized(ownerLock) {
        activeOwnerHash = if (persist) ownerHashOf(username) else null
    }

    fun clear() = synchronized(ownerLock) {
        activeOwnerHash = null
    }

    suspend fun cachedWeeklyScheduleFor(username: String): CacheEnvelope<WeeklySchedule>? =
        withContext(Dispatchers.IO) {
            cache.read(WEEKLY_SCHEDULE)
                ?.let { decodeEnvelope(WeeklySchedule.serializer(), it) }
                ?.takeIf { it.ownerHash == ownerHashOf(username) }
        }

    /**
     * Cache-then-network: emits [username]'s saved schedule first (if any), then
     * fetches, saves and emits the portal copy. A notice or network failure is
     * thrown after the cached emission, so the caller keeps the saved copy and
     * can surface the portal notice beside it.
     */
    fun weeklyScheduleUpdates(username: String?): Flow<Timestamped<WeeklySchedule>> = flow {
        if (username != null) {
            cachedWeeklyScheduleFor(username)?.let {
                emit(Timestamped(it.payload, it.fetchedAt, fromCache = true))
            }
        }
        emit(Timestamped(refreshWeeklySchedule(), System.currentTimeMillis(), fromCache = false))
    }.flowOn(Dispatchers.IO)

    /** Fetches, rejects notice pages, parses, then saves if an owner is active. */
    suspend fun refreshWeeklySchedule(): WeeklySchedule = withContext(Dispatchers.IO) {
        val owner = activeOwnerHash
        val html = client.getHtml(WEEKLY_SCHEDULE_PATH)
        detectPortalNotice(html)?.let { throw PortalNoticeException(it) }
        val schedule = parseWeeklySchedule(html)
        requireWeeklyPage(html, schedule)
        if (owner != null) {
            val bytes = encodeEnvelope(
                WeeklySchedule.serializer(),
                CacheEnvelope(CACHE_SCHEMA_VERSION, owner, System.currentTimeMillis(), schedule)
            )
            synchronized(ownerLock) {
                if (activeOwnerHash == owner) cache.write(WEEKLY_SCHEDULE, bytes)
            }
        }
        schedule
    }

    private companion object {
        const val WEEKLY_SCHEDULE = "weekly_schedule.bin"
        const val WEEKLY_SCHEDULE_PATH = "/sic/Schedule.php"
    }
}
