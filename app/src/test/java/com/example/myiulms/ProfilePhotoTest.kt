package com.example.myiulms

import com.example.myiulms.data.CacheEnvelope
import com.example.myiulms.data.CachedProfilePhoto
import com.example.myiulms.data.PROFILE_PHOTO_SCHEMA_VERSION
import com.example.myiulms.data.ProfilePicture
import com.example.myiulms.data.decodeEnvelope
import com.example.myiulms.data.encodeEnvelope
import com.example.myiulms.data.ownerHashOf
import com.example.myiulms.data.parseProfilePicture
import com.example.myiulms.data.photoBytes
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

class ProfilePhotoTest {

    private fun profilePage(pictureMarkup: String) = """
        <html><body>
          <div class="userprofile">
            <div id="profile-picture">$pictureMarkup</div>
          </div>
        </body></html>
    """.trimIndent()

    // The portal's own Moodle shape (verified live): no profile block, the page
    // itself is marked on the body and the picture sits in .userinfobox.
    private fun legacyProfilePage(pictureMarkup: String, bodyId: String = "user-view") = """
        <html><head></head><body id="$bodyId" class="user course-1 dir-ltr lang-en_utf8">
          <div class="userinfobox"><table><tr><td>$pictureMarkup</td></tr></table></div>
        </body></html>
    """.trimIndent()

    // ---------------- Page classification ----------------

    @Test
    fun `pix php picture is an uploaded photo`() {
        val html = profilePage(
            """<img class="userpicture" src="https://iulms.edu.pk/user/pix.php/68669/f1.jpg" alt="">"""
        )
        assertEquals(ProfilePicture.Photo, parseProfilePicture(html))
    }

    @Test
    fun `pluginfile user icon is an uploaded photo`() {
        val html = profilePage(
            """<img class="userpicture" src="https://iulms.edu.pk/pluginfile.php/1/user/icon/f1/68669/1.jpg" alt="">"""
        )
        assertEquals(ProfilePicture.Photo, parseProfilePicture(html))
    }

    @Test
    fun `theme default image is a default avatar`() {
        val html = profilePage(
            """<img class="userpicture" src="https://iulms.edu.pk/theme/image.php/boost/core/1700000000/u/f1" alt="">"""
        )
        assertEquals(ProfilePicture.Default, parseProfilePicture(html))
    }

    @Test
    fun `pix u default image is a default avatar`() {
        val html = profilePage(
            """<img class="userpicture" src="https://iulms.edu.pk/pix/u/f1.png" alt="">"""
        )
        assertEquals(ProfilePicture.Default, parseProfilePicture(html))
    }

    @Test
    fun `initials instead of an image mean no uploaded photo`() {
        val html = profilePage("""<span class="userinitials" title="Student Name">SN</span>""")
        assertEquals(ProfilePicture.Default, parseProfilePicture(html))
    }

    @Test
    fun `profile block without a picture means no uploaded photo`() {
        assertEquals(ProfilePicture.Default, parseProfilePicture(profilePage("")))
    }

    @Test
    fun `login and home pages without a profile block are unknown`() {
        val login = """
            <html><body><form><input name="username"></form>
              <img class="userpicture" src="https://iulms.edu.pk/user/pix.php/1/f1.jpg">
            </body></html>
        """.trimIndent()
        assertEquals(ProfilePicture.Unknown, parseProfilePicture(login))

        // A navbar avatar on a page that is not the profile is no proof either
        // way: treating it as the profile would let a redirect wipe the cache.
        val home = """
            <html><body><nav>
              <img class="userpicture" src="https://iulms.edu.pk/user/pix.php/68669/f1.jpg">
            </nav><h1>Home</h1></body></html>
        """.trimIndent()
        assertEquals(ProfilePicture.Unknown, parseProfilePicture(home))
    }

    @Test
    fun `unrecognised picture source is unknown`() {
        val html = profilePage(
            """<img class="userpicture" src="https://example.com/cdn/avatar.png" alt="">"""
        )
        assertEquals(ProfilePicture.Unknown, parseProfilePicture(html))
    }

    // ---------------- The portal's own page shape ----------------

    @Test
    fun `legacy user-view page with pix php picture is an uploaded photo`() {
        val html = legacyProfilePage(
            """<img class="userpicture" src="https://iulms.edu.pk/user/pix.php/68669/f1.jpg" alt="">"""
        )
        assertEquals(ProfilePicture.Photo, parseProfilePicture(html))
    }

    @Test
    fun `legacy user-view page with theme default is a default avatar`() {
        val html = legacyProfilePage(
            """<img class="userpicture" src="https://iulms.edu.pk/theme/image.php/standard/1700000000/u/f2" alt="">"""
        )
        assertEquals(ProfilePicture.Default, parseProfilePicture(html))
    }

    @Test
    fun `legacy user-view page without an image means no uploaded photo`() {
        assertEquals(ProfilePicture.Default, parseProfilePicture(legacyProfilePage("")))
    }

