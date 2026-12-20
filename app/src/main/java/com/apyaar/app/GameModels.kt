package com.apyaar.app

import org.json.JSONArray
import org.json.JSONObject

/** The board and score of a Tic-Tac-Toe match, exactly as the server sent it. */
class TttState(
    val board: List<String>,
    val marks: Map<String, String>,
    val turnId: String,
    val phase: String, // playing | round_over | match_over
    val round: Int,
    val scores: Map<String, Int>,
    val draws: Int,
    val winnerOfRound: String?,
    val winLine: List<Int>,
    val matchWinnerId: String?,
    val bestOf: Int,
    val winsNeeded: Int
)

/** One game room between two players. */
class RoomUi(
    val id: String,
    val game: String,
    val title: String,
    val status: String, // invited | active | finished | declined | cancelled | abandoned | expired
    val version: Int,
    val hostId: String,
    val guestId: String,
    val hostName: String,
    val guestName: String,
    val bestOf: Int,
    val hostMark: String,
    val state: TttState?,
    val winnerId: String?,
    val leftId: String?,
    val you: String,
    val peerOnline: Boolean,
    val updatedAt: Long,
    /** Set on a finished game when a rematch was started: the id of the new game. */
    val nextRoomId: String? = null
) {
    val isHost: Boolean get() = you == hostId
    val opponentId: String get() = if (isHost) guestId else hostId
    val opponentName: String get() = if (isHost) guestName else hostName
    val isOpen: Boolean get() = status == "invited" || status == "active"
    val myTurn: Boolean get() = status == "active" && state?.phase == "playing" && state.turnId == you
}

object GameJson {
    private fun ints(a: JSONArray?): List<Int> =
        if (a == null) emptyList() else (0 until a.length()).map { a.optInt(it, -1) }

    private fun strings(a: JSONArray?): List<String> =
        if (a == null) emptyList() else (0 until a.length()).map { a.optString(it, "") }

    private fun intMap(o: JSONObject?): Map<String, Int> {
        val out = HashMap<String, Int>()
        if (o != null) for (k in o.keys()) out[k] = o.optInt(k, 0)
        return out
    }

    private fun strMap(o: JSONObject?): Map<String, String> {
        val out = HashMap<String, String>()
        if (o != null) for (k in o.keys()) out[k] = o.optString(k, "")
        return out
    }

    fun parseState(o: JSONObject?): TttState? {
        if (o == null || o.optString("game") != "tictactoe") return null
        val board = strings(o.optJSONArray("board"))
        if (board.size != 9) return null
        val result = o.optJSONObject("roundResult")
        return TttState(
            board = board,
            marks = strMap(o.optJSONObject("marks")),
            turnId = o.optString("turnId", ""),
            phase = o.optString("phase", "playing"),
            round = o.optInt("round", 1),
            scores = intMap(o.optJSONObject("scores")),
            draws = o.optInt("draws", 0),
            winnerOfRound = result?.optString("winnerId")?.takeIf { it.isNotEmpty() && it != "null" },
            winLine = ints(result?.optJSONArray("line")),
            matchWinnerId = o.optString("matchWinnerId", "").takeIf { it.isNotEmpty() && it != "null" },
            bestOf = o.optInt("bestOf", 3),
            winsNeeded = o.optInt("winsNeeded", 2)
        )
    }

    fun parseRoom(o: JSONObject): RoomUi {
        val options = o.optJSONObject("options")
        val result = o.optJSONObject("result")
        return RoomUi(
            id = o.optString("id"),
            game = o.optString("game"),
            title = o.optString("title", "Game"),
            status = o.optString("status"),
            version = o.optInt("version", 0),
            hostId = o.optString("hostId"),
            guestId = o.optString("guestId"),
            hostName = o.optString("hostName", "Player"),
            guestName = o.optString("guestName", "Player"),
            bestOf = options?.optInt("bestOf", 3) ?: 3,
            hostMark = options?.optString("hostMark", "X") ?: "X",
            state = parseState(o.optJSONObject("state")),
            winnerId = result?.optString("winnerId", "")?.takeIf { it.isNotEmpty() && it != "null" },
            leftId = result?.optString("leftId", "")?.takeIf { it.isNotEmpty() && it != "null" },
            you = o.optString("you"),
            peerOnline = o.optBoolean("peerOnline", false),
            updatedAt = o.optLong("updatedAt", 0L),
            nextRoomId = o.optString("nextRoomId", "").takeIf { it.isNotEmpty() && it != "null" }
        )
    }

    fun parseRooms(a: JSONArray?): List<RoomUi> {
        if (a == null) return emptyList()
        val out = ArrayList<RoomUi>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            out.add(parseRoom(o))
        }
        return out
    }
}
