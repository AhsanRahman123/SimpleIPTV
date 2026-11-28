package com.ahad.simpleiptv

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.UiModeManager
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.format.DateFormat
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.text.method.DigitsKeyListener
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.ui.PlayerView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Date
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.system.exitProcess
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {

    data class Channel(val name: String, val group: String, val country: String, val urls: MutableList<String>)

    companion object {
        const val REMOTE_LIST_URL = "https://raw.githubusercontent.com/AhsanRahman123/SimpleIPTV/main/channels.m3u"
        // Categories are TYPES (v2.1.4), not countries. Since v2.1.16
        // they are no longer navigation sections — each channel just
        // carries its type as a permanent tag ("Zee Bangla
        // (Entertainment)") — and this fixed sequence survives only
        // as the category order of the one-time listOrder_v1
        // migration (and as the backup file's known-category set).
        val GROUP_ORDER = listOf("Favourites", "News", "Entertainment", "Movies", "Sports", "Islamic", "Music")
        // The list's two sections (v2.1.16): "Favourites" and the one
        // plain channel list, whose section id is SECTION_CHANNELS
        // (its on-screen title is "All Channels").
        const val SECTION_CHANNELS = "Channels"
        // Typing this 4-digit sequence during fullscreen viewing opens the
        // hidden Settings screen (remapping). It never jumps to a channel.
        const val SETTINGS_CODE = "7612"
        // Digit-entry window: a jump commits 2 s after the LAST digit.
        const val DIGIT_WINDOW_MS = 2000L
        // Hold-Back force close (v2.1.22): holding Back continuously
        // for this long force-closes the app from any state — the
        // emergency exit. See the tracking hook in dispatchKeyEvent.
        const val BACK_HOLD_EXIT_MS = 3000L
        // Stall watchdog (v2.1.13): how often the player's position is
        // sampled, and how long each kind of non-progress may last
        // before the recovery ladder steps in. See startStallWatchdog().
        const val STALL_SAMPLE_MS = 2000L
        const val STALL_READY_MS = 8000L
        const val STALL_BUFFERING_MS = 20000L
        const val STALL_LOAD_GRACE_MS = 15000L
        const val STALL_RECOVERY_WINDOW_MS = 10000L
        const val STALL_PROGRESS_RESET_MS = 15000L
        // v2.1.14: when the ladder itself reloads/rebuilds the stream
        // (playChannel with keepStallLadder), the load grace is this
        // short — the stream already had its full chance; a still-dead
        // stream must escalate in seconds, not sit out another full
        // 15 s grace + 20 s buffering clock per ladder step.
        const val STALL_RECOVERY_GRACE_MS = 5000L
        // Playback log (v2.1.14): a persistent ring of the last
        // LOG_MAX_ENTRIES playback events, kept in the app's private
        // files dir so it survives process death and a TV restart.
        const val LOG_FILE_NAME = "playback_log.txt"
        const val LOG_EXPORT_NAME = "PrantoTV-Log.txt"
        const val LOG_MAX_ENTRIES = 300
        // Backup & Restore (v2.1.12): one small JSON file in the public
        // Downloads folder carries everything that makes a device
        // "his" — favourites, their custom order, digit shortcuts and
        // the last-watched channel — so a new device can be set up from
        // it in seconds. The format tag lets a future format change be
        // recognised instead of misread.
        const val BACKUP_FILE_NAME = "PrantoTV-Backup.json"
        const val BACKUP_APP_TAG = "PrantoTV"
        const val BACKUP_FORMAT = 1
        const val REQ_STORAGE_BACKUP = 4212
        // Search triggers (v2.1.7): the family of remote keys that all
        // mean "search" on one TV remote or another — the dedicated
        // Search key, Menu and its CEC/TV contents-menu forms, Guide,
        // Info, DVR, Help, timer-programming, top-menu and teletext.
        // Whichever of these a given remote actually sends, the search
        // box gets focus the same way. Deliberately NOT in this set
        // (system keys / other jobs): SETTINGS, HOME, ASSIST,
        // VOICE_ASSIST, MEDIA_RECORD, TV, TV_INPUT, WINDOW, BOOKMARK,
        // CAPTIONS, ALL_APPS, APP_SWITCH, ACCESSIBILITY,
        // CONTEXTUAL_SEARCH. Adding a future equivalent = one entry here.
        val SEARCH_TRIGGER_KEYS = setOf(
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_TV_CONTENTS_MENU,
            KeyEvent.KEYCODE_TV_MEDIA_CONTEXT_MENU, KeyEvent.KEYCODE_SEARCH,
            KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_GUIDE, KeyEvent.KEYCODE_DVR,
            KeyEvent.KEYCODE_TV_TIMER_PROGRAMMING, KeyEvent.KEYCODE_HELP,
            KeyEvent.KEYCODE_MEDIA_TOP_MENU, KeyEvent.KEYCODE_TV_TELETEXT)
    }

    private var channels = mutableListOf<Channel>()
    private lateinit var playerView: PlayerView
    private lateinit var osdView: TextView
    private lateinit var msgView: TextView
    private lateinit var panel: LinearLayout
    private lateinit var groupTitle: TextView
    private lateinit var listView: ListView
    private lateinit var spinner: ProgressBar
    private lateinit var pauseView: TextView
    private var userPaused = false
    private lateinit var adapter: ArrayAdapter<Channel>
    private var player: ExoPlayer? = null

    private var currentIndex = 0
    private var currentUrlIdx = 0
    private var listVisible = false
    private var currentGroup = "Favourites"
    private var groupChannels: List<Channel> = emptyList()
    // Top block (v2.1.18): in the ONE combined list the favourites
    // occupy positions 1..favTopCount; the adapter reads this to
    // render those rows in All Channels with the ★rank format.
    // Set by refreshGroup for the Channels section; zero in every
    // other display (the Favourites section, search results).
    private var favTopCount = 0
    // In-list row actions (v2.1.19): HOLDING OK on a channel-list row
    // opens ACTION MODE for that row — a ★ favourite toggle and a
    // drag-handle reorder icon appear in the panel's action bar
    // (v2.1.20; in v2.1.19 they appeared beside the row), and NOTHING is
    // activated by the hold itself (Pranto's anti-accident rule for
    // slow/sticky TV remotes: the hold only SHOWS the options; a
    // deliberate Right onto the icons and an OK on one of them is
    // what acts). actionPos = the row in action mode (-1 = none);
    // actionFocus = which part holds the action focus (0 = the row
    // itself, 1 = the ★ icon, 2 = the reorder icon). Focus stays on
    // the ListView widget throughout — the icon "focus" is a
    // highlight drawn by the adapter and driven from
    // dispatchKeyEvent, so the list's own focus can never be lost
    // to another control while the mode is open.
    private var actionPos = -1
    private var actionFocus = 0
    // In-list reorder (v2.1.19): the reorder icon picks the row up
    // IN THE LIST (the Settings editors' grab mechanics, live):
    // listGrabPos = the grabbed row (-1 = none), listGrabFrom =
    // where it started (Back cancels the move), listGrabWorking =
    // the displayed list while grabbed (groupChannels points at it
    // for the duration), and [listGrabSegStart..listGrabSegEnd] =
    // the segment it may slide within — the ★ is the only way
    // across the favourites/plain boundary. listGrabFavSegment
    // says which saved order a drop writes (favOrder_v1 vs the
    // listOrder_v1 segment merge).
    private var listGrabPos = -1
    private var listGrabFrom = -1
    private var listGrabWorking: MutableList<Channel>? = null
    private var listGrabSegStart = 0
    private var listGrabSegEnd = -1
    private var listGrabFavSegment = false
    // Action bar views (v2.1.20): the ★ / drag-handle strip is a
    // bar inside the list PANEL (built in buildUi), NOT a part of
    // the list rows — v2.1.19 built it inside every row and that
    // build shipped the black-video regression (see getView).
    private lateinit var actionBar: LinearLayout
    private lateinit var actionStarView: TextView
    private lateinit var actionHandleView: ImageView
    // The SECTION the PLAYING channel was reached through
    // ("Favourites" or SECTION_CHANNELS). Neither the OSD (the
    // readout always shows the channel-list number, v2.1.16) nor
    // digit jumps (positions always resolve in the channel list,
    // v2.1.17) read it, and since v2.1.18 zapping walks the ONE
    // combined list directly (each channel has exactly one slot),
    // so nothing reads it for behaviour anymore — it is kept
    // purely as the arrival record. Updated inside playChannel
    // only — see its context rule there.
    private var playContextSection: String = SECTION_CHANNELS

    // Channel search (v2.1.7): a search state inside the list panel. While
    // it is active, groupChannels holds the cross-category name matches
    // instead of one category's channels; currentGroup is left untouched,
    // so leaving search returns to the category that was showing before.
    private var searchActive = false
    private var searchQuery = ""
    private var suppressSearchWatch = false
    private lateinit var searchBar: LinearLayout
    private lateinit var searchField: EditText

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("iptv2", Context.MODE_PRIVATE) }
    private var favourites: MutableSet<String> = mutableSetOf()
    // Favourites display order (v2.1.10): the custom order saved by the
    // Settings "Favourites order" editor — channel names, in order. The
    // favourites SET above ("favs" in prefs) is not touched by this.
    private var favOrder: MutableList<String> = mutableListOf()
    // Custom per-category channel order (v2.1.13): category name ->
    // channel names in HIS order. LEGACY since v2.1.16: the type
    // sections are gone, and this map is now read ONLY by the
    // one-time listOrder_v1 migration (and still carried in
    // backups, as before). Nothing else consumes it.
    private var catOrder: MutableMap<String, MutableList<String>> = mutableMapOf()
    // THE channel-list order (v2.1.16): ONE array of channel names
    // for the single plain channel list, saved from the Settings
    // "Reorder channel list" editor (prefs key "listOrder_v1").
    // plainOrderChannels() below merges it over the raw list —
    // saved names first, unlisted channels appended in m3u order.
    //
    // THE ONE LIST (v2.1.18): effectiveChannels() — the list the
    // app displays, numbers, searches and zaps — is the favourites
    // (in favOrder_v1 order) followed by the non-favourites in
    // plain listOrder sequence. Each channel appears exactly once
    // and its number is purely its position in that combined
    // list: favourites are 1..favCount, the first non-favourite
    // is favCount+1, and adding/removing a favourite re-flows the
    // numbers below automatically. effCache is the combined list,
    // plainCache the plain merge; invalidateOrderCache() clears
    // both, and it is called wherever the channels, either saved
    // order, or the favourites set/order change.
    private var listOrder: MutableList<String> = mutableListOf()
    private var effCache: List<Channel>? = null
    private var plainCache: List<Channel>? = null

    // watchdog state
    private var activityStarted = false
    private var loadStartedAt = 0L
    private var firstFrameDone = false
    // Stall watchdog state (v2.1.13): the last position the player was
    // seen at and when it last ADVANCED; how long the player has been
    // sitting in BUFFERING/IDLE; the post-load grace deadline; and the
    // recovery ladder (which step is next, and when the last step
    // fired). All in-memory only — nothing is shown to the viewer.
    private var stallLastPos = -1L
    private var stallLastPosAt = 0L
    private var stallBufferingSince = 0L
    private var stallProgressSince = 0L
    private var stallGraceUntil = 0L
    private var stallLadderStep = 0
    private var stallRecoveryAt = 0L

    // Playback log state (v2.1.14): an in-memory ring mirrored to a
    // private file after every event, so the tail of the log survives
    // process death and a TV power-cycle. userPaused above stays
    // memory-only and always initialises false at process start —
    // deliberate-pause state is never persisted (verified v2.1.14:
    // no prefs write of it exists anywhere in the app).
    private val processStartMs = System.currentTimeMillis()
    private val logLines = ArrayDeque<String>()
    private val logExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var logFileLoaded = false
    private var lastHeartbeatSig = ""
    private var heartbeatRepeats = 0
    private var lastResumeOutcome = ""

    private var digitBuffer = ""
    // Hold-Back force close (v2.1.22): backHeld is true between a
    // Back ACTION_DOWN (repeatCount 0) and its ACTION_UP, and the
    // force-close runnable is armed on that down and disarmed on
    // the up. The tracking in dispatchKeyEvent is purely
    // observational — the event always falls through to the normal
    // Back handling, so short presses, and holds under 3 s (whose
    // repeat events re-fire the normal action, exactly as they
    // always have), are untouched; only a hold still in progress
    // when BACK_HOLD_EXIT_MS crosses kills the app, mid-hold,
    // without waiting for the key to come up.
    private var backHeld = false
    private val forceCloseRunnable = Runnable { forceCloseApp() }
    // Digit readout inside the open channel list (v2.1.21): the
    // list panel is added to the root AFTER the OSD, so it draws
    // OVER it — while the list is open, the typed digits are also
    // mirrored into the panel's hint line so the viewer always
    // sees what he typed. listDigitReadout is only ever set by
    // the list-context digit branch in dispatchKeyEvent, so the
    // restore calls in commit/cancel are no-ops fullscreen and
    // the fullscreen digit path is exactly as before.
    private lateinit var panelHint: TextView
    private var panelHintDefault = ""
    private var listDigitReadout = false
    private var networkDown = false

    // ---------- Hidden settings / remapping ----------
    // Saved shortcuts: digit sequence -> channel NAME (keyed by name so a
    // channel-list update that reorders channels never breaks them; a
    // shortcut whose channel disappears is silently inactive).
    private var shortcuts: LinkedHashMap<String, String> = linkedMapOf()
    private lateinit var settingsPanel: LinearLayout
    private lateinit var settingsRowsBox: LinearLayout
    private lateinit var settingsStatus: TextView
    private var settingsVisible = false
    // Backup & Restore (v2.1.12): on API 23-28 the Downloads write/read
    // needs a runtime permission; the tapped action waits here while
    // the system permission prompt is answered.
    private var pendingStorageAction: (() -> Unit)? = null

    private data class ShortcutRow(var number: String, var channelName: String?)
    private var editRows = mutableListOf<ShortcutRow>()
    // The favourites-order editor dialog's list while that dialog is
    // open (v2.1.10); null otherwise. Lets the dialog's refresh/move
    // helpers reach the list without capturing it before it exists.
    private var orderListRef: ListView? = null
    private var rowNumViews = mutableListOf<TextView>()

    // Phone settings access: long-press (~3 s) on the list's category title.
    private val codePadRunnable = Runnable {
        if (listVisible && !settingsVisible) {
            hideList()
            showCodePad()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)

        // Playback log (v2.1.14): the first two entries of every run.
        // The audio-focus fact is code-proven (see the v2.1.14 diff
        // audit): neither this build nor the known-good v2.1.6 ever
        // calls setAudioAttributes / setHandleAudioFocus or touches
        // AudioManager, so Media3 cannot pause this player for audio
        // focus — if a PWR entry ever shows AUDIO_FOCUS_LOSS anyway,
        // that fact itself is the clue.
        plog("START", "app start — " +
            (if (savedInstanceState == null) "COLD process start" else "warm recreate") +
            " — Pranto TV 2.1.14 (vc19)")
        plog("AUDIO", "this app never requests or handles audio focus " +
            "(ExoPlayer default) — the player cannot pause itself for audio focus")

        favourites = (prefs.getStringSet("favs", emptySet()) ?: emptySet()).toMutableSet()
        loadShortcuts()
        loadFavOrder()
        loadCatOrder()

        channels = loadBestLocalList()
        // The single channel-list order (v2.1.16) — on the first
        // run of this version it migrates from the per-category
        // arrangement in effect (see loadListOrder).
        loadListOrder()
        // One-line dump of the persisted state this run actually
        // consumed (keys + sizes only), so an exported log shows
        // exactly what a post-restart run loaded vs a fresh install.
        plog("STATE", persistedStateDump())
        buildUi()

        player = createPlayer()
        playerView.player = player

        registerNetworkWatch()
        startWatchdog()
        startStallWatchdog()

        val startIdx = findStartChannel()
        // The deterministic start's arrival section (v2.1.16): a
        // start on the first favourite is a Favourites arrival;
        // otherwise the channel-list section. (Only the zap
        // starting slot reads this — the OSD always shows the
        // channel-list number, and digit jumps always resolve
        // in the channel list.)
        playChannel(startIdx, 0, contextSection =
            if (orderedFavouriteChannels().isNotEmpty()) "Favourites"
            else SECTION_CHANNELS)
        fetchRemoteList()
    }

    // The one player listener, kept as a field (not an anonymous
    // object inside onCreate) so the stall watchdog's player-rebuild
    // step (v2.1.13) can attach the very same listener to the fresh
    // player instance it creates.
    private val playerListener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            plog("ERROR", "code=${error.errorCode} (${playbackErrorName(error.errorCode)}) " +
                "msg=${error.message ?: "-"} cause=${error.cause?.message ?: "-"}")
            onStreamFailed()
        }
        override fun onRenderedFirstFrame() {
            firstFrameDone = true
            hideMessage()
            spinner.visibility = View.GONE
            val vf = player?.videoFormat
            val af = player?.audioFormat
            plog("FRAME", "first frame — video=" +
                (if (vf != null) "${vf.sampleMimeType} ${vf.width}x${vf.height}" else "?") +
                " audio=" + (af?.sampleMimeType ?: "?"))
        }
        override fun onPlaybackStateChanged(state: Int) {
            plog("PSTATE", playbackStateName(state))
            if (state == Player.STATE_READY) {
                firstFrameDone = true
                spinner.visibility = View.GONE
            } else if (state == Player.STATE_BUFFERING && !userPaused) {
                // rebuffering stall: show the wheel instead of a frozen/blank picture
                spinner.visibility = View.VISIBLE
            }
        }
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // v2.1.14: log EVERY change with its Media3 reason,
            // decoded. This is the single most decisive line in the
            // log: it names WHO dropped playWhenReady (user request,
            // remote control, end of media item, audio focus…) the
            // moment it happens.
            plog("PWR", "playWhenReady=$playWhenReady reason=${pwrReasonName(reason)} ($reason)" +
                (if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
                    " — UNEXPECTED: this app does not handle audio focus" else ""))
            // v2.1.10: the instant anything that is NOT the viewer
            // clears playWhenReady, undo it (posted, so the change
            // settles first). This is the airtight form of the v2.1.9
            // defence: v2.1.9 only recovered on window-focus return or
            // a 5 s watchdog tick, and only in READY/BUFFERING — a
            // pause landing in any other state, or one whose
            // focus-return event never comes (IME/system-overlay
            // churn on TV firmware), could still stick. The helper's
            // guards keep it silent for a deliberate pause (userPaused
            // is set first), for onStop (activityStarted is cleared
            // first) and when no stream is loaded.
            if (!playWhenReady) {
                handler.post { resumeIfExternallyPaused() }
            }
        }
    }

    private fun createPlayer(): ExoPlayer {
        return ExoPlayer.Builder(this, buildRenderersFactory()).build().also { p ->
            p.addListener(playerListener)
        }
    }

    // ---------- Playback log (v2.1.14) ----------
    // Evidence first. Three blind fix rounds (v2.1.10, v2.1.11-era,
    // v2.1.13) did not cure the field freeze — plays a few seconds,
    // then a TOTAL pause, on EVERY channel, repeatable by simply
    // re-selecting the channel, appearing only after a TV restart
    // (a fresh install plays fine). So this build records what the
    // player, the lifecycle, the network, the keys and the stall
    // watchdog actually do, into a ring of the last LOG_MAX_ENTRIES
    // events mirrored to a private file (playback_log.txt) after
    // every event — the tail survives process death and a TV
    // power-cycle, and Settings → "📋 Playback log" can show it and
    // save it to Downloads as PrantoTV-Log.txt. One freeze with this
    // log names its mechanism. Every logging call is wrapped so a
    // logging failure can never touch playback.
    private fun plog(tag: String, msg: String) {
        try {
            val now = System.currentTimeMillis()
            val line = "[" + DateFormat.format("HH:mm:ss.SSS", Date(now)) +
                " +${(now - processStartMs) / 1000}s] $tag $msg"
            synchronized(logLines) {
                ensureLogLoadedLocked()
                logLines.addLast(line)
                while (logLines.size > LOG_MAX_ENTRIES) logLines.removeFirst()
            }
            flushLogAsync()
        } catch (t: Throwable) { /* logging must never crash playback */ }
    }

    // First use in a process: pull the previous run's tail in, so
    // the file (and the viewer) shows the run that froze, not just
    // the run that exported it.
    private fun ensureLogLoadedLocked() {
        if (logFileLoaded) return
        logFileLoaded = true
        try {
            val f = File(filesDir, LOG_FILE_NAME)
            if (f.exists()) {
                f.readLines().takeLast(LOG_MAX_ENTRIES).forEach { logLines.addLast(it) }
            }
        } catch (t: Throwable) { }
    }

    private fun flushLogAsync() {
        try {
            val snapshot = synchronized(logLines) { ArrayList(logLines) }
            logExecutor.execute {
                try {
                    File(filesDir, LOG_FILE_NAME)
                        .writeText(snapshot.joinToString("\n") + "\n")
                } catch (t: Throwable) { }
            }
        } catch (t: Throwable) { }
    }

    private fun playbackLogText(): String = try {
        synchronized(logLines) {
            ensureLogLoadedLocked()
            logLines.joinToString("\n")
        }
    } catch (t: Throwable) { "" }

    private fun playbackStateName(state: Int): String = when (state) {
        Player.STATE_IDLE -> "IDLE"
        Player.STATE_BUFFERING -> "BUFFERING"
        Player.STATE_READY -> "READY"
        Player.STATE_ENDED -> "ENDED"
        else -> "STATE_$state"
    }

    private fun pwrReasonName(reason: Int): String = when (reason) {
        Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> "USER_REQUEST"
        Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "AUDIO_FOCUS_LOSS"
        Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "AUDIO_BECOMING_NOISY"
        Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> "REMOTE_CONTROL"
        Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> "END_OF_MEDIA_ITEM"
        Player.PLAY_WHEN_READY_CHANGE_REASON_SUPPRESSED_TOO_LONG -> "SUPPRESSED_TOO_LONG"
        else -> "REASON_$reason"
    }

    private fun playbackErrorName(code: Int): String = when (code) {
        PlaybackException.ERROR_CODE_UNSPECIFIED -> "UNSPECIFIED"
        PlaybackException.ERROR_CODE_REMOTE_ERROR -> "REMOTE_ERROR"
        PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> "BEHIND_LIVE_WINDOW"
        PlaybackException.ERROR_CODE_TIMEOUT -> "TIMEOUT"
        PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK -> "FAILED_RUNTIME_CHECK"
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED -> "IO_UNSPECIFIED"
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> "IO_NETWORK_CONNECTION_FAILED"
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "IO_NETWORK_CONNECTION_TIMEOUT"
        PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE -> "IO_INVALID_HTTP_CONTENT_TYPE"
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "IO_BAD_HTTP_STATUS"
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "IO_FILE_NOT_FOUND"
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> "IO_NO_PERMISSION"
        PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED -> "IO_CLEARTEXT_NOT_PERMITTED"
        PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE -> "IO_READ_POSITION_OUT_OF_RANGE"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> "PARSING_CONTAINER_MALFORMED"
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> "PARSING_MANIFEST_MALFORMED"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> "PARSING_CONTAINER_UNSUPPORTED"
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED -> "PARSING_MANIFEST_UNSUPPORTED"
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> "DECODER_INIT_FAILED"
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED -> "DECODER_QUERY_FAILED"
        PlaybackException.ERROR_CODE_DECODING_FAILED -> "DECODING_FAILED"
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED -> "AUDIO_TRACK_INIT_FAILED"
        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED -> "AUDIO_TRACK_WRITE_FAILED"
        PlaybackException.ERROR_CODE_DRM_UNSPECIFIED -> "DRM_UNSPECIFIED"
        PlaybackException.ERROR_CODE_DRM_PROVISIONING_FAILED -> "DRM_PROVISIONING_FAILED"
        PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED -> "DRM_LICENSE_ACQUISITION_FAILED"
        PlaybackException.ERROR_CODE_DRM_DISALLOWED_OPERATION -> "DRM_DISALLOWED_OPERATION"
        PlaybackException.ERROR_CODE_DRM_SYSTEM_ERROR -> "DRM_SYSTEM_ERROR"
        PlaybackException.ERROR_CODE_DRM_DEVICE_REVOKED -> "DRM_DEVICE_REVOKED"
        PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED -> "DRM_LICENSE_EXPIRED"
        else -> "ERROR_$code"
    }

    private fun keyName(keyCode: Int): String =
        try { KeyEvent.keyCodeToString(keyCode) } catch (t: Throwable) { "KEY_$keyCode" }

    // One line describing the persisted state this run consumed.
    // EVERY persisted input of the app (v2.1.14 audit): the "iptv2"
    // SharedPreferences keys favs / favOrder_v1 / shortcuts_v1 /
    // catOrder_v1 / lastName, and the cached list file
    // filesDir/channels.m3u. Nothing else is read at start (backups
    // and this log are write-only at start; a backup is read only
    // when Pranto taps Restore in Settings).
    private fun persistedStateDump(): String {
        val cache = File(filesDir, "channels.m3u")
        val cacheInfo = if (cache.exists()) "${cache.length()}B" else "absent"
        val co = catOrder.entries.joinToString(",") { "${it.key}:${it.value.size}" }
        return "persisted state consumed: favs=${favourites.size} " +
            "favOrder=${favOrder.size} shortcuts=${shortcuts.size} " +
            "catOrder={$co} lastName=${prefs.getString("lastName", null) ?: "none"} " +
            "cachedListFile=$cacheInfo channelsLoaded=${channels.size} " +
            "userPaused=$userPaused activityStarted=$activityStarted"
    }

    // The networkDown flag gates ALL THREE recovery systems (the
    // instant-resume net, the 5 s watchdog, the stall watchdog). If
    // an onAvailable is ever missed, the flag would stay true for
    // the rest of the process and silently disarm every defence —
    // so wherever a defence is about to stand down for it, the flag
    // is cross-checked against the system's own view first. A stale
    // flag is cleared (and logged), never trusted.
    private fun correctStaleNetworkFlag(where: String) {
        if (!networkDown) return
        val up = try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        } catch (t: Throwable) { false }
        if (up) {
            networkDown = false
            plog("NET", "networkDown flag was STALE at $where — the system " +
                "reports a usable network; flag cleared, defences re-armed")
        }
    }

    // ---------- Player setup ----------

    // Decoder choice is DEVICE-AWARE (v2.1.6):
    //
    // PHONE — some cheap phone hardware video decoders corrupt certain
    // streams (the picture turns green or breaks into glitch bands while
    // the sound stays fine; one interlaced MPEG-2 channel showed a blank
    // picture). Phones have strong CPUs, so prefer a SOFTWARE video
    // decoder whenever the device has one. This is field-proven on the
    // phone since v2.1 — do not change it.
    //
    // TV — a TV box's CPU is far too weak to software-decode these streams
    // at full rate, so the phone rule made EVERY channel lag/stutter on
    // the TV (v2.1.5 field test). On a TV, keep the platform's default
    // decoder order, which puts the HARDWARE decoder first.
    //
    // On BOTH, decoder fallback stays ON (setEnableDecoderFallback), so if
    // the first-choice decoder fails on a stream — e.g. a TV chip that
    // cannot handle an interlaced MPEG-2 channel — the player retries with
    // the next decoder in the list (software included) instead of showing
    // a broken/blank picture. No manual step, no error dialog.
    private fun isSoftwareDecoder(name: String): Boolean {
        val n = name.lowercase()
        return n.startsWith("omx.google.") || n.startsWith("c2.android.") ||
            n.contains("software") || n.contains(".sw.") || n.endsWith(".sw")
    }

    // TV detection: the leanback system feature, or UiModeManager reporting
    // a television UI mode. Either one is enough.
    private val isTvDevice: Boolean by lazy {
        val hasLeanback = try {
            packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        } catch (e: Exception) { false }
        val uiModeTv = try {
            val um = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
            um?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        } catch (e: Exception) { false }
        hasLeanback || uiModeTv
    }

    private fun buildRenderersFactory(): DefaultRenderersFactory {
        // TV: hardware first (default platform order). Phone: software first.
        val preferSoftware = !isTvDevice
        val selector = object : MediaCodecSelector {
            override fun getDecoderInfos(
                mimeType: String,
                requiresSecureDecoder: Boolean,
                requiresTunnelingDecoder: Boolean
            ): List<MediaCodecInfo> {
                val infos = MediaCodecSelector.DEFAULT.getDecoderInfos(
                    mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
                if (!MimeTypes.isVideo(mimeType)) return infos
                if (!preferSoftware) return infos
                if (infos.none { isSoftwareDecoder(it.name) }) return infos
                return infos.sortedWith(
                    compareBy { if (isSoftwareDecoder(it.name)) 0 else 1 })
            }
        }
        return DefaultRenderersFactory(this)
            .setEnableDecoderFallback(true)
            .setMediaCodecSelector(selector)
    }

    // ---------- UI ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // Big group-switch button for the list header. Tappable on touchscreens,
    // focusable + OK-activatable with a TV remote; after activation focus
    // returns to the channel list so D-pad focus is never trapped here.
    private fun navButton(glyph: String, delta: Int): TextView {
        val bg = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused),
                ColorDrawable(Color.parseColor("#42A5F5")))
            addState(intArrayOf(android.R.attr.state_pressed),
                ColorDrawable(Color.parseColor("#42A5F5")))
            addState(intArrayOf(), ColorDrawable(Color.parseColor("#2A3646")))
        }
        return TextView(this).apply {
            text = glyph
            setTextColor(Color.WHITE)
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = bg
            isFocusable = true
            isClickable = true
            contentDescription = if (delta < 0) "Previous group" else "Next group"
            setOnClickListener {
                switchGroup(delta)
                listView.requestFocus()
            }
        }
    }

    private fun buildUi() {
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        playerView = PlayerView(this).apply {
            useController = false
            setBackgroundColor(Color.BLACK)
        }
        root.addView(playerView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        osdView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 44f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#B0000000"))
            setPadding(dp(28), dp(14), dp(28), dp(14))
            visibility = View.GONE
        }
        root.addView(osdView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; topMargin = dp(36) })

        msgView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 32f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#B0000000"))
            setPadding(dp(30), dp(18), dp(30), dp(18))
            visibility = View.GONE
        }
        root.addView(msgView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.CENTER })

        // big loading wheel: shown while a channel loads or rebuffers,
        // so the screen never just sits blank black
        spinner = ProgressBar(this).apply { visibility = View.GONE }
        root.addView(spinner, FrameLayout.LayoutParams(dp(150), dp(150)).apply {
            gravity = Gravity.CENTER
        })

        // big paused indicator, stays on screen while the viewer has paused
        pauseView = TextView(this).apply {
            text = "⏸  Paused"
            setTextColor(Color.WHITE)
            textSize = 40f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#B0000000"))
            setPadding(dp(30), dp(18), dp(30), dp(18))
            visibility = View.GONE
        }
        root.addView(pauseView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.CENTER })

        // channel list panel
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#E612171F"))
            setPadding(dp(16), dp(16), dp(16), dp(16))
            visibility = View.GONE
        }
        // header row: big ◀ group title ▶ — tappable on phones, remote-focusable on TV
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerRow.addView(navButton("◀", -1), LinearLayout.LayoutParams(dp(72), dp(64)))
        groupTitle = TextView(this).apply {
            setTextColor(Color.parseColor("#FFD54F"))
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(8), 0)
            // Hidden phone route into Settings: hold the category title for
            // ~3 s -> numeric keypad -> type the settings code. Nothing on
            // screen hints at it, so it can't be stumbled into by accident.
            setOnTouchListener { _, ev ->
                when (ev.action) {
                    MotionEvent.ACTION_DOWN -> {
                        handler.removeCallbacks(codePadRunnable)
                        handler.postDelayed(codePadRunnable, 3000)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        handler.removeCallbacks(codePadRunnable)
                }
                false
            }
        }
        headerRow.addView(groupTitle, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(navButton("▶", 1), LinearLayout.LayoutParams(dp(72), dp(64)))
        panel.addView(headerRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(6) })

        // Search box (v2.1.7, final design): a permanent row at the TOP
        // of the list panel, above the category header — part of the
        // list view, not a separate screen and NOT a header button (a
        // focusable header button would sit in the TV focus path; this
        // box is only ever reached via a remote search-trigger key, by
        // moving focus up from the list, or by tapping it on a phone).
        // The normal OK-open never lands here: showList() focuses the
        // channel rows exactly as before. Typing filters channels by
        // name across ALL categories into the list below (OK plays,
        // hold OK toggles favourite — the unchanged handlers just read
        // groupChannels); clearing the text restores the current
        // category's list.
        searchBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        searchField = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#8A94A6"))
            hint = "Search channels…"
            textSize = 22f
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1B2531"))
                setStroke(dp(1), Color.parseColor("#3A4A5F"))
                cornerRadius = dp(8).toFloat()
            }
            // While the box has focus the on-screen keyboard must not
            // cover the results list; restored when focus leaves it.
            setOnFocusChangeListener { _, hasFocus ->
                window.setSoftInputMode(
                    if (hasFocus) WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    else WindowManager.LayoutParams.SOFT_INPUT_ADJUST_UNSPECIFIED)
            }
            // Never trap remote focus inside the text field (same escape
            // pattern as the number-pad field): arrows at the text edges,
            // and Up/Down, hand focus to the neighbouring control — Down
            // lands in the results list.
            setOnKeyListener { v, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                val dir = when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT ->
                        if (selectionStart == 0) View.FOCUS_LEFT
                        else return@setOnKeyListener false
                    KeyEvent.KEYCODE_DPAD_RIGHT ->
                        if (selectionEnd == (text?.length ?: 0)) View.FOCUS_RIGHT
                        else return@setOnKeyListener false
                    KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
                    KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
                    else -> return@setOnKeyListener false
                }
                val next = v.focusSearch(dir)
                if (next != null && next !== v) {
                    next.requestFocus()
                    true
                } else false
            }
            // Keyboard Done = finished typing: drop into the results list.
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    hideKeyboard()
                    focusListRow()
                    true
                } else false
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (suppressSearchWatch || !listVisible) return
                    searchQuery = s?.toString()?.trim() ?: ""
                    if (searchQuery.isEmpty()) {
                        // Filter cleared: back to the current category.
                        searchActive = false
                        refreshGroup(selectCurrent = false)
                    } else {
                        searchActive = true
                        refreshSearchResults()
                    }
                }
            })
        }
        searchBar.addView(searchField, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // Index 0 = above the category header row added just before.
        panel.addView(searchBar, 0)

        panelHint = TextView(this).apply {
            text = "◀ ▶ = group • Hold OK = ★ / reorder options • Coloured button = Favourites • Info / Menu key = search"
            setTextColor(Color.parseColor("#8A94A6"))
            textSize = 16f
            setPadding(dp(6), 0, 0, dp(8))
        }
        panelHintDefault = panelHint.text.toString()
        panel.addView(panelHint)

        // Action bar (v2.1.20): the ★ favourite toggle and the
        // drag-handle reorder icon for the row in ACTION MODE,
        // shown as a bar between the hint and the list. In
        // v2.1.19 this strip was built INSIDE every list row
        // (hand-built row containers); v2.1.20 takes it out of
        // the rows entirely — the rows are the plain framework
        // TextViews of v2.1.18 again, and the strip is a single
        // panel child, added with the same panel.addView pattern
        // as the search bar and the hint. The bar is GONE unless
        // a row is in action mode; updateActionBar() is the only
        // writer of its visibility. The icons are never
        // focusable — the ListView keeps real focus, and the
        // icon "focus" is the actionFocus highlight driven from
        // dispatchKeyEvent. (Touch can tap the icons directly.)
        actionStarView = TextView(this).apply {
            textSize = 30f
            gravity = Gravity.CENTER
            isFocusable = false
            isFocusableInTouchMode = false
            contentDescription = "Favourite"
            setOnClickListener {
                if (actionPos >= 0) activateActionStar(actionPos)
            }
        }
        actionHandleView = ImageView(this).apply {
            setImageResource(R.drawable.ic_drag_handle)
            setColorFilter(Color.WHITE)
            contentDescription = "Reorder"
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener {
                if (actionPos >= 0) activateActionReorder(actionPos)
            }
        }
        actionBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(4), dp(6), dp(4))
            visibility = View.GONE
            addView(actionStarView, LinearLayout.LayoutParams(dp(56), dp(56)).apply {
                rightMargin = dp(6)
            })
            addView(actionHandleView, LinearLayout.LayoutParams(dp(56), dp(56)))
            addView(TextView(this@MainActivity).apply {
                text = "◀ ▶ choose • OK = do it • Back = hide"
                setTextColor(Color.parseColor("#8A94A6"))
                textSize = 15f
                setPadding(dp(12), 0, 0, 0)
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        panel.addView(actionBar)

        adapter = object : ArrayAdapter<Channel>(this, android.R.layout.simple_list_item_1, mutableListOf()) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                // Row rendering (v2.1.20): the v2.1.18 framework
                // TextView row, verbatim. v2.1.19 rebuilt every row
                // by hand — a LinearLayout container carrying the
                // action strip — the only view-hierarchy
                // construction in that build, and v2.1.19 shipped
                // a field-confirmed regression: black video with
                // audio playing on every channel, clearing only
                // when the process restarted. The strip now lives
                // in the panel-level action bar (see buildUi);
                // nothing but this TextView is ever built for a
                // row, exactly as in v2.1.18.
                val v = super.getView(position, convertView, parent) as TextView
                val ch = getItem(position)!!
                // Row text — ONE number space (v2.1.17): the number
                // is the channel's position in the ONE channel list,
                // in every section — while browsing All Channels the
                // adapter holds that list in order, so the row
                // position IS the number; in the Favourites section
                // and in search results the number is looked up in
                // the channel list, so a favourite shows the same
                // number here as everywhere else (it is also the
                // number to type to reach it). All Channels and
                // search rows: "<number>  <★ if favourite><name>
                // (<tag>)". Favourites-section rows lead with the
                // star instead — "★<number> - <name> (<tag>)" since
                // v2.1.18 (the ★rank format described below; in
                // v2.1.17 it was "★ <number>  <name> (<tag>)"). The
                // tag is the channel's own type from the m3u group
                // — permanent; only the number moves when the list
                // is reordered.
                //
                // TOP BLOCK (v2.1.18): the combined list's first
                // favTopCount rows ARE the favourites (positions
                // 1..favTopCount), and in All Channels they read
                // "★<pos> - <name> (<tag>)" — the ★rank IS the
                // position number: the same number digits resolve
                // and the readout shows. There is exactly one
                // number space, so nothing can collide — position
                // = digits, ★ = "this position is a favourite",
                // shortcut = assigned keys. Below the block no
                // favourites exist, so plain rows never carry a ★.
                val topBlockRow = !searchActive && currentGroup == SECTION_CHANNELS &&
                    position < favTopCount
                val num = if (!searchActive && currentGroup == SECTION_CHANNELS) position + 1
                          else effectiveChannels().indexOf(ch) + 1
                val star = if (favourites.contains(ch.name)) "★ " else ""
                val tag = if (ch.group.isNotBlank()) " (${ch.group})" else ""
                v.text = when {
                    topBlockRow -> "★${position + 1} - ${ch.name}$tag"
                    // Favourites-section rows (v2.1.18): the same
                    // ★rank format — the number is the channel's
                    // combined position (looked up above), which
                    // for a favourite equals its favourites rank.
                    !searchActive && currentGroup == "Favourites" -> "★$num - ${ch.name}$tag"
                    else -> "$num.  $star${ch.name}$tag"
                }
                v.setTextColor(Color.WHITE)
                v.textSize = 27f
                v.setPadding(dp(14), dp(15), dp(14), dp(15))
                return v
            }
        }
        listView = ListView(this).apply {
            adapter = this@MainActivity.adapter
            selector = ColorDrawable(Color.parseColor("#6642A5F5"))
            divider = null
            isFocusable = true
            setOnItemClickListener { _, _, pos, _ ->
                // Row actions own plain clicks while open (v2.1.19):
                // a tap during an in-list grab drops the row where
                // it is; a tap while action mode is open just
                // closes the mode. Neither plays a channel — on a
                // remote these paths never see a click at all,
                // because dispatchKeyEvent consumes OK while a mode
                // is open; this guard is the touch twin.
                if (listGrabPos >= 0) { dropListGrab(); return@setOnItemClickListener }
                if (actionPos >= 0) { exitActionMode(); return@setOnItemClickListener }
                val ch = groupChannels.getOrNull(pos) ?: return@setOnItemClickListener
                hideList()
                // Picked from the section on screen: that section is
                // the channel's arrival context (v2.1.16) — only
                // the zap starting slot reads it. Search results
                // pass no context, which defaults to the
                // channel-list section.
                playChannel(channels.indexOf(ch), 0,
                    contextSection = if (searchActive) null else currentGroup)
            }
            setOnItemLongClickListener { _, _, pos, _ ->
                val ch = groupChannels.getOrNull(pos) ?: return@setOnItemLongClickListener true
                if (searchActive) {
                    // Search results keep the direct hold-OK toggle
                    // they have always had (unchanged in v2.1.19).
                    toggleFavourite(ch)
                } else {
                    // v2.1.19: hold-OK in a list row — All Channels
                    // AND the Favourites section alike — now opens
                    // the row's ACTION MODE (★ toggle + drag-handle
                    // reorder in the action bar) instead of acting
                    // directly. The hold itself changes NOTHING:
                    // on a TV with a slow/sticky remote an
                    // accidental hold costs one Back press, never a
                    // lost favourite (the v2.1.13 accident that
                    // removed editor-opening from this gesture is
                    // designed out the same way — the deliberate
                    // step moved INTO the list: Right onto the
                    // icons, then OK on one). This replaces both
                    // old behaviours (direct toggle in the home
                    // sections; open-the-editor in Favourites). The
                    // Settings editors remain as the other route.
                    enterActionMode(pos)
                }
                true
            }
        }
        // Horizontal swipe on the list = change group (touchscreen way to do
        // what Left/Right does on a remote). Only a clear, fast, strongly
        // horizontal fling is consumed; everything else returns false so
        // vertical scrolling, clicks and long-presses work exactly as before.
        val listGestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (e1 == null) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                val adx = kotlin.math.abs(dx)
                val ady = kotlin.math.abs(dy)
                if (adx > dp(120) && adx > ady * 2 && kotlin.math.abs(vx) > 300) {
                    if (dx < 0) switchGroup(1) else switchGroup(-1)
                    return true
                }
                return false
            }
        })
        listView.setOnTouchListener { _, ev -> listGestures.onTouchEvent(ev) }
        panel.addView(listView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(panel, FrameLayout.LayoutParams(dp(560), ViewGroup.LayoutParams.MATCH_PARENT))

        buildSettingsPanel(root)

        setContentView(root)

        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (listVisible) hideList() else showList()
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (!listVisible) togglePause("double-tap")
                return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (listVisible || e1 == null) return false
                val dy = e2.y - e1.y
                if (kotlin.math.abs(dy) > 120 && kotlin.math.abs(vy) > 200) {
                    if (dy < 0) zap(1) else zap(-1)
                    return true
                }
                return false
            }
        })
        playerView.setOnTouchListener { _, ev -> gestures.onTouchEvent(ev); true }
    }

    // ---------- Hidden settings (remapping) ----------

    private fun settingsBtn(text: String): TextView {
        val bg = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused),
                ColorDrawable(Color.parseColor("#42A5F5")))
            addState(intArrayOf(android.R.attr.state_pressed),
                ColorDrawable(Color.parseColor("#42A5F5")))
            addState(intArrayOf(), ColorDrawable(Color.parseColor("#2A3646")))
        }
        return TextView(this).apply {
            this.text = text
            setTextColor(Color.WHITE)
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = bg
            isFocusable = true
            isClickable = true
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
    }

    private fun buildSettingsPanel(root: FrameLayout) {
        settingsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F212171F"))
            setPadding(dp(18), dp(18), dp(18), dp(18))
            visibility = View.GONE
        }
        val title = TextView(this).apply {
            text = "Settings — Remote Shortcuts"
            setTextColor(Color.parseColor("#FFD54F"))
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(4))
        }
        settingsPanel.addView(title)
        val hint = TextView(this).apply {
            text = "Give a channel a number. Pressing that number while watching jumps straight to it."
            setTextColor(Color.parseColor("#8A94A6"))
            textSize = 16f
            setPadding(0, 0, 0, dp(10))
        }
        settingsPanel.addView(hint)

        settingsRowsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(settingsRowsBox) }
        settingsPanel.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        settingsStatus = TextView(this).apply {
            setTextColor(Color.parseColor("#FF8A80"))
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(8), 0, dp(4))
        }
        settingsPanel.addView(settingsStatus)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        val addBtn = settingsBtn("＋ Add shortcut")
        addBtn.setOnClickListener {
            editRows.add(ShortcutRow("", null))
            rebuildSettingsRows()
            rowNumViews.lastOrNull()?.requestFocus()
        }
        btnRow.addView(addBtn, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
        val saveBtn = settingsBtn("Save")
        saveBtn.setOnClickListener { saveSettings() }
        btnRow.addView(saveBtn, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
        val cancelBtn = settingsBtn("Cancel")
        cancelBtn.setOnClickListener { closeSettings() }
        btnRow.addView(cancelBtn, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        settingsPanel.addView(btnRow)

        // Favourites order editor entry (v2.1.10): its own dialog with
        // its own Save — the favourites order is independent of the
        // shortcut rows above and of their Save button.
        val orderBtn = settingsBtn("★  Reorder favourites")
        orderBtn.setOnClickListener { showFavOrderEditor() }
        settingsPanel.addView(orderBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })

        // Channel-list order (v2.1.16): ONE plain list, arranged
        // with the same grab-and-move editor (no category picker —
        // there are no category sections anymore). His order then
        // governs the list, the numbers, digit jumps and zapping
        // everywhere.
        val catOrderBtn = settingsBtn("Reorder channel list")
        catOrderBtn.setOnClickListener { showChannelListOrderEditor() }
        settingsPanel.addView(catOrderBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })

        // Backup & Restore (v2.1.12): export/import the whole personal
        // setup (favourites + their order + shortcuts + last channel)
        // as one small JSON file in Downloads. Settings-only actions —
        // nothing outside this panel changes, and there is no
        // auto-import anywhere.
        val backupBtn = settingsBtn("💾  Backup settings")
        backupBtn.setOnClickListener { exportBackup() }
        settingsPanel.addView(backupBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        val restoreBtn = settingsBtn("📥  Restore settings")
        restoreBtn.setOnClickListener { importBackup() }
        settingsPanel.addView(restoreBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })

        // Playback log (v2.1.14): view the evidence log and save it
        // to Downloads as PrantoTV-Log.txt (same storage route as
        // Backup). Read-only — viewing/exporting never touches
        // playback or settings.
        val logBtn = settingsBtn("📋  Playback log")
        logBtn.setOnClickListener { showPlaybackLog() }
        settingsPanel.addView(logBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })

        root.addView(settingsPanel, FrameLayout.LayoutParams(
            dp(660), ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun loadShortcuts() {
        shortcuts.clear()
        val raw = prefs.getString("shortcuts_v1", "") ?: ""
        for (line in raw.lines()) {
            val parts = line.split("|", limit = 2)
            if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                shortcuts[parts[0].trim()] = parts[1].trim()
            }
        }
    }

    private fun persistShortcuts() {
        val raw = shortcuts.entries.joinToString("\n") { "${it.key}|${it.value}" }
        prefs.edit().putString("shortcuts_v1", raw).apply()
    }

    // Favourites order storage (v2.1.10): channel names, one per line,
    // in prefs key "favOrder_v1" — the same plain-text style as
    // shortcuts_v1. Purely additive: the "favs" set is unchanged, so
    // existing favourites migrate cleanly (with no saved order, the
    // display order below is the old main-list order).
    private fun loadFavOrder() {
        favOrder = (prefs.getString("favOrder_v1", "") ?: "")
            .lines().map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
    }

    private fun persistFavOrder() {
        prefs.edit().putString("favOrder_v1", favOrder.joinToString("\n")).apply()
    }

    // Custom category order storage (v2.1.13): one JSON object in
    // prefs key "catOrder_v1" — { "News": [names…], "Sports": […] } —
    // the same org.json style the backup file uses. A category with
    // no saved order simply follows the channels.m3u order.
    private fun loadCatOrder() {
        catOrder.clear()
        try {
            val raw = prefs.getString("catOrder_v1", "") ?: ""
            if (raw.isNotBlank()) {
                val obj = JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val arr = obj.optJSONArray(k) ?: continue
                    val list = jsonStringList(arr) ?: continue
                    catOrder[k] = list.toMutableList()
                }
            }
        } catch (e: Exception) { catOrder.clear() }
    }

    private fun persistCatOrder() {
        val obj = JSONObject()
        for ((g, names) in catOrder) {
            val a = JSONArray()
            for (n in names) a.put(n)
            obj.put(g, a)
        }
        prefs.edit().putString("catOrder_v1", obj.toString()).apply()
    }

    // Channel-list order storage (v2.1.16): channel names, one per
    // line, in prefs key "listOrder_v1" — the same plain-text style
    // as favOrder_v1. On the FIRST run of v2.1.16 the key is absent:
    // the single list is then seeded from the arrangement in effect
    // at that moment — the categories in their fixed GROUP_ORDER
    // sequence, each in its catOrder_v1 effective order (exactly
    // what the old flattened pipeline showed) — and persisted, so
    // his existing arrangement carries over unchanged and the
    // per-category orders are never consulted again.
    private fun loadListOrder() {
        if (prefs.contains("listOrder_v1")) {
            listOrder = (prefs.getString("listOrder_v1", "") ?: "")
                .lines().map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        } else {
            listOrder = legacyEffectiveChannels().map { it.name }.toMutableList()
            persistListOrder()
        }
    }

    private fun persistListOrder() {
        prefs.edit().putString("listOrder_v1", listOrder.joinToString("\n")).apply()
    }

    private fun invalidateOrderCache() { effCache = null; plainCache = null }

    // One category's channels in its catOrder_v1 effective order:
    // his saved order first (names no longer in the category drop
    // out silently), then any channel not yet in the saved order
    // appended in channels.m3u order. LEGACY since v2.1.16 — read
    // only by legacyEffectiveChannels() below, for the one-time
    // listOrder_v1 migration.
    private fun categoryChannels(group: String): List<Channel> {
        val inGroup = channels.filter { it.group == group }
        if (inGroup.isEmpty()) return inGroup
        val saved = catOrder[group] ?: return inGroup
        val byName = inGroup.associateBy { it.name }
        val added = mutableSetOf<String>()
        val result = mutableListOf<Channel>()
        for (name in saved) {
            val ch = byName[name]
            if (ch != null && added.add(name)) result.add(ch)
        }
        for (ch in inGroup) if (added.add(ch.name)) result.add(ch)
        return result
    }

    // The pre-v2.1.16 ordered pipeline (v2.1.13): every channel, in
    // category order (GROUP_ORDER, Favourites excluded — it was a
    // virtual section, not a category), each category in its
    // catOrder_v1 effective order. Kept ONLY to seed the one-time
    // listOrder_v1 migration in loadListOrder() — nothing else
    // reads it, so the migrated list is pixel-for-pixel the
    // arrangement the old pipeline produced.
    private fun legacyEffectiveChannels(): List<Channel> {
        val result = mutableListOf<Channel>()
        for (g in GROUP_ORDER) {
            if (g == "Favourites") continue
            result.addAll(categoryChannels(g))
        }
        // Safety net for any group outside GROUP_ORDER (none in the
        // shipped list): those channels keep their m3u order at the
        // end rather than vanishing.
        for (ch in channels) if (!result.contains(ch)) result.add(ch)
        return result
    }

    // The plain merge (v2.1.16): every channel in HIS listOrder_v1
    // sequence — the saved names first (names no longer in the
    // list drop out silently), then any channel not in the saved
    // order appended in channels.m3u order, so a list update never
    // loses his arrangement and new channels land at the end.
    // Since v2.1.18 this supplies the NON-FAVOURITE SEGMENT's
    // order (and the favourites tail order) — the app-facing list
    // is effectiveChannels() below.
    private fun plainOrderChannels(): List<Channel> {
        plainCache?.let { return it }
        val byName = channels.associateBy { it.name }
        val added = mutableSetOf<String>()
        val result = mutableListOf<Channel>()
        for (name in listOrder) {
            val ch = byName[name]
            if (ch != null && added.add(name)) result.add(ch)
        }
        for (ch in channels) if (added.add(ch.name)) result.add(ch)
        plainCache = result
        return result
    }

    // THE channel list (v2.1.18): ONE combined list — the
    // favourites first, in favOrder_v1 order (the exact
    // orderedFavouriteChannels() computation), then every
    // non-favourite in plain listOrder sequence (favourites
    // filtered out of that segment). Each channel appears exactly
    // once, and its number is purely its position here: the
    // channel-list display, the row/OSD numbers, the digit jumps,
    // search ordering and the zap walk all read THIS — never the
    // raw parsed list. A newly favourited channel leaves its
    // plain slot and joins the end of the top block (per
    // favOrder); an unfavourited one re-enters the segment at its
    // listOrder position. Migration from v2.1.17 is automatic —
    // the same two prefs keys, read by this rule; no new keys.
    private fun effectiveChannels(): List<Channel> {
        effCache?.let { return it }
        val favs = orderedFavouriteChannels()
        val favNames = favs.map { it.name }.toSet()
        val result = mutableListOf<Channel>()
        result.addAll(favs)
        for (ch in plainOrderChannels()) if (ch.name !in favNames) result.add(ch)
        effCache = result
        return result
    }

    // ---------- Backup & Restore (v2.1.12) ----------
    // One small human-readable JSON file, PrantoTV-Backup.json, in the
    // public Downloads folder:
    //   { "app": "PrantoTV", "format": 1,
    //     "favourites":    [channel names, in display order],
    //     "favouriteOrder":[channel names, the favOrder_v1 list],
    //     "shortcuts":     {"5": "Zee Bangla", ...},
    //     "categoryOrder": {"News": [names…], ...}   (v2.1.13, optional),
    //     "listOrder":     [channel names, the listOrder_v1 list]  (v2.1.16, optional),
    //     "lastChannel":   "Zee Bangla"        (omitted if none) }
    // Export reads the live in-memory state; import validates the
    // whole file BEFORE touching anything, then replaces favourites,
    // order and shortcuts in one go — a damaged file changes nothing.

    private fun buildBackupJson(): String {
        val root = JSONObject()
        root.put("app", BACKUP_APP_TAG)
        root.put("format", BACKUP_FORMAT)
        // Favourites in the order the Favourites section shows them;
        // any favourite whose channel is (temporarily) missing from
        // the list is appended after, so the backup stays complete.
        val orderedNames = orderedFavouriteChannels().map { it.name }
        val favArr = JSONArray()
        for (n in orderedNames) favArr.put(n)
        for (n in favourites.filter { it !in orderedNames }.sorted()) favArr.put(n)
        root.put("favourites", favArr)
        val ordArr = JSONArray()
        for (n in favOrder) ordArr.put(n)
        root.put("favouriteOrder", ordArr)
        val scObj = JSONObject()
        for ((num, name) in shortcuts) scObj.put(num, name)
        root.put("shortcuts", scObj)
        // Custom per-category order (v2.1.13), optional on import:
        // backups written before this field existed restore exactly
        // as before.
        val coObj = JSONObject()
        for ((g, names) in catOrder) {
            val a = JSONArray()
            for (n in names) a.put(n)
            coObj.put(g, a)
        }
        root.put("categoryOrder", coObj)
        // The single channel-list order (v2.1.16), optional on
        // import like categoryOrder: backups written before this
        // field existed restore exactly as before.
        val loArr = JSONArray()
        for (n in listOrder) loArr.put(n)
        root.put("listOrder", loArr)
        val last = prefs.getString("lastName", null)
        if (!last.isNullOrBlank()) root.put("lastChannel", last)
        return root.toString(2)
    }

    // Runs `action` with legacy storage access settled: API 29+ needs
    // no permission (MediaStore / app-specific dir); API 21-22 granted
    // the manifest permissions at install; API 23-28 may need the
    // runtime prompt, in which case the action waits in
    // pendingStorageAction until onRequestPermissionsResult.
    private fun withStorageAccess(write: Boolean, action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 29) { action(); return }
        val needed = if (write) Manifest.permission.WRITE_EXTERNAL_STORAGE
                     else Manifest.permission.READ_EXTERNAL_STORAGE
        if (Build.VERSION.SDK_INT < 23) {
            // Install-time permission era: granted via the manifest.
            if (checkPermission(needed, android.os.Process.myPid(), android.os.Process.myUid())
                == PackageManager.PERMISSION_GRANTED) action()
            else settingsStatus.text = "Storage is not available on this device."
            return
        }
        if (checkSelfPermission(needed) == PackageManager.PERMISSION_GRANTED) { action(); return }
        // Ask for the whole storage group at once (the two permissions
        // are one group on API 23-28), so the other direction does not
        // prompt again later.
        pendingStorageAction = action
        requestPermissions(arrayOf(
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_STORAGE_BACKUP)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>,
                                            grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_STORAGE_BACKUP) return
        val action = pendingStorageAction
        pendingStorageAction = null
        val granted = grantResults.any { it == PackageManager.PERMISSION_GRANTED }
        if (granted && action != null) action()
        else if (action != null) settingsStatus.text =
            "Storage permission was not allowed — Backup & Restore needs it on this Android version."
    }

    private fun exportBackup() {
        settingsStatus.text = ""
        withStorageAccess(write = true) {
            val json = buildBackupJson()
            thread {
                val result = writeBackupToDownloads(json)
                    ?: writeBackupToAppFolder(json)
                    ?: "Backup failed — no storage was available on this device."
                handler.post { settingsStatus.text = result }
            }
        }
    }

    // API 29+: MediaStore Downloads (an existing backup is overwritten
    // in place, never duplicated). API 21-28: the legacy public
    // Downloads file. Returns the success message, or null on failure.
    private fun writeBackupToDownloads(json: String): String? {
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                var target: Uri? = null
                contentResolver.query(collection, arrayOf(MediaStore.Downloads._ID),
                    "${MediaStore.Downloads.DISPLAY_NAME} = ?", arrayOf(BACKUP_FILE_NAME),
                    "${MediaStore.Downloads.DATE_MODIFIED} DESC")?.use { c ->
                    if (c.moveToFirst()) target = Uri.withAppendedPath(collection, c.getString(0))
                }
                val uri = target ?: contentResolver.insert(collection, ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, BACKUP_FILE_NAME)
                    put(MediaStore.Downloads.MIME_TYPE, "application/json")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }) ?: return null
                contentResolver.openOutputStream(uri, "wt")?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                } ?: return null
            } else {
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!dir.exists()) dir.mkdirs()
                File(dir, BACKUP_FILE_NAME).writeText(json, Charsets.UTF_8)
            }
            "Backup saved to Downloads ($BACKUP_FILE_NAME)"
        } catch (e: Exception) {
            null
        }
    }

    // Fallback when Downloads is unreachable: the app-specific
    // external folder (needs no permission on any API level). The
    // message names the folder so the file can still be found.
    private fun writeBackupToAppFolder(json: String): String? {
        return try {
            val dir = getExternalFilesDir(null) ?: filesDir
            File(dir, BACKUP_FILE_NAME).writeText(json, Charsets.UTF_8)
            "Downloads was not available — backup saved to the app folder: ${dir.absolutePath}"
        } catch (e: Exception) {
            null
        }
    }

    // Playback log viewer (v2.1.14): a scrollable, read-only dump of
    // the ring, newest at the bottom. "Save to Downloads" writes
    // PrantoTV-Log.txt through the same storage route as Backup.
    private fun showPlaybackLog() {
        val text = playbackLogText()
        val tv = TextView(this).apply {
            this.text = if (text.isBlank()) "(log is empty)" else text
            setTextColor(Color.parseColor("#E8ECF1"))
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        val scroll = ScrollView(this).apply { addView(tv) }
        val dlg = AlertDialog.Builder(this)
            .setTitle("Playback log (last $LOG_MAX_ENTRIES events)")
            .setView(scroll)
            .setPositiveButton("Save to Downloads") { _, _ -> exportPlaybackLog() }
            .setNegativeButton("Close", null)
            .create()
        // Volume keys are never consumed in dialogs either (same
        // rule as the channel picker): returning false lets them
        // fall through to the system volume.
        dlg.setOnKeyListener { _, keyCode, _ ->
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP,
                KeyEvent.KEYCODE_VOLUME_DOWN,
                KeyEvent.KEYCODE_VOLUME_MUTE -> false
                else -> false
            }
        }
        dlg.show()
        dlg.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92).toInt(),
            (resources.displayMetrics.heightPixels * 0.85).toInt())
        // Land on the newest lines.
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun exportPlaybackLog() {
        settingsStatus.text = ""
        withStorageAccess(write = true) {
            val text = playbackLogText()
            thread {
                val result = writeTextFileToDownloads(LOG_EXPORT_NAME, text, "text/plain")
                    ?: writeTextFileToAppFolder(LOG_EXPORT_NAME, text)
                    ?: "Log export failed — no storage was available on this device."
                handler.post { settingsStatus.text = result }
            }
        }
    }

    // Generic twin of writeBackupToDownloads for the log export:
    // API 29+ MediaStore Downloads (overwrite in place), API 21–28
    // the legacy public Downloads file.
    private fun writeTextFileToDownloads(name: String, text: String, mime: String): String? {
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                var target: Uri? = null
                contentResolver.query(collection, arrayOf(MediaStore.Downloads._ID),
                    "${MediaStore.Downloads.DISPLAY_NAME} = ?", arrayOf(name),
                    "${MediaStore.Downloads.DATE_MODIFIED} DESC")?.use { c ->
                    if (c.moveToFirst()) target = Uri.withAppendedPath(collection, c.getString(0))
                }
                val uri = target ?: contentResolver.insert(collection, ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }) ?: return null
                contentResolver.openOutputStream(uri, "wt")?.use { out ->
                    out.write(text.toByteArray(Charsets.UTF_8))
                } ?: return null
            } else {
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!dir.exists()) dir.mkdirs()
                File(dir, name).writeText(text, Charsets.UTF_8)
            }
            "Saved to Downloads ($name)"
        } catch (e: Exception) {
            null
        }
    }

    private fun writeTextFileToAppFolder(name: String, text: String): String? {
        return try {
            val dir = getExternalFilesDir(null) ?: filesDir
            File(dir, name).writeText(text, Charsets.UTF_8)
            "Downloads was not available — saved to the app folder: ${dir.absolutePath}"
        } catch (e: Exception) {
            null
        }
    }

    private fun importBackup() {
        settingsStatus.text = ""
        withStorageAccess(write = false) {
            thread {
                val text = readBackupText()
                handler.post {
                    if (text == null) settingsStatus.text = "No backup file found in Downloads"
                    else applyBackup(text)
                }
            }
        }
    }

    // Looks for the backup in Downloads (MediaStore on API 29+, the
    // legacy file below that), then in the app-specific folder — the
    // export fallback location — as a last resort.
    private fun readBackupText(): String? {
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                contentResolver.query(collection, arrayOf(MediaStore.Downloads._ID),
                    "${MediaStore.Downloads.DISPLAY_NAME} = ?", arrayOf(BACKUP_FILE_NAME),
                    "${MediaStore.Downloads.DATE_MODIFIED} DESC")?.use { c ->
                    if (c.moveToFirst()) {
                        val uri = Uri.withAppendedPath(collection, c.getString(0))
                        contentResolver.openInputStream(uri)?.use { input ->
                            return input.readBytes().toString(Charsets.UTF_8)
                        }
                    }
                }
            } catch (e: Exception) { /* fall through to the app folder */ }
        } else {
            try {
                val f = File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), BACKUP_FILE_NAME)
                if (f.isFile) return f.readText(Charsets.UTF_8)
            } catch (e: Exception) { /* fall through to the app folder */ }
        }
        return try {
            val dir = getExternalFilesDir(null) ?: filesDir
            val f = File(dir, BACKUP_FILE_NAME)
            if (f.isFile) f.readText(Charsets.UTF_8) else null
        } catch (e: Exception) {
            null
        }
    }

    // A string list out of a JSON array, or null if any element is not
    // a string (i.e. the file was not written by this app / is damaged).
    private fun jsonStringList(arr: JSONArray): List<String>? {
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val v = arr.opt(i)
            if (v !is String) return null
            out.add(v)
        }
        return out
    }

    // Validates the ENTIRE backup before changing anything; only a
    // fully valid file is applied, atomically replacing favourites,
    // favourite order and shortcuts. Entries naming channels that are
    // not in the current list drop out silently (the same rule the
    // favourites order already uses). Runs on the main thread.
    private fun applyBackup(text: String) {
        val damaged = "Backup file is damaged — nothing was changed"
        val root = try { JSONObject(text) } catch (e: Exception) {
            settingsStatus.text = damaged; return
        }
        if (root.optString("app", "") != BACKUP_APP_TAG ||
            root.optInt("format", -1) != BACKUP_FORMAT) {
            settingsStatus.text = damaged; return
        }
        val favArr = root.optJSONArray("favourites")
        val ordArr = root.optJSONArray("favouriteOrder")
        val scObj = root.optJSONObject("shortcuts")
        if (favArr == null || ordArr == null || scObj == null) {
            settingsStatus.text = damaged; return
        }
        val newFavs = jsonStringList(favArr)
        val newOrder = jsonStringList(ordArr)
        if (newFavs == null || newOrder == null) {
            settingsStatus.text = damaged; return
        }
        val newShortcuts = LinkedHashMap<String, String>()
        val keys = scObj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = scObj.opt(k)
            if (v !is String || k.isBlank() || !k.all { it.isDigit() } || v.isBlank()) {
                settingsStatus.text = damaged; return
            }
            newShortcuts[k] = v
        }
        var newLast: String? = null
        if (root.has("lastChannel")) {
            val v = root.opt("lastChannel")
            if (v !is String) { settingsStatus.text = damaged; return }
            newLast = v
        }
        // Optional categoryOrder (v2.1.13): when present it must be
        // an object of string arrays; keys that are not known
        // categories are ignored, so a backup from a list with
        // different categories still restores. Absent = the field
        // simply does not change (old backups restore as before).
        var newCatOrder: MutableMap<String, MutableList<String>>? = null
        if (root.has("categoryOrder")) {
            val coObj = root.optJSONObject("categoryOrder")
            if (coObj == null) { settingsStatus.text = damaged; return }
            val m = mutableMapOf<String, MutableList<String>>()
            val ckeys = coObj.keys()
            while (ckeys.hasNext()) {
                val k = ckeys.next()
                if (k !in GROUP_ORDER || k == "Favourites") continue
                val arr = coObj.optJSONArray(k)
                val lst = if (arr != null) jsonStringList(arr) else null
                if (lst == null) { settingsStatus.text = damaged; return }
                m[k] = lst.toMutableList()
            }
            newCatOrder = m
        }
        // Optional listOrder (v2.1.16): when present it must be a
        // string array; absent = the current channel-list order is
        // left untouched (backups written before this field existed
        // restore exactly as before).
        var newListOrder: List<String>? = null
        if (root.has("listOrder")) {
            val loArr = root.optJSONArray("listOrder")
            val lst = if (loArr != null) jsonStringList(loArr) else null
            if (lst == null) { settingsStatus.text = damaged; return }
            newListOrder = lst
        }
        // Fully valid — apply. Names not in the current channel list
        // drop out silently.
        val validNames = channels.map { it.name }.toSet()
        favourites.clear()
        favourites.addAll(newFavs.filter { it in validNames })
        prefs.edit().putStringSet("favs", HashSet(favourites)).apply()
        favOrder = newOrder.filter { it in validNames }.distinct().toMutableList()
        persistFavOrder()
        // v2.1.18: the restored favourites set/order rebuild the
        // combined list's top block — invalidate unconditionally
        // (the listOrder branch below invalidates again, harmlessly).
        invalidateOrderCache()
        shortcuts.clear()
        for ((num, name) in newShortcuts) if (name in validNames) shortcuts[num] = name
        persistShortcuts()
        if (newCatOrder != null) {
            catOrder.clear()
            for ((g, names) in newCatOrder) {
                catOrder[g] = names.filter { it in validNames }.distinct().toMutableList()
            }
            persistCatOrder()
            invalidateOrderCache()
        }
        if (newListOrder != null) {
            listOrder = newListOrder.filter { it in validNames }.distinct().toMutableList()
            persistListOrder()
            invalidateOrderCache()
        }
        if (newLast != null) {
            // Next start resumes there only if the channel still
            // exists; otherwise clear the saved position so the usual
            // first-run default applies.
            if (newLast in validNames) prefs.edit().putString("lastName", newLast).apply()
            else prefs.edit().remove("lastName").apply()
        }
        // The Settings screen itself shows a copy of the shortcuts —
        // rebuild it so the restored rows are what is on screen. The
        // favourites/order/shortcut lookups elsewhere all read the
        // live in-memory state, so the restore is effective at once.
        editRows = shortcuts.entries
            .sortedWith(compareBy { it.key.toIntOrNull() ?: Int.MAX_VALUE })
            .map { ShortcutRow(it.key, it.value) }
            .toMutableList()
        if (editRows.isEmpty()) editRows.add(ShortcutRow("", null))
        rebuildSettingsRows()
        settingsStatus.text = "Settings restored"
    }

    // The favourites in the order the Favourites section shows them:
    // the saved custom order first (entries that are still favourites
    // and still in the channel list — anything else drops out silently),
    // then any favourite not in the saved order — i.e. channels
    // favourited later — appended at the END, in main-list order among
    // themselves. With no saved order this is exactly the pre-v2.1.10
    // behaviour (main-list order).
    private fun orderedFavouriteChannels(): List<Channel> {
        val byName = channels.associateBy { it.name }
        val added = mutableSetOf<String>()
        val result = mutableListOf<Channel>()
        for (name in favOrder) {
            val ch = byName[name]
            if (ch != null && favourites.contains(name) && added.add(name)) result.add(ch)
        }
        // The not-yet-ordered tail follows the ordered pipeline
        // (v2.1.13) rather than the raw list. Since v2.1.18 that
        // is the PLAIN pipeline: the combined effectiveChannels()
        // is built FROM this function, so it cannot be read here.
        for (ch in plainOrderChannels()) {
            if (favourites.contains(ch.name) && added.add(ch.name)) result.add(ch)
        }
        return result
    }

    private fun openSettings() {
        if (listVisible) hideList()
        editRows = shortcuts.entries
            .sortedWith(compareBy { it.key.toIntOrNull() ?: Int.MAX_VALUE })
            .map { ShortcutRow(it.key, it.value) }
            .toMutableList()
        if (editRows.isEmpty()) editRows.add(ShortcutRow("", null))
        settingsStatus.text = ""
        rebuildSettingsRows()
        settingsVisible = true
        settingsPanel.visibility = View.VISIBLE
        rowNumViews.firstOrNull()?.requestFocus()
    }

    // Back / Cancel leave WITHOUT saving: the editor only ever works on a
    // copy (editRows); prefs are written solely by Save.
    private fun closeSettings() {
        settingsVisible = false
        settingsPanel.visibility = View.GONE
        playerView.requestFocus()
    }

    private fun rebuildSettingsRows() {
        settingsRowsBox.removeAllViews()
        rowNumViews.clear()
        for (row in editRows) {
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(5), 0, dp(5))
            }
            val numView = settingsBtn(if (row.number.isEmpty()) "Number…" else row.number)
            numView.setOnClickListener {
                showNumberPad("Shortcut number", row.number, 0) { newNum ->
                    if (newNum.isNotEmpty() &&
                        editRows.any { it !== row && it.number == newNum }) {
                        settingsStatus.text = "Number $newNum is already used by another shortcut."
                    } else {
                        row.number = newNum
                        settingsStatus.text = ""
                        rebuildSettingsRows()
                    }
                }
            }
            line.addView(numView, LinearLayout.LayoutParams(dp(170),
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) })
            rowNumViews.add(numView)

            val chanView = settingsBtn(row.channelName ?: "Choose channel…")
            chanView.setOnClickListener { showChannelPicker(row) }
            line.addView(chanView, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })

            // v2.1.13: label spelled out ("Delete", was "✕") so the
            // button's job is unmistakable; behaviour unchanged.
            val rmView = settingsBtn("Delete")
            rmView.contentDescription = "Remove this shortcut"
            rmView.setOnClickListener {
                editRows.remove(row)
                rebuildSettingsRows()
            }
            line.addView(rmView, LinearLayout.LayoutParams(dp(110),
                ViewGroup.LayoutParams.WRAP_CONTENT))
            settingsRowsBox.addView(line)
        }
    }

    private fun showChannelPicker(row: ShortcutRow) {
        // A channel assigned in ANOTHER row is not offered here at all, so
        // the same channel can never be picked twice. The search field at
        // the top filters THIS SAME available list, so the exclusion holds
        // in search results too; picking from filtered results assigns
        // exactly like picking from the unfiltered list.
        val usedByOthers = editRows.filter { it !== row }
            .mapNotNull { it.channelName }.toSet()
        val available = channels.map { it.name }
            .filter { it == row.channelName || !usedByOthers.contains(it) }
        if (available.isEmpty()) {
            settingsStatus.text = "No channels left to assign."
            return
        }
        var dlg: AlertDialog? = null
        val nameAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1,
            available.toMutableList())
        val pickList = ListView(this).apply {
            adapter = nameAdapter
            setOnItemClickListener { _, _, pos, _ ->
                val name = nameAdapter.getItem(pos) ?: return@setOnItemClickListener
                row.channelName = name
                settingsStatus.text = ""
                dlg?.dismiss()
                rebuildSettingsRows()
            }
        }
        val noMatch = TextView(this).apply {
            text = "No channel matches."
            setTextColor(Color.parseColor("#8A94A6"))
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(4))
            visibility = View.GONE
        }
        val field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#8A94A6"))
            hint = "Type to search channels…"
            textSize = 20f
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1B2531"))
                setStroke(dp(1), Color.parseColor("#3A4A5F"))
                cornerRadius = dp(8).toFloat()
            }
            // Same D-pad escape as the number-pad field: arrows at the
            // text edges (and Up/Down) hand focus to the list below, so
            // the field never traps the remote.
            setOnKeyListener { v, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                val dir = when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT ->
                        if (selectionStart == 0) View.FOCUS_LEFT
                        else return@setOnKeyListener false
                    KeyEvent.KEYCODE_DPAD_RIGHT ->
                        if (selectionEnd == (text?.length ?: 0)) View.FOCUS_RIGHT
                        else return@setOnKeyListener false
                    KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
                    KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
                    else -> return@setOnKeyListener false
                }
                val next = v.focusSearch(dir)
                if (next != null && next !== v) {
                    next.requestFocus()
                    true
                } else false
            }
            // Keyboard Done = finished typing: drop into the results.
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    pickList.requestFocus()
                    true
                } else false
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val q = s?.toString()?.trim() ?: ""
                    val filtered = if (q.isEmpty()) available
                        else available.filter { it.contains(q, ignoreCase = true) }
                    nameAdapter.clear()
                    nameAdapter.addAll(filtered)
                    nameAdapter.notifyDataSetChanged()
                    noMatch.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
                    if (filtered.isNotEmpty()) pickList.setSelection(0)
                }
            })
        }
        // List height from the real screen height (same idea as the
        // number pad's fit fix), so the dialog never overflows the screen.
        val listH = (resources.displayMetrics.heightPixels - dp(300))
            .coerceIn(dp(160), dp(380))
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(field, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(noMatch, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(pickList, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, listH).apply { topMargin = dp(8) })
        }
        dlg = AlertDialog.Builder(this)
            .setTitle("Choose channel")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .create()
        // Search-trigger keys while the picker is open jump straight to
        // its search field (the dialog is a separate window, so the
        // activity's dispatchKeyEvent never sees these keys). No extra
        // focusable button is added for this.
        dlg.setOnKeyListener { _, keyCode, event ->
            when {
                keyCode in SEARCH_TRIGGER_KEYS && event.action == KeyEvent.ACTION_DOWN -> {
                    field.requestFocus()
                    field.setSelection(field.text.length)
                    val imm2 = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                    imm2.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
                    true
                }
                // Back steps out of the search field ONLY: the typed
                // filter clears (the watcher restores the full available
                // list) and focus returns to the picker list — the
                // picker itself stays open, exactly like the main list's
                // search box. Back from the list itself still cancels.
                keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_DOWN &&
                    field.hasFocus() -> {
                    if (field.text.isNotEmpty()) field.setText("")
                    pickList.requestFocus()
                    true
                }
                // Volume keys are never consumed (v2.1.9), not even in
                // this dialog: they fall through to the system volume.
                keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
                    keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
                    keyCode == KeyEvent.KEYCODE_VOLUME_MUTE -> false
                else -> false
            }
        }
        dlg.show()
        // If the phone keyboard opens, the dialog resizes instead of
        // being covered (same as the number pad).
        dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        // Start in the search field: typing is the point of this picker.
        // On TV the on-screen keyboard opens for it; Down moves to the list.
        field.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun saveSettings() {
        val filled = editRows.filter { it.number.isNotEmpty() || it.channelName != null }
        for (row in filled) {
            if (row.number.isEmpty() || row.channelName == null) {
                settingsStatus.text = "Every shortcut needs both a number and a channel."
                return
            }
        }
        val dupNum = filled.groupBy { it.number }.entries.firstOrNull { it.value.size > 1 }?.key
        if (dupNum != null) {
            settingsStatus.text = "Number $dupNum is used more than once."
            return
        }
        val dupChan = filled.groupBy { it.channelName }.entries.firstOrNull { it.value.size > 1 }?.key
        if (dupChan != null) {
            settingsStatus.text = "$dupChan is assigned more than once."
            return
        }
        shortcuts.clear()
        for (row in filled) shortcuts[row.number] = row.channelName!!
        persistShortcuts()
        closeSettings()
        showOsd("Shortcuts saved")
    }

    // Favourites order editor (v2.1.10; grab-and-move rework
    // v2.1.11; v2.1.13: also reachable by hold-OK on a row of the
    // Favourites section — the gesture that used to remove the
    // favourite — and it is now where favourites are REMOVED: the
    // 🗑 Delete button under the list, or the RED key, deletes the
    // selected row from the working copy; the removal reaches the
    // favourites set only on Save, exactly like a reorder).
    // A dialog over Settings, in the channel picker's dialog
    // style. It works on a COPY of the current display order (which
    // seeds from the saved order, or from the old main-list order when
    // none is saved yet); only this dialog's Save writes
    // favOrder/prefs — Cancel or Back discards the copy.
    // Interaction is the standard grab-and-move pattern: HOLD OK
    // (~500 ms) on a row picks the channel up — the row lifts with a
    // bouncy scale animation and stays accent-highlighted while held.
    // While held, D-pad Up/Down slides it through the list (holding
    // the key keeps moving it); a short OK press drops it. Back while
    // held cancels the move — the channel returns to the position it
    // was grabbed from — and does NOT close the editor; Back with
    // nothing held keeps the old discard behaviour. On touch, a
    // long-press picks the row up and dragging the finger moves it;
    // lifting the finger drops it. Plain Up/Down on an ungrabbed row
    // just moves the selection, as in any list. Numbers renumber live.
    private fun showFavOrderEditor() {
        val names = orderedFavouriteChannels().map { it.name }
        if (names.isEmpty()) {
            settingsStatus.text = "No favourites yet — hold OK on a channel to add one."
            return
        }
        showOrderEditor("Reorder favourites", names, allowDelete = true) { saved ->
            favOrder = saved.toMutableList()
            persistFavOrder()
            // v2.1.13: rows deleted in this editor leave the
            // favourites SET here, on Save — deletions were staged
            // on the working copy, so Cancel/Back loses nothing.
            // The set and favOrder_v1 stay consistent: a removed
            // channel leaves both.
            val removedNames = favourites.filter { it !in saved }
            if (removedNames.isNotEmpty()) {
                favourites.removeAll(removedNames)
                prefs.edit().putStringSet("favs", HashSet(favourites)).apply()
            }
            // v2.1.18: favOrder and the favourites set both feed
            // the combined list's top block — invalidate its cache.
            invalidateOrderCache()
            settingsStatus.text = ""
            // If the channel list is on screen behind Settings,
            // refresh it so the new order/removals are what shows.
            if (listVisible && !searchActive) refreshGroup(selectCurrent = false)
        }
    }

    // Channel-list order editor entry (v2.1.16; segment-only
    // since v2.1.18): the same grab-and-move editor, without
    // delete (channels are never deleted — the list owns
    // membership; this editor only arranges), over the
    // NON-FAVOURITE SEGMENT of the combined list — the top block
    // belongs to the favourites editor. Rows show their TRUE
    // combined positions (favCount + segment index, via the
    // editor's numberOffset), so what he sees is what he gets.
    // Save merges the edited segment back into listOrder_v1:
    // favourites keep their stored slots and the non-favourite
    // slots are refilled in the edited order, with any segment
    // names missing from the stored order appended — since
    // effectiveChannels() filters favourites out of the stored
    // sequence, only the segment's relative order matters, and
    // the merged stored order reproduces the edited segment
    // exactly. Every consumer of the channel list follows at once.
    private fun showChannelListOrderEditor() {
        val favCount = orderedFavouriteChannels().size
        val names = plainOrderChannels()
            .filter { !favourites.contains(it.name) }.map { it.name }
        if (names.isEmpty()) {
            settingsStatus.text = if (channels.isEmpty()) "No channels to reorder yet."
                else "Every channel is a favourite — nothing below the top block to reorder."
            return
        }
        showOrderEditor("Reorder channel list", names, allowDelete = false,
            numberOffset = favCount) { saved ->
            val segIter = saved.iterator()
            val merged = listOrder.map { name ->
                if (favourites.contains(name) || !segIter.hasNext()) name else segIter.next()
            }.toMutableList()
            for (n in saved) if (n !in merged) merged.add(n)
            listOrder = merged
            persistListOrder()
            invalidateOrderCache()
            settingsStatus.text = ""
            if (listVisible && !searchActive) refreshGroup(selectCurrent = false)
        }
    }

    // The shared grab-and-move order editor (built for favourites
    // in v2.1.10/v2.1.11, generalized in v2.1.13 for per-category
    // channel order). Works on a COPY of initialNames; only Save
    // hands the result to onSave — Cancel/Back discards it.
    // numberOffset (v2.1.18): rows display position + 1 +
    // numberOffset — the channel-list editor passes the favourites
    // count so its segment rows show their true combined
    // positions; the favourites editor passes 0 (its rows ARE
    // combined positions 1..K).
    private fun showOrderEditor(title: String, initialNames: List<String>,
                                allowDelete: Boolean, numberOffset: Int = 0,
                                onSave: (List<String>) -> Unit) {
        val working = initialNames.toMutableList()
        val accent = Color.parseColor("#42A5F5")
        // Grab state: grabbedPos < 0 = nothing held. grabbedFrom is
        // where the held channel started, for Back-cancels-the-move.
        var grabbedPos = -1
        var grabbedFrom = -1
        // Set when a long-press fired, so the click that follows the
        // release is ignored (a grab/drop press is not a selection).
        var suppressClick = false
        val grabHandler = Handler(Looper.getMainLooper())
        var pendingGrab: Runnable? = null

        val orderList = ListView(this)
        orderListRef = orderList

        // Row styling: stock activated rows, except the grabbed row,
        // which renders lifted — accent background, white bold text,
        // scaled to 1.05. The adapter re-applies this on every bind,
        // so the look survives scrolling/recycling while held.
        var plainTextColor: Int? = null
        var plainBgState: Drawable.ConstantState? = null
        val orderAdapter = object : BaseAdapter() {
            override fun getCount(): Int = working.size
            override fun getItem(pos: Int): Any = working[pos]
            override fun getItemId(pos: Int): Long = pos.toLong()
            override fun getView(pos: Int, convertView: View?, parent: ViewGroup): View {
                val tv = (convertView as? TextView) ?: (layoutInflater.inflate(
                    android.R.layout.simple_list_item_activated_1, parent, false) as TextView)
                tv.animate().cancel() // a recycled row must not inherit an animation
                if (plainTextColor == null) {
                    plainTextColor = tv.currentTextColor
                    plainBgState = tv.background?.constantState
                }
                tv.text = "${pos + 1 + numberOffset}.   ${working[pos]}"
                if (pos == grabbedPos) {
                    tv.setBackgroundColor(accent)
                    tv.setTextColor(Color.WHITE)
                    tv.typeface = Typeface.DEFAULT_BOLD
                    tv.scaleX = 1.05f
                    tv.scaleY = 1.05f
                } else {
                    if (tv.background is ColorDrawable) {
                        tv.background = plainBgState?.newDrawable()
                    }
                    tv.setTextColor(plainTextColor ?: Color.BLACK)
                    tv.typeface = Typeface.DEFAULT
                    tv.scaleX = 1f
                    tv.scaleY = 1f
                }
                return tv
            }
        }

        fun refreshOrderRows(selectPos: Int) {
            orderAdapter.notifyDataSetChanged()
            if (selectPos in working.indices) {
                orderList.setItemChecked(selectPos, true)
                orderList.setSelection(selectPos)
            }
        }

        // Animate the visible row view at [pos] between two scales;
        // the adapter's bind state holds the end scale, so a rebind
        // mid-animation cannot leave a row stuck at a wrong scale.
        fun animateRow(pos: Int, from: Float, to: Float, bounce: Boolean) {
            orderList.post {
                val child = orderList.getChildAt(pos - orderList.firstVisiblePosition)
                    ?: return@post
                child.animate().cancel()
                child.scaleX = from
                child.scaleY = from
                child.animate().scaleX(to).scaleY(to)
                    .setDuration(if (bounce) 320 else 200)
                    .setInterpolator(OvershootInterpolator(if (bounce) 2.2f else 1.4f))
                    .start()
            }
        }

        fun grabRow(pos: Int) {
            if (pos !in working.indices || grabbedPos >= 0) return
            grabbedPos = pos
            grabbedFrom = pos
            refreshOrderRows(pos)
            animateRow(pos, 0.92f, 1.05f, bounce = true)
        }

        fun dropRow() {
            if (grabbedPos < 0) return
            val pos = grabbedPos
            grabbedPos = -1
            grabbedFrom = -1
            refreshOrderRows(pos)
            animateRow(pos, 1.05f, 1f, bounce = false)
        }

        fun cancelMove() {
            if (grabbedPos < 0) return
            val item = working.removeAt(grabbedPos)
            working.add(grabbedFrom, item)
            val pos = grabbedFrom
            grabbedPos = -1
            grabbedFrom = -1
            refreshOrderRows(pos)
        }

        // Slide the grabbed row one position; the top and bottom are
        // hard stops (no wrap). Returns true when a move happened.
        fun slideGrabbed(delta: Int): Boolean {
            val next = grabbedPos + delta
            if (grabbedPos < 0 || next !in working.indices) return false
            val tmp = working[grabbedPos]
            working[grabbedPos] = working[next]
            working[next] = tmp
            grabbedPos = next
            refreshOrderRows(next)
            return true
        }

        // v2.1.13: remove the selected row from the WORKING COPY —
        // the 🗑 Delete button and the RED key both land here. While
        // a row is grabbed it does nothing (drop or cancel the move
        // first). Removing the last row is allowed: the list just
        // shows empty, and Save then persists empty favourites.
        // Nothing reaches the favourites set until Save (see the
        // dialog's Save handler below).
        fun deleteSelectedRow() {
            if (!allowDelete || grabbedPos >= 0) return
            val pos = orderList.selectedItemPosition
            if (pos !in working.indices) return
            working.removeAt(pos)
            refreshOrderRows(minOf(pos, working.size - 1))
        }

        // One key handler shared by the list's key listener and the
        // dialog's key listener (the dialog is a separate window).
        // It consumes exactly the events it acts on, so no event is
        // ever processed twice.
        fun handleEditorKey(keyCode: Int, event: KeyEvent): Boolean {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (grabbedPos < 0) return false // plain selection move
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        slideGrabbed(if (keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1)
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    when (event.action) {
                        KeyEvent.ACTION_DOWN -> {
                            // Held-key repeats: the grab timer (or the
                            // drop already done) owns this press.
                            if (event.repeatCount > 0) return true
                            if (grabbedPos >= 0) {
                                suppressClick = true
                                dropRow()
                            } else {
                                val pos = orderList.selectedItemPosition
                                if (pos in working.indices) {
                                    val r = Runnable {
                                        pendingGrab = null
                                        suppressClick = true
                                        grabRow(pos)
                                    }
                                    pendingGrab = r
                                    grabHandler.postDelayed(r, 500)
                                }
                            }
                            return true
                        }
                        KeyEvent.ACTION_UP -> {
                            pendingGrab?.let {
                                grabHandler.removeCallbacks(it)
                                pendingGrab = null
                            }
                            return true
                        }
                        else -> return false
                    }
                }
                KeyEvent.KEYCODE_PROG_RED -> {
                    // v2.1.13: RED removes the selected favourite
                    // from the working copy (the 🗑 Delete button is
                    // the same action, visible). Guarded inside
                    // deleteSelectedRow while a row is grabbed.
                    if (event.action == KeyEvent.ACTION_DOWN) deleteSelectedRow()
                    return true
                }
                KeyEvent.KEYCODE_BACK -> {
                    if (grabbedPos >= 0 && event.action == KeyEvent.ACTION_DOWN) {
                        cancelMove()
                        return true
                    }
                    // Swallow the UP of a Back press that cancelled a
                    // move; with nothing held, Back keeps its normal
                    // discard-the-copy behaviour.
                    return grabbedPos >= 0
                }
                else -> return false
            }
        }

        var touchDragging = false
        orderList.apply {
            adapter = orderAdapter
            choiceMode = ListView.CHOICE_MODE_SINGLE
            setOnItemClickListener { _, _, pos, _ ->
                if (suppressClick) {
                    suppressClick = false
                } else {
                    setItemChecked(pos, true)
                }
            }
            setOnItemLongClickListener { _, _, pos, _ ->
                suppressClick = true
                touchDragging = true
                grabRow(pos)
                true
            }
            // Touch drag: once a row is grabbed by long-press, moving
            // the finger slides it through the list; lifting the
            // finger drops it where it is.
            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_MOVE -> {
                        if (!touchDragging || grabbedPos < 0) {
                            return@setOnTouchListener false
                        }
                        val target = pointToPosition(ev.x.toInt(), ev.y.toInt())
                        if (target != AdapterView.INVALID_POSITION) {
                            while (grabbedPos < target && slideGrabbed(1)) { }
                            while (grabbedPos > target && slideGrabbed(-1)) { }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (!touchDragging) return@setOnTouchListener false
                        touchDragging = false
                        dropRow()
                        true
                    }
                    else -> false
                }
            }
            setOnKeyListener { _, keyCode, event -> handleEditorKey(keyCode, event) }
        }
        val hint = TextView(this).apply {
            text = if (allowDelete) "Hold OK to pick up • ↑ ↓ to move • OK to drop • RED / 🗑 removes"
                   else "Hold OK to pick up • ↑ ↓ to move • OK to drop"
            setTextColor(Color.parseColor("#999999"))
            textSize = 14f
            setPadding(0, 0, 0, dp(8))
        }
        // 🗑 Delete button (v2.1.13): the visible, primary way to
        // remove a favourite — a normal focusable settings-style
        // button under the list, reachable by D-pad (Down from the
        // list) and tappable on a phone. It deletes the SELECTED
        // row from the working copy; Save persists, Cancel/Back
        // discards, exactly like a reorder.
        val deleteBtn = settingsBtn("🗑  Delete selected favourite")
        deleteBtn.setOnClickListener { deleteSelectedRow() }
        // List height from the real screen height (same fit approach
        // as the number pad / channel picker), so the dialog never
        // overflows the screen.
        val listH = (resources.displayMetrics.heightPixels - dp(340))
            .coerceIn(dp(160), dp(380))
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(hint, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(orderList, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, listH))
            if (allowDelete) {
                addView(deleteBtn, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) })
            }
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                // The caller decides what the saved order means
                // (favourites order + set pruning, or one
                // category's saved order).
                onSave(working.toList())
                orderListRef = null
            }
            .setNegativeButton("Cancel") { _, _ -> orderListRef = null }
            .create()
        dlg.setOnCancelListener { orderListRef = null }
        dlg.setOnDismissListener {
            pendingGrab?.let { grabHandler.removeCallbacks(it) }
            pendingGrab = null
        }
        // The dialog is a separate window (the activity's
        // dispatchKeyEvent never sees its keys): keys funnel into the
        // same handler as the list's own key listener, but only while
        // the list has focus — when focus sits on the Save/Cancel
        // buttons, keys keep their normal button behaviour. Volume
        // keys are never consumed (v2.1.9 rule); digit keys are
        // swallowed by the dialog window and never reach the jump
        // buffer, exactly as with the channel picker.
        dlg.setOnKeyListener { _, keyCode, event ->
            when {
                (keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
                    keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
                    keyCode == KeyEvent.KEYCODE_VOLUME_MUTE) -> false
                !orderList.isFocused -> false
                else -> handleEditorKey(keyCode, event)
            }
        }
        dlg.show()
        refreshOrderRows(0)
        orderList.requestFocus()
    }

    // Numeric keypad dialog, two modes:
    //  - autoSubmitLen > 0 (settings-code entry): fires onDone the moment
    //    that many digits are entered; no OK button needed.
    //  - autoSubmitLen = 0 (editing a shortcut number): OK confirms.
    // Used by touch (tap) and by remote (D-pad + OK on the focused button).
    //
    // v2.1.5 fixes from Pranto's phone field test (itel S23 in LANDSCAPE):
    //  1) FIT — the old pad used natural button heights, so the dialog was
    //     taller than a landscape phone screen: the lower rows were clipped
    //     mid-row and could not be tapped at all. The pad now derives its
    //     grid height from the real screen height (minus room for the
    //     dialog title, the field and the Cancel/OK bar) and splits it
    //     evenly across the 4 rows by weight, with button min-heights
    //     cleared. Every row (1-9, Clear/0/⌫) plus Cancel/OK is therefore
    //     always fully on screen — portrait, landscape and TV.
    //  2) TYPABLE — the readout is a real numeric EditText. Tapping it on
    //     the phone opens the phone's own keyboard; typed digits and pad
    //     taps write into the same field (the field's text is the single
    //     source of truth, the auto-submit watcher included), so the two
    //     paths can be mixed freely. On TV the field never traps D-pad
    //     focus: at the text edges, and for Up/Down, arrow keys hand focus
    //     to the neighbouring control.
    private fun showNumberPad(title: String, initial: String, autoSubmitLen: Int,
                              onDone: (String) -> Unit) {
        var dlg: AlertDialog? = null
        var submitted = false
        fun submit(value: String) {
            if (submitted) return
            submitted = true
            dlg?.dismiss()
            onDone(value)
        }

        val field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            keyListener = DigitsKeyListener.getInstance("0123456789")
            filters = arrayOf<InputFilter>(InputFilter.LengthFilter(6))
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#8A94A6"))
            hint = "____"
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1B2531"))
                setStroke(dp(1), Color.parseColor("#3A4A5F"))
                cornerRadius = dp(8).toFloat()
            }
            // Never trap remote focus inside the text field (see header).
            setOnKeyListener { v, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                val dir = when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT ->
                        if (selectionStart == 0) View.FOCUS_LEFT
                        else return@setOnKeyListener false
                    KeyEvent.KEYCODE_DPAD_RIGHT ->
                        if (selectionEnd == (text?.length ?: 0)) View.FOCUS_RIGHT
                        else return@setOnKeyListener false
                    KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
                    KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
                    else -> return@setOnKeyListener false
                }
                val next = v.focusSearch(dir)
                if (next != null && next !== v) {
                    next.requestFocus()
                    true
                } else false
            }
            // Phone keyboard's Done key confirms, same as the OK button.
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE && autoSubmitLen == 0) {
                    submit(text.toString())
                    true
                } else false
            }
        }
        field.setText(initial)
        field.setSelection(field.text.length)
        // One watcher serves both input paths: pad taps set the text, and
        // so does typing on the phone keyboard. Auto-submit (code entry)
        // therefore behaves identically however the digits arrived.
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (autoSubmitLen > 0 && (s?.length ?: 0) >= autoSubmitLen) {
                    submit(s.toString())
                }
            }
        })

        fun setFieldText(t: String) {
            field.setText(t)
            field.setSelection(field.text.length)
        }
        fun digit(d: String) {
            val cur = field.text.toString()
            if (cur.length >= 6) return
            setFieldText(cur + d)
        }

        // Grid height from the real screen height (see header, fix 1).
        val gridH = (resources.displayMetrics.heightPixels - dp(200))
            .coerceIn(dp(140), dp(320))
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val rows = listOf(
            listOf("1", "2", "3"), listOf("4", "5", "6"),
            listOf("7", "8", "9"), listOf("Clear", "0", "⌫"))
        var firstButton: Button? = null
        for (r in rows) {
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (label in r) {
                val b = Button(this).apply {
                    text = label
                    textSize = 22f
                    minHeight = 0
                    minimumHeight = 0
                    setPadding(dp(4), dp(2), dp(4), dp(2))
                    setOnClickListener {
                        when (label) {
                            "Clear" -> setFieldText("")
                            "⌫" -> {
                                val cur = field.text.toString()
                                if (cur.isNotEmpty()) setFieldText(cur.dropLast(1))
                            }
                            else -> digit(label)
                        }
                    }
                }
                if (firstButton == null) firstButton = b
                line.addView(b, LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    leftMargin = dp(3); rightMargin = dp(3); topMargin = dp(3); bottomMargin = dp(3)
                })
            }
            grid.addView(line, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            minimumWidth = dp(340)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(field, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(grid, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, gridH).apply { topMargin = dp(8) })
        }
        val builder = AlertDialog.Builder(this).setTitle(title).setView(box)
            .setNegativeButton("Cancel", null)
        if (autoSubmitLen == 0) {
            builder.setPositiveButton("OK") { _, _ -> submit(field.text.toString()) }
        }
        dlg = builder.create()
        dlg.show()
        // If the phone keyboard opens, the dialog resizes instead of being
        // covered; the weighted grid compresses and stays whole.
        dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        // Remote users start on the pad itself, not inside the text field.
        firstButton?.requestFocus()
    }

    private fun showCodePad() {
        showNumberPad("Enter settings code", "", 4) { code ->
            // Wrong code: the pad has already closed and nothing happens.
            if (code == SETTINGS_CODE) openSettings()
        }
    }

    // ---------- List / groups ----------

    // The list's sections (v2.1.16): exactly TWO — Favourites and
    // the one plain channel list. Left/Right in the list (and the
    // ◀ ▶ header buttons) move between just these two; the old
    // per-type sections no longer exist as navigation.
    private fun availableGroups(): List<String> {
        val groups = mutableListOf("Favourites")
        if (channels.isNotEmpty()) groups.add(SECTION_CHANNELS)
        return groups
    }

    private fun channelsInGroup(group: String): List<Channel> =
        if (group == "Favourites") orderedFavouriteChannels()
        else effectiveChannels()

    private fun showList() {
        if (channels.isEmpty()) return
        clearRowActions()
        listVisible = true
        // v2.1.21: a fresh open lands on All Channels WITH THE
        // PLAYING CHANNEL'S ROW SELECTED — its true position in
        // the ONE combined list (favourites top block included),
        // which is exactly refreshGroup(selectCurrent = true)'s
        // rule (the playing channel's row, else row 0 if it is
        // somehow not in the list). This supersedes the v2.1.18
        // open-at-the-top default (selection forced to row 0
        // whenever a favourites top block existed): the viewer
        // opens the list to see where he IS, and the favourites
        // are still one short scroll up. Only this normal open
        // changes: search-trigger opens still land on the search
        // box (onSearchTrigger focuses it after showList), the
        // Favourites section and colour buttons keep their own
        // landing (goToFavourites), and a digit jump still lands
        // on the jumped row (showDigitJumpInList). While the list
        // stays open, Left/Right navigation is untouched: the
        // default applies only at the moment the list is opened.
        currentGroup = SECTION_CHANNELS
        refreshGroup(selectCurrent = true)
        panel.visibility = View.VISIBLE
        listView.requestFocus()
    }

    private fun hideList() {
        clearRowActions()
        resetSearch()
        listVisible = false
        panel.visibility = View.GONE
        playerView.requestFocus()
    }

    private fun refreshGroup(selectCurrent: Boolean) {
        groupChannels = channelsInGroup(currentGroup)
        // Top block size (v2.1.18): how many leading rows of the
        // ONE combined list are favourites — the adapter renders
        // those with the ★rank format. Only All Channels has the
        // block display; the Favourites section formats its own
        // rows and search has none. (groupChannels here is simply
        // the section's channels, as before: for All Channels that
        // IS the combined list, each channel exactly once.)
        favTopCount = if (currentGroup == SECTION_CHANNELS) orderedFavouriteChannels().size else 0
        if (currentGroup == "Favourites" && groupChannels.isEmpty()) {
            groupTitle.text = "Favourites  (none yet — hold OK on a channel to add)"
        } else {
            groupTitle.text = if (currentGroup == "Favourites") "Favourites" else "All Channels"
        }
        adapter.clear()
        adapter.addAll(groupChannels)
        adapter.notifyDataSetChanged()
        if (selectCurrent) {
            val cur = channels.getOrNull(currentIndex)
            val pos = groupChannels.indexOf(cur)
            listView.setSelection(if (pos >= 0) pos else 0)
        }
    }

    private fun switchGroup(delta: Int) {
        // Switching category leaves search behind: any filter is
        // cleared and the switch lands on the target category's list.
        clearRowActions()
        resetSearch()
        val groups = availableGroups()
        if (groups.isEmpty()) return
        var i = groups.indexOf(currentGroup)
        if (i < 0) i = 0
        currentGroup = groups[(i + delta + groups.size) % groups.size]
        // Select the playing channel's row when it is in the new category,
        // else the first row — then MOVE FOCUS INTO THE LIST (v2.1.6 fix).
        // Before this, focus stayed on the ◀ ▶ header arrows after a
        // category switch, so OK kept hitting the arrows and the viewer
        // could not get into the new category's channels.
        refreshGroup(selectCurrent = true)
        focusListRow()
    }

    // Put D-pad focus on the channel list, on its currently selected row,
    // so OK immediately plays the focused channel. Posted so it runs after
    // the list has been re-filled/laid out for the new category. On touch
    // phones this is a no-op in practice (no visible focus in touch mode);
    // it only matters for remote/mouse-keyboard navigation on TV.
    private fun focusListRow() {
        listView.post {
            if (!listVisible || settingsVisible) return@post
            val pos = listView.selectedItemPosition
            listView.requestFocus()
            listView.setSelection(if (pos >= 0) pos else 0)
        }
    }

    // CH+/CH− in the open list (v2.1.7): step the selection one row,
    // clamped at both ends — the list-key twin of the fullscreen zap
    // (which already maps CHANNEL_UP/DOWN exactly like D-pad Up/Down).
    // Holding the button repeats the step, like holding D-pad in a list.
    private fun moveListSelection(delta: Int) {
        val count = adapter.count
        if (count == 0) return
        val cur = listView.selectedItemPosition
        val next = ((if (cur >= 0) cur else 0) + delta).coerceIn(0, count - 1)
        if (!listView.hasFocus()) listView.requestFocus()
        listView.setSelection(next)
    }

    private fun toggleFavourite(ch: Channel) {
        // Focus bookkeeping BEFORE the refresh (v2.1.19, the
        // search-box jump fix): the refresh below recycles every
        // row view and drops the ListView's selection; every other
        // refresh path in the app (switchGroup, goToFavourites)
        // re-asserts list focus afterwards via focusListRow(), but
        // this one never did — so after a hold-OK favourite toggle
        // the framework's focus search promoted the panel's only
        // other focusable control, the search EditText, and its
        // focus gain raised the soft keyboard (Pranto's field
        // report: favouriting threw him into the search box and he
        // had to navigate back down for every channel). Remember
        // whether the LIST held focus and where the selection sat;
        // after the refresh, focus is restored onto the CHANNEL's
        // row (it may have moved between the top block and the
        // plain segment), or — when the channel left the displayed
        // section (unfavouriting from the Favourites section) —
        // onto the neighbouring row where it sat.
        val listHadFocus = listView.hasFocus()
        val prevPos = listView.selectedItemPosition
        if (favourites.contains(ch.name)) favourites.remove(ch.name) else favourites.add(ch.name)
        prefs.edit().putStringSet("favs", favourites).apply()
        // v2.1.18: the favourites set feeds the combined list —
        // the channel moves between the top block and the plain
        // segment, so the cached order is stale the moment this
        // changes.
        invalidateOrderCache()
        // In search mode the results stay on screen (only the ★ changes);
        // otherwise the current category list is refreshed as before.
        if (searchActive) refreshSearchResults(keepSelection = true)
        else refreshGroup(selectCurrent = false)
        if (listHadFocus && listVisible && !settingsVisible) {
            listView.post {
                if (!listVisible || settingsVisible) return@post
                var pos = groupChannels.indexOf(ch)
                if (pos < 0) pos = minOf(prevPos, adapter.count - 1).coerceAtLeast(0)
                hideKeyboard()
                listView.requestFocus()
                if (adapter.count > 0) listView.setSelection(pos)
            }
        }
        showOsd(if (favourites.contains(ch.name)) "★ Added to Favourites: ${ch.name}" else "Removed from Favourites: ${ch.name}")
    }

    // ---------- In-list row actions (v2.1.19) ----------

    // The chip drawn behind the action icon that currently holds
    // the action focus: a rounded accent fill; unfocused icons sit
    // on a fully transparent chip of the same shape.
    private fun actionIconBg(focused: Boolean): Drawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(10).toFloat()
            setColor(if (focused) Color.parseColor("#42A5F5") else Color.TRANSPARENT)
        }
    }

    // Sync the panel action bar with the action-mode state
    // (v2.1.20): the bar is the ONLY rendering of the ★ / handle
    // strip, and this function is the only writer of its
    // visibility — VISIBLE exactly while a row is in action mode
    // (actionPos >= 0 and the row exists), GONE at every other
    // time, so no path can strand it on screen.
    private fun updateActionBar() {
        if (!::actionBar.isInitialized) return
        val ch = if (actionPos >= 0) groupChannels.getOrNull(actionPos) else null
        if (ch == null) {
            actionBar.visibility = View.GONE
            return
        }
        val isFav = favourites.contains(ch.name)
        actionStarView.text = if (isFav) "★" else "☆"
        actionStarView.setTextColor(
            if (isFav) Color.parseColor("#FFD54F") else Color.WHITE)
        actionStarView.background = actionIconBg(actionFocus == 1)
        actionHandleView.background = actionIconBg(actionFocus == 2)
        actionBar.visibility = View.VISIBLE
    }

    // Open action mode on a row: the action bar appears above
    // the list with the ★ and drag-handle icons. Focus stays on
    // the row (actionFocus = 0) — nothing can happen until the
    // viewer deliberately steps Right onto an icon and presses
    // OK there. (v2.1.20: no row bounce animation — the bar's
    // appearance is the signal; the v2.1.19 row animations went
    // out with the hand-built rows.)
    private fun enterActionMode(pos: Int) {
        if (searchActive || pos !in groupChannels.indices) return
        if (listGrabPos >= 0) return
        actionPos = pos
        actionFocus = 0
        adapter.notifyDataSetChanged()
        listView.setSelection(pos)
        updateActionBar()
    }

    // Close action mode: the action bar disappears, selection
    // (and with it D-pad focus) stays on the same row.
    private fun exitActionMode() {
        if (actionPos < 0) return
        val pos = actionPos
        actionPos = -1
        actionFocus = 0
        adapter.notifyDataSetChanged()
        if (pos in groupChannels.indices) listView.setSelection(pos)
        updateActionBar()
    }

    // Drop any open row action without side effects — used when
    // the list's content is replaced wholesale by another route
    // (section switch, colour jump, digit jump, search takeover,
    // list close), so a stale mode can never point at a new row.
    private fun clearRowActions() {
        actionPos = -1
        actionFocus = 0
        listGrabPos = -1
        listGrabFrom = -1
        listGrabWorking = null
        // v2.1.20: every path that drops the row actions also
        // drops the action bar — this is the choke point they
        // all pass through (showList, hideList, switchGroup,
        // goToFavourites, search takeover, digit jump).
        updateActionBar()
    }

    // Right/Left inside action mode: step the action focus
    // row -> ★ -> handle (and back). Hard stops at both ends.
    private fun moveActionFocus(delta: Int) {
        if (actionPos < 0) return
        val next = (actionFocus + delta).coerceIn(0, 2)
        if (next == actionFocus) return
        actionFocus = next
        adapter.notifyDataSetChanged()
        if (actionPos in groupChannels.indices) listView.setSelection(actionPos)
        updateActionBar()
    }

    // OK inside action mode. On the row itself it deliberately
    // does NOTHING (the anti-accident guard: a stray OK after an
    // accidental hold is inert). On the ★ it toggles the
    // favourite; on the handle it picks the row up for reorder.
    private fun activateActionIcon() {
        val pos = actionPos
        if (pos < 0) return
        when (actionFocus) {
            1 -> activateActionStar(pos)
            2 -> activateActionReorder(pos)
            else -> { /* row level: inert by design */ }
        }
    }

    // The ★ activation (remote OK and touch tap land here): the
    // mode closes and the toggle runs — toggleFavourite's own
    // focus restore lands the viewer on the channel's row at its
    // new position (top block or plain segment), or on the
    // neighbouring row when it left the Favourites section.
    private fun activateActionStar(pos: Int) {
        val ch = groupChannels.getOrNull(pos) ?: run { exitActionMode(); return }
        exitActionMode()
        toggleFavourite(ch)
    }

    // The reorder activation (remote OK and touch tap land here):
    // pick the row up IN THE LIST. The segment it may slide
    // within is decided by where it sits — the top block /
    // Favourites section is the favourites segment; below the
    // block is the plain segment — and the ★ stays the only way
    // across that boundary.
    private fun activateActionReorder(pos: Int) {
        if (pos !in groupChannels.indices) { exitActionMode(); return }
        val favSegment: Boolean
        val segStart: Int
        val segEnd: Int
        when {
            currentGroup == "Favourites" -> {
                favSegment = true; segStart = 0; segEnd = groupChannels.size - 1
            }
            pos < favTopCount -> {
                favSegment = true; segStart = 0; segEnd = favTopCount - 1
            }
            else -> {
                favSegment = false; segStart = favTopCount; segEnd = groupChannels.size - 1
            }
        }
        actionPos = -1
        actionFocus = 0
        listGrabPos = pos
        listGrabFrom = pos
        listGrabSegStart = segStart
        listGrabSegEnd = segEnd
        listGrabFavSegment = favSegment
        listGrabWorking = groupChannels.toMutableList()
        groupChannels = listGrabWorking!!
        adapter.notifyDataSetChanged()
        listView.setSelection(pos)
        updateActionBar()
    }

    // Slide the grabbed row one step inside its segment (live
    // swap + renumber, exactly the order editor's motion). Hard
    // stops at the segment edges — no wrap, no boundary crossing.
    private fun slideListGrab(delta: Int) {
        val working = listGrabWorking ?: return
        if (listGrabPos < 0) return
        val next = listGrabPos + delta
        if (next < listGrabSegStart || next > listGrabSegEnd) return
        val tmp = working[listGrabPos]
        working[listGrabPos] = working[next]
        working[next] = tmp
        listGrabPos = next
        adapter.clear()
        adapter.addAll(working)
        adapter.notifyDataSetChanged()
        listView.setSelection(next)
    }

    // Drop the grabbed row: persist its segment through the SAME
    // stores the Settings editors write (favourites segment ->
    // favOrder_v1 verbatim; plain segment -> the listOrder_v1
    // merge from showChannelListOrderEditor's Save), then refresh
    // and land focus on the channel at its final position.
    private fun dropListGrab() {
        val working = listGrabWorking ?: return
        val pos = listGrabPos
        val segNames = (listGrabSegStart..listGrabSegEnd).map { working[it].name }
        if (listGrabFavSegment) {
            favOrder = segNames.toMutableList()
            persistFavOrder()
        } else {
            val segIter = segNames.iterator()
            val merged = listOrder.map { name ->
                if (favourites.contains(name) || !segIter.hasNext()) name else segIter.next()
            }.toMutableList()
            for (n in segNames) if (n !in merged) merged.add(n)
            listOrder = merged
            persistListOrder()
        }
        invalidateOrderCache()
        val chName = working.getOrNull(pos)?.name
        listGrabWorking = null
        listGrabPos = -1
        listGrabFrom = -1
        refreshGroup(selectCurrent = false)
        restoreListFocusOn(chName)
    }

    // Back during a grab cancels the move: the working copy is
    // discarded, the persisted order (untouched) is re-displayed,
    // and focus lands back on the grabbed channel at its original
    // position.
    private fun cancelListGrab() {
        if (listGrabPos < 0) return
        val chName = listGrabWorking?.getOrNull(listGrabPos)?.name
        listGrabWorking = null
        listGrabPos = -1
        listGrabFrom = -1
        refreshGroup(selectCurrent = false)
        restoreListFocusOn(chName)
    }

    // Posted selection + focus onto a channel's row in the
    // currently displayed list (shared by the grab drop/cancel).
    private fun restoreListFocusOn(chName: String?) {
        if (chName == null) return
        listView.post {
            if (!listVisible || settingsVisible) return@post
            val pos = groupChannels.indexOfFirst { it.name == chName }
            if (pos < 0) return@post
            listView.requestFocus()
            listView.setSelection(pos)
        }
    }

    // Colour-button target (v2.1.7): land on the Favourites section with
    // focus in the list — opening the list there if it was closed, or
    // switching to it if another category (or search) was showing. If
    // Favourites is empty the list still opens there; its title already
    // explains how to add channels.
    private fun goToFavourites() {
        if (channels.isEmpty()) return
        clearRowActions()
        resetSearch()
        if (!listVisible) {
            listVisible = true
            currentGroup = "Favourites"
            refreshGroup(selectCurrent = true)
            panel.visibility = View.VISIBLE
            focusListRow()
        } else if (currentGroup != "Favourites") {
            currentGroup = "Favourites"
            refreshGroup(selectCurrent = true)
            focusListRow()
        } else {
            // Already browsing Favourites: just put focus back in the list.
            focusListRow()
        }
    }

    // ---------- Search (v2.1.7) ----------

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(searchField.windowToken, 0)
    }

    // Search-trigger entry: if the list is closed it opens the normal
    // way first (v2.1.18 default: All Channels, at the top),
    // and THEN focus lands on the search box at the top. If the list is
    // already open, the trigger just moves focus up to the box. The box
    // text/filter is left exactly as it was.
    private fun onSearchTrigger() {
        if (channels.isEmpty()) return
        if (!listVisible) showList()
        focusSearchBox()
    }

    private fun focusSearchBox() {
        // Posted: when the list has just opened, showList()'s own focus
        // move to the channel rows must land first, then the box wins.
        searchField.post {
            if (!listVisible || settingsVisible) return@post
            searchField.requestFocus()
            searchField.setSelection(searchField.text.length)
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(searchField, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    // Back while focus is in the search box steps back ONE level: any
    // active filter is cleared (the full current-category list comes
    // back, selected on the current channel) and focus returns to the
    // channel rows. A further Back is the normal list Back (close).
    private fun leaveSearchBox() {
        if (searchActive) {
            suppressSearchWatch = true
            searchField.setText("")
            suppressSearchWatch = false
            searchActive = false
            searchQuery = ""
            refreshGroup(selectCurrent = true)
        }
        hideKeyboard()
        focusListRow()
    }

    // Silent state reset (no list refresh): used when the list closes
    // or a category/colour jump is about to refresh the list itself.
    private fun resetSearch() {
        suppressSearchWatch = true
        if (searchField.text.isNotEmpty()) searchField.setText("")
        suppressSearchWatch = false
        searchActive = false
        searchQuery = ""
        hideKeyboard()
    }

    private fun refreshSearchResults(keepSelection: Boolean = false) {
        // Search takes over the displayed list; any open row
        // action belongs to the section list and is dropped.
        clearRowActions()
        val q = searchQuery
        // Search results follow the channel list (v2.1.16): the
        // one list, in his order — search spans all channels.
        val results = effectiveChannels().filter { it.name.contains(q, ignoreCase = true) }
        val prevPos = listView.selectedItemPosition
        favTopCount = 0  // search rows carry no top-block format (v2.1.18)
        groupChannels = results
        groupTitle.text = when {
            results.isEmpty() -> "Search — nothing found"
            else -> "Search: $q"
        }
        adapter.clear()
        adapter.addAll(results)
        adapter.notifyDataSetChanged()
        if (results.isNotEmpty()) {
            val pos = if (keepSelection && prevPos in results.indices) prevPos else 0
            listView.setSelection(pos)
        }
    }

    // ---------- Playback ----------

    // Deterministic start (v2.1.13, Pranto's rule): a FRESH start
    // (cold process — TV was off, or the app was exited and is
    // reopened) always plays the same first channel: the FIRST
    // FAVOURITE (position 1 of the Favourites order) when favourites
    // exist, otherwise channel #1 of the channel list. Resume-last-channel is
    // GONE (it was also a prime freeze suspect: a persisted-state
    // relaunch path; the "lastName" pref is still written by
    // playChannel and still carried in backups, but nothing reads
    // it for start behaviour anymore). This runs only from
    // onCreate; returning to a still-alive session (onStart) never
    // changes the loaded channel.
    private fun findStartChannel(): Int {
        if (channels.isEmpty()) return 0
        val favs = orderedFavouriteChannels()
        if (favs.isNotEmpty()) return channels.indexOf(favs[0])
        val eff = effectiveChannels()
        return if (eff.isNotEmpty()) channels.indexOf(eff[0]) else 0
    }

    private fun playChannel(index: Int, urlIdx: Int, keepStallLadder: Boolean = false,
                            contextSection: String? = null) {
        val ch = channels.getOrNull(index) ?: return
        if (ch.urls.isEmpty()) { advanceAfterFailure(); return }
        // Arrival section (v2.1.16): an explicit section from the
        // caller wins; a jump to a DIFFERENT channel without one
        // (digit shortcut, search pick) defaults to the channel-list
        // section; a reload of the SAME channel (next-server
        // failover, stall-ladder reload, player rebuild, network
        // reload) keeps the section the channel was reached
        // through. Since v2.1.18 nothing reads this for behaviour
        // (zapping walks the combined list directly) — the OSD
        // number always comes from the channel list (see the
        // readout below), and digit jumps resolve there too
        // (v2.1.17). Computed before currentIndex moves.
        if (contextSection != null) playContextSection = contextSection
        else if (index != currentIndex) playContextSection = SECTION_CHANNELS
        // Stall ladder bookkeeping (v2.1.13): a different channel or
        // URL starts the ladder over; a watchdog recovery reload of
        // the SAME stream keeps the ladder where it was, so the
        // escalation survives its own reload/rebuild steps.
        val newUrlIdx = urlIdx.coerceIn(0, ch.urls.size - 1)
        val sameStream = index == currentIndex && newUrlIdx == currentUrlIdx
        if (!sameStream || !keepStallLadder) resetStallLadder()
        // any pending digit entry is finished once a channel starts
        handler.removeCallbacks(commitDigits)
        if (digitBuffer.isNotEmpty()) {
            digitBuffer = ""
            handler.removeCallbacks(osdHide)
            osdView.visibility = View.GONE
        }
        currentIndex = index
        currentUrlIdx = newUrlIdx
        // changing channel always clears a pause
        userPaused = false
        pauseView.visibility = View.GONE
        prefs.edit().putString("lastName", ch.name).apply()
        loadStartedAt = System.currentTimeMillis()
        firstFrameDone = false
        // Fresh stall-watchdog clocks for this load (v2.1.13).
        // v2.1.14: a ladder-driven reload of the SAME stream
        // (keepStallLadder) gets only the short recovery grace —
        // the stream already had its full chance, and the old full
        // grace + a fresh 20 s buffering clock per step stretched
        // the ladder's worst case past a minute of frozen picture.
        stallLastPos = -1
        stallLastPosAt = loadStartedAt
        stallBufferingSince = 0L
        stallProgressSince = 0L
        stallGraceUntil = loadStartedAt +
            (if (keepStallLadder) STALL_RECOVERY_GRACE_MS else STALL_LOAD_GRACE_MS)
        spinner.visibility = View.VISIBLE
        val url = ch.urls[currentUrlIdx]
        plog("LOAD", "'${ch.name}' server ${currentUrlIdx + 1}/${ch.urls.size} " +
            "host=${try { URL(url).host ?: "?" } catch (t: Throwable) { "?" }}" +
            (if (keepStallLadder) " (ladder reload)" else ""))
        val item = MediaItem.Builder()
            .setUri(url)
            .apply { if (url.contains("m3u", ignoreCase = true)) setMimeType(MimeTypes.APPLICATION_M3U8) }
            .build()
        player?.apply {
            setMediaItem(item)
            prepare()
            playWhenReady = true
        }
        // OSD readout (v2.1.16) — ONE canonical rule (Pranto's):
        // however the channel was reached (zap, CH, list pick from
        // either section, digit, shortcut, colour-button jump,
        // deterministic start, failover), the readout shows the
        // channel's CHANNEL-LIST number, a ★ when it is a favourite
        // (the star is what tells the viewer it also lives in
        // Favourites — even when it was reached FROM Favourites,
        // the number stays the channel-list number), and its
        // permanent type tag: "6 - ★ Zee Bangla (Entertainment)".
        // The tag never changes; only the number moves when the
        // list is reordered. (effectiveChannels() contains every
        // channel by construction, so the position always exists;
        // the fallback is belt-and-braces against ever showing 0.)
        val listPos = effectiveChannels().indexOf(ch)
        val osdNum = if (listPos >= 0) listPos + 1 else channels.indexOf(ch) + 1
        val osdStar = if (favourites.contains(ch.name)) "★ " else ""
        val osdTag = if (ch.group.isNotBlank()) " (${ch.group})" else ""
        showOsd("$osdNum - $osdStar${ch.name}$osdTag")
    }

    private fun zap(delta: Int) {
        if (channels.isEmpty()) return
        // Zapping sequence (v2.1.18): the ONE combined list, in
        // order, wrapping — the favourites block first (it IS the
        // top of the list), then the non-favourites in list order,
        // each channel exactly once. This replaces the v2.1.16/17
        // flattened two-section walk (favourites ++ whole list),
        // in which a favourite appeared twice in a full cycle.
        // The arrival-section record is still updated truthfully
        // (top block = Favourites), though nothing reads it for
        // behaviour anymore — digits, the OSD and this walk all
        // read the combined list directly.
        val list = effectiveChannels()
        if (list.isEmpty()) return
        val cur = channels.getOrNull(currentIndex) ?: return
        val from = list.indexOf(cur)
        if (from < 0) return
        val to = ((from + delta) % list.size + list.size) % list.size
        playChannel(channels.indexOf(list[to]), 0,
            contextSection = if (to < orderedFavouriteChannels().size) "Favourites" else SECTION_CHANNELS)
    }

    // Pause like YouTube live: pause freezes the picture; resume jumps to
    // the live edge (the missed part is skipped, nothing is buffered).
    //
    // v2.1.14 — the deliberate-pause flag trap, disarmed. userPaused is
    // the one flag EVERY defence (instant-resume net, both watchdogs)
    // deliberately obeys: while it is true they all stand down by
    // design. Before this round, the media keys PLAY, PLAY_PAUSE and
    // PAUSE all funnelled into a single toggle — so a spurious
    // MEDIA_PLAY arriving on its own (a TV/CEC "play" echo a few
    // seconds after start is a real behaviour on some sets) PAUSED a
    // playing channel and set the flag, producing a total freeze no
    // defence would ever touch, on every channel, repeatable at every
    // play start — the exact field pattern. The keys are now split by
    // meaning: PLAY can only resume, PAUSE can only pause, PLAY_PAUSE
    // keeps toggling (it is the one key whose meaning IS toggle), and
    // every entry is logged with its source.
    private fun togglePause(source: String) {
        if (userPaused) resumeFromPause(source) else pausePlayback(source)
    }

    private fun pausePlayback(source: String) {
        val p = player ?: return
        if (userPaused) {
            plog("PAUSE", "pause via $source ignored — already paused")
            return
        }
        userPaused = true
        p.playWhenReady = false
        spinner.visibility = View.GONE
        pauseView.visibility = View.VISIBLE
        plog("PAUSE", "deliberate pause via $source — every auto-resume " +
            "defence stands down while userPaused=true, by design")
    }

    private fun resumeFromPause(source: String) {
        val p = player ?: return
        if (!userPaused) {
            plog("PAUSE", "resume via $source ignored — not paused")
            return
        }
        userPaused = false
        pauseView.visibility = View.GONE
        spinner.visibility = View.VISIBLE
        try { p.seekToDefaultPosition() } catch (e: Exception) { }
        p.playWhenReady = true
        showOsd("▶  Live")
        plog("PAUSE", "resumed via $source")
    }

    private fun onStreamFailed() {
        val ch = channels.getOrNull(currentIndex) ?: return
        plog("FAILOVER", "'${ch.name}' server ${currentUrlIdx + 1}/${ch.urls.size} failed — " +
            if (currentUrlIdx + 1 < ch.urls.size) "trying the next server" else "moving to the next channel")
        if (currentUrlIdx + 1 < ch.urls.size) {
            playChannel(currentIndex, currentUrlIdx + 1)
        } else {
            advanceAfterFailure()
        }
    }

    private fun advanceAfterFailure() {
        showMessage("This channel is not working.\nMoving to the next one…", 3500)
        val failedIndex = currentIndex
        handler.postDelayed({
            // v2.1.13: only auto-advance if the viewer is still on
            // the channel that failed — the old code zapped 3.5 s
            // later no matter what, yanking the viewer away from a
            // channel they had chosen themselves in the meantime.
            if (currentIndex == failedIndex) zap(1)
        }, 3500)
    }

    private fun startWatchdog() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                try {
                    val p = player
                    // v2.1.9 backstop: recover a player paused by
                    // something other than the viewer (e.g. the system
                    // volume UI's focus/lifecycle churn), even while
                    // the channel list is open. The helper's own guards
                    // (userPaused / networkDown / foreground / state)
                    // keep it from ever fighting a deliberate pause,
                    // a failover, or a backgrounded app.
                    if (p != null) resumeIfExternallyPaused()
                    if (p != null && !listVisible && !networkDown && !userPaused) {
                        val now = System.currentTimeMillis()
                        if (!firstFrameDone && now - loadStartedAt > 10000) {
                            onStreamFailed()
                        }
                        // The frozen-position branch that used to
                        // live here (25 s of frozen position -> one
                        // reload -> fail over) is REPLACED by the
                        // v2.1.13 stall watchdog below: it sampled
                        // too slowly, it never watched a BUFFERING
                        // stall after the first frame, and its
                        // reload counter was reset by
                        // onRenderedFirstFrame — so a stream that
                        // plays a few seconds, dies, reloads and
                        // dies again looped on the same URL forever
                        // without ever escalating.
                    }
                } catch (t: Throwable) { /* watchdog must never crash the app (Throwable since v2.1.14 — see the stall watchdog) */ }
                handler.postDelayed(this, 5000)
            }
        }, 5000)
    }

    // ---------- Stall watchdog (v2.1.13) ----------
    // The freeze has now survived two rounds of pause-theory fixes,
    // so this watchdog does not guess a cause: it DETECTS
    // non-progress and recovers through an escalating ladder. It
    // samples the player every ~2 s and watches the one signal that
    // proves picture and sound are really flowing — the playback
    // position advancing. Every freeze class stops it: an external
    // pause (playWhenReady false — also still healed instantly by
    // the v2.1.10 listener), a hung hardware decoder (READY,
    // playWhenReady true, position frozen), a segment fetch that
    // hangs or a live playlist that stops advancing (BUFFERING
    // forever), a prepare that dies silently (IDLE with
    // playWhenReady true and no error — a state NO earlier defence
    // watched), and a player that fell behind the sliding HLS live
    // window. Pranto's field description — picture AND sound dead,
    // nothing recovers — matches the READY/BUFFERING/IDLE full
    // stalls this covers.
    //
    // Hard guards: it never fires during a deliberate pause, while
    // the app is backgrounded, while the network is known down
    // (the network path owns that case), during the first
    // STALL_LOAD_GRACE_MS after a channel change, or while a
    // recovery step is inside its window. Recovery is invisible:
    // no messages, no dialogs — the freeze simply ends.
    private fun startStallWatchdog() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                // Throwable, not Exception (v2.1.14): an Error here
                // (e.g. a NoSuchMethodError on old firmware) would
                // otherwise kill the sampler chain SILENTLY — the
                // runnable would never re-post and no defence would
                // run again for the rest of the process.
                try { stallTick() } catch (t: Throwable) { /* watchdog must never crash the app */ }
                handler.postDelayed(this, STALL_SAMPLE_MS)
            }
        }, STALL_SAMPLE_MS)
    }

    // Watchdog heartbeat (v2.1.14): proves the sampler was ALIVE at
    // the moment of a freeze and states its guard values + verdict.
    // Written on every evaluation while playback is progressing and
    // whenever the verdict changes; an unchanged non-progress
    // verdict repeats only every 10th evaluation (~20 s), so a long
    // freeze cannot push the freeze's own first seconds out of the
    // ring.
    private fun stallHeartbeat(verdict: String, p: ExoPlayer, advanced: Boolean) {
        val sig = "$verdict|${p.playbackState}|${p.playWhenReady}|" +
            "$userPaused|$activityStarted|$networkDown|$stallLadderStep"
        if (advanced || sig != lastHeartbeatSig || heartbeatRepeats >= 9) {
            lastHeartbeatSig = sig
            heartbeatRepeats = 0
            plog("WATCH", "eval verdict=$verdict state=${playbackStateName(p.playbackState)} " +
                "pwr=${p.playWhenReady} pos=${p.currentPosition} userPaused=$userPaused " +
                "activityStarted=$activityStarted networkDown=$networkDown ladder=$stallLadderStep")
        } else {
            heartbeatRepeats++
        }
    }

    private fun stallTick() {
        val p = player ?: return
        val now = System.currentTimeMillis()
        // v2.1.14: a stale networkDown must not silently disarm the
        // watchdog for the rest of the process.
        correctStaleNetworkFlag("stall-watchdog")
        // Excluded states: just keep the timers fresh, so returning
        // to playback never fires instantly. The blocking guard is
        // named in the heartbeat (v2.1.14) — a stall the watchdog can
        // see but must not touch now says WHY, out loud, in the log.
        if (!activityStarted || userPaused || networkDown || p.currentMediaItem == null) {
            stallLastPosAt = now
            stallBufferingSince = 0L
            stallProgressSince = 0L
            stallHeartbeat(when {
                p.currentMediaItem == null -> "NO-ITEM"
                !activityStarted -> "BLOCKED-activityStarted"
                userPaused -> "BLOCKED-userPaused"
                else -> "BLOCKED-networkDown"
            }, p, advanced = false)
            return
        }
        val state = p.playbackState
        var advanced = false
        // Progress tracking. The ladder is forgiven only after
        // SUSTAINED progress (STALL_PROGRESS_RESET_MS of continuous
        // advance): a stream that plays a few seconds and dies
        // again must keep escalating, not restart the ladder on
        // every brief spurt — that reset-on-first-frame flaw is
        // what let the old watchdog loop forever.
        if (state == Player.STATE_READY || state == Player.STATE_BUFFERING) {
            val pos = p.currentPosition
            if (stallLastPos < 0) {
                stallLastPos = pos
                stallLastPosAt = now
            } else if (pos != stallLastPos) {
                advanced = true
                if (stallProgressSince == 0L) stallProgressSince = now
                stallLastPos = pos
                stallLastPosAt = now
                if (stallLadderStep != 0 &&
                    now - stallProgressSince >= STALL_PROGRESS_RESET_MS) {
                    resetStallLadder()
                }
            }
        }
        // Buffering clock (IDLE included, see header).
        if (state == Player.STATE_BUFFERING || state == Player.STATE_IDLE) {
            if (stallBufferingSince == 0L) stallBufferingSince = now
        } else {
            stallBufferingSince = 0L
        }
        if (now < stallGraceUntil) { stallHeartbeat("GRACE", p, advanced); return }
        // A recovery step gets a clean window to work in; escalate
        // only if progress has not resumed when it expires.
        if (stallRecoveryAt != 0L && now - stallRecoveryAt < STALL_RECOVERY_WINDOW_MS) {
            stallHeartbeat("RECOVERY-WINDOW", p, advanced)
            return
        }
        // v2.1.14: STATE_ENDED was the one state NO defence watched.
        // The resume net explicitly leaves ENDED to "the failover
        // logic", but failover only ever ran from onPlayerError —
        // a live playlist that simply closes (ENDLIST) reached ENDED
        // and froze on its last frame forever, invisible to every
        // defence. It is a stall; the ladder owns it now.
        if (state == Player.STATE_ENDED) {
            stallHeartbeat("STALL-ENDED", p, advanced)
            plog("STALL", "player reached STATE_ENDED on a live channel — treating it as a stall")
            stallProgressSince = 0L
            fireStallRecovery()
            return
        }
        val readyStall = state == Player.STATE_READY && p.playWhenReady &&
            stallLastPos >= 0 && now - stallLastPosAt >= STALL_READY_MS
        val bufferStall = stallBufferingSince != 0L &&
            now - stallBufferingSince >= STALL_BUFFERING_MS
        if (readyStall || bufferStall) {
            stallHeartbeat(if (readyStall) "STALL-READY" else "STALL-BUFFERING", p, advanced)
            stallProgressSince = 0L
            fireStallRecovery()
        } else {
            stallHeartbeat(if (advanced) "PROGRESS" else "WATCHING", p, advanced)
        }
    }

    // The recovery ladder: each step runs only if the previous one
    // did not restore sustained progress within its window. The
    // ladder resets on sustained progress (stallTick) or when the
    // stream changes (playChannel).
    private fun fireStallRecovery() {
        val p = player ?: return
        plog("STALL", "recovery ladder step ${stallLadderStep + 1} firing " +
            "(1=live-edge seek, 2=reload same server, 3=player rebuild, 4=failover)")
        when (stallLadderStep) {
            0 -> {
                // (1) Jump to the live edge — cures a player that
                // fell behind the sliding HLS live window (its
                // position sits outside the window and nothing
                // plays, with no error).
                try { p.seekToDefaultPosition() } catch (e: Exception) { }
                p.playWhenReady = true
            }
            1 -> {
                // (2) Reload the same URL from scratch.
                playChannel(currentIndex, currentUrlIdx, keepStallLadder = true)
            }
            2 -> {
                // (3) Rebuild the player itself — the only cure
                // for a hung hardware decoder instance on a cheap
                // TV chip: a reload reuses the same wedged
                // decoder, a fresh player does not.
                rebuildPlayer()
            }
            else -> {
                // (4) Give this URL up: the existing failover
                // moves to the channel's next backup URL, or on
                // to the next channel when none are left.
                resetStallLadder()
                onStreamFailed()
                return
            }
        }
        stallLadderStep++
        stallRecoveryAt = System.currentTimeMillis()
    }

    private fun rebuildPlayer() {
        val old = player
        playerView.player = null
        try { old?.release() } catch (e: Exception) { }
        val np = createPlayer()
        player = np
        playerView.player = np
        playChannel(currentIndex, currentUrlIdx, keepStallLadder = true)
    }

    private fun resetStallLadder() {
        stallLadderStep = 0
        stallRecoveryAt = 0L
    }

    private fun registerNetworkWatch() {
        // registerDefaultNetworkCallback needs API 26+. On API 21-25 the call
        // fails with NoSuchMethodError (an Error, not an Exception), so guard
        // by SDK level and catch Throwable — never crash at startup over this.
        if (android.os.Build.VERSION.SDK_INT < 26) return
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onLost(network: Network) {
                    networkDown = true
                    plog("NET", "onLost — networkDown=true (all recovery defences stand down until onAvailable)")
                    handler.post { showMessage("No internet, trying again…", 0) }
                }
                override fun onAvailable(network: Network) {
                    // v2.1.13 ROOT-CAUSE FIX (relaunch freeze):
                    // onAvailable does not only fire after a real
                    // loss. It also fires once at registration when a
                    // network is already up, and — the dangerous one
                    // — when a freshly-booted TV finishes validating
                    // its network a few SECONDS after the app has
                    // started, while a channel is already playing.
                    // The old code re-prepared the playing stream on
                    // EVERY onAvailable; that mid-playback
                    // re-prepare, landing on a cold TV's still-warming
                    // decoder, is the app's own machinery producing
                    // exactly the field pattern "fresh install fine,
                    // after a TV restart it plays a few seconds and
                    // hard-freezes". Now the reload happens ONLY when
                    // recovering from an actual loss (onLost set
                    // networkDown) or when nothing is loaded at all.
                    // A healthy playing stream is never touched.
                    val wasDown = networkDown
                    networkDown = false
                    handler.post {
                        hideMessage()
                        val pl = player
                        val reload = wasDown || pl == null || pl.currentMediaItem == null
                        plog("NET", "onAvailable wasDown=$wasDown — " +
                            (if (reload) "reloading current channel" else "healthy stream left untouched"))
                        if (reload) {
                            playChannel(currentIndex, currentUrlIdx)
                        }
                    }
                }
            })
        } catch (t: Throwable) { /* older devices: watchdog still covers retries */ }
    }

    // ---------- OSD / messages ----------

    private val osdHide = Runnable { osdView.visibility = View.GONE }
    private fun showOsd(text: String) {
        osdView.text = text
        osdView.visibility = View.VISIBLE
        handler.removeCallbacks(osdHide)
        handler.postDelayed(osdHide, 3000)
    }

    private val msgHide = Runnable { msgView.visibility = View.GONE }
    private fun showMessage(text: String, autoHideMs: Long) {
        msgView.text = text
        msgView.visibility = View.VISIBLE
        handler.removeCallbacks(msgHide)
        if (autoHideMs > 0) handler.postDelayed(msgHide, autoHideMs)
    }
    private fun hideMessage() {
        handler.removeCallbacks(msgHide)
        msgView.visibility = View.GONE
    }

    // ---------- Keys ----------

    private val commitDigits = Runnable { commitDigitBuffer() }

    // One commit path for every digit sequence, in priority order:
    //  (1) the settings code 7612 -> open Settings (never a channel jump)
    //  (2) a saved shortcut number -> its assigned channel
    //  (3) a valid position in the channel list -> that channel
    //  (4) anything else -> ignored, nothing happens
    private fun commitDigitBuffer() {
        val seq = digitBuffer
        digitBuffer = ""
        handler.removeCallbacks(commitDigits)
        handler.removeCallbacks(osdHide)
        osdView.visibility = View.GONE
        clearListDigitReadout()
        if (seq.isEmpty()) return
        if (seq == SETTINGS_CODE) { openSettings(); return }
        val targetName = shortcuts[seq]
        if (targetName != null) {
            val idx = channels.indexOfFirst { it.name == targetName }
            if (idx >= 0) { playChannel(idx, 0); showDigitJumpInList(); return }
            // channel no longer in the list: shortcut is inactive, fall
            // through to the plain position jump below
        }
        val n = seq.toIntOrNull()
        // A plain number is a position in the ONE channel list
        // (v2.1.17) — always, unconditionally: whatever section is
        // on screen and however the playing channel was reached
        // make no difference, and a favourite target is reached by
        // its channel-list number like any other channel.
        // Favourites owns NO numbers — it is a display/picking
        // section only, and since v2.1.17 its rows show this same
        // channel-list number (see the adapter), so the typed
        // number, both sections' row numbers, the search numbers
        // and the readout number are one and the same. (v2.1.16
        // resolved the number inside the current section instead,
        // which killed every number larger than the favourites
        // count from the app's Favourites start — type 42 did
        // nothing.) Out of range for the channel list is ignored,
        // exactly as before. The jump carries the channel-list
        // section as its arrival context — that record now feeds
        // ONLY the zap starting slot; digits never read it.
        val allChannels = channelsInGroup(SECTION_CHANNELS)
        if (n != null && n in 1..allChannels.size) {
            playChannel(channels.indexOf(allChannels[n - 1]), 0,
                contextSection = SECTION_CHANNELS)
            showDigitJumpInList()
        }
    }

    // A digit jump that fires while the list is open (digits typed
    // fullscreen, then the list opened before the 2 s window
    // expired): the view follows the number — it switches to the
    // All Channels section with the jumped-to channel's row
    // selected and focused, because that is the list the number
    // belongs to (v2.1.17). Fullscreen jumps never see this.
    // (v2.1.18: in the ONE combined list the jumped-to channel has
    // exactly one row, so selectCurrent lands on the number's own
    // row — no adjustment needed.)
    private fun showDigitJumpInList() {
        if (!listVisible) return
        clearRowActions()
        resetSearch()
        currentGroup = SECTION_CHANNELS
        refreshGroup(selectCurrent = true)
        focusListRow()
    }

    private fun cancelDigitBuffer() {
        digitBuffer = ""
        handler.removeCallbacks(commitDigits)
        handler.removeCallbacks(osdHide)
        osdView.visibility = View.GONE
        clearListDigitReadout()
    }

    // The in-list digit readout (v2.1.21): mirror the typed digits
    // into the panel's hint line while the channel list is open
    // (the panel covers the fullscreen OSD, so the OSD alone could
    // hide the digits behind it), and restore the hint on every
    // buffer exit — commit (jump or ignore) and cancel alike.
    private fun showListDigitReadout() {
        listDigitReadout = true
        panelHint.text = "Go to channel: $digitBuffer"
    }

    private fun clearListDigitReadout() {
        if (!listDigitReadout) return
        listDigitReadout = false
        panelHint.text = panelHintDefault
    }

    // The emergency exit itself (v2.1.22): log the death first —
    // the playback log survives process death, so the next launch
    // shows this exit was deliberate — then end the task and kill
    // the process outright. The guards make a stale timer
    // harmless: it can only act while the key is still held and
    // the activity is not already on its way out.
    private fun forceCloseApp() {
        if (!backHeld || isFinishing) return
        plog("EXIT", "Back held over 3 s - force closing the app (v2.1.22 emergency exit)")
        finishAndRemoveTask()
        exitProcess(0)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        // Hold-Back force close (v2.1.22): arm the 3 s timer on a
        // fresh Back down, disarm it on the up. NOTHING is consumed
        // or altered here — execution falls through to every state
        // branch below exactly as before, so all short-press Back
        // behaviour (which fires on ACTION_DOWN in every state) is
        // preserved byte-for-byte in effect, and a hold that ends
        // before 3 s is simply a long short-press under the old
        // rules. Only a hold still in progress at 3 s force-closes.
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                    backHeld = true
                    handler.removeCallbacks(forceCloseRunnable)
                    handler.postDelayed(forceCloseRunnable, BACK_HOLD_EXIT_MS)
                }
                KeyEvent.ACTION_UP -> {
                    backHeld = false
                    handler.removeCallbacks(forceCloseRunnable)
                }
            }
        }
        // Playback log (v2.1.14): record the arrival of the keys that
        // can affect playback (media keys, OK, volume) with their
        // timestamps — if the TV or CEC injects a PAUSE seconds after
        // a channel starts, this line is the proof. First press only
        // (repeatCount 0), so a held key cannot flood the ring.
        if (down && event.repeatCount == 0) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK,
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER,
                KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN,
                KeyEvent.KEYCODE_VOLUME_MUTE ->
                    plog("KEY", "down ${keyName(event.keyCode)} (${event.keyCode})")
            }
        }
        // Volume keys (v2.1.9): NEVER consumed by this app, in any state.
        // They go straight back to the framework untouched, so the TV's
        // own volume control always works — see resumeIfExternallyPaused()
        // for the playback freeze this pairs with.
        if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
            event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
            event.keyCode == KeyEvent.KEYCODE_VOLUME_MUTE) {
            return super.dispatchKeyEvent(event)
        }
        if (settingsVisible) {
            // Settings has its own focus navigation; digit keys belong to
            // its dialogs, never to the jump buffer. Back leaves WITHOUT
            // saving (the editor works on a copy until Save is pressed).
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (down) closeSettings()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
        // Colour buttons (v2.1.7): red / green / yellow / blue ALL jump
        // straight to the Favourites section — the remote's least-used
        // buttons become one big, easy target. Settings above returns
        // early, and a showing dialog receives its own keys, so neither
        // is ever hijacked. While a digit jump is being typed the colour
        // keys are ignored, so they can't disturb the digit entry.
        if (event.keyCode == KeyEvent.KEYCODE_PROG_RED ||
            event.keyCode == KeyEvent.KEYCODE_PROG_GREEN ||
            event.keyCode == KeyEvent.KEYCODE_PROG_YELLOW ||
            event.keyCode == KeyEvent.KEYCODE_PROG_BLUE) {
            // While a row action is open (v2.1.19) the colour keys
            // are inert: leaving the list mid-grab would orphan the
            // working copy. Back out of the mode first.
            if (down && event.repeatCount == 0 && digitBuffer.isEmpty() &&
                actionPos < 0 && listGrabPos < 0) goToFavourites()
            return true
        }
        // Search triggers (v2.1.7): the whole SEARCH_TRIGGER_KEYS family
        // (Search, Menu + its CEC/TV forms, Guide, Info, DVR, Help, …)
        // does one thing — put focus on the search box at the top of
        // the channel list, opening the list first if it was closed.
        // Consumed here in ALL states below Settings, so MENU in
        // particular can never fall through to an options menu (this
        // app has none — the only legacy Menu handling was "open the
        // list" in fullscreen, which this trigger now supersedes: it
        // opens the list too, landing on the search box). While a digit
        // jump is being typed the triggers are ignored, like the
        // colour keys. In the shortcut picker dialog, the dialog's own
        // key listener gives these keys the same job for its field.
        if (event.keyCode in SEARCH_TRIGGER_KEYS) {
            if (down && event.repeatCount == 0 && digitBuffer.isEmpty() &&
                actionPos < 0 && listGrabPos < 0) onSearchTrigger()
            return true
        }
        if (listVisible) {
            // In-list row actions (v2.1.19) own the navigation keys
            // while open — BEFORE the plain list handling below, so
            // Left/Right can't switch the section out from under an
            // open mode and Up/Down can't scroll away from it.
            // Focus never leaves the ListView widget in these modes;
            // everything here is selection + state, which is also
            // why the search box can never steal focus from them.
            if (listGrabPos >= 0) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                        if (down) slideListGrab(-1)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                        if (down) slideListGrab(1)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        if (down && event.repeatCount == 0) dropListGrab()
                        return true
                    }
                    KeyEvent.KEYCODE_BACK -> {
                        if (down) cancelListGrab()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> return true
                    // Digits are inert during a grab (v2.1.21): the
                    // mode owns the keys, like the colour/search keys.
                    KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2,
                    KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_5,
                    KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_8,
                    KeyEvent.KEYCODE_9 -> return true
                    else -> return super.dispatchKeyEvent(event)
                }
            }
            if (actionPos >= 0) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (down && event.repeatCount == 0) moveActionFocus(1)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (down && event.repeatCount == 0) moveActionFocus(-1)
                        return true
                    }
                    // Up/Down are swallowed: the mode must be used
                    // or Backed out of, never scrolled away from.
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN -> return true
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        if (down && event.repeatCount == 0) activateActionIcon()
                        return true
                    }
                    KeyEvent.KEYCODE_BACK -> {
                        if (down) exitActionMode()
                        return true
                    }
                    // Digits are inert in action mode too (v2.1.21):
                    // the mode owns the keys, like the colour/search
                    // keys — the jump buffer is a plain-list feature.
                    KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2,
                    KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_5,
                    KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_8,
                    KeyEvent.KEYCODE_9 -> return true
                    else -> return super.dispatchKeyEvent(event)
                }
            }
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { if (down) switchGroup(-1); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { if (down) switchGroup(1); return true }
                // CH+/CH− (v2.1.7) move the list selection exactly like
                // D-pad Up/Down (fullscreen zapping already used them).
                KeyEvent.KEYCODE_CHANNEL_UP -> { if (down) moveListSelection(-1); return true }
                KeyEvent.KEYCODE_CHANNEL_DOWN -> { if (down) moveListSelection(1); return true }
                KeyEvent.KEYCODE_BACK -> {
                    if (down) {
                        // Back is a staircase (v2.1.21), each press
                        // stepping one level and the earlier steps
                        // keeping their priority:
                        //  (1) a pending digit jump is cancelled —
                        //      the fullscreen Back rule;
                        //  (2) focus in the search box steps back to
                        //      the channel rows, filter cleared (the
                        //      long-standing search step);
                        //  (3) in the plain-rows state (no filter
                        //      active) with the selection BELOW row
                        //      0, Back JUMPS TO THE TOP — row 0
                        //      selected, the list stays open. With
                        //      the open-on-current-channel default,
                        //      the staircase reads: open at the
                        //      playing channel's row → Back → top
                        //      of the list → Back → closed;
                        //  (4) already at row 0 (or a search filter
                        //      still active with focus on the rows,
                        //      where step 3 does not apply) — Back
                        //      closes the list, as it always has.
                        if (digitBuffer.isNotEmpty()) cancelDigitBuffer()
                        else if (searchField.hasFocus()) leaveSearchBox()
                        else if (!searchActive && listView.selectedItemPosition > 0) {
                            listView.setSelection(0)
                        }
                        else hideList()
                    }
                    return true
                }
                // OK with digits pending commits the jump NOW
                // (v2.1.21), exactly as fullscreen — without this,
                // OK would play the highlighted row instead of the
                // typed number. Only with focus on the rows: with
                // the search box focused, OK is the field's own key
                // (and the buffer cannot be pending from box typing
                // anyway — digits there are text, see below). With
                // no digits pending this branch passes the key on
                // untouched, so the ListView click behaves as ever.
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (down && digitBuffer.isNotEmpty() && !searchField.hasFocus()) {
                        commitDigitBuffer()
                        return true
                    }
                    return super.dispatchKeyEvent(event)
                }
                // Digit keys (v2.1.21): with focus on the channel
                // rows they feed the SAME jump buffer as fullscreen
                // — same 2 s window from the last digit, same
                // commit path, same landing (showDigitJumpInList
                // keeps the list open on the jumped-to row). Before
                // v2.1.21 they fell through to the focused view and
                // never jumped (the ListView's own key handling ate
                // them). With focus in the SEARCH BOX they are text
                // for the filter and pass through untouched — focus
                // is the whole boundary: box = text, rows = jump.
                // (Search results can be on screen while focus sits
                // on the rows — after leaving the box the filter is
                // cleared anyway — and digits then jump, as here.)
                KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2,
                KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_5,
                KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_8,
                KeyEvent.KEYCODE_9 -> {
                    if (searchField.hasFocus()) return super.dispatchKeyEvent(event)
                    if (down) {
                        if (digitBuffer.length < 6) {
                            digitBuffer += (event.keyCode - KeyEvent.KEYCODE_0).toString()
                        }
                        // the fullscreen readout (may peek out from
                        // behind the panel) AND the guaranteed-
                        // visible mirror in the panel's hint line
                        showOsd(digitBuffer)
                        showListDigitReadout()
                        handler.removeCallbacks(commitDigits)
                        handler.postDelayed(commitDigits, DIGIT_WINDOW_MS)
                    }
                    return true
                }
            }
            return super.dispatchKeyEvent(event)
        }
        when (event.keyCode) {
            // Media keys split by meaning (v2.1.14, see pausePlayback):
            // PLAY can only resume and PAUSE can only pause, so a stray
            // PLAY can never pause the channel; PLAY_PAUSE still toggles.
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (down) resumeFromPause("MEDIA_PLAY key"); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (down) pausePlayback("MEDIA_PAUSE key"); return true }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { if (down) togglePause("MEDIA_PLAY_PAUSE key"); return true }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> { if (down) zap(-1); return true }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> { if (down) zap(1); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                // OK with digits pending = jump NOW, don't wait out the window
                if (down) {
                    if (digitBuffer.isNotEmpty()) commitDigitBuffer() else showList()
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT ->
                { if (down) showList(); return true }
            KeyEvent.KEYCODE_BACK -> {
                if (down) {
                    if (digitBuffer.isNotEmpty()) cancelDigitBuffer() else showList()
                }
                return true
            }
            KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3,
            KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_7,
            KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_9 -> {
                if (down) {
                    if (digitBuffer.length < 6) {
                        digitBuffer += (event.keyCode - KeyEvent.KEYCODE_0).toString()
                    }
                    // big on-screen readout of the digits typed so far; the
                    // 2 s window restarts at EVERY digit (measured from the
                    // last one), so a slow TV remote still gets both digits in
                    showOsd(digitBuffer)
                    handler.removeCallbacks(commitDigits)
                    handler.postDelayed(commitDigits, DIGIT_WINDOW_MS)
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onStart() {
        super.onStart()
        activityStarted = true
        plog("LIFE", "onStart (activityStarted=true)")
        if (!userPaused) player?.play()
    }
    override fun onStop() {
        super.onStop()
        plog("LIFE", "onStop — activityStarted=false, player.pause() (the app's only lifecycle pause)")
        activityStarted = false
        player?.pause()
    }
    // Log-only overrides (v2.1.14): they change nothing — they exist
    // so the exported log shows the full lifecycle sequence around a
    // freeze (a TV firmware that stops/starts the activity seconds
    // after boot leaves its fingerprints here).
    override fun onPause() {
        super.onPause()
        plog("LIFE", "onPause")
    }
    override fun onResume() {
        super.onResume()
        plog("LIFE", "onResume")
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        plog("LIFE", "onWindowFocusChanged hasFocus=$hasFocus")
        // The system volume UI has just dismissed / focus is back: undo
        // any pause that churn caused (v2.1.9, see below).
        if (hasFocus) resumeIfExternallyPaused()
    }

    // v2.1.9 — the volume-down freeze. Diagnosis: this app never handled
    // volume keys at all (they fell through dispatchKeyEvent untouched),
    // but it was defenceless around the system volume UI that a volume
    // press raises on the TV: that UI takes window focus, and the churn
    // can leave the player paused via the onStop() path — while NOTHING
    // in the app would ever start it again. togglePause() was the only
    // resume and it needs a deliberate press; the watchdog's frozen-
    // stream branch requires playWhenReady, so a player sitting paused
    // with playWhenReady=false (userPaused never set, no "Paused"
    // badge shown) stayed frozen forever — exactly the field symptom.
    // Defence: a pause the viewer did not ask for is never allowed to
    // stick. On window-focus return, and every watchdog tick, if the
    // viewer has not paused, the network is up, the app is in the
    // foreground and a loaded stream is sitting paused, press play
    // again. A deliberate pause sets userPaused first, so it is never
    // overridden; error/failover states (IDLE/ENDED) are left to the
    // failover logic, and a stopped (backgrounded) app stays silent.
    //
    // v2.1.10 strengthening (field report: on v2.1.9 a channel could
    // still freeze a few seconds in, on any channel, with no key press):
    // the diff v2.1.6→v2.1.9 adds NO new pause call — onStop() below is
    // still the only non-viewer pause in the app — but v2.1.7 added the
    // app's first IME/showSoftInput and extra focus-churn paths, which
    // on TV firmware can drive exactly that lifecycle, and this helper
    // had three holes: it ran only on focus return / watchdog tick, it
    // ignored a pause landing in STATE_IDLE (e.g. mid-prepare), and a
    // focus-return event is not guaranteed after IME/overlay churn.
    // Now the player listener (onPlayWhenReadyChanged) calls this the
    // moment playWhenReady drops, and IDLE-with-a-loaded-item heals
    // too. ENDED stays with the failover logic.
    private fun resumeIfExternallyPaused() {
        val p = player ?: return
        // v2.1.14: never let a stale networkDown flag disarm this net
        // (see correctStaleNetworkFlag).
        correctStaleNetworkFlag("resume-net")
        if (p.playWhenReady) { lastResumeOutcome = ""; return }
        val state = p.playbackState
        // Same guards, same healing as before — but the outcome is
        // now LOGGED (deduped: an unchanged outcome is written once,
        // so the 5 s watchdog backstop cannot flood the ring). If a
        // freeze ever shows "BLOCKED userPaused=true" while nobody
        // pressed pause, the KEY/PAUSE lines just above it in the log
        // name the culprit.
        val outcome: String = when {
            !activityStarted -> "BLOCKED by activityStarted=false"
            userPaused -> "BLOCKED by userPaused=true — the deliberate-pause " +
                "flag is set; if nobody pressed pause, this is the trap"
            networkDown -> "BLOCKED by networkDown=true"
            p.currentMediaItem == null -> "BLOCKED — no media item loaded"
            state == Player.STATE_READY || state == Player.STATE_BUFFERING ||
                state == Player.STATE_IDLE -> {
                    p.play()
                    "HEALED in state ${playbackStateName(state)} — p.play() pressed"
                }
            else -> "BLOCKED — state ${playbackStateName(state)} is owned by the stall watchdog"
        }
        if (outcome != lastResumeOutcome) {
            lastResumeOutcome = outcome
            plog("RESUME", "playWhenReady=false, state=${playbackStateName(state)}: $outcome")
        }
    }
    override fun onDestroy() {
        // v2.1.22: a pending hold-Back timer must never outlive the
        // activity (its guards already make it a no-op, this is the
        // belt-and-braces removal).
        backHeld = false
        handler.removeCallbacks(forceCloseRunnable)
        super.onDestroy(); player?.release(); player = null
    }

    // ---------- Channel list loading ----------

    private fun parseM3u(text: String): MutableList<Channel> {
        val out = mutableListOf<Channel>()
        var name: String? = null
        var group = "Entertainment"
        var country = "BD"
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.startsWith("#EXTINF")) {
                name = line.substringAfterLast(",", "").trim()
                val g = Regex("""group-title="([^"]*)"""").find(line)?.groupValues?.get(1)
                if (!g.isNullOrBlank()) group = g
                val c = Regex("""tvg-country="([^"]*)"""").find(line)?.groupValues?.get(1)
                country = if (!c.isNullOrBlank()) c else "BD"
            } else if (line.startsWith("http")) {
                val url = line.split("#")[0].trim()
                val n = name ?: continue
                val last = out.lastOrNull()
                if (last != null && last.name == n && last.group == group) {
                    if (!last.urls.contains(url)) last.urls.add(url)
                } else {
                    out.add(Channel(n, group, country, mutableListOf(url)))
                }
                name = null
            }
        }
        return out
    }

    private fun loadBestLocalList(): MutableList<Channel> {
        // cached copy from a previous remote update
        try {
            val f = File(filesDir, "channels.m3u")
            if (f.exists()) {
                val parsed = parseM3u(f.readText())
                if (parsed.size >= 5) return parsed
            }
        } catch (e: Exception) { }
        // built-in asset
        try {
            val text = assets.open("channels.m3u").bufferedReader().use { it.readText() }
            val parsed = parseM3u(text)
            if (parsed.isNotEmpty()) return parsed
        } catch (e: Exception) { }
        return mutableListOf(
            Channel("Zee Bangla", "Entertainment", "IN", mutableListOf(
                "https://raw.githubusercontent.com/amazeyourself/adaptive-streams/refs/heads/main/streams/in/YuppTV/ZeeBanglaHD.m3u8",
                "https://tvsen6.aynaott.com/ZeeBangla/index.m3u8"))
        )
    }

    private fun fetchRemoteList() {
        thread {
            try {
                val conn = URL(REMOTE_LIST_URL).openConnection() as HttpURLConnection
                conn.connectTimeout = 12000
                conn.readTimeout = 20000
                conn.setRequestProperty("User-Agent", "Mozilla/5.0")
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val parsed = parseM3u(body)
                if (parsed.size >= 5) {
                    try { File(filesDir, "channels.m3u").writeText(body) } catch (e: Exception) { }
                    runOnUiThread {
                        // A list refresh NEVER touches the playing
                        // stream (v2.1.13, audited): the player holds
                        // its own media item, and this block only
                        // swaps the list data, re-points currentIndex
                        // at the same channel NAME in the new list,
                        // and refreshes the list UI if it is open.
                        // Playback continues byte-for-byte undisturbed.
                        val curName = channels.getOrNull(currentIndex)?.name
                        channels = parsed
                        invalidateOrderCache()
                        val ni = if (curName != null) channels.indexOfFirst { it.name == curName } else -1
                        if (ni >= 0) currentIndex = ni
                        else if (currentIndex >= channels.size) currentIndex = 0
                        if (listVisible) {
                            if (searchActive) refreshSearchResults()
                            else refreshGroup(selectCurrent = true)
                        }
                    }
                }
            } catch (e: Exception) { /* keep local list silently */ }
        }
    }
}
