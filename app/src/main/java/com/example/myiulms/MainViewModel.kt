package com.example.myiulms

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.myiulms.data.CachedProfilePhoto
import com.example.myiulms.data.ExamScheduleRepository
import com.example.myiulms.data.ExamScheduleUpdate
import com.example.myiulms.data.PortalRepository
import com.example.myiulms.data.ProfilePhotoRepository
import com.example.myiulms.data.ProfilePhotoUnavailableException
import com.example.myiulms.data.WeeklyScheduleRepository
import com.example.myiulms.data.photoBytes
import com.example.myiulms.data.toModel
import com.example.myiulms.domain.portal.PortalNotice
import com.example.myiulms.domain.portal.PortalNoticeException
import com.example.myiulms.domain.portal.detectPortalNotice
import com.example.myiulms.domain.portal.AnnouncementPage
import com.example.myiulms.domain.portal.AnnouncementState
import com.example.myiulms.domain.portal.announcementMarker
import com.example.myiulms.domain.portal.announcementOwnerKey
import com.example.myiulms.domain.portal.applyAnnouncementPage
import com.example.myiulms.domain.portal.parseAnnouncementPage
import com.example.myiulms.domain.result.MidtermParseOutcome
import com.example.myiulms.domain.result.MidtermResult
import com.example.myiulms.domain.result.parseMidtermResult
import com.example.myiulms.ui.widget.NextClassWidgetSession
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

// Photo comes from the encrypted cache when one exists (Remember me on) and
// otherwise lives in memory only for the session.
sealed interface PhotoState {
    data object Idle : PhotoState
    data object Loading : PhotoState
    data class Loaded(val photo: ImageBitmap) : PhotoState
    data class Unavailable(val reason: PhotoUnavailableReason) : PhotoState
}

/** Why the top-bar flip has nothing to show, so the tap can explain itself. */
enum class PhotoUnavailableReason {
    /** The portal says this account has no uploaded picture. */
    NoPhoto,

    /** Nothing saved yet and the portal could not be reached. */
    Offline,

    /** The profile page was reached but could not be used. */
    Failed
}

