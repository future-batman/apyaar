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
            "nudge" -> Notifier.show(
                this,
                data["fromName"] ?: "A friend",
                data["message"] ?: "Nudge",
                parseVibration(data["vibration"])
            )
            "paired" -> Notifier.show(
                this,
                "New friend!",
                (data["fromName"] ?: "Someone") + " paired with you on APYAAR",
                longArrayOf(0, 200, 100, 200)
            )
        }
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
