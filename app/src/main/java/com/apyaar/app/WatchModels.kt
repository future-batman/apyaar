package com.apyaar.app

/** Where the current video comes from. */
enum class WatchSource {
    /** A downloaded file. Each phone plays its OWN copy. */
    LOCAL,

    /** A YouTube video. Both phones play the same video in YouTube's own embedded player. */
    YOUTUBE;

    companion object {
        fun from(text: String?) = if (text == "youtube") YOUTUBE else LOCAL
    }
}

/** One entry in the shared queue. */
data class QueueItem(
    val id: String,
    val source: WatchSource,
    val videoId: String,
    val fileName: String,
    val fileSize: Long,
    val title: String,
    val thumb: String,
    val durationMs: Long,
    val isLive: Boolean,
    /** The APYAAR user id of whoever added it. */
    val addedBy: String
)

/** Shared room state. This is the single source of truth, owned by the server. */
data class WatchState(
    val version: Long = 0L,
    val fileName: String = "",
    val fileSize: Long = 0L,
    val durationMs: Long = 0L,
    val playing: Boolean = false,
    /** Position of the video at [updatedAtServerMs] (server clock). */
    val positionMs: Long = 0L,
    val updatedAtServerMs: Long = 0L,
    val rate: Float = 1f,
    val lastActor: String = "",
    /** What that person did: play, pause, seek, next ... (empty until someone has acted). */
    val lastAction: String = "",
    val source: WatchSource = WatchSource.LOCAL,
    val videoId: String = "",
    val title: String = "",
    val isLive: Boolean = false,
    /** Changes every time a different video starts. Lets both phones agree which video an action is about. */
    val sessionId: Long = 0L,
    val ended: Boolean = false,
    val autoplay: Boolean = true,
    val queueVersion: Long = 0L,
    val hasPrevious: Boolean = false,
    val upNext: QueueItem? = null,
    val addedBy: String = ""
)

data class PartnerInfo(
    val online: Boolean = false,
    val fileName: String = "",
    val fileSize: Long = 0L
)

data class WatchSnapshot(
    val state: WatchState,
    val serverTimeMs: Long,
    val partner: PartnerInfo,
    /** The full queue. Null when the phone's copy is already up to date. */
    val queue: List<QueueItem>? = null,
    /** Id of the newest chat message in the room (0 if none, or not reported). */
    val chatLatest: Long = 0L
)

/** The downloaded video this phone has picked. Each partner picks their own copy. */
data class LocalFile(
    val uriString: String,
    val name: String,
    val size: Long,
    val durationMs: Long = 0L
)

/** Things a user can do that every partner must see. */
sealed class WatchEvent {
    data class Play(val positionMs: Long, val baseSession: Long? = null) : WatchEvent()
    data class Pause(val positionMs: Long, val baseSession: Long? = null) : WatchEvent()
    data class Seek(val positionMs: Long, val baseSession: Long? = null) : WatchEvent()
    data class SetFile(val name: String, val size: Long, val durationMs: Long) : WatchEvent()

    /** Start this YouTube video for both phones right now. */
    data class PlayYouTube(val videoId: String) : WatchEvent()
    data class QueueAddYouTube(val videoId: String) : WatchEvent()
    data class QueueAddLocal(val name: String, val size: Long, val durationMs: Long) : WatchEvent()
    data class QueueRemove(val itemId: String) : WatchEvent()
    data class QueueMove(val itemId: String, val toIndex: Int) : WatchEvent()
    object QueueClear : WatchEvent()
    data class QueuePlay(val itemId: String) : WatchEvent()
    data class Next(val baseSession: Long) : WatchEvent()
    data class Prev(val baseSession: Long) : WatchEvent()

    /** "The video I was watching reached its end." The server decides what happens next. */
    data class Ended(val sessionId: Long) : WatchEvent()
    data class SetAutoplay(val enabled: Boolean) : WatchEvent()

    /** What this phone's player learned about the video (length, "it is a live stream"). */
    data class Meta(val sessionId: Long, val title: String, val durationMs: Long, val isLive: Boolean) : WatchEvent()
}

/** One chat message in the watch room. */
data class ChatMessage(
    /** Server id. Negative while the message is still being sent. */
    val id: Long,
    val clientId: String,
    val mine: Boolean,
    val text: String,
    val createdAtMs: Long,
    val sending: Boolean = false,
    val failed: Boolean = false
)

class ChatPage(val messages: List<ChatMessage>, val latestId: Long)
