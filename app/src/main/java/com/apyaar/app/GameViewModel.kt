package com.apyaar.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

/**
 * Talks to the game rooms on the APYAAR server. The server is the referee; this class
 * only sends moves and shows what the server says. Both phones poll the room, so both
 * always see the same board.
 */
class GameViewModel(app: Application) : AndroidViewModel(app) {
    private val context = app.applicationContext

    var rooms by mutableStateOf<List<RoomUi>>(emptyList())
    var current by mutableStateOf<RoomUi?>(null)
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)

    /** True while the phone cannot reach the server. The game screen shows a banner. */
    var offline by mutableStateOf(false)
    var loadingList by mutableStateOf(false)

    /** Set when a game started by itself; the app then switches to the Games tab. */
    var requestGamesTab by mutableStateOf(false)

    private val handledStarts = HashSet<String>()
    private var roomJob: Job? = null
    private var listJob: Job? = null

    private fun auth(): String? = Session.authToken(context)

    // ---- Lists ---------------------------------------------------------------------------

    fun refreshList() {
        val token = auth() ?: return
        viewModelScope.launch {
            val r = Api.call("GET", "/game/list", token)
            if (r.ok) {
                val list = GameJson.parseRooms(r.json.optJSONArray("rooms"))
                rooms = list
                offline = false
                maybeAutoOpen(list)
            } else if (r.code == 0) {
                offline = true
            }
            loadingList = false
        }
    }

    /** Keeps the list fresh while the arcade home is on screen (finds new invitations). */
    fun startListPolling() {
        if (listJob?.isActive == true) return
        loadingList = rooms.isEmpty()
        listJob = viewModelScope.launch {
            while (isActive) {
                refreshList()
                delay(6000)
            }
        }
    }

    fun stopListPolling() {
        listJob?.cancel()
        listJob = null
    }

    /**
     * A game that was just started (accepted, no moves yet) opens by itself, so when your partner
     * starts a game and you both have the app open, you both land on the board.
     */
    private fun maybeAutoOpen(list: List<RoomUi>) {
        val nowSec = System.currentTimeMillis() / 1000
        val fresh = list.filter {
            it.status == "active" && it.version <= 2 && nowSec - it.updatedAt <= 120 && it.id !in handledStarts
        }
        for (r in fresh) handledStarts.add(r.id)
        val first = fresh.firstOrNull() ?: return
        if (current == null) {
            open(first)
            requestGamesTab = true
        }
    }

    /** Opens a game by its id (used when a notification is tapped). */
    fun openById(roomId: String) {
        val token = auth() ?: return
        viewModelScope.launch {
            val r = Api.call("GET", "/game/state?room=$roomId&since=0", token)
            val o = r.json.optJSONObject("room")
            if (r.ok && o != null) {
                open(GameJson.parseRoom(o))
            } else if (r.code == 404) {
                error = "That game is no longer available."
            }
        }
    }

    // ---- One room ------------------------------------------------------------------------

    fun open(room: RoomUi) {
        handledStarts.add(room.id)
        current = room
        error = null
        startRoomPolling(room.id)
    }

    fun close() {
        roomJob?.cancel()
        roomJob = null
        current = null
        error = null
        offline = false
        refreshList()
    }

    private fun startRoomPolling(roomId: String) {
        roomJob?.cancel()
        roomJob = viewModelScope.launch {
            var failures = 0
            while (isActive) {
                val token = auth() ?: break
                val since = current?.takeIf { it.id == roomId }?.version ?: 0
                val r = Api.call("GET", "/game/state?room=$roomId&since=$since", token)
                if (r.ok) {
                    failures = 0
                    offline = false
                    val roomJson = r.json.optJSONObject("room")
                    if (roomJson != null) {
                        val updated = GameJson.parseRoom(roomJson)
                        current = updated
                        // Your partner pressed Rematch: follow them into the new game by yourself.
                        val next = updated.nextRoomId
                        if (next != null && next !in handledStarts) {
                            handledStarts.add(next)
                            openById(next)
                            break
                        }
                    } else if (r.json.optBoolean("unchanged", false)) {
                        val c = current
                        if (c != null && c.peerOnline != r.json.optBoolean("peerOnline", c.peerOnline)) {
                            current = copyWithPresence(c, r.json.optBoolean("peerOnline", c.peerOnline))
                        }
                    }
                } else if (r.code == 0) {
                    failures++
                    offline = true
                } else if (r.code == 404) {
                    error = "This game is no longer available."
                    break
                }
                // Poll quickly while it matters, back off if the connection is bad.
                val wait = when {
                    failures > 0 -> minOf(1500L * (failures + 1), 8000L)
                    current?.isOpen == true -> 1500L
                    else -> 4000L
                }
                delay(wait)
            }
        }
    }

    private fun copyWithPresence(c: RoomUi, online: Boolean) = RoomUi(
        c.id, c.game, c.title, c.status, c.version, c.hostId, c.guestId, c.hostName, c.guestName,
        c.bestOf, c.hostMark, c.state, c.winnerId, c.leftId, c.you, online, c.updatedAt, c.nextRoomId
    )

    private fun applyRoomResponse(json: JSONObject) {
        val o = json.optJSONObject("room") ?: return
        val room = GameJson.parseRoom(o)
        if (current?.id == room.id || current == null) current = room
        rooms = listOf(room) + rooms.filter { it.id != room.id }
    }

    // ---- Actions -------------------------------------------------------------------------

    /** Sends an invitation and opens the waiting room. */
    fun invite(friendId: String, game: String, bestOf: Int, hostMark: String, rematchOf: String? = null) {
        val token = auth() ?: return
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            val body = JSONObject()
                .put("friendId", friendId)
                .put("game", game)
                .put("options", JSONObject().put("bestOf", bestOf).put("hostMark", hostMark))
            if (rematchOf != null) body.put("rematchOf", rematchOf)
            val r = Api.call("POST", "/game/create", token, body)
            busy = false
            if (r.ok) {
                val o = r.json.optJSONObject("room")
                if (o != null) open(GameJson.parseRoom(o))
            } else {
                error = r.error
            }
        }
    }

    fun respond(room: RoomUi, accept: Boolean, openAfter: Boolean = true) {
        val token = auth() ?: return
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            val r = Api.call(
                "POST", "/game/respond", token,
                JSONObject().put("roomId", room.id).put("accept", accept)
            )
            busy = false
            if (r.ok) {
                applyRoomResponse(r.json)
                val o = r.json.optJSONObject("room")
                if (accept && openAfter && o != null) open(GameJson.parseRoom(o))
            } else {
                error = r.error
                refreshList()
            }
        }
    }

    fun cancelInvite(room: RoomUi) {
        val token = auth() ?: return
        viewModelScope.launch {
            val r = Api.call("POST", "/game/cancel", token, JSONObject().put("roomId", room.id))
            if (r.ok) applyRoomResponse(r.json) else error = r.error
            if (current?.id == room.id) close() else refreshList()
        }
    }

    fun leave(room: RoomUi) {
        val token = auth() ?: return
        viewModelScope.launch {
            val r = Api.call("POST", "/game/leave", token, JSONObject().put("roomId", room.id))
            if (r.ok) applyRoomResponse(r.json) else error = r.error
        }
    }

    /**
     * Sends one move. Every tap gets its own id, so if the network repeats a request the server
     * plays it only once. [busy] stops double taps; the server also refuses stale or illegal moves.
     */
    fun sendMove(move: JSONObject) {
        val token = auth() ?: return
        val room = current ?: return
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            val body = JSONObject()
                .put("roomId", room.id)
                .put("moveId", UUID.randomUUID().toString())
                .put("baseVersion", room.version)
                .put("move", move)
            val r = Api.call("POST", "/game/move", token, body)
            busy = false
            when {
                r.ok -> {
                    offline = false
                    applyRoomResponse(r.json)
                }
                r.code == 0 -> {
                    offline = true
                    error = "No connection. Check your internet and try again."
                }
                else -> {
                    // Stale or illegal: show the latest board the server sent, plus the reason.
                    applyRoomResponse(r.json)
                    error = r.error
                }
            }
        }
    }

    fun placeMark(cell: Int) = sendMove(JSONObject().put("type", "place").put("cell", cell))
    fun nextRound() = sendMove(JSONObject().put("type", "next"))

    fun clearError() {
        error = null
    }
}
