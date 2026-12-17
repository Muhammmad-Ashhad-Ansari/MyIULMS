package com.example.myiulms.domain.portal

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.util.Locale

/**
 * A notice the portal served instead of the page the app asked for.
 *
 * The message is whatever the portal actually said (for example a blocked or
 * held-account message), so it is never hardcoded to one department or reason.
 * It is kept in memory only: nothing here is cached, logged, or persisted.
 */
data class PortalNotice(
    val message: String,
    val kind: PortalNoticeKind
)

enum class PortalNoticeKind {
    /** The portal says the account/access is blocked, held, suspended or restricted. */
    Blocked,

    /** A notice-like container asks the student to contact a department or office. */
    Restricted,

    /** The portal is unavailable or under maintenance. */
    Notice
}

/**
 * Thrown by a portal load when the response is a notice page rather than the
 * structured page the screen asked for. The screen shows [notice] instead of an
 * empty state or a misleading "no data" message.
 */
class PortalNoticeException(val notice: PortalNotice) :
    Exception("IULMS returned an access notice")

private const val MIN_MESSAGE_LENGTH = 8
private const val MAX_MESSAGE_LENGTH = 500

private val WHITESPACE = Regex("\\s+")
private val SENTENCE_BREAK = Regex("(?<=[.!?])\\s+")

// A restriction only counts when it talks about the account/portal/access, so
// ordinary page text such as a "Restricted Elective" course title is not a hit.
private val RESTRICTION_PATTERN = Regex(
    "(?i)(" +
        "\\b(?:your\\s+)?(?:iulms|account|access|profile|registration|student\\s+account)\\b" +
        "[^.!?\\n]{0,100}\\b(?:blocked|suspended|suspension|disabled|deactivated|restricted|" +
        "on\\s+hold|held|locked|barred|banned|under\\s+review)\\b" +
        "|\\b(?:blocked|suspended|suspension|disabled|deactivated|restricted|on\\s+hold|held|" +
        "locked|barred|banned)\\b[^.!?\\n]{0,100}\\b(?:iulms|account|access|profile|registration|student)\\b" +
        "|\\baccess\\s+denied\\b" +
        "|\\b(?:cannot|can't|unable\\s+to|not\\s+allowed\\s+to)\\s+access\\b" +
        ")"
)

private val CONTACT_PATTERN = Regex(
    "(?i)\\b(?:(?:please|kindly)\\s+)?contact\\b[^.!?\\n]{0,140}" +
        "\\b(?:department|office|administration|admin|registrar|fau|fao|coordinator|advisor|campus|" +
        "examinations?|help\\s*desk|it\\s+support|student\\s+affairs|faculty|support)\\b"
)

private val SERVICE_PATTERN = Regex(
    "(?i)\\b(?:under\\s+maintenance|temporarily\\s+unavailable|service\\s+unavailable|scheduled\\s+maintenance)\\b"
)

// Containers the portal commonly uses for alerts, errors and notices. The class
// or id is only a hint; the text still has to read like a restriction/notice.
private val NOTICE_HINT = Regex(
    "(?i)(alert|notice|notification|notify|error|warning|danger|problem|message|status|" +
        "banner|toast|blocked|restricted|hold|suspended|maintenance|loginerrors)"
)

/**
 * Detects a portal notice in [html] and returns the portal's own message.
 *
 * Two passes keep normal pages safe:
 *  1. Notice-like containers (alerts, Moodle notify boxes, error/warning boxes)
 *     are checked first, where a contact-only message is enough.
 *  2. Short text blocks and the page body are then checked for an explicit
 *     access restriction, so a block page without special classes is still
 *     recognized. Contact-only wording is accepted in the body only when the
 *     page is a sparse notice page, not a normal table/form screen.
 */
fun detectPortalNotice(html: String): PortalNotice? {
    if (html.isBlank()) return null
    val doc = Jsoup.parse(html)
    doc.select("script, style, noscript, template, svg, canvas").remove()

    val flagged = doc.getAllElements()
        .filter(::isNoticeLike)
        .flatMap { element -> elementNoticeMessages(element) }
    chooseBest(flagged)?.let { return it }

    val sparse = isSparsePage(doc)
    val fallback = doc.select("p, li, td, th, h1, h2, h3, h4, h5, h6, div, span, strong, b, em")
        .flatMap { element -> textNoticeMessages(element.text(), allowContactOnly = sparse) }
    chooseBest(fallback)?.let { return it }

    val bodyText = doc.body()?.text().orEmpty()
    return chooseBest(textNoticeMessages(bodyText, allowContactOnly = sparse))
}

