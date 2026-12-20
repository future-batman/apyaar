package com.apyaar.app

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CancellationException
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
    val message: String = "Pick the video you downloaded"
)

/**
 * SyncPlay-style watch together.
 *
 *  - The server holds one shared state per room (file, playing, position).
 *  - Every phone plays its OWN downloaded copy of the file.
 *  - User actions (play/pause/seek) are sent to the room; every phone applies them.
 *  - A small loop keeps each phone within a fraction of a second of the room.
 */
class WatchTogetherViewModel(
    app: Application,
    private val partnerId: String,
    private val transport: WatchTransport
) : AndroidViewModel(app) {

    val player: ExoPlayer = ExoPlayer.Builder(app).build()

    private val clock = ClockSync()
    private val _ui = MutableStateFlow(WatchUi())
    val ui: StateFlow<WatchUi> = _ui.asStateFlow()

    private var state = WatchState()
    private var local: LocalFile? = null
    private var adjusting = false
    private var announced = false
    @Volatile private var visible = true

    init {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) onPlayerReady()
            }
        })
        startPolling()
        startDriftLoop()
        startUiTicker()
    }

    /** The screen tells us when it is on screen, so nothing keeps playing in the background. */
    fun setVisible(v: Boolean) {
        visible = v
        if (!v) {
            player.playWhenReady = false
        } else {
            applyExplicit()
        }
    }

    // ---------------------------------------------------------------- file

    fun openFile(uri: Uri) {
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
        local = LocalFile(uri.toString(), name, size)
        announced = false
        setSpeed(1f)
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
        player.playWhenReady = false
        _ui.update { it.copy(localFileName = name, message = "Loading video...") }
        evaluateMatch()
    }

    private fun onPlayerReady() {
        val f = local ?: return
        val dur = player.duration
        if (dur > 0 && f.durationMs != dur) local = f.copy(durationMs = dur)
        val current = local ?: return
        if (!announced) {
            announced = true
            val roomAlreadyHasIt = state.fileName == current.name && state.fileSize == current.size
            if (!roomAlreadyHasIt) announceFile(current)
        }
        applyExplicit()
    }

    private fun announceFile(f: LocalFile) {
        viewModelScope.launch {
            try {
                val snap = transport.send(partnerId, WatchEvent.SetFile(f.name, f.size, f.durationMs))
                acceptState(snap.state)
                applyExplicit()
                evaluateMatch()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(connected = false) }
            }
        }
    }

    private fun fileMatches(): Boolean {
        val f = local ?: return false
        if (state.fileName.isEmpty()) return false
        val sizeOk = f.size == 0L || state.fileSize == 0L || f.size == state.fileSize
        return f.name == state.fileName && sizeOk
    }

    private fun evaluateMatch() {
        val f = local
        val msg = when {
            f == null && state.fileName.isNotEmpty() ->
                "Your partner is watching \"${state.fileName}\". Pick the same file from your downloads."
            f == null -> "Pick the video you downloaded"
            state.fileName.isEmpty() -> "Setting up the room..."
            !fileMatches() ->
                "Your partner picked \"${state.fileName}\". Pick that same file to watch together."
            else -> "Ready. Play, pause and seek stay in sync for both of you."
        }
        _ui.update { it.copy(fileMatches = fileMatches(), message = msg) }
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
                val snap = transport.fetch(partnerId, local)
                val t1 = System.currentTimeMillis()
                clock.addSample(t0, t1, snap.serverTimeMs)
                handleSnapshot(snap)
                _ui.update { it.copy(connected = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(connected = false) }
            }
            delay(900)
        }
    }

    private fun handleSnapshot(s: WatchSnapshot) {
        // Ignore a poll that was answered before our own newer action.
        if (s.state.version < state.version) return
        val changed = s.state.version != state.version
        state = s.state
        _ui.update { it.copy(partnerOnline = s.partner.online, partnerFileName = s.partner.fileName) }
        evaluateMatch()
        if (changed) applyExplicit()
    }

    private fun acceptState(s: WatchState) {
        if (s.version >= state.version) state = s
    }

    /** A play/pause/seek/file event just happened in the room: follow it right away. */
    private fun applyExplicit() {
        if (!fileMatches() || player.playbackState == Player.STATE_IDLE) return
        val expected = SyncMath.expectedPositionMs(state, clock.serverNow())
        if (abs(player.currentPosition - expected) > SyncMath.EXPLICIT_SEEK_MS) {
            player.seekTo(expected.coerceAtLeast(0L))
        }
        player.playWhenReady = state.playing
        if (!state.playing) setSpeed(1f)
    }

    // ----------------------------------------------------------- drift loop

    private fun startDriftLoop() = viewModelScope.launch {
        while (isActive) {
            delay(400)
            if (!visible) continue
            if (!fileMatches() || player.playbackState != Player.STATE_READY) continue
            if (state.playing) {
                val expected = SyncMath.expectedPositionMs(state, clock.serverNow())
                when (val c = SyncMath.correction(player.currentPosition, expected, adjusting)) {
                    is SyncMath.Correction.Seek -> {
                        player.seekTo(c.toMs)
                        setSpeed(1f)
                    }
                    is SyncMath.Correction.Speed -> setSpeed(c.rate)
                    SyncMath.Correction.None -> setSpeed(1f)
                }
                if (!player.playWhenReady) player.playWhenReady = true
            } else {
                if (player.playWhenReady) player.playWhenReady = false
                if (abs(player.currentPosition - state.positionMs) > SyncMath.EXPLICIT_SEEK_MS) {
                    player.seekTo(state.positionMs)
                }
            }
        }
    }

    private fun setSpeed(rate: Float) {
        adjusting = rate != 1f
        if (player.playbackParameters.speed != rate) {
            player.playbackParameters = PlaybackParameters(rate)
        }
    }

    private fun startUiTicker() = viewModelScope.launch {
        while (isActive) {
            val dur = if (player.duration > 0) player.duration else 0L
            _ui.update {
                it.copy(
                    positionMs = player.currentPosition.coerceAtLeast(0L),
                    durationMs = dur,
                    playing = player.playWhenReady
                )
            }
            delay(250)
        }
    }

    // --------------------------------------------------------- user actions

    fun togglePlay() {
        if (player.playWhenReady) pause() else play()
    }

    fun play() = send(WatchEvent.Play(player.currentPosition)) { player.playWhenReady = true }

    fun pause() = send(WatchEvent.Pause(player.currentPosition)) { player.playWhenReady = false }

    fun seekTo(ms: Long) = send(WatchEvent.Seek(ms)) { player.seekTo(ms) }

    fun skip(deltaMs: Long) {
        val max = if (player.duration > 0) player.duration else Long.MAX_VALUE
        seekTo((player.currentPosition + deltaMs).coerceIn(0L, max))
    }

    private fun send(event: WatchEvent, optimistic: () -> Unit) {
        if (!fileMatches()) return
        optimistic()
        viewModelScope.launch {
            try {
                val snap = transport.send(partnerId, event)
                acceptState(snap.state)
                applyExplicit()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(connected = false) }
            }
        }
    }

    override fun onCleared() {
        player.release()
        super.onCleared()
    }
}

class WatchTogetherViewModelFactory(
    private val app: Application,
    private val partnerId: String,
    private val transport: WatchTransport
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        WatchTogetherViewModel(app, partnerId, transport) as T
}
