package com.apyaar.app

/** Says in plain words who last controlled the video and what they did. Pure, so it can be tested. */
object ControlLabel {
    fun describe(lastActor: String, lastAction: String, myId: String, partnerName: String): String {
        if (lastActor.isEmpty() || lastAction.isEmpty()) return ""
        val who = if (lastActor == myId) "You" else partnerName
        val did = when (lastAction) {
            "play" -> "pressed play"
            "pause" -> "paused"
            "seek" -> "moved the video"
            "next" -> "skipped to the next video"
            "prev" -> "went back a video"
            "queue_play" -> "chose a video from the queue"
            "yt_play" -> "started a YouTube video"
            "file" -> "chose a video"
            "ended" -> "finished the video"
            else -> return ""
        }
        return "$who $did"
    }
}
