package com.apyaar.app

import android.content.Context
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

/**
 * How the app talks to the watch room. The ViewModel only knows this small interface,
 * so the way of talking to the server can change later without touching anything else.
 */
interface WatchTransport {
    /** "I am here, this is my file" + "what is the room doing?" */
    suspend fun fetch(partnerId: String, file: LocalFile?): WatchSnapshot

    /** Send play / pause / seek / "this is the video". Returns the new room state. */
    suspend fun send(partnerId: String, event: WatchEvent): WatchSnapshot
}

/** Uses the same server address and sign-in as the rest of APYAAR (Api and Session). */
class ApyaarWatchTransport(private val context: Context) : WatchTransport {

    override suspend fun fetch(partnerId: String, file: LocalFile?): WatchSnapshot {
        val token = Session.authToken(context) ?: throw IOException("Not signed in")
        val path = "/watch/state?partner=${enc(partnerId)}" +
            "&file=${enc(file?.name ?: "")}&size=${file?.size ?: 0L}"
        return parse(checked(Api.call("GET", path, token)))
    }

    override suspend fun send(partnerId: String, event: WatchEvent): WatchSnapshot {
        val token = Session.authToken(context) ?: throw IOException("Not signed in")
        val body = JSONObject().put("partnerId", partnerId)
        when (event) {
            is WatchEvent.Play -> body.put("type", "play").put("positionMs", event.positionMs)
            is WatchEvent.Pause -> body.put("type", "pause").put("positionMs", event.positionMs)
            is WatchEvent.Seek -> body.put("type", "seek").put("positionMs", event.positionMs)
            is WatchEvent.SetFile -> body.put("type", "file")
                .put("fileName", event.name)
                .put("fileSize", event.size)
                .put("durationMs", event.durationMs)
        }
        return parse(checked(Api.call("POST", "/watch/event", token, body)))
    }

    private fun checked(r: ApiResult): JSONObject {
        if (!r.ok) throw IOException(r.error)
        return r.json
    }

    private fun parse(o: JSONObject): WatchSnapshot {
        val p = o.optJSONObject("partner")
        return WatchSnapshot(
            state = WatchState(
                version = o.optLong("version"),
                fileName = o.optString("fileName"),
                fileSize = o.optLong("fileSize"),
                durationMs = o.optLong("durationMs"),
                playing = o.optBoolean("playing"),
                positionMs = o.optLong("positionMs"),
                updatedAtServerMs = o.optLong("updatedAt"),
                rate = o.optDouble("rate", 1.0).toFloat(),
                lastActor = o.optString("lastActor")
            ),
            serverTimeMs = o.getLong("serverTime"),
            partner = PartnerInfo(
                online = p?.optBoolean("online") ?: false,
                fileName = p?.optString("fileName").orEmpty(),
                fileSize = p?.optLong("fileSize") ?: 0L
            )
        )
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