    @Test
    fun `newer profile body id is enough to read the picture`() {
        val html = """
            <html><body id="page-user-profile" class="path-user">
              <img class="userpicture" src="https://iulms.edu.pk/user/pix.php/68669/f1.jpg" alt="">
            </body></html>
        """.trimIndent()
        assertEquals(ProfilePicture.Photo, parseProfilePicture(html))
    }

    @Test
    fun `a user list with several avatars is not a profile page`() {
        val html = """
            <html><body id="user-index" class="user course-1">
              <img class="userpicture" src="https://iulms.edu.pk/user/pix.php/1/f1.jpg">
              <img class="userpicture" src="https://iulms.edu.pk/user/pix.php/2/f1.jpg">
            </body></html>
        """.trimIndent()
        assertEquals(ProfilePicture.Unknown, parseProfilePicture(html))
    }

    // ---------------- Envelope round trip ----------------

    private val photo = CachedProfilePhoto("68669", Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3)))

    @Test
    fun `profile cache envelope round trips`() {
        val envelope = CacheEnvelope(PROFILE_PHOTO_SCHEMA_VERSION, ownerHashOf("68669"), 42L, photo)
        val bytes = encodeEnvelope(CachedProfilePhoto.serializer(), envelope)

        assertEquals(
            envelope,
            decodeEnvelope(CachedProfilePhoto.serializer(), bytes, PROFILE_PHOTO_SCHEMA_VERSION)
        )
    }

    @Test
    fun `profile cache reads as a miss under another schema version`() {
        val envelope = CacheEnvelope(PROFILE_PHOTO_SCHEMA_VERSION, ownerHashOf("68669"), 42L, photo)
        val bytes = encodeEnvelope(CachedProfilePhoto.serializer(), envelope)

        assertNull(
            decodeEnvelope(CachedProfilePhoto.serializer(), bytes, PROFILE_PHOTO_SCHEMA_VERSION + 1)
        )
    }

    @Test
    fun `garbage profile cache reads as a miss`() {
        assertNull(
            decodeEnvelope(
                CachedProfilePhoto.serializer(),
                "not json".toByteArray(),
                PROFILE_PHOTO_SCHEMA_VERSION
            )
        )
    }

    @Test
    fun `profile envelope owner scopes it to one account`() {
        val envelope = CacheEnvelope(PROFILE_PHOTO_SCHEMA_VERSION, ownerHashOf("68669"), 42L, photo)
        val decoded = decodeEnvelope(
            CachedProfilePhoto.serializer(),
            encodeEnvelope(CachedProfilePhoto.serializer(), envelope),
            PROFILE_PHOTO_SCHEMA_VERSION
        )

        assertEquals(ownerHashOf("68669"), decoded?.ownerHash)
        assertNotEquals(ownerHashOf("68670"), decoded?.ownerHash)
    }

    // ---------------- Negative cache + bytes ----------------

    @Test
    fun `confirmed default avatar survives the round trip`() {
        val noPhoto = CachedProfilePhoto("68669", null)
        val envelope = CacheEnvelope(PROFILE_PHOTO_SCHEMA_VERSION, ownerHashOf("68669"), 42L, noPhoto)
        val decoded = decodeEnvelope(
            CachedProfilePhoto.serializer(),
            encodeEnvelope(CachedProfilePhoto.serializer(), envelope),
            PROFILE_PHOTO_SCHEMA_VERSION
        )

        assertEquals(noPhoto, decoded?.payload)
        assertNull(decoded?.payload?.photoBytes())
    }

    @Test
    fun `photo bytes round trip through base64`() {
        val raw = byteArrayOf(0, 1, 2, -1, -2, 127)
        val cached = CachedProfilePhoto("68669", Base64.getEncoder().encodeToString(raw))

        assertArrayEquals(raw, cached.photoBytes())
    }

    @Test
    fun `unreadable photo base64 reads as no bytes`() {
        assertNull(CachedProfilePhoto("68669", "not base64!").photoBytes())
        assertNull(CachedProfilePhoto("68669", null).photoBytes())
    }

    // ---------------- Repeat taps after a confirmed outcome ----------------

    @Test
    fun `confirmed no photo survives a repeat tap with an empty cache`() {
        assertEquals(
            PhotoUnavailableReason.NoPhoto,
            repeatPhotoUnavailableReason(PhotoUnavailableReason.NoPhoto, cached = null)
        )
    }

    @Test
    fun `repeat tap without a concluded fetch still reads an empty cache as offline`() {
        assertEquals(
            PhotoUnavailableReason.Offline,
            repeatPhotoUnavailableReason(lastConfirmed = null, cached = null)
        )
    }

    @Test
    fun `negative cache entry alone reports no photo`() {
        val cached = CacheEnvelope(
            PROFILE_PHOTO_SCHEMA_VERSION,
            ownerHashOf("FA22-BCS-001"),
            1L,
            CachedProfilePhoto(moodleUserId = "68669", photoBase64 = null)
        )

        assertEquals(
            PhotoUnavailableReason.NoPhoto,
            repeatPhotoUnavailableReason(lastConfirmed = null, cached = cached.payload)
        )
    }
}
