package com.ahad.simpleiptv

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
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
import kotlin.concurrent.thread

class MainActivity : Activity() {

    data class Channel(val name: String, val group: String, val country: String, val urls: MutableList<String>)

    companion object {
        const val REMOTE_LIST_URL = "https://raw.githubusercontent.com/AhsanRahman123/SimpleIPTV/main/channels.m3u"
        val GROUP_ORDER = listOf("Favourites", "Bangladesh", "India")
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

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("iptv2", Context.MODE_PRIVATE) }
    private var favourites: MutableSet<String> = mutableSetOf()

    // watchdog state
    private var loadStartedAt = 0L
    private var firstFrameDone = false
    private var lastPosition = -1L
    private var lastPositionAt = 0L
    private var stallReloads = 0

    private var digitBuffer = ""
    private var networkDown = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)

        favourites = (prefs.getStringSet("favs", emptySet()) ?: emptySet()).toMutableSet()

        channels = loadBestLocalList()
        buildUi()

        player = ExoPlayer.Builder(this, buildRenderersFactory()).build().also { p ->
            playerView.player = p
            p.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    onStreamFailed()
                }
                override fun onRenderedFirstFrame() {
                    firstFrameDone = true
                    stallReloads = 0
                    hideMessage()
                    spinner.visibility = View.GONE
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) {
                        firstFrameDone = true
                        spinner.visibility = View.GONE
                    } else if (state == Player.STATE_BUFFERING && !userPaused) {
                        // rebuffering stall: show the wheel instead of a frozen/blank picture
                        spinner.visibility = View.VISIBLE
                    }
                }
            })
        }

        registerNetworkWatch()
        startWatchdog()

        val startIdx = findStartChannel()
        playChannel(startIdx, 0)
        fetchRemoteList()
    }

    // ---------- Player setup ----------

    // Some cheap TV/phone hardware video decoders corrupt certain streams
    // (the picture turns green or breaks into glitch bands while the sound
    // stays fine). Prefer a SOFTWARE video decoder whenever the device has
    // one, and keep decoder fallback on so a failing decoder is swapped for
    // the next one instead of showing a broken picture.
    private fun isSoftwareDecoder(name: String): Boolean {
        val n = name.lowercase()
        return n.startsWith("omx.google.") || n.startsWith("c2.android.") ||
            n.contains("software") || n.contains(".sw.") || n.endsWith(".sw")
    }

    private fun buildRenderersFactory(): DefaultRenderersFactory {
        val selector = object : MediaCodecSelector {
            override fun getDecoderInfos(
                mimeType: String,
                requiresSecureDecoder: Boolean,
                requiresTunnelingDecoder: Boolean
            ): List<MediaCodecInfo> {
                val infos = MediaCodecSelector.DEFAULT.getDecoderInfos(
                    mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
                if (!MimeTypes.isVideo(mimeType)) return infos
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
        }
        headerRow.addView(groupTitle, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(navButton("▶", 1), LinearLayout.LayoutParams(dp(72), dp(64)))
        panel.addView(headerRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(6) })
        val hint = TextView(this).apply {
            text = "Tap ◀ ▶ or use Left / Right = change group • Hold OK = favourite ★"
            setTextColor(Color.parseColor("#8A94A6"))
            textSize = 16f
            setPadding(dp(6), 0, 0, dp(8))
        }
        panel.addView(hint)

        adapter = object : ArrayAdapter<Channel>(this, android.R.layout.simple_list_item_1, mutableListOf()) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                val ch = getItem(position)!!
                val num = channels.indexOf(ch) + 1
                val star = if (favourites.contains(ch.name)) "★ " else ""
                v.text = "$num.  $star${ch.name}"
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
                val ch = groupChannels.getOrNull(pos) ?: return@setOnItemClickListener
                hideList()
                playChannel(channels.indexOf(ch), 0)
            }
            setOnItemLongClickListener { _, _, pos, _ ->
                val ch = groupChannels.getOrNull(pos) ?: return@setOnItemLongClickListener true
                toggleFavourite(ch)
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

        setContentView(root)

        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (listVisible) hideList() else showList()
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (!listVisible) togglePause()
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

    // ---------- List / groups ----------

    private fun availableGroups(): List<String> {
        val present = channels.map { it.group }.toSet()
        val groups = GROUP_ORDER.filter { g -> g == "Favourites" || present.contains(g) }
        return groups
    }

    private fun channelsInGroup(group: String): List<Channel> =
        if (group == "Favourites") channels.filter { favourites.contains(it.name) }
        else channels.filter { it.group == group }

    private fun showList() {
        if (channels.isEmpty()) return
        listVisible = true
        // The list opens where the viewer currently is: the category of the
        // channel playing right now (its Bangladesh/India group in the main
        // ordering), with that channel selected and scrolled into view.
        // Being a favourite does NOT pull the list to the Favourites section
        // (that was v2.1 behaviour and it annoyed Pranto while zapping —
        // every reopen dumped him back on Favourites). Favourites stays one
        // Left/Right or ◀ ▶ step away, first in the group order.
        val curGroup = channels.getOrNull(currentIndex)?.group
        currentGroup = when {
            curGroup != null && availableGroups().contains(curGroup) -> curGroup
            availableGroups().isNotEmpty() -> availableGroups().first()
            else -> "Favourites"
        }
        refreshGroup(selectCurrent = true)
        panel.visibility = View.VISIBLE
        listView.requestFocus()
    }

    private fun hideList() {
        listVisible = false
        panel.visibility = View.GONE
        playerView.requestFocus()
    }

    private fun refreshGroup(selectCurrent: Boolean) {
        groupChannels = channelsInGroup(currentGroup)
        if (currentGroup == "Favourites" && groupChannels.isEmpty()) {
            groupTitle.text = "Favourites  (none yet — hold OK on a channel to add)"
        } else {
            groupTitle.text = currentGroup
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
        val groups = availableGroups()
        if (groups.isEmpty()) return
        var i = groups.indexOf(currentGroup)
        if (i < 0) i = 0
        currentGroup = groups[(i + delta + groups.size) % groups.size]
        refreshGroup(selectCurrent = false)
        listView.setSelection(0)
    }

    private fun toggleFavourite(ch: Channel) {
        if (favourites.contains(ch.name)) favourites.remove(ch.name) else favourites.add(ch.name)
        prefs.edit().putStringSet("favs", favourites).apply()
        refreshGroup(selectCurrent = false)
        showOsd(if (favourites.contains(ch.name)) "★ Added to Favourites: ${ch.name}" else "Removed from Favourites: ${ch.name}")
    }

    // ---------- Playback ----------

    private fun findStartChannel(): Int {
        if (channels.isEmpty()) return 0
        val lastName = prefs.getString("lastName", null)
        if (lastName != null) {
            val i = channels.indexOfFirst { it.name == lastName }
            if (i >= 0) return i
        }
        val zee = channels.indexOfFirst { it.name.equals("Zee Bangla", ignoreCase = true) }
        if (zee >= 0) return zee
        return 0
    }

    private fun playChannel(index: Int, urlIdx: Int) {
        val ch = channels.getOrNull(index) ?: return
        if (ch.urls.isEmpty()) { advanceAfterFailure(); return }
        currentIndex = index
        currentUrlIdx = urlIdx.coerceIn(0, ch.urls.size - 1)
        // changing channel always clears a pause
        userPaused = false
        pauseView.visibility = View.GONE
        prefs.edit().putString("lastName", ch.name).apply()
        loadStartedAt = System.currentTimeMillis()
        firstFrameDone = false
        lastPosition = -1
        spinner.visibility = View.VISIBLE
        val url = ch.urls[currentUrlIdx]
        val item = MediaItem.Builder()
            .setUri(url)
            .apply { if (url.contains("m3u", ignoreCase = true)) setMimeType(MimeTypes.APPLICATION_M3U8) }
            .build()
        player?.apply {
            setMediaItem(item)
            prepare()
            playWhenReady = true
        }
        showOsd("${index + 1}   ${ch.name}")
    }

    private fun zap(delta: Int) {
        if (channels.isEmpty()) return
        val next = (currentIndex + delta + channels.size) % channels.size
        playChannel(next, 0)
    }

    // Pause like YouTube live: pause freezes the picture; resume jumps to
    // the live edge (the missed part is skipped, nothing is buffered).
    private fun togglePause() {
        val p = player ?: return
        if (userPaused) {
            userPaused = false
            pauseView.visibility = View.GONE
            spinner.visibility = View.VISIBLE
            try { p.seekToDefaultPosition() } catch (e: Exception) { }
            p.playWhenReady = true
            showOsd("▶  Live")
        } else {
            userPaused = true
            p.playWhenReady = false
            spinner.visibility = View.GONE
            pauseView.visibility = View.VISIBLE
        }
    }

    private fun onStreamFailed() {
        val ch = channels.getOrNull(currentIndex) ?: return
        if (currentUrlIdx + 1 < ch.urls.size) {
            playChannel(currentIndex, currentUrlIdx + 1)
        } else {
            advanceAfterFailure()
        }
    }

    private fun advanceAfterFailure() {
        showMessage("This channel is not working.\nMoving to the next one…", 3500)
        handler.postDelayed({ zap(1) }, 3500)
    }

    private fun startWatchdog() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                try {
                    val p = player
                    if (p != null && !listVisible && !networkDown && !userPaused) {
                        val now = System.currentTimeMillis()
                        if (!firstFrameDone && now - loadStartedAt > 10000) {
                            onStreamFailed()
                        } else if (p.playbackState == Player.STATE_READY && p.playWhenReady) {
                            val pos = p.currentPosition
                            if (lastPosition >= 0 && pos == lastPosition && now - lastPositionAt > 25000) {
                                // frozen stream: reload once, then fail over
                                if (stallReloads < 1) {
                                    stallReloads++
                                    playChannel(currentIndex, currentUrlIdx)
                                } else {
                                    stallReloads = 0
                                    onStreamFailed()
                                }
                                lastPosition = -1
                            } else if (pos != lastPosition) {
                                lastPosition = pos
                                lastPositionAt = now
                            }
                        }
                    }
                } catch (e: Exception) { /* watchdog must never crash the app */ }
                handler.postDelayed(this, 5000)
            }
        }, 5000)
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
                    handler.post { showMessage("No internet, trying again…", 0) }
                }
                override fun onAvailable(network: Network) {
                    networkDown = false
                    handler.post {
                        hideMessage()
                        playChannel(currentIndex, currentUrlIdx)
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

    private val digitJump = Runnable {
        val n = digitBuffer.toIntOrNull()
        digitBuffer = ""
        if (n != null && n in 1..channels.size) playChannel(n - 1, 0)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        if (listVisible) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { if (down) switchGroup(-1); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { if (down) switchGroup(1); return true }
                KeyEvent.KEYCODE_BACK -> { if (down) hideList(); return true }
            }
            return super.dispatchKeyEvent(event)
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (down) togglePause(); return true }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> { if (down) zap(-1); return true }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> { if (down) zap(1); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_BACK -> { if (down) showList(); return true }
            KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3,
            KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_7,
            KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_9 -> {
                if (down) {
                    digitBuffer += (event.keyCode - KeyEvent.KEYCODE_0).toString()
                    showOsd(digitBuffer)
                    handler.removeCallbacks(digitJump)
                    handler.postDelayed(digitJump, 1200)
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onStart() { super.onStart(); if (!userPaused) player?.play() }
    override fun onStop() { super.onStop(); player?.pause() }
    override fun onDestroy() { super.onDestroy(); player?.release(); player = null }

    // ---------- Channel list loading ----------

    private fun parseM3u(text: String): MutableList<Channel> {
        val out = mutableListOf<Channel>()
        var name: String? = null
        var group = "Bangladesh"
        var country = "BD"
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.startsWith("#EXTINF")) {
                name = line.substringAfterLast(",", "").trim()
                val g = Regex("""group-title="([^"]*)"""").find(line)?.groupValues?.get(1)
                if (!g.isNullOrBlank()) group = g
                val c = Regex("""tvg-country="([^"]*)"""").find(line)?.groupValues?.get(1)
                country = if (!c.isNullOrBlank()) c else if (group == "India") "IN" else "BD"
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
            Channel("Zee Bangla", "India", "IN", mutableListOf(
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
                        val curName = channels.getOrNull(currentIndex)?.name
                        channels = parsed
                        val ni = if (curName != null) channels.indexOfFirst { it.name == curName } else -1
                        if (ni >= 0) currentIndex = ni
                        if (listVisible) refreshGroup(selectCurrent = true)
                    }
                }
            } catch (e: Exception) { /* keep local list silently */ }
        }
    }
}
