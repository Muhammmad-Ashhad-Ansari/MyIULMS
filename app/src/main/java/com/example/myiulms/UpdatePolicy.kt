package com.example.myiulms

internal const val UPDATE_SUCCESS_INTERVAL = 6L * 60 * 60 * 1000
internal const val UPDATE_POSTPONE_INTERVAL = 24L * 60 * 60 * 1000
internal const val UPDATE_RETRY_INITIAL = 15L * 60 * 1000

/** Old timestamps were attempts, not successes; retain only a short anti-burst window. */
internal fun legacyUpdateRetryAt(oldAttempt: Long, now: Long): Long? =
    if (oldAttempt > 0 && oldAttempt <= now && now - oldAttempt < UPDATE_RETRY_INITIAL)
        oldAttempt + UPDATE_RETRY_INITIAL else null

internal fun updateResultState(manual: Boolean, current: String, latest: LatestAppRelease, postponed: Boolean): UpdateCheckState? =
    if (isVersionNewer(latest.version, current)) {
        if (manual || !postponed) UpdateCheckState.Available(current, latest) else null
    } else if (manual) UpdateCheckState.UpToDate(current) else null

/** Values in the future are treated as expired to tolerate a changed device clock. */
internal fun updateCheckDue(now: Long, lastSuccess: Long, retryAt: Long): Boolean {
    val successDue = lastSuccess <= 0 || lastSuccess > now || now - lastSuccess >= UPDATE_SUCCESS_INTERVAL
    if (retryAt > 0 && retryAt - now <= 8L * 24 * 60 * 60 * 1000) return retryAt <= now
    return successDue
}

internal fun updateRetryAt(now: Long, failures: Int, serverRetryAt: Long?): Long {
    val factor = 1L shl (failures - 1).coerceIn(0, 5)
    val local = now + (UPDATE_RETRY_INITIAL * factor).coerceAtMost(UPDATE_SUCCESS_INTERVAL)
    return maxOf(local, serverRetryAt ?: 0)
}

internal fun isUpdatePostponed(version: String, postponedVersion: String?, postponedAt: Long, now: Long): Boolean {
    if (parseVersion(version) == null || postponedVersion == null || parseVersion(postponedVersion) == null) return false
    return !isVersionNewer(version, postponedVersion) && !isVersionNewer(postponedVersion, version) &&
        postponedAt > 0 && postponedAt <= now && now - postponedAt < UPDATE_POSTPONE_INTERVAL
}
