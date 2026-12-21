package com.apyaar.app

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Receives notifications from Firebase, even when the app is closed. */
class ApyaarMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        Session.saveFcmToken(this, token)
        val auth = Session.authToken(this) ?: return
        CoroutineScope(Dispatchers.IO).launch {
            Api.call("POST", "/token", auth, JSONObject().put("fcmToken", token))
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        when (data["type"]) {
            "nudge" -> if (isNewNudge(data)) Notifier.show(
                this,
                data["fromName"] ?: "Your partner",
                data["message"] ?: "Nudge",
                parseVibration(data["vibration"])
            )
            "game_invite" -> Notifier.show(
                this,
                "Game invitation",
                (data["fromName"] ?: "Your partner") + " wants to play " + (data["title"] ?: "a game"),
                longArrayOf(0, 150, 100, 150),
                data["roomId"]
            )
            "game_response" -> Notifier.show(
                this,
                data["title"] ?: "Game",
                (data["fromName"] ?: "Your partner") +
                    if (data["accepted"] == "1") " accepted - the game is ready!" else " declined the invitation",
                longArrayOf(0, 150),
                data["roomId"]
            )
            "game_turn" -> Notifier.show(
                this,
                data["title"] ?: "Your turn",
                (data["fromName"] ?: "Your partner") + " played. It's your turn!",
                longArrayOf(0, 120),
                data["roomId"]
            )
            "game_left" -> Notifier.show(
                this,
                data["title"] ?: "Game",
                (data["fromName"] ?: "Your partner") + " left the game",
                null,
                data["roomId"]
            )
            "paired" -> Notifier.show(
                this,
                "Partner paired!",
                (data["fromName"] ?: "Someone") + " paired with you on APYAAR",
                longArrayOf(0, 200, 100, 200)
            )
        }
    }

    /** False when this exact nudge was already handled (Firebase delivered it twice). */
    private fun isNewNudge(data: Map<String, String>): Boolean {
        val key = (data["nid"] ?: "").ifEmpty { (data["fromId"] ?: "") + "@" + (data["ts"] ?: "") }
        val prefs = getSharedPreferences("nudge_dedupe", MODE_PRIVATE)
        val seen = prefs.getString("recent", "").orEmpty().split("|").filter { it.isNotEmpty() }
        val (isNew, remembered) = NudgeDedupe.check(seen, key)
        if (isNew) prefs.edit().putString("recent", remembered.joinToString("|")).apply()
        return isNew
    }

    private fun parseVibration(text: String?): LongArray {
        val values = text?.split(",")?.mapNotNull { it.trim().toLongOrNull() }
        return if (values.isNullOrEmpty() || values.size > 8) {
            longArrayOf(0, 300, 150, 300)
        } else {
            values.map { it.coerceIn(0L, 2000L) }.toLongArray()
        }
    }
}