private fun isNoticeLike(element: Element): Boolean {
    val hint = buildString {
        append(element.className())
        append(' ')
        append(element.id())
        append(' ')
        append(element.attr("role"))
    }
    return hint.isNotBlank() && NOTICE_HINT.containsMatchIn(hint)
}

private fun elementNoticeMessages(element: Element): List<PortalNotice> {
    val messages = mutableListOf<PortalNotice>()
    for (candidate in element.getAllElements()) {
        val text = candidate.text()
        if (text.length > MAX_MESSAGE_LENGTH * 4) continue
        messages += textNoticeMessages(text, allowContactOnly = true)
    }
    return messages
}

private fun textNoticeMessages(text: String, allowContactOnly: Boolean): List<PortalNotice> {
    val normalized = normalize(text)
    if (normalized.length < MIN_MESSAGE_LENGTH) return emptyList()

    val sentences = normalized.split(SENTENCE_BREAK)
        .map { it.trim(' ', '•', '-', ':', ';', '"', '\'') }
        .filter { it.length >= MIN_MESSAGE_LENGTH }
        .ifEmpty { listOf(normalized) }
    val kinds = sentences.map { noticeKind(it, allowContactOnly) }

    // Adjacent notice sentences are one notice: keep the restriction sentence
    // together with the contact/instruction sentence that follows it instead
    // of surfacing only the shorter half.
    val messages = mutableListOf<PortalNotice>()
    var index = 0
    while (index < sentences.size) {
        if (kinds[index] == null) {
            index++
            continue
        }
        var end = index
        while (end + 1 < sentences.size && kinds[end + 1] != null) end++
        val runKinds = kinds.subList(index, end + 1).filterNotNull()
        val kind = when {
            PortalNoticeKind.Blocked in runKinds -> PortalNoticeKind.Blocked
            PortalNoticeKind.Notice in runKinds -> PortalNoticeKind.Notice
            else -> PortalNoticeKind.Restricted
        }
        val message = sentences.subList(index, end + 1).joinToString(" ")
        messages += PortalNotice(message = truncate(message), kind = kind)
        index = end + 1
    }
    return messages
}

private fun noticeKind(text: String, allowContactOnly: Boolean): PortalNoticeKind? = when {
    RESTRICTION_PATTERN.containsMatchIn(text) -> PortalNoticeKind.Blocked
    allowContactOnly && CONTACT_PATTERN.containsMatchIn(text) -> PortalNoticeKind.Restricted
    SERVICE_PATTERN.containsMatchIn(text) -> PortalNoticeKind.Notice
    else -> null
}

private fun chooseBest(notices: List<PortalNotice>): PortalNotice? =
    notices
        .distinctBy { it.message.lowercase(Locale.ROOT) }
        .maxByOrNull { notice ->
            // Prefer an explicit restriction over a contact-only box, prefer
            // the complete message over a short heading such as "Access
            // Restricted", and prefer wording that names who to contact.
            val kindPriority = when (notice.kind) {
                PortalNoticeKind.Blocked -> 200
                PortalNoticeKind.Notice -> 60
                PortalNoticeKind.Restricted -> 0
            }
            val contactBonus =
                if (CONTACT_PATTERN.containsMatchIn(notice.message)) 80 else 0
            notice.message.length.coerceAtMost(MAX_MESSAGE_LENGTH) +
                contactBonus +
                kindPriority
        }

private fun isSparsePage(doc: Document): Boolean {
    if (doc.select("table, form").isNotEmpty()) return false
    return doc.body()?.text()?.trim()?.length?.let { it in MIN_MESSAGE_LENGTH..MAX_MESSAGE_LENGTH } == true
}

private fun normalize(text: String): String =
    text.replace('\u00A0', ' ')
        .replace("\u200B", "")
        .replace(WHITESPACE, " ")
        .trim()

private fun truncate(message: String): String =
    if (message.length <= MAX_MESSAGE_LENGTH) {
        message
    } else {
        message.take(MAX_MESSAGE_LENGTH - 1).trimEnd() + "…"
    }
