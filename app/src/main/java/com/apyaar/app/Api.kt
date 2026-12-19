package com.apyaar.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class ApiResult(val code: Int, val json: JSONObject) {
    val ok: Boolean get() = code in 200..299 && json.optBoolean("ok", false)
    val error: String
        get() = json.optString(
            "error",
            if (code == 0) "Could not reach the server. Check your internet." else "Something went wrong"
        )
}

/** A very small client for the APYAAR server. */
object Api {
    suspend fun call(
        method: String,
        path: String,
        authToken: String? = null,
        body: JSONObject? = null
    ): ApiResult = withContext(Dispatchers.IO) {
        // The app allows plain http only for talking to TVs. Our own server must be https.
        if (!BuildConfig.SERVER_URL.startsWith("https://")) return@withContext ApiResult(0, JSONObject())
        try {
            val conn = URL(BuildConfig.SERVER_URL + path).openConnection() as HttpURLConnection
            conn.requestMethod = method
            conn.connectTimeout = 15000
            conn.readTimeout = 20000
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", "APYAAR-Android/0.2")
            if (authToken != null) {
                conn.setRequestProperty("Authorization", "Bearer $authToken")
            }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            conn.disconnect()
            val json = try {
                JSONObject(text)
            } catch (e: Exception) {
                JSONObject()
            }
            ApiResult(code, json)
        } catch (e: Exception) {
            ApiResult(0, JSONObject())
        }
    }
}
