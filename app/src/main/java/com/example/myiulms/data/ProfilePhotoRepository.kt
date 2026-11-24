package com.example.myiulms.data

import android.content.Context
import com.example.myiulms.IulmsClient
import com.example.myiulms.IulmsSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import java.io.IOException
import java.util.Base64

/*
 * Profile picture cache for the top-bar flip. Same encrypted directory and
 * owner rules as the schedule caches: written only for a remembered account and
 * deleted on sign-out or an account switch.
 *
 * Moodle serves its default silhouette through the same image endpoint as an
 * uploaded photo, so the bytes alone cannot tell the two apart. The profile
 * page decides; only a positively identified uploaded photo is cached or shown.
 */

/** Its own version, so a profile-shape change never invalidates the schedules. */
const val PROFILE_PHOTO_SCHEMA_VERSION = 1

@Serializable
data class CachedProfilePhoto(
    val moodleUserId: String,
    /** Base64 image; null records a confirmed default avatar (negative cache). */
    val photoBase64: String?
)

fun CachedProfilePhoto.photoBytes(): ByteArray? = photoBase64?.let {
    runCatching { Base64.getDecoder().decode(it) }.getOrNull()
}

/** What the profile page says about the student's picture. */
enum class ProfilePicture {
    /** An uploaded picture, served through Moodle's user-picture endpoints. */
    Photo,

    /** Moodle's default avatar: nothing was uploaded. */
    Default,

    /** Not enough evidence (redirect, login page, unrecognised markup). */
    Unknown
}

private const val PROFILE_PHOTO = "profile_photo.bin"

// The portal's Moodle marks the profile page on the body (older themes use
// `user-view`; newer ones `page-user-profile`). Matching the id, never a class,
// keeps other user pages out.
private val PROFILE_PAGE_BODY_IDS = setOf(
    "user-view", "user-profile", "page-user-view", "page-user-profile"
)

/**
 * Reads the avatar of the user's own profile page. Moodle versions differ:
 * newer themes wrap the picture in a profile block (`#profile-picture`,
 * `.userprofile`, `.profilepicture`), while older ones only mark the page
 * itself and put the picture in `.userinfobox`. Once the page is positively
 * identified, the picture is classified by its source: an uploaded photo is
 * `img.userpicture` pointing at `user/pix.php` or the user-icon
 * `pluginfile.php` path, and a missing photo is a theme default image or
 * `span.userinitials`. Anything else is [ProfilePicture.Unknown]: a stray
 * navbar avatar is no proof either way, so a redirect can never wipe the
 * saved copy.
 */
fun parseProfilePicture(html: String): ProfilePicture {
    val doc = Jsoup.parse(html)
    val profilePage = doc.body()?.id() in PROFILE_PAGE_BODY_IDS ||
        doc.selectFirst("#profile-picture") != null ||
        doc.selectFirst(".userprofile") != null ||
        doc.selectFirst(".profilepicture") != null ||
        doc.selectFirst(".userinfobox") != null
    if (!profilePage) return ProfilePicture.Unknown

    val picture = doc.selectFirst("img.userpicture") ?: return ProfilePicture.Default
    val src = picture.attr("src")
    return when {
        src.contains("/user/pix.php/") -> ProfilePicture.Photo
        src.contains("/pluginfile.php/") && src.contains("/user/icon/") -> ProfilePicture.Photo
        src.contains("/theme/image.php/") -> ProfilePicture.Default
        src.contains("/pix/u/") -> ProfilePicture.Default
        else -> ProfilePicture.Unknown
    }
}

/** The portal answered, but no usable picture could be taken from the answer. */
class ProfilePhotoUnavailableException(message: String) : IOException(message)

/**
 * Bridge between the profile page and the encrypted cache. Same owner rules as
 * [ExamScheduleRepository]: writes only happen for an active owner (Remember me
 * on), and a fetch still in flight at sign-out can never re-create the file.
 */
class ProfilePhotoRepository(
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
     * saved photo is deleted; a copy belonging to another account is deleted
     * too. Blocking: call off the main thread.
     */
    fun setActiveOwner(username: String, persist: Boolean) = synchronized(ownerLock) {
        val owner = if (persist) ownerHashOf(username) else null
        activeOwnerHash = owner
        val cachedOwner = readEnvelope()?.ownerHash
        if (owner == null || (cachedOwner != null && cachedOwner != owner)) {
            cache.delete(PROFILE_PHOTO)
        }
    }

    /** Sign-out: stop all writes and delete the saved photo. */
    fun clear() = synchronized(ownerLock) {
        activeOwnerHash = null
        cache.delete(PROFILE_PHOTO)
    }

    /**
     * The saved picture for [username]: an envelope with image bytes, or with
     * `photoBase64 == null` when the portal confirmed there is no custom photo.
     * Another account's copy reads as a miss.
     */
    suspend fun cachedPhotoFor(username: String): CacheEnvelope<CachedProfilePhoto>? =
        withContext(Dispatchers.IO) {
            synchronized(ownerLock) {
                readEnvelope()?.takeIf { it.ownerHash == ownerHashOf(username) }
            }
        }

    /**
     * Fetches the profile page and, only when it positively shows an uploaded
     * picture, the image itself. Returns those bytes; null means a confirmed
     * default avatar (the saved copy is deleted). An unrecognised page or a
     * failure throws and leaves the saved copy untouched.
     */
    suspend fun refreshPhoto(username: String, moodleUserId: String): ByteArray? =
        withContext(Dispatchers.IO) {
            // Write/delete only for the signed-in remembered account. A stale
            // call from a previous session resolves to null and cannot touch the
            // next account's file.
            val owner = activeOwnerHash?.takeIf { it == ownerHashOf(username) }
            val html = client.getHtml("/user/view.php?id=$moodleUserId&course=1")
            when (parseProfilePicture(html)) {
                ProfilePicture.Photo -> {
                    val bytes = client.getProfilePhoto(moodleUserId)
                        ?: throw ProfilePhotoUnavailableException("Profile photo was not an image")
                    if (owner != null) {
                        val envelope = CacheEnvelope(
                            PROFILE_PHOTO_SCHEMA_VERSION,
                            owner,
                            System.currentTimeMillis(),
                            CachedProfilePhoto(
                                moodleUserId = moodleUserId,
                                photoBase64 = Base64.getEncoder().encodeToString(bytes)
                            )
                        )
                        val payload = encodeEnvelope(CachedProfilePhoto.serializer(), envelope)
                        // A sign-out or account switch during the fetch wins over this write.
                        synchronized(ownerLock) {
                            if (activeOwnerHash == owner) cache.write(PROFILE_PHOTO, payload)
                        }
                    }
                    bytes
                }

                ProfilePicture.Default -> {
                    synchronized(ownerLock) {
                        if (activeOwnerHash == owner) cache.delete(PROFILE_PHOTO)
                    }
                    null
                }

                ProfilePicture.Unknown -> throw ProfilePhotoUnavailableException("Unexpected profile page")
            }
        }

    private fun readEnvelope(): CacheEnvelope<CachedProfilePhoto>? =
        cache.read(PROFILE_PHOTO)
            ?.let { decodeEnvelope(CachedProfilePhoto.serializer(), it, PROFILE_PHOTO_SCHEMA_VERSION) }
}
