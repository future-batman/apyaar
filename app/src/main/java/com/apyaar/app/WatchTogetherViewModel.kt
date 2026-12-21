package com.apyaar.app

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.WebView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

data class WatchUi(
    val localFileName: String = "",
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val playing: Boolean = false,
    val partnerOnline: Boolean = false,
    val partnerFileName: String = "",
    val fileMatches: Boolean = false,
    val connected: Boolean = true,
    val message: String = "",
    val source: WatchSource = WatchSource.LOCAL,
    /** Something is loaded in the room (a local file name, or a YouTube video). */
    val hasVideo: Boolean = false,
    val title: String = "",
    val videoId: String = "",
    /** For a local video: the file name the ROOM is playing (your copy must match it). */
    val roomFileName: String = "",
    val isLive: Boolean = false,
    val sessionId: Long = 0L,
    val ended: Boolean = false,
    val autoplay: Boolean = true,
    val hasPrevious: Boolean = false,
    val queue: List<QueueItem> = emptyList(),
    val upNext: QueueItem? = null,
    val addedBy: String = "",
    /** The player on THIS phone could not play the video. */
    val playerError: String? = null,
    /** True when play / pause / seek can be used. */
    val canControl: Boolean = false,
    /** A short message about something that did not work, shown briefly. */
    val notice: String? = null,
    /** Goes up when the YouTube WebView had to be rebuilt, so the screen picks up the new view. */
    val youtubeGeneration: Int = 0,
    /** The local video is really loading or catching up after a jump (the screen shows a spinner). */
    val buffering: Boolean = false,
    /** Plain words: who last controlled the video and what they did ("Anu paused"). */
    val controlText: String = ""
)

/**
 * SyncPlay-style watch together, for downloaded videos and YouTube.
 *
 *  - The server holds one shared state per room (video, playing, position, queue). Only the server
 *    decides what plays next. A phone just reports "my video ended" and follows what comes back.
 *  - Local videos: every phone plays its OWN copy of the file.
 *  - YouTube: every phone plays the SAME video in YouTube's own embedded player.
 *  - User actions (play/pause/seek/next...) are sent to the room; every phone applies them.
 *  - A small loop keeps each phone close to the room. YouTube is only corrected by an occasional jump
 *    and live streams are kept near the live edge; neither can be frame-exact.
 *
 * There is exactly one poll loop, one drift loop and one ticker, started once in init and stopped when
 * the ViewModel is cleared, so leaving and re-entering the screen never multiplies them.
 */
