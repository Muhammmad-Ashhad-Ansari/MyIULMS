package com.example.myiulms

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

internal data class LatestAppRelease(
    val version: String,
    val releaseUrl: String,
    // Release ka markdown body — usi response se jo pehle se aata hai (koi extra
    // request nahi; shared-IP rate limit ke liye zaroori, AI_HANDOFF §8).
    val notes: String = "",
    val apkSizeBytes: Long? = null
)

internal sealed interface UpdateCheckState {
    data object Checking : UpdateCheckState
    data class Available(val currentVersion: String, val latest: LatestAppRelease) : UpdateCheckState
    data class UpToDate(val currentVersion: String) : UpdateCheckState
    data class Failed(val message: String) : UpdateCheckState
}

internal class UpdateHttpException(message: String, val retryAtMillis: Long? = null) : IOException(message)

internal fun rateLimitRetryAt(code: Int, remaining: String?, retryAfter: String?, reset: String?, now: Long): Long? {
    if (code != 429 && !(code == 403 && (remaining == "0" || retryAfter != null))) return null
    val seconds = retryAfter?.trim()?.toLongOrNull()?.takeIf { it > 0 && it <= 604800 }
    val date = if (seconds == null && retryAfter != null) runCatching {
        ZonedDateTime.parse(retryAfter, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
    }.getOrNull() else null
    val resetMillis = reset?.toLongOrNull()?.takeIf { it in 1..(Long.MAX_VALUE / 1000) }?.times(1000)
    return (listOfNotNull(seconds?.let { now + it * 1000 }, date, resetMillis)
        .filter { it > now }.maxOrNull() ?: (now + 60 * 60 * 1000L))
        .coerceAtMost(now + 7L * 24 * 60 * 60 * 1000)
}

internal fun parseRelease(body: String): LatestAppRelease {
    val release = try { JSONObject(body) } catch (parse: JSONException) {
        throw IOException("GitHub returned an unreadable response.", parse)
    }
    val version = release.optString("tag_name", "").trim()
    val url = release.optString("html_url", "").trim()
    if (parseVersion(version) == null || !url.startsWith("https://github.com/Muhammmad-Ashhad-Ansari/MyIULMS/releases/"))
        throw IOException("GitHub returned invalid release details.")
    val assets = release.optJSONArray("assets")
    val expectedName = "MyIULMS-${displayVersion(version)}.apk"
    val matching = (0 until (assets?.length() ?: 0)).mapNotNull { assets?.optJSONObject(it) }
        .filter { it.optString("name") == expectedName && it.optString("state") == "uploaded" }
    val rawSize = matching.singleOrNull()?.opt("size")
    val size = when (rawSize) {
        is Int -> rawSize.toLong()
        is Long -> rawSize
        else -> null
    }?.takeIf { it > 0 }
    val notes = if (release.isNull("body")) "" else release.optString("body", "").trim()
    return LatestAppRelease(version, url, notes, size)
}

private object GitHubReleaseClient {
    private const val RELEASE_URL =
        "https://api.github.com/repos/Muhammmad-Ashhad-Ansari/MyIULMS/releases/latest"

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

    fun fetchLatest(): LatestAppRelease {
        val request = Request.Builder()
            .url(RELEASE_URL)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "MyIULMS-Android")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            val errorBody = if (!response.isSuccessful) response.body?.string().orEmpty() else ""
            val secondaryLimit = response.code == 403 && errorBody.contains("secondary rate limit", ignoreCase = true)
            val retryAt = rateLimitRetryAt(if (secondaryLimit) 429 else response.code, response.header("X-RateLimit-Remaining"),
                response.header("Retry-After"), response.header("X-RateLimit-Reset"), System.currentTimeMillis())
            if (retryAt != null) throw UpdateHttpException("GitHub's update-check limit was reached. Please try again later.", retryAt)
            if (response.code == 403) throw UpdateHttpException("GitHub denied the update request (HTTP 403).")
            if (response.code == 404) throw UpdateHttpException("No releases found for this repository.")
            if (!response.isSuccessful) {
                throw IOException("GitHub returned HTTP ${response.code}")
            }

            val body = response.body?.string()
                ?: throw IOException("GitHub returned an empty response")
            return parseRelease(body)
        }
    }
}

