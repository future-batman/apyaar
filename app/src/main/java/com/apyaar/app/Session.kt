package com.apyaar.app

import android.content.Context
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Remembers who you are on this phone. (Later we will lock this in the Android Keystore.) */
object Session {
    private fun prefs(c: Context) = c.getSharedPreferences("apyaar", Context.MODE_PRIVATE)

    fun authToken(c: Context): String? = prefs(c).getString("authToken", null)
    fun userId(c: Context): String? = prefs(c).getString("userId", null)
    fun name(c: Context): String? = prefs(c).getString("name", null)
    fun fcmToken(c: Context): String? = prefs(c).getString("fcmToken", null)

    fun save(c: Context, userId: String, authToken: String, name: String) {
        prefs(c).edit()
            .putString("userId", userId)
            .putString("authToken", authToken)
            .putString("name", name)
            .apply()
    }

    fun saveFcmToken(c: Context, token: String) {
        prefs(c).edit().putString("fcmToken", token).apply()
    }

    fun clear(c: Context) {
        prefs(c).edit().clear().apply()
    }
}

/** Asks Firebase for this phone's notification address. Returns null if it cannot. */
suspend fun fetchFcmToken(): String? = suspendCancellableCoroutine { cont ->
    try {
        FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
            if (cont.isActive) {
                cont.resume(if (task.isSuccessful) task.result else null)
            }
        }
    } catch (e: Exception) {
        if (cont.isActive) cont.resume(null)
    }
}
