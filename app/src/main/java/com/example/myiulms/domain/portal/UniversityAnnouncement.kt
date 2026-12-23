package com.example.myiulms.domain.portal

import org.jsoup.Jsoup
import java.security.MessageDigest
import java.util.Locale

internal sealed interface AnnouncementPage {
    data class Present(val text: String) : AnnouncementPage
    data object Absent : AnnouncementPage
    data object Unrecognized : AnnouncementPage
    data object Restricted : AnnouncementPage
}

/** Only the observed SIC container is recognized; failures must not clear state. */
internal fun parseAnnouncementPage(html: String): AnnouncementPage {
    val doc = Jsoup.parse(html)
    val withoutBanners = doc.clone()
    withoutBanners.select("div.alert-student").remove()
    if (detectPortalNotice(withoutBanners.outerHtml()) != null) return AnnouncementPage.Restricted
    val body = doc.selectFirst("body#sic-sic") ?: return AnnouncementPage.Unrecognized
    val content = body.selectFirst("#content-i3") ?: return AnnouncementPage.Unrecognized
    val banners = content.select("div.alert-student")
    if (doc.select(".alert-student").size != banners.size) return AnnouncementPage.Unrecognized
    if (banners.size > 1) return AnnouncementPage.Unrecognized
    val scheduleLink = body.select("a[href]").any {
        it.attr("href").substringBefore('?').endsWith("/Schedule.php", ignoreCase = true) ||
            it.attr("href").substringBefore('?').equals("Schedule.php", ignoreCase = true)
    }
    if (!scheduleLink) return AnnouncementPage.Unrecognized
    val banner = banners.firstOrNull() ?: return AnnouncementPage.Absent
    val hidden = banner.parents().plus(banner).any {
        it.hasAttr("hidden") || it.attr("aria-hidden").equals("true", true) ||
            it.classNames().any { name -> name.equals("hidden", true) || name.equals("d-none", true) } ||
            Regex("(?i)(display\\s*:\\s*none|visibility\\s*:\\s*hidden)").containsMatchIn(it.attr("style"))
    }
    if (hidden || banner.children().any { it.tagName() != "br" }) return AnnouncementPage.Unrecognized
    val text = banner.text().replace(Regex("\\s+"), " ").trim()
    if (text.isBlank()) return AnnouncementPage.Absent
    // The portal says registration "will be held" in a normal announcement.
    // Only explicit restriction words in this container qualify as a blocker.
    val explicitRestriction = Regex("(?i)\\b(blocked|suspended|disabled|deactivated|restricted|on\\s+hold|locked|barred|banned|access\\s+denied)\\b|\\b(account|iulms|profile|access)\\b[^.!?]{0,100}\\bheld\\b")
    if (explicitRestriction.containsMatchIn(text) && detectPortalNotice(banner.outerHtml()) != null)
        return AnnouncementPage.Restricted
    return AnnouncementPage.Present(text)
}

internal fun announcementOwnerKey(username: String): String = digest(username.trim().uppercase(Locale.ROOT))
internal fun announcementMarker(username: String, text: String): String =
    digest(username.trim().uppercase(Locale.ROOT) + "\u0000" + text)

private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

internal data class AnnouncementState(val text: String? = null, val showPopup: Boolean = false)

internal fun applyAnnouncementPage(
    current: AnnouncementState,
    page: AnnouncementPage,
    username: String,
    seenMarker: String?
): AnnouncementState = when (page) {
    is AnnouncementPage.Present -> {
        val unchanged = current.text == page.text
        AnnouncementState(page.text, if (unchanged) current.showPopup else announcementMarker(username, page.text) != seenMarker)
    }
    AnnouncementPage.Absent -> AnnouncementState()
    AnnouncementPage.Restricted -> AnnouncementState()
    AnnouncementPage.Unrecognized -> current
}
