package com.apyaar.app

import android.content.Context
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.UUID

/** The server answered, but said no (for example "that video is private"). The connection itself is fine. */
class WatchRejected(message: String, val code: Int) : IOException(message)

/**
 * How the app talks to the watch room. The ViewModel only knows this small interface,
 * so the way of talking to the server can change later without touching anything else.
 */
interface WatchTransport {
    /** "I am here, this is my file" + "what is the room doing?" */
    suspend fun fetch(partnerId: String, file: LocalFile?, knownQueueVersion: Long?): WatchSnapshot

    /** Send any room action. Returns the new room state. */
    suspend fun send(partnerId: String, event: WatchEvent): WatchSnapshot

    /** Chat messages newer than [afterId] (0 = the most recent ones). */
    suspend fun chatFetch(partnerId: String, afterId: Long): ChatPage

    suspend fun chatSend(partnerId: String, clientId: String, text: String): ChatMessage
}

/** Uses the same server address and sign-in as the rest of APYAAR (Api and Session). */
class ApyaarWatchTransport(private val context: Context) : WatchTransport {

    override suspend fun fetch(partnerId: String, file: LocalFile?, knownQueueVersion: Long?): WatchSnapshot {
        val token = Session.authToken(context) ?: throw IOException("Not signed in")
        val path = "/watch/state?partner=${enc(partnerId)}" +
            "&file=${enc(file?.name ?: "")}&size=${file?.size ?: 0L}" +
            (if (knownQueueVersion != null) "&qv=$knownQueueVersion" else "")
        return parse(checked(Api.call("GET", path, token)))
    }

    override suspend fun send(partnerId: String, event: WatchEvent): WatchSnapshot {
        val token = Session.authToken(context) ?: throw IOException("Not signed in")
        val body = JSONObject().put("partnerId", partnerId)
        when (event) {
            is WatchEvent.Play -> body.put("type", "play").put("positionMs", event.positionMs).base(event.baseSession).put("opId", opId())
            is WatchEvent.Pause -> body.put("type", "pause").put("positionMs", event.positionMs).base(event.baseSession).put("opId", opId())
            is WatchEvent.Seek -> body.put("type", "seek").put("positionMs", event.positionMs).base(event.baseSession).put("opId", opId())
            is WatchEvent.SetFile -> body.put("type", "file")
                .put("fileName", event.name)
                .put("fileSize", event.size)
                .put("durationMs", event.durationMs)
            is WatchEvent.PlayYouTube -> body.put("type", "yt_play").put("videoId", event.videoId).put("opId", opId())
            is WatchEvent.QueueAddYouTube -> body.put("type", "queue_add").put("source", "youtube")
                .put("videoId", event.videoId).put("opId", opId())
            is WatchEvent.QueueAddLocal -> body.put("type", "queue_add").put("source", "local")
                .put("fileName", event.name).put("fileSize", event.size).put("durationMs", event.durationMs)
                .put("opId", opId())
            is WatchEvent.QueueRemove -> body.put("type", "queue_remove").put("itemId", event.itemId)
            is WatchEvent.QueueMove -> body.put("type", "queue_move").put("itemId", event.itemId)
                .put("toIndex", event.toIndex)
            WatchEvent.QueueClear -> body.put("type", "queue_clear")
            is WatchEvent.QueuePlay -> body.put("type", "queue_play").put("itemId", event.itemId).put("opId", opId())
            is WatchEvent.Next -> body.put("type", "next").put("baseSession", event.baseSession).put("opId", opId())
            is WatchEvent.Prev -> body.put("type", "prev").put("baseSession", event.baseSession).put("opId", opId())
            is WatchEvent.Ended -> body.put("type", "ended").put("sessionId", event.sessionId)
            is WatchEvent.SetAutoplay -> body.put("type", "autoplay").put("enabled", event.enabled)
            is WatchEvent.Meta -> body.put("type", "meta").put("sessionId", event.sessionId)
                .put("title", event.title).put("durationMs", event.durationMs).put("isLive", event.isLive)
        }
        return parse(checked(Api.call("POST", "/watch/event", token, body)))
    }

    override suspend fun chatFetch(partnerId: String, afterId: Long): ChatPage {
        val token = Session.authToken(context) ?: throw IOException("Not signed in")
        val o = checked(Api.call("GET", "/watch/chat?partner=${enc(partnerId)}&after=$afterId", token))
        val arr = o.optJSONArray("messages")
        val list = (0 until (arr?.length() ?: 0)).map { parseMessage(arr!!.getJSONObject(it)) }
        return ChatPage(list, o.optLong("latestId"))
    }

    override suspend fun chatSend(partnerId: String, clientId: String, text: String): ChatMessage {
        val token = Session.authToken(context) ?: throw IOException("Not signed in")
        val body = JSONObject().put("partnerId", partnerId).put("clientId", clientId).put("text", text)
        val o = checked(Api.call("POST", "/watch/chat", token, body))
        return parseMessage(o.getJSONObject("message"))
    }

    private fun JSONObject.base(session: Long?): JSONObject {
        if (session != null) put("baseSession", session)
        return this
    }

    /** A random id so that if a request is repeated after a bad connection, the server does it only once. */
    private fun opId() = UUID.randomUUID().toString().take(36)

    private fun checked(r: ApiResult): JSONObject {
        if (!r.ok) {
            // code 0 = we never reached the server (bad connection). Anything else = the server said no.
            if (r.code == 0) throw IOException(r.error)
            throw WatchRejected(r.error, r.code)
        }
        return r.json
    }

    private fun parseMessage(o: JSONObject) = ChatMessage(
        id = o.getLong("id"),
        clientId = o.optString("clientId"),
        mine = o.optBoolean("mine"),
        text = o.optString("text"),
        createdAtMs = o.optLong("createdAt")
    )

    private fun parseItem(o: JSONObject) = QueueItem(
        id = o.optString("id"),
        source = WatchSource.from(o.optString("source")),
        videoId = o.optString("videoId"),
        fileName = o.optString("fileName"),
        fileSize = o.optLong("fileSize"),
        title = o.optString("title").ifEmpty { o.optString("fileName") },
        thumb = o.optString("thumb"),
        durationMs = o.optLong("durationMs"),
        isLive = o.optBoolean("isLive"),
        addedBy = o.optString("addedBy")
    )

    private fun parse(o: JSONObject): WatchSnapshot {
        val p = o.optJSONObject("partner")
        val up = o.optJSONObject("upNext")
        val q = o.optJSONArray("queue")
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
                lastActor = o.optString("lastActor"),
                lastAction = o.optString("lastAction"),
                source = WatchSource.from(o.optString("source")),
                videoId = o.optString("videoId"),
                title = o.optString("title"),
                isLive = o.optBoolean("isLive"),
                sessionId = o.optLong("sessionId"),
                ended = o.optBoolean("ended"),
                autoplay = o.optBoolean("autoplay", true),
                queueVersion = o.optLong("queueVersion"),
                hasPrevious = o.optBoolean("hasPrevious"),
                upNext = if (up != null) parseItem(up) else null,
                addedBy = o.optString("addedBy")
            ),
            serverTimeMs = o.getLong("serverTime"),
            partner = PartnerInfo(
                online = p?.optBoolean("online") ?: false,
                fileName = p?.optString("fileName").orEmpty(),
                fileSize = p?.optLong("fileSize") ?: 0L
            ),
            queue = if (q != null) (0 until q.length()).map { parseItem(q.getJSONObject(it)) } else null,
            chatLatest = o.optLong("chatLatest")
        )
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