class WatchTogetherViewModel(
    app: Application,
    private val partnerId: String,
    private val partnerName: String,
    private val transport: WatchTransport
) : AndroidViewModel(app) {

    val player: ExoPlayer = ExoPlayer.Builder(app).build()
    val chat = WatchChatController(app, partnerId, transport, viewModelScope)
    val myId: String = Session.userId(app).orEmpty()

    private val clock = ClockSync()
    private var behindSinceAt = 0L // when this phone first fell a little behind the room (0 = not behind)
    private val _ui = MutableStateFlow(WatchUi())
    val ui: StateFlow<WatchUi> = _ui.asStateFlow()

    private var state = WatchState()
    private var queue: List<QueueItem> = emptyList()
    private var knownQueueVersion: Long? = null
    private var local: LocalFile? = null
    private val knownLocal = HashMap<String, LocalFile>()
    private var adjusting = false
    private var announced = false

    // ---- local seek bookkeeping (main thread only)
    private var lastLocalSeekAt = 0L
    private var seekIssuedAt = 0L
    private var seekPending = false
    private var seekLatencyMs = 0L
    @Volatile private var visible = true

    // ---- YouTube bookkeeping (all touched on the main thread only)
    private var ytController: YouTubePlayerController? = null
    private var ytGeneration = 0
    private var ytLoadedId = ""
    private var ytLoadedSession = -1L
    private var ytState = -1
    private var ytPositionMs = 0L
    private var ytDurationMs = 0L
    private var ytLiveSeen = false
    private var ytZeroTicks = 0
    private var lastYtCommandAt = 0L
    private var lastYtSeekAt = 0L
    private var lastLiveSeekAt = 0L
    private var metaSession = -1L
    private var metaLiveSent = false
    private var endedSentSession = -1L
    private var lastEndedAttemptAt = 0L
    private var reconcileTicks = 0
    private var noticeJob: Job? = null

    private val ytCallbacks = object : YouTubePlayerController.Callbacks {
        override fun onPlayerReady() {
            applyExplicit()
        }

        override fun onPlayerState(state: Int) {
            onYoutubeState(state)
        }

        override fun onTick(positionMs: Long, durationMs: Long, live: Boolean, state: Int, title: String) {
            onYoutubeTick(positionMs, durationMs, live, state, title)
        }

        override fun onPlayerError(code: Int) {
            _ui.update { it.copy(playerError = youtubeErrorMessage(code)) }
        }

        override fun onPlayerCrashed() {
            // The WebView's helper process died. Throw it away; a new one is built the next time it is needed.
            ytController?.destroy()
            ytController = null
            ytLoadedId = ""
            ytLoadedSession = -1L
            ytState = -1
            ytGeneration += 1
            _ui.update { it.copy(youtubeGeneration = ytGeneration) }
            if (state.source == WatchSource.YOUTUBE) ensureYoutubeLoaded()
        }
    }

    init {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    if (seekPending) {
                        // Remember how long a jump takes on this phone, so the next one can aim ahead by that much.
                        val took = (System.currentTimeMillis() - seekIssuedAt).coerceIn(0L, 10_000L)
                        seekLatencyMs = if (seekLatencyMs == 0L) took else (seekLatencyMs * 2 + took) / 3
                        seekPending = false
                    }
                    onPlayerReady()
                }
                if (playbackState == Player.STATE_ENDED) reportEnded()
                _ui.update { it.copy(buffering = playbackState == Player.STATE_BUFFERING) }
            }
        })
        startPolling()
        startDriftLoop()
        startUiTicker()
    }

    /** The WebView that shows YouTube. Created the first time it is needed, then reused. */
    fun youtubeView(): WebView = yt().view

    private fun yt(): YouTubePlayerController {
        var c = ytController
        if (c == null) {
            c = YouTubePlayerController(getApplication<Application>(), ytCallbacks)
            c.setTicking(visible)
            ytController = c
        }
        return c
    }

    /** Runs a command on the YouTube player and remembers when, so its echo is not mistaken for a user action. */
    private fun ytCmd(block: YouTubePlayerController.() -> Unit) {
        lastYtCommandAt = System.currentTimeMillis()
        yt().block()
    }

    /** The screen tells us when it is on screen, so nothing keeps playing in the background. */
    fun setVisible(v: Boolean) {
        if (visible == v) return
        visible = v
        if (!v) {
            player.playWhenReady = false
            ytController?.let { c ->
                lastYtCommandAt = System.currentTimeMillis()
                c.pause()
                c.setTicking(false)
                c.onPause()
            }
        } else {
            ytController?.let { c ->
                c.onResume()
                c.setTicking(true)
            }
            applyExplicit()
        }
    }

    // ---------------------------------------------------------------- local files

    fun openFile(uri: Uri) {
        val f = readLocalFile(uri)
        knownLocal[fileKey(f.name, f.size)] = f
        loadLocal(f)
    }

    /** Put a downloaded video in the shared queue without playing it now. */
    fun queueLocalFile(uri: Uri) {
        val f = readLocalFile(uri)
        knownLocal[fileKey(f.name, f.size)] = f
        send(WatchEvent.QueueAddLocal(f.name, f.size, 0L))
    }

    private fun readLocalFile(uri: Uri): LocalFile {
        val cr = getApplication<Application>().contentResolver
        var name = "video"
        var size = 0L
        cr.query(uri, null, null, null, null)?.use { c ->
            val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val si = c.getColumnIndex(OpenableColumns.SIZE)
            if (c.moveToFirst()) {
                if (ni >= 0) name = c.getString(ni) ?: name
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
            }
        }
        return LocalFile(uri.toString(), name, size)
    }

    private fun fileKey(name: String, size: Long) = "$name|$size"

    private fun loadLocal(f: LocalFile) {
        local = f
        announced = false
        setSpeed(1f)
        pauseYoutube()
        player.setMediaItem(MediaItem.fromUri(Uri.parse(f.uriString)))
        player.prepare()
        player.playWhenReady = false
        _ui.update { it.copy(localFileName = f.name, message = "Loading video...") }
        refreshUi()
    }

    /** The room moved to a local video this phone already opened earlier: load it without asking again. */
    private fun autoLoadKnownLocal() {
        if (fileMatches() || state.fileName.isEmpty()) return
        val f = knownLocal[fileKey(state.fileName, state.fileSize)]
            ?: if (state.fileSize == 0L) knownLocal.values.firstOrNull { it.name == state.fileName } else null
        if (f != null) loadLocal(f)
    }

    private fun onPlayerReady() {
        val f = local ?: return
        val dur = player.duration
        if (dur > 0 && f.durationMs != dur) local = f.copy(durationMs = dur)
        val current = local ?: return
        if (!announced) {
            announced = true
            val roomAlreadyHasIt = state.source == WatchSource.LOCAL &&
                state.fileName == current.name && state.fileSize == current.size
            if (!roomAlreadyHasIt) announceFile(current)
        }
        applyExplicit()
    }

    private fun announceFile(f: LocalFile) {
        send(WatchEvent.SetFile(f.name, f.size, f.durationMs))
    }

    private fun fileMatches(): Boolean {
        val f = local ?: return false
        if (state.source != WatchSource.LOCAL || state.fileName.isEmpty()) return false
        val sizeOk = f.size == 0L || state.fileSize == 0L || f.size == state.fileSize
        return f.name == state.fileName && sizeOk
    }

    private fun isLive(): Boolean = state.isLive || (state.source == WatchSource.YOUTUBE && ytLiveSeen)

    private fun canControl(): Boolean = when (state.source) {
        WatchSource.LOCAL -> fileMatches()
        WatchSource.YOUTUBE -> state.videoId.isNotEmpty()
    }

    private fun matchMessage(): String {
        if (state.source == WatchSource.YOUTUBE) return ""
        val f = local
        return when {
            f == null && state.fileName.isNotEmpty() ->
                "Your partner is watching \"${state.fileName}\". Pick the same file from your downloads."
            f == null -> ""
            state.fileName.isEmpty() -> "Setting up the room..."
            !fileMatches() ->
                "Your partner picked \"${state.fileName}\". Pick that same file to watch together."
            else -> "Ready. Play, pause and seek stay in sync for both of you."
        }
    }

    /** Copies what the room says (and what this phone knows) into the screen's state. */
    private fun refreshUi() {
        _ui.update {
            it.copy(
                source = state.source,
                hasVideo = if (state.source == WatchSource.YOUTUBE) state.videoId.isNotEmpty() else state.fileName.isNotEmpty(),
                title = state.title.ifEmpty { state.fileName },
                videoId = state.videoId,
                roomFileName = state.fileName,
                isLive = isLive(),
                sessionId = state.sessionId,
                ended = state.ended,
                autoplay = state.autoplay,
                hasPrevious = state.hasPrevious,
                queue = queue,
                upNext = state.upNext,
                addedBy = state.addedBy,
                canControl = canControl(),
                fileMatches = fileMatches(),
                message = matchMessage(),
                youtubeGeneration = ytGeneration,
                controlText = ControlLabel.describe(state.lastActor, state.lastAction, myId, partnerName)
            )
        }
    }

    // ------------------------------------------------------------- polling

    private fun startPolling() = viewModelScope.launch {
        while (isActive) {
            if (!visible) {
                delay(900)
                continue
            }
            try {
                val t0 = System.currentTimeMillis()
                val snap = transport.fetch(partnerId, local, knownQueueVersion)
                val t1 = System.currentTimeMillis()
                clock.addSample(t0, t1, snap.serverTimeMs)
                val wasOffline = !_ui.value.connected
                handleSnapshot(snap)
                _ui.update { it.copy(connected = true) }
                if (wasOffline) {
                    // Back online: line up with the room again right away, even if nothing new was pressed.
                    showNotice("Back online. Catching up with $partnerName.")
                    refreshUi()
                    applyExplicit()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(connected = false) }
            }
            delay(900)
        }
    }

    private fun handleSnapshot(s: WatchSnapshot) {
        // Ignore an answer that is older than what we already know (a slow poll that overtook our own action).
        if (s.state.version < state.version) return
        val prev = state
        state = s.state
        if (s.queue != null) {
            queue = s.queue
            knownQueueVersion = s.state.queueVersion
        }
        chat.onLatest(s.chatLatest)
        _ui.update { it.copy(partnerOnline = s.partner.online, partnerFileName = s.partner.fileName) }
        if (s.state.version != prev.version) onRoomChanged(prev) else refreshUi()
    }

    private fun onRoomChanged(prev: WatchState) {
        val newVideo = prev.sessionId != state.sessionId || prev.source != state.source ||
            prev.videoId != state.videoId || prev.fileName != state.fileName || prev.fileSize != state.fileSize
        if (newVideo) {
            ytLiveSeen = false
            ytZeroTicks = 0
            metaLiveSent = false
            _ui.update { it.copy(playerError = null) }
        }
        when (state.source) {
            WatchSource.YOUTUBE -> {
                if (player.playWhenReady) player.playWhenReady = false
                ensureYoutubeLoaded()
            }
            WatchSource.LOCAL -> {
                pauseYoutube()
                if (newVideo) autoLoadKnownLocal()
            }
        }
        refreshUi()
        applyExplicit()
    }

    private fun pauseYoutube() {
        ytController?.let {
            lastYtCommandAt = System.currentTimeMillis()
            it.pause()
        }
    }

    /** Loads the room's YouTube video into the player (once per video; never reloaded to stay in sync). */
    private fun ensureYoutubeLoaded() {
        if (state.source != WatchSource.YOUTUBE || state.videoId.isEmpty()) return
        if (ytLoadedId == state.videoId && ytLoadedSession == state.sessionId) return
        ytLoadedId = state.videoId
        ytLoadedSession = state.sessionId
        ytState = -1
        ytPositionMs = 0L
        ytDurationMs = 0L
        val expected = if (state.isLive) 0L else SyncMath.expectedPositionMs(state, clock.serverNow())
        val play = state.playing && !state.ended && visible
        ytCmd { load(state.videoId, expected, play) }
        lastYtSeekAt = System.currentTimeMillis()
    }

    /** A play/pause/seek/new-video event just happened in the room: follow it right away. */
    private fun applyExplicit() {
        when (state.source) {
            WatchSource.LOCAL -> applyLocal()
            WatchSource.YOUTUBE -> applyYoutube()
        }
    }

    private fun applyLocal() {
        if (!fileMatches() || player.playbackState == Player.STATE_IDLE) return
        val expected = SyncMath.expectedPositionMs(state, clock.serverNow())
        // While playing, aim a little ahead by how long a jump takes here, so we land on the right moment.
        val lead = if (state.playing) seekLatencyMs.coerceIn(0L, SyncMath.MAX_SEEK_LEAD_MS) else 0L
        if (abs(player.currentPosition - expected) > SyncMath.EXPLICIT_SEEK_MS) {
            seekLocal(expected + lead, exact = true)
        }
        player.playWhenReady = state.playing
        if (!state.playing) setSpeed(1f)
    }

    private fun applyYoutube() {
        val c = ytController ?: return
        if (!c.isReady || ytLoadedId != state.videoId) return
        val live = isLive()
        if (!live) {
            val expected = SyncMath.expectedPositionMs(state, clock.serverNow())
            if (abs(ytPositionMs - expected) > SyncMath.YT_EXPLICIT_SEEK_MS) {
                ytCmd { seekToMs(expected) }
                lastYtSeekAt = System.currentTimeMillis()
            }
        }
        val wantPlay = state.playing && visible && !state.ended
        val playingNow = ytState == YtState.PLAYING || ytState == YtState.BUFFERING
        if (wantPlay && !playingNow) {
            ytCmd { play() }
            if (live) lastLiveSeekAt = 0L // let the drift loop jump to the live edge soon
        } else if (!wantPlay && playingNow) {
            ytCmd { pause() }
        }
    }

    // ----------------------------------------------------------- YouTube events

    private fun onYoutubeState(newState: Int) {
        ytState = newState
        if (!visible) return
        if (newState == YtState.ENDED) {
            reportEnded()
            return
        }
        // Ignore the echo of our own commands, and anything while another video is still loading.
        if (System.currentTimeMillis() - lastYtCommandAt < 1500L) return
        if (ytLoadedId != state.videoId || state.ended) return
        // The person tapped inside YouTube's player. Share it, exactly like pressing our own button.
        if (newState == YtState.PAUSED && state.playing) {
            send(WatchEvent.Pause(ytPositionMs, state.sessionId))
        } else if (newState == YtState.PLAYING && !state.playing) {
            send(WatchEvent.Play(ytPositionMs, state.sessionId))
        }
    }

    private fun onYoutubeTick(positionMs: Long, durationMs: Long, live: Boolean, playerState: Int, title: String) {
        if (ytLoadedId != state.videoId) return
        ytPositionMs = positionMs
        if (durationMs > 0) ytDurationMs = durationMs
        ytState = playerState
        // A live stream reports a length of 0 while playing; require it to last a few seconds.
        ytZeroTicks = if (playerState == YtState.PLAYING && durationMs == 0L) ytZeroTicks + 1 else 0
        if (live || ytZeroTicks >= 6) ytLiveSeen = true
        sendMetaIfUseful(durationMs, title)
    }

    private fun sendMetaIfUseful(durationMs: Long, title: String) {
        val live = isLive()
        val sendLive = live && !state.isLive && !metaLiveSent
        val sendInfo = metaSession != state.sessionId && !live && (
            (durationMs > 0 && state.durationMs == 0L) ||
                (title.isNotEmpty() && (state.title.isEmpty() || state.title == "YouTube video"))
            )
        if (!sendLive && !sendInfo) return
        if (sendLive) metaLiveSent = true else metaSession = state.sessionId
        send(WatchEvent.Meta(state.sessionId, title, if (live) 0L else durationMs, live), reportErrors = false)
    }

    // --------------------------------------------------------------- the end of a video

    private fun playerIsEnded(): Boolean = when (state.source) {
        WatchSource.LOCAL -> fileMatches() && player.playbackState == Player.STATE_ENDED
        WatchSource.YOUTUBE -> ytLoadedId == state.videoId && ytState == YtState.ENDED
    }

    /**
     * Tells the server "this video ended". The server accepts only the first such report for a video,
     * so both phones can report it and the queue still moves exactly once.
     */
    private fun reportEnded() {
        if (!visible || !playerIsEnded()) return
        val session = state.sessionId
        if (state.ended || endedSentSession == session) return
        endedSentSession = session
        lastEndedAttemptAt = System.currentTimeMillis()
        viewModelScope.launch {
            try {
                handleSnapshot(transport.send(partnerId, WatchEvent.Ended(session)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                endedSentSession = -1L // try again soon (see the drift loop)
            }
        }
    }

    // ----------------------------------------------------------- drift loop

    private fun startDriftLoop() = viewModelScope.launch {
        while (isActive) {
            delay(400)
            if (!visible) continue
            retryEndedIfNeeded()
            when (state.source) {
                WatchSource.LOCAL -> driftLocal()
                WatchSource.YOUTUBE -> driftYoutube()
            }
        }
    }

    private fun retryEndedIfNeeded() {
        if (endedSentSession == state.sessionId || state.ended) return
        if (System.currentTimeMillis() - lastEndedAttemptAt < 2000L) return
        if (playerIsEnded()) reportEnded()
    }

    private fun driftLocal() {
        if (!fileMatches() || player.playbackState != Player.STATE_READY) return
        if (state.playing) {
            val expected = SyncMath.expectedPositionMs(state, clock.serverNow())
            val now = System.currentTimeMillis()
            val sinceSeek = now - lastLocalSeekAt
            // SyncPlay: being a little behind only counts after it has lasted a while.
            if (expected - player.currentPosition > SyncMath.FASTFORWARD_BEHIND_MS) {
                if (behindSinceAt == 0L) behindSinceAt = now
            } else behindSinceAt = 0L
            val behindFor = if (behindSinceAt == 0L) 0L else now - behindSinceAt
            when (val c = SyncMath.localCorrection(player.currentPosition, expected, adjusting, sinceSeek, seekLatencyMs, behindFor)) {
                is SyncMath.Correction.Seek -> {
                    behindSinceAt = 0L
                    seekLocal(c.toMs, exact = false)
                    setSpeed(1f)
                }
                is SyncMath.Correction.Speed -> setSpeed(c.rate)
                SyncMath.Correction.None -> setSpeed(1f)
            }
            if (!player.playWhenReady) player.playWhenReady = true
        } else {
            if (player.playWhenReady) player.playWhenReady = false
            val sinceSeek = System.currentTimeMillis() - lastLocalSeekAt
            if (sinceSeek > SyncMath.SEEK_SETTLE_MS && abs(player.currentPosition - state.positionMs) > SyncMath.EXPLICIT_SEEK_MS) {
                seekLocal(state.positionMs, exact = true)
            }
        }
    }

    private fun driftYoutube() {
        val c = ytController ?: return
        if (!c.isReady || ytLoadedId != state.videoId) return
        val now = System.currentTimeMillis()
        if (state.playing && ytState == YtState.PLAYING) {
            if (isLive()) {
                // Live: there is no shared "position". Just stay near the live edge.
                if (SyncMath.liveEdgeSeekNeeded(ytPositionMs, ytDurationMs, now - lastLiveSeekAt)) {
                    ytCmd { seekToLiveEdge() }
                    lastLiveSeekAt = now
                }
            } else {
                val expected = SyncMath.expectedPositionMs(state, clock.serverNow())
                val target = SyncMath.youtubeSeekTarget(ytPositionMs, expected, now - lastYtSeekAt)
                if (target != null) {
                    ytCmd { seekToMs(target) }
                    lastYtSeekAt = now
                }
            }
        }
        // Every couple of seconds, make sure a command was not lost (play/pause only; never while we just commanded).
        reconcileTicks += 1
        if (reconcileTicks >= 5 && now - lastYtCommandAt > 2500L &&
            (ytState == YtState.PLAYING || ytState == YtState.PAUSED || ytState == YtState.CUED)
        ) {
            reconcileTicks = 0
            applyYoutube()
        }
    }

    /**
     * The one place this phone jumps in the local video.
     * [exact] is true when a person asked for the jump (land on the exact moment);
     * small corrections use the nearest clean frame instead, which loads much faster and avoids a black screen.
     */
    private fun seekLocal(toMs: Long, exact: Boolean) {
        player.setSeekParameters(if (exact) SeekParameters.EXACT else SeekParameters.CLOSEST_SYNC)
        val now = System.currentTimeMillis()
        lastLocalSeekAt = now
        seekIssuedAt = now
        seekPending = true
        player.seekTo(toMs.coerceAtLeast(0L))
    }

    private fun setSpeed(rate: Float) {
        adjusting = rate != 1f
        if (player.playbackParameters.speed != rate) {
            player.playbackParameters = PlaybackParameters(rate)
        }
    }

    private fun startUiTicker() = viewModelScope.launch {
        while (isActive) {
            if (!visible) {
                delay(500)
                continue
            }
            if (state.source == WatchSource.YOUTUBE) {
                val dur = if (ytDurationMs > 0) ytDurationMs else state.durationMs
                _ui.update {
                    it.copy(
                        positionMs = ytPositionMs.coerceAtLeast(0L),
                        durationMs = dur,
                        playing = state.playing && !state.ended,
                        isLive = isLive()
                    )
                }
            } else {
                val dur = if (player.duration > 0) player.duration else 0L
                _ui.update {
                    it.copy(
                        positionMs = player.currentPosition.coerceAtLeast(0L),
                        durationMs = dur,
                        playing = player.playWhenReady && !state.ended
                    )
                }
            }
            delay(250)
        }
    }

    // --------------------------------------------------------- user actions

    private fun currentPositionMs(): Long =
        if (state.source == WatchSource.YOUTUBE) ytPositionMs else player.currentPosition

    private fun roomIsPlaying(): Boolean =
        if (state.source == WatchSource.YOUTUBE) state.playing && !state.ended else player.playWhenReady && !state.ended

    fun togglePlay() {
        if (roomIsPlaying()) pause() else play()
    }

    fun play() {
        if (!canControl()) return
        send(WatchEvent.Play(if (state.ended) 0L else currentPositionMs(), state.sessionId)) {
            if (state.source == WatchSource.YOUTUBE) {
                ytCmd { play() }
            } else {
                player.playWhenReady = true
            }
        }
    }

    fun pause() {
        if (!canControl()) return
        send(WatchEvent.Pause(currentPositionMs(), state.sessionId)) {
            if (state.source == WatchSource.YOUTUBE) {
                ytCmd { pause() }
            } else {
                player.playWhenReady = false
            }
        }
    }

    fun seekTo(ms: Long) {
        if (!canControl() || isLive()) return
        send(WatchEvent.Seek(ms, state.sessionId)) {
            if (state.source == WatchSource.YOUTUBE) {
                ytCmd { seekToMs(ms) }
                lastYtSeekAt = System.currentTimeMillis()
            } else {
                seekLocal(ms, exact = true)
            }
        }
    }

    fun skip(deltaMs: Long) {
        val known = if (state.source == WatchSource.YOUTUBE) (if (ytDurationMs > 0) ytDurationMs else state.durationMs) else player.duration
        val max = if (known > 0) known else Long.MAX_VALUE
        seekTo((currentPositionMs() + deltaMs).coerceIn(0L, max))
    }

    fun next() {
        send(WatchEvent.Next(state.sessionId))
    }

    /** Back to the earlier video, or to the start of this one if there is no earlier video. */
    fun previous() {
        if (state.hasPrevious) send(WatchEvent.Prev(state.sessionId)) else seekTo(0L)
    }

    fun setAutoplay(enabled: Boolean) = send(WatchEvent.SetAutoplay(enabled))

    fun queueRemove(itemId: String) = send(WatchEvent.QueueRemove(itemId))

    fun queueMove(itemId: String, toIndex: Int) = send(WatchEvent.QueueMove(itemId, toIndex))

    fun queueClear() = send(WatchEvent.QueueClear)

    fun queuePlay(itemId: String) = send(WatchEvent.QueuePlay(itemId))

    /**
     * Adds a YouTube link. [onDone] gets null on success, or a sentence to show if the server refused
     * (for example the video is private or its owner does not allow embedding).
     */
    fun addYouTube(input: String, playNow: Boolean, onDone: (String?) -> Unit) {
        val id = YouTubeUrl.parse(input)
        if (id == null) {
            onDone("That does not look like a YouTube video link.")
            return
        }
        send(
            if (playNow) WatchEvent.PlayYouTube(id) else WatchEvent.QueueAddYouTube(id),
            reportErrors = false,
            onError = { onDone(it) },
            onDone = { onDone(null) }
        )
    }

    fun dismissNotice() {
        noticeJob?.cancel()
        _ui.update { it.copy(notice = null) }
    }

    private fun showNotice(text: String) {
        noticeJob?.cancel()
        _ui.update { it.copy(notice = text) }
        noticeJob = viewModelScope.launch {
            delay(4500)
            _ui.update { it.copy(notice = null) }
        }
    }

    private fun send(
        event: WatchEvent,
        reportErrors: Boolean = true,
        onError: ((String) -> Unit)? = null,
        onDone: (() -> Unit)? = null,
        optimistic: (() -> Unit)? = null
    ) {
        optimistic?.invoke()
        viewModelScope.launch {
            try {
                handleSnapshot(transport.send(partnerId, event))
                _ui.update { it.copy(connected = true) }
                onDone?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: WatchRejected) {
                val text = e.message ?: "That did not work"
                if (reportErrors) showNotice(text)
                onError?.invoke(text)
            } catch (e: Exception) {
                _ui.update { it.copy(connected = false) }
                val text = "No connection. Try again in a moment."
                if (reportErrors) showNotice(text)
                onError?.invoke(text)
            }
        }
    }

    override fun onCleared() {
        player.release()
        ytController?.destroy()
        ytController = null
        super.onCleared()
    }
}

class WatchTogetherViewModelFactory(
    private val app: Application,
    private val partnerId: String,
    private val partnerName: String,
    private val transport: WatchTransport
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        WatchTogetherViewModel(app, partnerId, partnerName, transport) as T
}
