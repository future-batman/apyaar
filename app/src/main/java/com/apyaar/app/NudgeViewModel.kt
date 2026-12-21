package com.apyaar.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class FriendUi(val id: String, val name: String)

class HistoryUi(
    val message: String,
    val createdAtSec: Long,
    val sent: Boolean,
    val otherName: String
)

class VibrationPreset(val label: String, val pattern: List<Int>)

val VIBRATION_PRESETS = listOf(
    VibrationPreset("Gentle", listOf(0, 250)),
    VibrationPreset("Heartbeat", listOf(0, 120, 100, 120, 500, 120, 100, 120)),
    VibrationPreset("Long buzz", listOf(0, 900))
)

/** Ignore a second tap on the heart that comes sooner than this. */
const val HEART_COOLDOWN_MS = 2500L
const val HEARTBEAT_MESSAGE = "\uD83D\uDC93 Heartbeat"

val PRESET_MESSAGES = listOf(
    "LOVE YOU", "MISS YOU", "HUG", "KISS",
    "THINKING OF YOU", "CALL ME", "GOOD MORNING", "GOOD NIGHT"
)

class NudgeViewModel(app: Application) : AndroidViewModel(app) {

    private val context: Application get() = getApplication()

    var registered by mutableStateOf(Session.authToken(app) != null)
    var myName by mutableStateOf(Session.name(app) ?: "")
    var friends by mutableStateOf<List<FriendUi>>(emptyList())
    var blocked by mutableStateOf<List<FriendUi>>(emptyList())
    var history by mutableStateOf<List<HistoryUi>>(emptyList())
    var pairCode by mutableStateOf<String?>(null)
    var selectedFriendId by mutableStateOf<String?>(null)
    var message by mutableStateOf("")
    var vibrationIndex by mutableStateOf(1)
    var busy by mutableStateOf(false)
    var status by mutableStateOf<String?>(null)

    // ---- the heart button at the top of the app: an instant heartbeat, no message to write
    /** True once the partner list has been fetched successfully at least once. */
    var friendsLoaded by mutableStateOf(false)
    var heartSending by mutableStateOf(false)
    /** Goes up by one each time a heartbeat was really delivered; drives the heart animation. */
    var heartPulse by mutableStateOf(0)
    var heartNotice by mutableStateOf<HeartNotice?>(null)
    private var lastHeartAt = 0L
    private var heartNoticeCounter = 0L

    private fun auth(): String? = Session.authToken(context)

    init {
        if (registered) {
            viewModelScope.launch {
                val token = auth()
                val fcm = fetchFcmToken()
                if (token != null && fcm != null) {
                    Session.saveFcmToken(context, fcm)
                    Api.call("POST", "/token", token, JSONObject().put("fcmToken", fcm))
                }
                refresh()
            }
        }
    }

    fun register(name: String) {
        val clean = name.trim()
        if (clean.isEmpty() || busy) return
        busy = true
        status = null
        viewModelScope.launch {
            val fcm = fetchFcmToken()
            if (fcm != null) Session.saveFcmToken(context, fcm)
            val body = JSONObject().put("name", clean)
            if (fcm != null) body.put("fcmToken", fcm)
            val r = Api.call("POST", "/register", null, body)
            if (r.ok) {
                Session.save(
                    context,
                    r.json.getString("userId"),
                    r.json.getString("authToken"),
                    r.json.optString("name", clean)
                )
                myName = r.json.optString("name", clean)
                registered = true
                status = if (fcm == null) {
                    "Signed up, but notifications are not ready yet. Check your internet and reopen the app."
                } else {
                    "You're all set!"
                }
                refresh()
            } else {
                status = r.error
            }
            busy = false
        }
    }

    fun refresh() {
        val token = auth() ?: return
        viewModelScope.launch {
            val f = Api.call("GET", "/friends", token)
            if (f.code == 401) {
                handleSignedOut()
                return@launch
            }
            if (f.ok) {
                friendsLoaded = true
                friends = parseUsers(f.json.optJSONArray("friends"))
                blocked = parseUsers(f.json.optJSONArray("blocked"))
                if (selectedFriendId != null && friends.none { it.id == selectedFriendId }) {
                    selectedFriendId = null
                }
                if (selectedFriendId == null && friends.size == 1) {
                    selectedFriendId = friends[0].id
                }
            }
            val h = Api.call("GET", "/history", token)
            if (h.ok) {
                val arr = h.json.optJSONArray("history") ?: JSONArray()
                history = (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    HistoryUi(
                        o.optString("message"),
                        o.optLong("createdAt"),
                        o.optString("direction") == "sent",
                        o.optString("otherName")
                    )
                }
            }
        }
    }

