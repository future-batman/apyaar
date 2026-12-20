package com.apyaar.app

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
    val lastActor: String = ""
)

data class PartnerInfo(
    val online: Boolean = false,
    val fileName: String = "",
    val fileSize: Long = 0L
)

data class WatchSnapshot(
    val state: WatchState,
    val serverTimeMs: Long,
    val partner: PartnerInfo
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
    data class Play(val positionMs: Long) : WatchEvent()
    data class Pause(val positionMs: Long) : WatchEvent()
    data class Seek(val positionMs: Long) : WatchEvent()
    data class SetFile(val name: String, val size: Long, val durationMs: Long) : WatchEvent()
}