internal fun fetchLatestAppRelease(): LatestAppRelease = GitHubReleaseClient.fetchLatest()

internal fun isVersionNewer(latest: String, current: String): Boolean {
    val latestParts = parseVersion(latest) ?: throw IOException("GitHub returned an unsupported release version.")
    val currentParts = parseVersion(current) ?: throw IOException("The installed app version could not be compared.")
    val size = maxOf(latestParts.size, currentParts.size)

    for (index in 0 until size) {
        val latestPart = latestParts.getOrElse(index) { 0 }
        val currentPart = currentParts.getOrElse(index) { 0 }
        if (latestPart != currentPart) return latestPart > currentPart
    }
    return false
}

internal fun parseVersion(version: String): List<Int>? {
    val raw = version.trim()
    val text = if (raw.startsWith("v") || raw.startsWith("V")) raw.drop(1) else raw
    if (!text.matches(Regex("[0-9]+(?:\\.[0-9]+)*"))) return null
    return text.split('.').map { it.toIntOrNull() ?: return null }
}

internal fun formatApkSize(bytes: Long): String = String.format(java.util.Locale.US, "%.1f MB", bytes / 1_000_000.0)

// ---------------- Release notes preview (pure, unit-tested) ----------------

internal data class ReleaseNotesPreview(val items: List<String>, val remaining: Int)

// Release body (markdown) → chhoti "What's new" list. Hamare release notes ka
// format: `## What's new` ke neeche bullets, har bullet `**Title** — detail`.
// Sirf title dikhate hain (dialog mein jagah kam); "What's new" section na mile to
// poore body ke bullets — magar `Notes`/checksum jaise sections chhod kar.
internal fun releaseNotesPreview(body: String, max: Int = 5): ReleaseNotesPreview {
    val lines = body.lines()
    val headingIndexes = lines.indices.filter { lines[it].trimStart().startsWith("#") }
    val whatsNew = headingIndexes.firstOrNull { index ->
        val heading = lines[index].lowercase()
        "new" in heading || "change" in heading || "highlight" in heading
    }
    val bulletLines = if (whatsNew != null) {
        val end = headingIndexes.firstOrNull { it > whatsNew } ?: lines.size
        lines.subList(whatsNew + 1, end)
    } else {
        var skipping = false
        lines.filter { line ->
            val trimmed = line.trimStart()
            if (trimmed.startsWith("#")) {
                val heading = trimmed.lowercase()
                skipping = "note" in heading || "checksum" in heading || "sha" in heading
                false
            } else {
                !skipping
            }
        }
    }
    val items = bulletLines
        .map { it.trim() }
        .filter { it.startsWith("- ") || it.startsWith("* ") || it.matches(Regex("""\d+[.)] .*""")) }
        .map { cleanReleaseNoteItem(it) }
        .filter { it.isNotBlank() }
    return ReleaseNotesPreview(items.take(max), (items.size - max).coerceAtLeast(0))
}

private fun cleanReleaseNoteItem(line: String): String {
    val text = line.replaceFirst(Regex("""^([-*]|\d+[.)])\s+"""), "")
    // `**Title** — detail` → sirf Title.
    Regex("""^\*\*(.+?)\*\*""").find(text)?.let { return it.groupValues[1].trim() }
    val plain = text
        .replace(Regex("""\[(.+?)]\(.+?\)"""), "$1") // [text](url) → text
        .replace("**", "")
        .replace("`", "")
        .trim()
    return if (plain.length <= 80) plain else plain.take(77).trimEnd() + "…"
}