class MainViewModel(
    app: Application,
    private val client: IulmsClient,
    private val store: SecureStore,
    private val portal: PortalRepository,
    private val weeklyRepo: WeeklyScheduleRepository,
    private val examRepo: ExamScheduleRepository,
    private val photoRepo: ProfilePhotoRepository
) : AndroidViewModel(app) {

    companion object {
        /** Builds the ViewModel from the app's shared dependencies (AppContainer). */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as MyIulmsApp
                MainViewModel(
                    app,
                    app.container.client,
                    app.container.secureStore,
                    app.container.portal,
                    app.container.weeklyScheduleRepo,
                    app.container.examScheduleRepo,
                    app.container.profilePhotoRepo
                )
            }
        }
    }

    /**
     * Everything that fetches or shows one student's data runs in this scope:
     * tab loads, vouchers, the name refresh and the photo. Ending the session
     * cancels it, so a response still in flight for the previous student
     * resumes into a CancellationException and never reaches the UI state.
     * A child of viewModelScope: Main dispatcher, and cleared with the ViewModel.
     */
    private var sessionJob = SupervisorJob(viewModelScope.coroutineContext[Job])
    private val sessionScope: CoroutineScope
        get() = CoroutineScope(viewModelScope.coroutineContext + sessionJob)
    private var updateCheckJob: Job? = null
    private val sharedPreferences: SharedPreferences
        get() = getApplication<Application>().getSharedPreferences("myilms_update_check", Context.MODE_PRIVATE)

    private var updateCheckManual = false
    private var updateRetryJob: Job? = null

    /**
     * Sheet kitni baar KHUD khul sakti hai. Network jo har retry par phir
     * challenge de (campus proxy ka badalta egress IP), us par sheet ka
     * infinite open/close loop na bane. Counter har resume par badhta hai;
     * student ka manual sign-in/refresh, cancel ya koi successful load
     * reset karta hai.
     */
    private val MAX_AUTOMATIC_VERIFICATION_CYCLES = 2
    private var automaticVerificationCycles = 0

    /**
     * Bumped by every successful sign-in. A load captures it before its first
     * request: if another load already re-signed in by the time this one comes
     * back logged-out, it retries that fresh session instead of logging in again.
     */
    private var sessionEpoch = 0
    internal var announcement by mutableStateOf(AnnouncementState())
        private set
    private var announcementJob: Job? = null
    private val announcementPreferences: SharedPreferences
        get() = getApplication<Application>().getSharedPreferences("iulms_announcement_seen", Context.MODE_PRIVATE)

    internal fun refreshAnnouncement() {
        val user = loggedInUser ?: return
        if (!loggedIn || announcementJob?.isActive == true) return
        val epoch = sessionEpoch
        announcementJob = sessionScope.launch {
            val page = try {
                withContext(Dispatchers.IO) { parseAnnouncementPage(client.getHtml("/sic/sic.php")) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@launch
            }
            if (!loggedIn || loggedInUser != user || sessionEpoch != epoch) return@launch
            val key = announcementOwnerKey(user)
            val seen = announcementPreferences.getString(key, null)
            announcement = applyAnnouncementPage(announcement, page, user, seen)
            if (page == AnnouncementPage.Absent) announcementPreferences.edit().remove(key).apply()
        }
    }

    internal fun dismissAnnouncement() {
        val user = loggedInUser ?: return
        val text = announcement.text ?: return
        announcementPreferences.edit().putString(announcementOwnerKey(user), announcementMarker(user, text)).apply()
        announcement = announcement.copy(showPopup = false)
    }

    internal fun openAnnouncement() {
        if (announcement.text != null) announcement = announcement.copy(showPopup = true)
    }
    /** Serialises silent re-sign-ins so parallel loads share one login. */
    private val sessionRecoveryLock = Mutex()

    // Har sign-in/sign-out (logout, session expiry, naya account) yahin se
    // guzarta hai, isliye widget ko yahin batate hain.
    private var loggedInState by mutableStateOf(false)
    var loggedIn: Boolean
        get() = loggedInState
        private set(value) {
            loggedInState = value
            // Either outcome ends a cached session: signed in for real, or out.
            offlineSession = false
            // Signed out or expired: stop the old session's work and drop its
            // data, so whoever signs in next starts clean.
            if (!value) clearSessionState()
            NextClassWidgetSession.onAuthChanged(getApplication(), value)
        }

    // Cached session: remembered credentials plus a saved schedule for the same
    // account, shown before (or without) a successful network sign-in. Only the
    // Schedule tab has data; every portal call waits for loggedIn.
    var offlineSession by mutableStateOf(false)
        private set
    val showHome: Boolean get() = loggedIn || offlineSession
    /** Cached session currently trying to reach the portal. */
    val signingInFromCache: Boolean get() = offlineSession && loading
    // App-level faculty-evaluation gate flag. Sirf detection layer set karta hai;
    // clear sirf logout ya onEvaluationReturned() karta hai. Session expire nahi
    // hua hota is waqt — loggedIn alag rehta hai.
    var evaluationRequired by mutableStateOf(false)
        private set
    /**
     * Latest notice/block page returned by the portal, kept in memory only for
     * this session and cleared on sign-out or when a later response succeeds.
     */
    var portalNotice by mutableStateOf<PortalNotice?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var errorMsg by mutableStateOf<String?>(null)
        private set
    /**
     * Cloudflare "browser verification" chal rahi hai — yeh sign-in failure
     * NAHI hai. Sirf sign-in ke dauran (loading) transparent status dikhata hai,
     * taake student ko "check your registration number and password" na mile.
     */
    var portalVerifying by mutableStateOf(false)
        private set
    /**
     * Interactive verification sheet (LoginScreen ka WebView ModalBottomSheet).
     * Silent off-screen solve na ho sake to student portal par khud check
     * karta hai; naya cf_clearance aate hi sheet khud band hoti hai.
     */
    var portalVerificationSheet by mutableStateOf(false)
        private set
    /** Sheet ke baad dobara chalane wala sign-in (main thread hi use karta hai). */
    private var pendingVerification: PendingVerification? = null
    // Mid-session challenge: kaun se tabs clearance reject hone se ruke. Sheet
    // complete hone par sirf clearance import karke yehi tabs dobara load hote
    // hain — remember-me off par bhi, jab relogin ke liye creds saved nahi hain.
    private val challengedScreens = mutableSetOf<Int>()
    var lastUpdatedAt by mutableStateOf<Long?>(null)
        private set
    internal var updateCheckState by mutableStateOf<UpdateCheckState?>(null)
        private set
    var screenLoadStates by mutableStateOf<Map<Int, ScreenLoadState>>(emptyMap())
        private set

    var examResult by mutableStateOf<ExamResult?>(null)
        private set
    // Midterm marks stay in memory only: never cached to disk, and cleared on
    // sign-out/session reset and on evaluation return.
    var midtermResult by mutableStateOf<MidtermResult?>(null)
        private set
    var examSchedule by mutableStateOf<ExamSchedule?>(null)
        private set
    var examTemporarilyUnavailable by mutableStateOf(false)
        private set
    var examLastCheckedAt by mutableStateOf<Long?>(null)
        private set
    /** When [examSchedule] was fetched; with [examScheduleFromCache], drives its "last updated" note. */
    var examScheduleUpdatedAt by mutableStateOf<Long?>(null)
        private set
    var examScheduleFromCache by mutableStateOf(false)
        private set
    /**
     * True once the Schedule tab has reached the portal in this session. A
     * remembered session restores both timetable caches before sign-in, so the
     * tab must still refresh online instead of treating them as already loaded.
     */
    var schedulesSynced by mutableStateOf(false)
        private set
    var weeklySchedule by mutableStateOf<WeeklySchedule?>(null)
        private set
    /** When [weeklySchedule] was fetched; with [weeklyScheduleFromCache], drives the "last updated" note. */
    var weeklyScheduleUpdatedAt by mutableStateOf<Long?>(null)
        private set
    var weeklyScheduleFromCache by mutableStateOf(false)
        private set
    var attendance by mutableStateOf<AttendanceSummary?>(null)
        private set
    var vouchers by mutableStateOf<List<Voucher>?>(null)
        private set
    var downloadingVoucherNumber by mutableStateOf<String?>(null)
        private set
    var voucherActionError by mutableStateOf<String?>(null)
        private set

    fun checkForUpdates() = runUpdateCheck(manual = true)

    private fun runUpdateCheck(manual: Boolean) {
        val now = System.currentTimeMillis()
        if (updateCheckJob?.isActive == true) {
            if (manual) {
                updateCheckManual = true
                updateCheckState = UpdateCheckState.Checking
            }
            return
        }
        val rateLimitUntil = sharedPreferences.getLong("rate_limit_until", 0L)
        if (rateLimitUntil > now && rateLimitUntil - now <= 7L * 24 * 60 * 60 * 1000) {
            if (manual) updateCheckState = UpdateCheckState.Failed("GitHub's update-check limit was reached. Please try again later.")
            return
        }
        updateCheckManual = manual
        if (manual) updateCheckState = UpdateCheckState.Checking
        updateCheckJob = viewModelScope.launch {
            try {
                val latest = withContext(Dispatchers.IO) { fetchLatestAppRelease() }
                val currentVersion = installedVersionName()
                isVersionNewer(latest.version, currentVersion) // Validate both versions before recording success.
                val checkedAt = System.currentTimeMillis()
                sharedPreferences.edit().putLong("last_success_ms", checkedAt)
                    .putLong("retry_at_ms", 0L).putLong("rate_limit_until", 0L)
                    .putInt("failure_count", 0).apply()
                updateRetryJob?.cancel()
                updateRetryJob = viewModelScope.launch {
                    kotlinx.coroutines.delay(UPDATE_SUCCESS_INTERVAL)
                    if (loggedIn) checkAutomaticUpdate()
                }
                val postponed = isUpdatePostponed(latest.version, sharedPreferences.getString("postponed_version", null),
                    sharedPreferences.getLong("postponed_at_ms", 0L), checkedAt)
                updateResultState(updateCheckManual, currentVersion, latest, postponed)?.let { updateCheckState = it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val failedAt = System.currentTimeMillis()
                val failures = (sharedPreferences.getInt("failure_count", 0) + 1).coerceAtMost(32)
                val rateUntil = (error as? UpdateHttpException)?.retryAtMillis
                // Spread retries across devices sharing a campus IP.
                val retryAt = updateRetryAt(failedAt, failures, rateUntil) + kotlin.random.Random.nextLong(0, 90_001)
                sharedPreferences.edit().putInt("failure_count", failures).putLong("retry_at_ms", retryAt)
                    .putLong("rate_limit_until", rateUntil ?: 0L).apply()
                if (updateCheckManual) updateCheckState = UpdateCheckState.Failed(error.toUpdateCheckErrorMessage())
                updateRetryJob?.cancel()
                updateRetryJob = viewModelScope.launch {
                    kotlinx.coroutines.delay((retryAt - System.currentTimeMillis()).coerceAtLeast(1L))
                    if (loggedIn) checkAutomaticUpdate()
                }
            }
        }
    }

    fun dismissUpdateCheck() {
        updateCheckJob?.cancel()
        updateCheckJob = null
        updateCheckState = null
    }

    fun postponeUpdateCheck() {
        (updateCheckState as? UpdateCheckState.Available)?.let {
            sharedPreferences.edit().putString("postponed_version", it.latest.version)
                .putLong("postponed_at_ms", System.currentTimeMillis()).apply()
        }
        dismissUpdateCheck()
    }

    fun checkAutomaticUpdate() {
        // The old timestamp represented attempts, including failures. Retain
        // only a short anti-burst window, never a six-hour success cooldown.
        if (sharedPreferences.contains("last_automatic_check_ms")) {
            val legacyRetry = legacyUpdateRetryAt(sharedPreferences.getLong("last_automatic_check_ms", 0L), System.currentTimeMillis())
            sharedPreferences.edit().remove("last_automatic_check_ms").also { edit ->
                if (legacyRetry != null && !sharedPreferences.contains("retry_at_ms")) edit.putLong("retry_at_ms", legacyRetry)
            }.apply()
        }
        val now = System.currentTimeMillis()
        val lastSuccess = sharedPreferences.getLong("last_success_ms", 0L)
        val retryAt = sharedPreferences.getLong("retry_at_ms", 0L)
        if (!updateCheckDue(now, lastSuccess, retryAt)) {
            val dueAt = if (retryAt > now && retryAt - now <= 8L * 24 * 60 * 60 * 1000) retryAt
                else lastSuccess + UPDATE_SUCCESS_INTERVAL
            updateRetryJob?.cancel()
            updateRetryJob = viewModelScope.launch {
                kotlinx.coroutines.delay((dueAt - System.currentTimeMillis()).coerceAtLeast(1L))
                if (loggedIn) checkAutomaticUpdate()
            }
            return
        }
        runUpdateCheck(manual = false)
    }

    private fun installedVersionName(): String {
        @Suppress("DEPRECATION")
        return getApplication<Application>().packageManager
            .getPackageInfo(getApplication<Application>().packageName, 0)
            .versionName
            .orEmpty()
    }
    var transcript by mutableStateOf<Transcript?>(null)
        private set

    var studentName by mutableStateOf<String?>(null)
        private set
    private val _studentIdentity = MutableStateFlow<StudentIdentity?>(null)
    val studentIdentity: StateFlow<StudentIdentity?> = _studentIdentity.asStateFlow()
    private val _photoState = MutableStateFlow<PhotoState>(PhotoState.Idle)
    val photoState: StateFlow<PhotoState> = _photoState.asStateFlow()
    private var photoJob: Job? = null
    /** Disk is read at most once per session; a cached photo then opens instantly. */
    private var photoCacheChecked = false
    /** At most one automatic fetch per session; a failed one may be retried by a tap. */
    private var photoRefreshStarted = false
    /**
     * Why the last completed fetch had no photo. A default avatar writes no cache
     * entry, so a repeat tap must repeat this instead of re-deriving "Offline"
     * from an empty cache.
     */
    private var lastUnavailableReason: PhotoUnavailableReason? = null

    // savedUser "Remember me" off par null hota hai; Reg ID ko yeh chahiye.
    private var loggedInUser: String? = null

    var savedUser: String? = null
        private set
    var savedPassword: String? = null
        private set

    /**
     * True while the encrypted login is kept for the next launch ("Remember me").
     * Only then is the timetable cached on disk, which the class alarms and the
     * WorkManager fallback read; the reminder tips explain this when it is off.
     */
    val rememberMe: Boolean get() = savedUser != null
    private var lastVoucherAction: Voucher? = null

    /**
     * True until the remembered login (and, with it, the saved schedule) has been
     * read. The UI shows a plain background meanwhile, so neither the login
     * screen nor the home screen flashes up before the right one is known.
     */
    var restoringSession by mutableStateOf(true)
        private set

    init {
        // Cloudflare challenge (background thread) → transparent "verification"
        // status, kabhi credentials error nahi. Sirf tab jab sign-in chal raha ho.
        client.onChallengeDetected = {
            viewModelScope.launch {
                if (loading) portalVerifying = true
            }
        }
        // The encrypted store (EncryptedSharedPreferences + Android Keystore) is
        // opened here for the first time, which blocked the main thread for
        // ~85 ms of the first frame. It now runs on IO; the first frame draws at
        // once and the session is restored a moment later.
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { runCatching { store.load() }.getOrNull() }
            if (saved != null) {
                savedUser = saved.first
                savedPassword = saved.second
                // Instant launch: read the saved schedule before revealing any
                // screen, so a cached session opens straight onto it.
                restoreSavedSchedule(saved.first)
                launchTask(
                    recovery = RetryLogin(saved.first, saved.second, remember = true)
                ) { doLogin(saved.first, saved.second, true) }
            } else {
                // Remember me off (ya koi saved login nahi): process death ke baad
                // widget ko signed-in nahi dikhna chahiye. Cache usi sign-in par
                // wipe ho chuki thi, isliye yahan koi data expose nahi hota.
                NextClassWidgetSession.onAuthChanged(getApplication(), false)
            }
            restoringSession = false
        }
    }

    private suspend fun restoreSavedSchedule(username: String) {
        val weekly = runCatching { weeklyRepo.cachedWeeklyScheduleFor(username) }.getOrNull()
        val exams = runCatching { examRepo.cachedExamScheduleFor(username) }.getOrNull()
        if (weekly == null && exams == null) return
        if (loggedIn) {
            // Sign-in already won; the Schedule tab's own load shows the cache.
            return
        }
        if (examSchedule == null && exams != null) {
            examSchedule = exams.payload.toModel()
            examScheduleUpdatedAt = exams.fetchedAt
            examScheduleFromCache = true
            NextClassWidgetSession.setExamSnapshot(ExamScheduleSnapshot(examSchedule!!.entries, exams.fetchedAt,
                NextClassWidgetSession.examCacheReliable(getApplication()), NextClassWidgetSession.examPortalUnavailable(getApplication())))
        }
        if (weeklySchedule == null && weekly != null) {
            weeklySchedule = weekly.payload
            weeklyScheduleUpdatedAt = weekly.fetchedAt
            weeklyScheduleFromCache = true
        }
        offlineSession = true
    }

    /** Pull-to-refresh in a cached session: retry the sign-in, which then loads the tab. */
    private fun retryCachedSignIn() {
        val user = savedUser ?: return
        val pass = savedPassword ?: return
        if (!offlineSession || loading) return
        launchTask(recovery = RetryLogin(user, pass, remember = true)) { doLogin(user, pass, true) }
    }

    /**
     * Runs [block] (a sign-in) and, if the portal answers a page logged-out,
     * retries once with [recovery] before the student is signed out. The block
     * itself is the sign-in, so a successful retry replaces the failed attempt.
     */
    private fun launchTask(
        recovery: RetryLogin? = null,
        onSuccess: (() -> Unit)? = null,
        block: suspend () -> Unit
    ) {
        viewModelScope.launch {
            loading = true
            errorMsg = null
            try {
                val observedEpoch = sessionEpoch
                try {
                    block()
                } catch (e: NotLoggedInException) {
                    val retry = recovery ?: throw e
                    when (signInAgain(retry, observedEpoch)) {
                        // Signed in (here or by a parallel load): nothing left to do.
                        SignInOutcome.SignedIn -> Unit
                        // The sheet/message is already up; signing out would
                        // cancel the pending verification with it.
                        SignInOutcome.VerificationPending -> return@launch
                        SignInOutcome.Rejected -> throw e
                    }
                }
                onSuccess?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: EvaluationRequiredException) {
                // Defensive net: doLogin gate khud handle karta hai (remember-me
                // save ke saath). Yahan bas flag ensure hota hai; loggedIn jo
                // hai wahi rehta hai — gate session-expiry nahi hai.
                evaluationRequired = true
            } catch (e: NotLoggedInException) {
                errorMsg = "Session expired. Please sign in again."
                loggedIn = false
            } catch (e: CloudflareChallengeException) {
                // Portal verification pending — credentials failure NAHI.
                // Saved credentials hon to sheet khulegi, warna transparent status.
                // (Budget khatam ho to [handlePortalChallenge] khud message deta hai.)
                handlePortalChallenge()
            } catch (e: Exception) {
                errorMsg = e.toSignInErrorMessage()
            } finally {
                loading = false
                portalVerifying = false
            }
        }
    }

    private fun launchScreenTask(
        screen: Int,
        showRefreshFeedback: Boolean = false,
        block: suspend () -> Unit
    ) {
        if (screenLoadStates[screen]?.loading == true) return

        sessionScope.launch {
            updateScreenState(screen) { screenStateLoading(it) }
            try {
                // A logged-out answer gets one silent re-sign-in and a retry
                // before it may turn into a sign-in screen.
                if (!loadWithSessionRecovery(block)) {
                    // Verification is pending; the screen reloads after the check.
                    handleScreenChallenge(screen)
                    return@launch
                }
                val now = System.currentTimeMillis()
                updateScreenState(screen) { screenStateSuccess() }
                portalNotice = null
                automaticVerificationCycles = 0
                if (showRefreshFeedback) lastUpdatedAt = now
            } catch (e: CancellationException) {
                // Session ended mid-load: no error card, no state write.
                throw e
            } catch (e: EvaluationRequiredException) {
                // Gate = actionable state, error NAHI: errorMsg (global banner) par
                // nahi chadhta, taake UI "Connection problem" na dikhaye.
                // Screen state ke through hi "Faculty evaluations required" card aata hai.
                evaluationRequired = true
                updateScreenState(screen) { screenStateGate() }
            } catch (e: PortalNoticeException) {
                // The portal answered with a block/hold notice instead of the
                // expected page. Show its own message, never an empty state or
                // raw parser text; leave existing cached data on screen.
                portalNotice = e.notice
                updateScreenState(screen) { screenStateNotice(e.notice) }
            } catch (e: NotLoggedInException) {
                val message = "Session expired. Please sign in again."
                errorMsg = message
                loggedIn = false
                updateScreenState(screen) { screenStateError(message) }
            } catch (e: CloudflareChallengeException) {
                handleScreenChallenge(screen)
            } catch (_: UnrecognizedMidtermPageException) {
                // A redirected/challenge/gate page must never read as "no
                // midterm marks published yet"; keep it a retryable error.
                updateScreenState(screen) {
                    screenStateError("Couldn't read midterm results. The portal page was not recognized. Pull down to try again.")
                }
            } catch (_: Exception) {
                val name = when (screen) {
                    0 -> "weekly schedule"
                    EXAM_SCHEDULE_SCREEN -> "exam schedule"
                    1 -> "attendance"
                    2 -> "result"
                    3 -> "transcript"
                    4 -> "vouchers"
                    else -> "midterm results"
                }
                updateScreenState(screen) {
                    screenStateError("Couldn't load $name. Check your connection and try again.")
                }
            }
        }
    }

    /**
     * Mid-session Cloudflare challenge: hand the screen to the verification
     * sheet, which reloads it once clearance arrives. Never a sign-in error —
     * with Remember me off the Moodle session is still valid; only a fresh
     * clearance is missing (the client relogs in once it can).
     */
    private fun handleScreenChallenge(screen: Int) {
        portalVerifying = false
        if (!mayAutoVerify()) {
            // Sheet khud khulti/badhti nahi rahegi — ek saaf message.
            updateScreenState(screen) { screenStateError(verificationBlockedMessage()) }
            return
        }
        challengedScreens += screen
        val user = savedUser
        val pass = savedPassword
        pendingVerification = if (user != null && pass != null) {
            PendingVerification(user, pass, remember = true)
        } else {
            null
        }
        portalVerificationSheet = true
        updateScreenState(screen) {
            screenStateError("Portal requires browser verification. It will reload after the check.")
        }
    }

    private fun updateScreenState(screen: Int, update: (ScreenLoadState) -> ScreenLoadState) {
        val current = screenLoadStates[screen] ?: ScreenLoadState()
        screenLoadStates = screenLoadStates + (screen to update(current))
    }

    private suspend fun doLogin(user: String, pass: String, remember: Boolean): SignInOutcome {
        // Main thread: WebView ka asli UA pehle se resolve (cf_clearance usi par
        // bound hoti hai) aur pichhla verification-status reset.
        PortalUserAgent.ensureResolved(getApplication())
        portalVerifying = false
        var gatedDuringHomeFetch = false
        var homeNotice: PortalNotice? = null
        val loginResult = try {
            withContext(Dispatchers.IO) {
                val ok = client.login(user, pass)

                if (!ok) {
                    Pair(false, null)
                } else {
                    try {
                        val homeHtml = client.getHtml("/")
                        // The portal can sign the session in and then serve a
                        // block/hold notice on the home page. Keep its message
                        // in memory so Home opens calm and informed instead of
                        // looking empty or broken.
                        homeNotice = detectPortalNotice(homeHtml)
                        Pair(true, parseStudentIdentity(homeHtml))
                    } catch (e: EvaluationRequiredException) {
                        // Login kaamyab lekin home par gate redirect: yahan rokna zaroori
                        // hai, warna neeche ka remember-me save aur loggedIn=true chhut
                        // jate. Naam gate ke baad onEvaluationReturned() se wapas aata hai.
                        gatedDuringHomeFetch = true
                        Pair(true, null)
                    }
                }
            }
        } catch (e: CloudflareChallengeException) {
            // Silent solve naa hui — student WebView sheet mein khud verify
            // karega. Yeh GALAT CREDENTIALS nahi hai, isliye yahan koi
            // sign-in error message nahi.
            portalVerifying = false
            if (!mayAutoVerify()) {
                // Sheet ko dobara kholna = wahi loop. Student ko seedha batao
                // ke network par verification stick nahi ho rahi.
                errorMsg = verificationBlockedMessage()
                return SignInOutcome.VerificationPending
            }
            pendingVerification = PendingVerification(user, pass, remember)
            portalVerificationSheet = true
            return SignInOutcome.VerificationPending
        }

        if (gatedDuringHomeFetch) evaluationRequired = true

        val ok = loginResult.first
        val identity = loginResult.second

        if (ok) {
            // Signed in for real: agla challenge naye budget se shuru ho.
            automaticVerificationCycles = 0
            loggedInUser = user
            applyStudentIdentity(identity)

            if (remember) {
                withContext(Dispatchers.IO) { store.save(user, pass) }
                savedUser = user
                savedPassword = pass
            } else {
                withContext(Dispatchers.IO) { store.clear() }
                savedUser = null
                savedPassword = null
            }

            // Before loggedIn: neither cache may show another account's data.
            withContext(Dispatchers.IO) {
                portal.setActiveOwner(user, persist = remember)
                weeklyRepo.setActiveOwner(user, persist = remember)
                examRepo.setActiveOwner(user, persist = remember)
                photoRepo.setActiveOwner(user, persist = remember)
            }
            portalNotice = homeNotice
            loggedIn = true
            sessionEpoch++
            refreshAnnouncement()
            return SignInOutcome.SignedIn
        } else {
            errorMsg = "Sign in failed. Check your registration number and password. " +
                "If your account is blocked or on hold, contact your department."
            // Credentials rejected: the saved copy must not stay on screen.
            offlineSession = false
            return SignInOutcome.Rejected
        }
    }

    /**
     * Runs a portal load; if the portal answers logged-out, one silent sign-in
     * with the remembered credentials and a retry. The client's own relogin
     * reuses the in-memory session and gives up after two tries; this starts the
     * session over, so an expired Moodle session does not become a sign-in
     * screen while Remember me is on. Returns false when browser verification is
     * pending: the load then waits for the sheet, it is not an expired session.
     */
    private suspend fun loadWithSessionRecovery(block: suspend () -> Unit): Boolean {
        val observedEpoch = sessionEpoch
        try {
            block()
            return true
        } catch (e: NotLoggedInException) {
            return when (recoverSession(observedEpoch)) {
                SignInOutcome.SignedIn -> {
                    block()
                    true
                }
                SignInOutcome.VerificationPending -> false
                else -> throw e
            }
        }
    }

    /** Null when Remember me holds no complete login to retry with. */
    private suspend fun recoverSession(observedEpoch: Int): SignInOutcome? {
        val login = rememberedLogin(savedUser, savedPassword) ?: return null
        return signInAgain(RetryLogin(login.first, login.second, remember = true), observedEpoch)
    }

    /**
     * One silent sign-in. If a parallel load already re-signed in while this one
     * was waiting for the lock, the epoch has moved and the caller just retries
     * on that fresh session instead of logging in a second time.
     */
    private suspend fun signInAgain(login: RetryLogin, observedEpoch: Int): SignInOutcome =
        sessionRecoveryLock.withLock {
            if (sessionRecoveredElsewhere(observedEpoch, sessionEpoch)) {
                SignInOutcome.SignedIn
            } else {
                doLogin(login.user, login.pass, login.remember).also {
                    if (it == SignInOutcome.SignedIn) errorMsg = null
                }
            }
        }

    private enum class SignInOutcome {
        SignedIn,
        /** The portal refused the credentials; [errorMsg] says so. */
        Rejected,
        /** Browser verification is pending; the sheet or a message is already set. */
        VerificationPending
    }

    /** Credentials for one retry of a sign-in the portal answered logged-out. */
    private data class RetryLogin(val user: String, val pass: String, val remember: Boolean)

    fun login(user: String, pass: String, remember: Boolean) {
        // Student ka manual sign-in: verification ka naya budget.
        automaticVerificationCycles = 0
        launchTask(recovery = RetryLogin(user, pass, remember)) { doLogin(user, pass, remember) }
    }

    /**
     * Verification sheet band hui (naya cf_clearance mil gaya): pending
     * sign-in dobara chalao — session wapas aa jata hai, student ko dobara
     * form bharna nahi padta.
     */
    fun resumePortalVerification() {
        portalVerificationSheet = false
        // Har resume = ek automatic verification cycle (cap do ka hai).
        automaticVerificationCycles++
        val pending = pendingVerification
        pendingVerification = null
        val retryScreens = challengedScreens.toList()
        challengedScreens.clear()
        viewModelScope.launch {
            if (pending != null) {
                // Sheet ke WebView se cf_clearance jar mein — login() ise rakh bhi
                // leta hai, warna GET / turant dobara challenge par jata.
                withContext(Dispatchers.IO) { client.importWebViewCookies() }
                launchTask(
                    recovery = RetryLogin(pending.user, pending.pass, pending.remember),
                    onSuccess = {
                        retryScreens.forEach { refreshTab(it, showRefreshFeedback = false) }
                    }
                ) {
                    doLogin(pending.user, pending.pass, pending.remember)
                }
            } else {
                // Mid-session (remember-me off): Moodle session valid hai, sirf
                // clearance reject hui thi. Sirf clearance import karo — sheet ke
                // guest cookies se authenticated session replace na ho.
                withContext(Dispatchers.IO) { client.importPersistedClearance() }
                retryScreens.forEach { refreshTab(it, showRefreshFeedback = false) }
            }
        }
    }

    /** Student ne check cancel kiya — transparent status, kabhi credentials error. */
    fun cancelPortalVerification() {
        pendingVerification = null
        challengedScreens.clear()
        portalVerificationSheet = false
        portalVerifying = false
        automaticVerificationCycles = 0
        errorMsg = if (showHome) {
            "Verification was cancelled. Pull down to try again."
        } else {
            "Verification was cancelled. Tap Sign in to try again."
        }
    }

    /**
     * Cloudflare challenge silent solve par bhi nahi hui (background task se
     * aayi): saved credentials par interactive sheet kholo, warna transparent
     * status dikhao. Galat-credentials message kabhi nahi.
     */
    private fun handlePortalChallenge() {
        portalVerifying = false
        if (!mayAutoVerify()) {
            errorMsg = verificationBlockedMessage()
            return
        }
        val user = savedUser
        val pass = savedPassword
        if (user != null && pass != null) {
            pendingVerification = PendingVerification(user, pass, remember = true)
            portalVerificationSheet = true
        } else {
            errorMsg = "The portal requires browser verification. Tap Sign in to try again."
            loggedIn = false
        }
    }

    /** Sheet khud se khulne ki ijaazat hai? [MAX_AUTOMATIC_VERIFICATION_CYCLES] ke baad nahi. */
    private fun mayAutoVerify(): Boolean =
        automaticVerificationCycles < MAX_AUTOMATIC_VERIFICATION_CYCLES

    /** Loop block hone par ek hi, saaf message — sheet khud dobara nahi khulti. */
    private fun verificationBlockedMessage(): String =
        "Portal verification isn't completing on this network. Try again, or switch to mobile data."

    /** Sheet ke baad dobara chalane wala sign-in. */
    private data class PendingVerification(
        val user: String,
        val pass: String,
        val remember: Boolean
    )

    // Signing out ends the network session, but remembered credentials remain
    // encrypted on the device. Unchecking Remember me on a successful login
    // removes them.
    fun logout() {
        client.logout()
        // WebView ke cookies (cf_clearance + Moodle session) bhi saaf — session
        // hygiene: agla sign-in naye clearance se guzrega.
        PortalChallengeSolver.clearCookies()
        pendingVerification = null
        portalVerificationSheet = false
        portalVerifying = false
        automaticVerificationCycles = 0
        // Portal caches bhi: agla account kisi aur ka schedule na dekhe.
        portal.clear()
        weeklyRepo.clear()
        examRepo.clear()
        photoRepo.clear()
        portalNotice = null
        errorMsg = null
        // loggedIn-setter: offlineSession=false + clearSessionState() — stale
        // schedule/attendance/transcript aur "last updated" sab gir jate hain,
        // sessionJob cancel hota hai, widget ko sign-out pata chalta hai.
        loggedIn = false
    }

    /**
     * Cancels the session's in-flight work, then drops every piece of the
     * previous student's state. Runs on sign-out and on session expiry (via the
     * loggedIn setter); idempotent. Main thread only.
     */
    private fun clearSessionState() {
        sessionJob.cancel()
        announcementJob = null
        announcement = AnnouncementState()
        sessionJob = SupervisorJob(viewModelScope.coroutineContext[Job])
        challengedScreens.clear()
        pendingVerification = null
        examResult = null
        midtermResult = null
        clearExamSchedule()
        clearWeeklySchedule()
        schedulesSynced = false
        attendance = null
        vouchers = null
        downloadingVoucherNumber = null
        voucherActionError = null
        lastVoucherAction = null
        // Also clears loading flags of the cancelled loads, which would otherwise
        // block the next session's first load of those tabs.
        screenLoadStates = emptyMap()
        transcript = null
        studentName = null
        loggedInUser = null
        _studentIdentity.value = null
        resetStudentPhoto()
        evaluationRequired = false
        portalNotice = null
        weeklyRepo.clear()
        // "Last updated" note bhi purane session ka na rahe (logout/expiry).
        lastUpdatedAt = null
    }

    fun loadExamResult(showRefreshFeedback: Boolean = false) = launchScreenTask(2, showRefreshFeedback) {
        examResult = withContext(Dispatchers.IO) {
            val html = client.getHtml("/sic/examresult.php")
            detectPortalNotice(html)?.let { throw PortalNoticeException(it) }
            parseExamResult(html)
        }
    }

    /**
     * Loads official midterm marks lazily (unless [force], used by refreshes).
     * An unrecognized page throws so `launchScreenTask` records a retryable
     * error instead of the UI claiming no marks are published.
     */
    fun loadMidtermResult(
        force: Boolean = false,
        showRefreshFeedback: Boolean = false
    ) {
        if (!force && midtermResult != null) return
        launchScreenTask(MIDTERM_SCREEN, showRefreshFeedback) {
            val parsed = withContext(Dispatchers.IO) {
                val html = client.getHtml("/sic/ExamResultMid.php")
                detectPortalNotice(html)?.let { throw PortalNoticeException(it) }
                parseMidtermResult(html)
            }
            midtermResult = when (parsed) {
                is MidtermParseOutcome.Recognized -> parsed.result
                MidtermParseOutcome.Unrecognized -> throw UnrecognizedMidtermPageException()
            }
        }
    }

    /** Internal signal: HTML was not a recognizable midterm result page. */
    private class UnrecognizedMidtermPageException : Exception()

    fun loadSchedules(showRefreshFeedback: Boolean = false) {
        loadExamSchedule(showRefreshFeedback)
        launchScreenTask(0, showRefreshFeedback) {
            try {
                weeklyRepo.weeklyScheduleUpdates(loggedInUser).collect { update ->
                    if (update.fromCache && weeklySchedule != null) return@collect
                    weeklySchedule = update.value
                    weeklyScheduleUpdatedAt = update.fetchedAt
                    weeklyScheduleFromCache = update.fromCache
                }
            } catch (e: EvaluationRequiredException) {
                clearWeeklySchedule()
                clearExamSchedule()
                throw e
            }
            schedulesSynced = true
            NextClassWidgetSession.onDataChanged(getApplication())
        }
    }

    private fun loadExamSchedule(showRefreshFeedback: Boolean = false) =
        launchScreenTask(EXAM_SCHEDULE_SCREEN, showRefreshFeedback) {
            if (NextClassWidgetSession.examPortalUnavailable(getApplication())) {
                examTemporarilyUnavailable = true
            }
            try {
                examRepo.examScheduleUpdates(loggedInUser).collect { result ->
                    when (result) {
                        is ExamScheduleUpdate.Schedule -> {
                            val update = result.value
                            // Same rule as the weekly copy: the saved exam schedule
                            // only fills an empty screen, never replaces a live one.
                            if (update.fromCache && examSchedule != null) return@collect
                            examSchedule = update.value
                            examScheduleUpdatedAt = update.fetchedAt
                            examScheduleFromCache = update.fromCache
                            if (!update.fromCache) {
                                examTemporarilyUnavailable = false
                                NextClassWidgetSession.markExamPortalUnavailable(getApplication(), false)
                                NextClassWidgetSession.markExamRefresh(getApplication(), failed = false)
                            }
                            NextClassWidgetSession.setExamSnapshot(ExamScheduleSnapshot(update.value.entries, update.fetchedAt,
                                NextClassWidgetSession.examCacheReliable(getApplication()), NextClassWidgetSession.examPortalUnavailable(getApplication())))
                            if (!update.fromCache) NextClassWidgetSession.onDataChanged(getApplication())
                        }
                        ExamScheduleUpdate.TemporarilyUnavailable -> {
                            examTemporarilyUnavailable = true
                            examLastCheckedAt = System.currentTimeMillis()
                            NextClassWidgetSession.markExamPortalUnavailable(getApplication(), true)
                            NextClassWidgetSession.markExamRefresh(getApplication(), failed = true)
                            NextClassWidgetSession.setExamSnapshot(
                                ExamScheduleSnapshot(examSchedule?.entries.orEmpty(), examScheduleUpdatedAt ?: 0L,
                                    reliable = false, portalUnavailable = true)
                            )
                            NextClassWidgetSession.onDataChanged(getApplication())
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is EvaluationRequiredException) {
                    clearWeeklySchedule()
                    clearExamSchedule()
                }
                examTemporarilyUnavailable = retainExamUnavailableAfterFailure(examTemporarilyUnavailable, e)
                NextClassWidgetSession.markExamRefresh(getApplication(), failed = true)
                NextClassWidgetSession.setExamSnapshot(
                    ExamScheduleSnapshot(examSchedule?.entries.orEmpty(), examScheduleUpdatedAt ?: 0L,
                        reliable = false, portalUnavailable = NextClassWidgetSession.examPortalUnavailable(getApplication()))
                )
                NextClassWidgetSession.onDataChanged(getApplication())
                throw e
            }
        }

    private fun clearWeeklySchedule() {
        weeklySchedule = null
        weeklyScheduleUpdatedAt = null
        weeklyScheduleFromCache = false
    }

    private fun clearExamSchedule() {
        examTemporarilyUnavailable = false
        examLastCheckedAt = null
        NextClassWidgetSession.setExamSnapshot(null)
        examSchedule = null
        examScheduleUpdatedAt = null
        examScheduleFromCache = false
    }

    fun loadAttendance(showRefreshFeedback: Boolean = false) = launchScreenTask(1, showRefreshFeedback) {
        attendance = withContext(Dispatchers.IO) {
            val html = client.getHtml("/sic/StudentAttendance.php")
            detectPortalNotice(html)?.let { throw PortalNoticeException(it) }
            parseAttendance(html)
        }
    }

    fun loadVouchers(showRefreshFeedback: Boolean = false) = launchScreenTask(4, showRefreshFeedback) {
        vouchers = withContext(Dispatchers.IO) {
            val html = client.getHtml("/sic/Vouchers.php")
            detectPortalNotice(html)?.let { throw PortalNoticeException(it) }
            parseVouchers(html)
        }
    }

    fun openVoucher(
        context: android.content.Context,
        voucher: Voucher
    ) {
        if (downloadingVoucherNumber != null) return

        sessionScope.launch {
            lastVoucherAction = voucher
            voucherActionError = null
            downloadingVoucherNumber = voucher.number

            try {
                val observedEpoch = sessionEpoch
                val document = try {
                    withContext(Dispatchers.IO) { client.getVoucherDocument(voucher) }
                } catch (e: NotLoggedInException) {
                    when (recoverSession(observedEpoch)) {
                        // Fresh session: the same download, no extra tap needed.
                        SignInOutcome.SignedIn ->
                            withContext(Dispatchers.IO) { client.getVoucherDocument(voucher) }
                        SignInOutcome.VerificationPending -> {
                            handleScreenChallenge(4)
                            return@launch
                        }
                        else -> throw e
                    }
                }

                if (document.isPdf()) {
                    val uri = saveVoucherAsPdf(context, voucher, document)
                    if (!openVoucherPdf(context, uri)) {
                        voucherActionError = "Voucher saved, but no PDF viewer is installed."
                    }
                } else {
                    val html = document.asHtml()
                    detectPortalNotice(html)?.let { throw PortalNoticeException(it) }
                    if (!html.contains("<html", ignoreCase = true) &&
                        !html.contains("<!doctype", ignoreCase = true)
                    ) {
                        throw IllegalStateException("IULMS returned an unsupported voucher format")
                    }

                    val intent = android.content.Intent(
                        context,
                        VoucherPrintActivity::class.java
                    ).apply {
                        putExtra(VoucherPrintActivity.EXTRA_HTML, html)
                        putExtra(VoucherPrintActivity.EXTRA_VOUCHER_NUMBER, voucher.number)
                    }

                    context.startActivity(intent)
                }
            } catch (e: CancellationException) {
                // Signed out mid-download: never open the previous student's voucher.
                throw e
            } catch (e: EvaluationRequiredException) {
                // Gate active: koi misleading voucher error nahi — screen-4 ka
                // gate card hi yahan sahi affordance hai.
                evaluationRequired = true
                updateScreenState(4) { screenStateGate() }
                voucherActionError = null
            } catch (e: PortalNoticeException) {
                // Print endpoint returned a notice page instead of the voucher.
                // Show the portal's own message; keep the vouchers list usable.
                portalNotice = e.notice
                updateScreenState(4) { screenStateNotice(e.notice) }
                voucherActionError = null
            } catch (e: NotLoggedInException) {
                voucherActionError = "Session expired. Please sign in again."
                errorMsg = "Session expired. Please sign in again."
                loggedIn = false
            } catch (e: Exception) {
                voucherActionError = "Voucher could not be opened. Check your connection and try again."
            } finally {
                downloadingVoucherNumber = null
            }
        }
    }

    fun retryVoucherAction(context: android.content.Context) {
        lastVoucherAction?.let { openVoucher(context, it) }
    }

    fun loadTranscript(showRefreshFeedback: Boolean = false) = launchScreenTask(3, showRefreshFeedback) {
        transcript = withContext(Dispatchers.IO) {
            val page = client.getHtml("/sic/Transcript.php")
            detectPortalNotice(page)?.let { throw PortalNoticeException(it) }
            val degree = parseDegreeId(page)
                ?: throw IllegalStateException("Degree ID was not found")
            parseTranscript(client.getTranscriptJson(degree))
        }
    }

    // `showRefreshFeedback` gates only the success snackbar. The toolbar
    // button and the retry buttons confirm with it; the pull gesture passes
    // false because its own on-screen indicator is the success signal.
    fun refresh(tab: Int, showRefreshFeedback: Boolean = true) {
        refreshAnnouncement()
        // Student gesture (refresh button / pull / retry card): verification
        // ka naya budget, taake blocked network par bhi ek aur koshish ho sake.
        automaticVerificationCycles = 0
        refreshTab(tab, showRefreshFeedback)
    }

    // Internal reload (verification ke baad) — counter ko reset nahi karta,
    // warna cap kabhi lagta hi nahi aur loop chalta rehta hai.
    private fun refreshTab(tab: Int, showRefreshFeedback: Boolean) {
        if (!loggedIn) {
            retryCachedSignIn()
            return
        }
        when (tab) {
            0 -> loadSchedules(showRefreshFeedback)
            1 -> loadAttendance(showRefreshFeedback)
            2 -> loadExamResult(showRefreshFeedback)
            3 -> loadTranscript(showRefreshFeedback)
            4 -> loadVouchers(showRefreshFeedback)
            MIDTERM_SCREEN -> loadMidtermResult(force = true, showRefreshFeedback = showRefreshFeedback)
            EXAM_SCHEDULE_SCREEN -> loadExamSchedule(showRefreshFeedback)
        }
    }

    // EvaluationActivity launch se pehle koi session-handover step nahi hai:
    // 100% native evaluation flow abhi bhi client ke apne OkHttp SessionCookieJar
    // se authenticated requests bhe deta hai (WebView bridge abhi bhi exist hi
    // nahi karta). EvaluationActivity khud gate list / course form / CAPTCHA le
    // lega. Return par onEvaluationReturned() re-probe karta hai.

    // EvaluationActivity se wapas aane par strict reset. Models null taake koi
    // stale empty screen (gate ke dauran parse hue khaali models) zinda na rahe;
    // screen states cleared; naam re-fetch (doLogin me gate par chhut jata hai);
    // aur active tab ka hard refresh = fresh portal re-probe. Agar evaluation
    // abhi bhi baaki hai (partial completion) to yehi load dobara
    // EvaluationRequiredException throw karke gate card wapas laga dega —
    // completion ka koi guess nahi, har return par asli re-probe.
    fun onEvaluationReturned(activeTab: Int) {
        evaluationRequired = false
        errorMsg = null
        portalNotice = null
        examResult = null
        midtermResult = null
        clearExamSchedule()
        clearWeeklySchedule()
        attendance = null
        vouchers = null
        transcript = null
        studentName = null
        screenLoadStates = emptyMap()
        refreshStudentName()
        refresh(activeTab, showRefreshFeedback = false)
    }

    // Gate ke dauran doLogin ka naam-fetch chhod jata hai — wapas aane par yahan
    // se wapas lao. Yahan har failure silent hai (naam cosmetic hai): gate ya
    // session error asli tab-load path se hi dikhte hain.
    private fun refreshStudentName() {
        sessionScope.launch {
            val identity = withContext(Dispatchers.IO) {
                try {
                    parseStudentIdentity(client.getHtml("/"))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            applyStudentIdentity(identity)
        }
    }

    private fun applyStudentIdentity(identity: StudentIdentity?) {
        studentName = identity?.studentName?.takeIf { it.isNotBlank() }
        // Session expire ke baad doosra student login kar sakta hai (logout() nahi
        // chalta) — purani photo us ke card par nahi rehni chahiye.
        if (identity?.moodleUserId != _studentIdentity.value?.moodleUserId) resetStudentPhoto()
        _studentIdentity.value = identity?.copy(universityRegId = loggedInUser)
    }

    fun loadStudentPhoto() {
        val state = _photoState.value
        if (state is PhotoState.Loading || state is PhotoState.Loaded) return
        val moodleUserId = _studentIdentity.value?.moodleUserId
        // A cached offline session never reaches the signed-in branch below, so
        // loggedInUser stays null there; the remembered account still owns the cache.
        val username = loggedInUser ?: savedUser
        if (username == null) {
            showPhotoUnavailable(PhotoUnavailableReason.NoPhoto)
            return
        }

        _photoState.value = PhotoState.Loading
        photoJob = sessionScope.launch {
            // Disk first: a saved photo flips without waiting on the portal.
            val cached = if (photoCacheChecked) {
                null
            } else {
                photoCacheChecked = true
                runCatching { photoRepo.cachedPhotoFor(username) }.getOrNull()
            }
            // A cached offline session hasn't parsed the identity yet; the saved
            // photo is owner-scoped, so it is still this student's.
            val cachedPayload = cached?.payload
                ?.takeIf { moodleUserId == null || it.moodleUserId == moodleUserId }
            val cachedPhoto = cachedPayload?.photoBytes()?.let { bytes ->
                withContext(Dispatchers.Default) { decodeStudentPhoto(bytes) }
            }?.asImageBitmap()
            if (cachedPhoto != null) showPhoto(cachedPhoto)

            if (moodleUserId == null) {
                // Nothing to refresh against; the saved photo above is all there is.
                if (cachedPhoto == null) {
                    showPhotoUnavailable(
                        if (offlineSession) PhotoUnavailableReason.Offline else PhotoUnavailableReason.Failed
                    )
                }
                return@launch
            }

            if (photoRefreshStarted) {
                if (cachedPhoto == null) {
                    showPhotoUnavailable(repeatPhotoUnavailableReason(lastUnavailableReason, cachedPayload))
                }
                return@launch
            }
            photoRefreshStarted = true

            try {
                val bytes = photoRepo.refreshPhoto(username, moodleUserId)
                val bitmap = bytes?.let { image ->
                    withContext(Dispatchers.Default) { decodeStudentPhoto(image) }
                }?.asImageBitmap()
                if (bitmap != null) {
                    showPhoto(bitmap)
                } else {
                    showPhotoUnavailable(PhotoUnavailableReason.NoPhoto)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ProfilePhotoUnavailableException) {
                // The portal answered but had no usable picture, so this is not
                // a connectivity problem; say what actually happened.
                photoRefreshStarted = false
                if (cachedPhoto == null) {
                    showPhotoUnavailable(PhotoUnavailableReason.Failed)
                }
            } catch (_: Exception) {
                // Keep a saved photo on screen; retry only on the next explicit
                // tap, never in the background by itself.
                photoRefreshStarted = false
                if (cachedPhoto == null) {
                    showPhotoUnavailable(cachedUnavailableReason(cachedPayload))
                }
            }
        }
    }

    private fun showPhoto(photo: ImageBitmap) {
        lastUnavailableReason = null
        _photoState.value = PhotoState.Loaded(photo)
    }

    private fun showPhotoUnavailable(reason: PhotoUnavailableReason) {
        lastUnavailableReason = reason
        _photoState.value = PhotoState.Unavailable(reason)
    }

    // Cancel zaroori hai: warna in-flight fetch logout ke baad photo wapas likh deta.
    private fun resetStudentPhoto() {
        photoJob?.cancel()
        photoJob = null
        photoCacheChecked = false
        photoRefreshStarted = false
        lastUnavailableReason = null
        _photoState.value = PhotoState.Idle
    }

    override fun onCleared() {
        // Challenge-hook ab kisi ViewModel ka nahi — naya instance init mein
        // dobara lagata hai (wrappers se reference leak nahi).
        client.onChallengeDetected = null
        super.onCleared()
    }
}

private const val STUDENT_PHOTO_MAX_DIMENSION_PX = 512

// Portal ki photo ka size hamare haath mein nahi, isliye pehle bounds, phir downsample.
private fun decodeStudentPhoto(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sampleSize = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sampleSize * 2) >= STUDENT_PHOTO_MAX_DIMENSION_PX) {
        sampleSize *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

private fun Throwable.toSignInErrorMessage(): String {
    val cause = generateSequence(this) { it.cause }
        .firstOrNull {
            it is UnknownHostException ||
                it is ConnectException ||
                it is SocketTimeoutException ||
                it is IOException
        }

    return when (cause) {
        is SocketTimeoutException -> "IULMS took too long to respond. Please try again."
        is UnknownHostException,
        is ConnectException,
        is IOException -> "Couldn't reach IULMS. Check your internet connection and try again."
        else -> "Couldn't sign in right now. Please try again."
    }
}

// UpdateChecker ke crafted IOException messages (403, 404, HTTP code, parse)
// yahan se guzarte hain; sirf pure network failures ko friendly text milta hai.
private fun Throwable.toUpdateCheckErrorMessage(): String {
    val network = generateSequence(this) { it.cause }.firstOrNull {
        it is SocketTimeoutException ||
            it is UnknownHostException ||
            it is ConnectException
    }

    return when (network) {
        is SocketTimeoutException -> "GitHub took too long to respond. Please try again."
        is UnknownHostException,
        is ConnectException -> "Couldn't reach GitHub. Check your internet connection and try again."
        else -> localizedMessage?.takeIf { it.isNotBlank() }
            ?: message?.takeIf { it.isNotBlank() }
            ?: "Unknown error"
    }
}

data class ScreenLoadState(
    val loading: Boolean = false,
    val error: String? = null,
    // "Faculty evaluations required" — loading/error se mutually exclusive.
    // Gate ke waqt error NULL rehta hai, taake UI Connection problem na dikhaye.
    val portalActionRequired: Boolean = false,
    // The portal answered this screen with a block/hold/notice page instead of
    // the expected table. Mutually exclusive with loading/error/gate, and kept
    // in memory only (never cached or logged).
    val portalNotice: PortalNotice? = null
)

/**
 * A tab's state as the screen should show it. In a cached session the portal
 * has not been reached: a sign-in attempt reads as a refresh, otherwise as an
 * error with retry, so no tab spins forever.
 */
fun MainViewModel.screenStateFor(tab: Int): ScreenLoadState {
    val state = screenLoadStates[tab] ?: ScreenLoadState()
    return when {
        loggedIn -> state
        signingInFromCache -> state.copy(loading = true, error = null, portalNotice = null)
        offlineSession -> state.copy(
            loading = false,
            error = state.error ?: OFFLINE_MESSAGE,
            portalNotice = null
        )
        else -> state
    }
}

const val OFFLINE_MESSAGE = "Couldn't reach IULMS. Pull down to try again."

/** Screen-load index for the midterm sub-view, separate from the Semester result index `2`. */
const val MIDTERM_SCREEN = 5
const val EXAM_SCHEDULE_SCREEN = 6

/** Retain the last explicit portal notice across retryable I/O failures. */
internal fun retainExamUnavailableAfterFailure(previous: Boolean, error: Exception): Boolean =
    previous && error is IOException

internal fun scheduleScreenIndex(examSelected: Boolean): Int =
    if (examSelected) EXAM_SCHEDULE_SCREEN else 0

// ---------------- Expired-session recovery (pure, unit-tested) ----------------
// A load the portal answers logged-out may re-sign in silently, but only from a
// complete remembered login, and only when no parallel load already did it.

/** Both remembered values are needed; one without the other cannot sign in. */
internal fun rememberedLogin(user: String?, password: String?): Pair<String, String>? =
    if (user != null && password != null) user to password else null

/** A sign-in moved the epoch: a load that failed meanwhile just retries. */
internal fun sessionRecoveredElsewhere(observedEpoch: Int, currentEpoch: Int): Boolean =
    currentEpoch != observedEpoch

// ---------------- Screen-load state transitions (pure, unit-tested) ----------------
// Har transition inhi helpers se guzarta hai (GateStateTransitionTest) — is tarah
// loading / error / gate kabhi ek saath active nahi ho sakte: ek screen par ek
// waqt par in teeno mein se exactly ek hota hai.

internal fun screenStateLoading(previous: ScreenLoadState): ScreenLoadState =
    previous.copy(
        loading = true,
        error = null,
        portalActionRequired = false,
        portalNotice = null
    )

internal fun screenStateSuccess(): ScreenLoadState =
    ScreenLoadState(
        loading = false,
        error = null,
        portalActionRequired = false,
        portalNotice = null
    )

internal fun screenStateError(message: String): ScreenLoadState =
    ScreenLoadState(
        loading = false,
        error = message,
        portalActionRequired = false,
        portalNotice = null
    )

internal fun screenStateGate(): ScreenLoadState =
    ScreenLoadState(
        loading = false,
        error = null,
        portalActionRequired = true,
        portalNotice = null
    )

internal fun screenStateNotice(notice: PortalNotice): ScreenLoadState =
    ScreenLoadState(
        loading = false,
        error = null,
        portalActionRequired = false,
        portalNotice = notice
    )

// ---------------- Profile-photo tap outcome (pure, unit-tested) ----------------

internal fun cachedUnavailableReason(cached: CachedProfilePhoto?): PhotoUnavailableReason =
    if (cached == null || cached.photoBase64 != null) {
        PhotoUnavailableReason.Offline
    } else {
        PhotoUnavailableReason.NoPhoto
    }

/**
 * A repeat tap repeats the last confirmed outcome. Deriving from the cache is
 * only for a tap whose fetch hasn't concluded; a confirmed default avatar writes
 * no cache entry, so the empty cache would misreport it as "Offline".
 */
internal fun repeatPhotoUnavailableReason(
    lastConfirmed: PhotoUnavailableReason?,
    cached: CachedProfilePhoto?
): PhotoUnavailableReason = lastConfirmed ?: cachedUnavailableReason(cached)