    private fun parseUsers(arr: JSONArray?): List<FriendUi> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            FriendUi(o.getString("id"), o.optString("name"))
        }
    }

    private fun handleSignedOut() {
        Session.clear(context)
        registered = false
        friendsLoaded = false
        friends = emptyList()
        blocked = emptyList()
        history = emptyList()
        status = "Please set up again."
    }

    fun makeCode() {
        val token = auth() ?: return
        if (busy) return
        busy = true
        viewModelScope.launch {
            val r = Api.call("POST", "/pair/code", token)
            if (r.ok) {
                pairCode = r.json.optString("code")
                status = null
            } else {
                status = r.error
            }
            busy = false
        }
    }

    fun pair(code: String) {
        val token = auth() ?: return
        val clean = code.trim()
        if (clean.isEmpty() || busy) return
        busy = true
        viewModelScope.launch {
            val r = Api.call("POST", "/pair", token, JSONObject().put("code", clean))
            if (r.ok) {
                val friend = r.json.optJSONObject("friend")
                status = "Paired with " + (friend?.optString("name") ?: "your partner") + "!"
                refresh()
            } else {
                status = r.error
            }
            busy = false
        }
    }

    fun send() {
        val token = auth() ?: return
        val to = selectedFriendId
        val text = message.trim()
        if (to == null || text.isEmpty() || busy) return
        busy = true
        viewModelScope.launch {
            val pattern = JSONArray()
            VIBRATION_PRESETS[vibrationIndex].pattern.forEach { pattern.put(it) }
            val body = JSONObject()
                .put("toId", to)
                .put("message", text)
                .put("vibration", pattern)
            val r = Api.call("POST", "/nudge", token, body)
            status = when {
                !r.ok -> r.error
                r.json.optBoolean("delivered", false) -> "Nudge sent!"
                else -> r.json.optString("reason", "Saved, but your partner's phone could not be reached.")
            }
            if (r.ok) refresh()
            busy = false
        }
    }

    private fun heartTell(text: String, error: Boolean) {
        heartNoticeCounter += 1
        heartNotice = HeartNotice(heartNoticeCounter, text, error)
    }

    /**
     * The top heart: send your partner a Heartbeat vibration right now. It reuses the Heartbeat
     * preset and the normal /nudge delivery. Success is only reported when the server says the
     * message was handed to the partner's phone.
     */
    fun sendHeartbeat() {
        if (heartSending) return
        val now = System.currentTimeMillis()
        if (now - lastHeartAt < HEART_COOLDOWN_MS) return // a quick double tap is one heartbeat
        val token = auth()
        if (!registered || token == null) {
            heartTell("Set up your profile in the Nudge tab first.", true)
            return
        }
        if (!friendsLoaded) {
            refresh()
            heartTell("Checking for your partner. Tap the heart again in a moment.", true)
            return
        }
        if (friends.isEmpty()) {
            heartTell("Pair with your partner first. Open the Nudge tab to make a code.", true)
            return
        }
        val target = HeartRouting.targetId(friends.map { it.id }, selectedFriendId)
        if (target == null) {
            heartTell("Choose which partner to send to in the Nudge tab first.", true)
            return
        }
        lastHeartAt = now
        heartSending = true
        viewModelScope.launch {
            val pattern = JSONArray()
            VIBRATION_PRESETS.first { it.label == "Heartbeat" }.pattern.forEach { pattern.put(it) }
            val body = JSONObject()
                .put("toId", target)
                .put("kind", "heartbeat")
                .put("message", HEARTBEAT_MESSAGE)
                .put("vibration", pattern)
            val r = Api.call("POST", "/nudge", token, body)
            when {
                r.code == 401 -> handleSignedOut()
                r.ok && r.json.optBoolean("delivered", false) -> heartPulse += 1
                r.ok -> heartTell(
                    r.json.optString("reason", "Your partner's phone could not be reached right now."), true
                )
                else -> heartTell(r.error, true)
            }
            if (r.ok) refresh()
            heartSending = false
        }
    }

    fun rename(newName: String) {
        val token = auth() ?: return
        val uid = Session.userId(context) ?: return
        val clean = newName.trim()
        if (clean.isEmpty() || busy) return
        busy = true
        viewModelScope.launch {
            val r = Api.call("POST", "/profile", token, JSONObject().put("name", clean))
            if (r.ok) {
                val saved = r.json.optString("name", clean)
                Session.save(context, uid, token, saved)
                myName = saved
                status = "Name saved"
            } else {
                status = r.error
            }
            busy = false
        }
    }

    fun deleteAccount() {
        val token = auth() ?: return
        if (busy) return
        busy = true
        viewModelScope.launch {
            val r = Api.call("DELETE", "/me", token)
            if (r.ok) {
                Session.clear(context)
                registered = false
                myName = ""
                friends = emptyList()
                blocked = emptyList()
                history = emptyList()
                pairCode = null
                selectedFriendId = null
                status = "Your account was deleted."
            } else {
                status = r.error
            }
            busy = false
        }
    }

    fun unfriend(id: String) {
        simpleAction("/unfriend", JSONObject().put("friendId", id), "Friend removed")
    }

    fun block(id: String) {
        simpleAction("/block", JSONObject().put("userId", id), "Blocked")
    }

    fun unblock(id: String) {
        simpleAction("/unblock", JSONObject().put("userId", id), "Unblocked")
    }

    private fun simpleAction(path: String, body: JSONObject, done: String) {
        val token = auth() ?: return
        viewModelScope.launch {
            val r = Api.call("POST", path, token, body)
            status = if (r.ok) done else r.error
            refresh()
        }
    }
}
