package com.apyaar.castcore.cast

import com.google.android.gms.cast.MediaStatus
import com.apyaar.castcore.detection.MediaType
import com.apyaar.castcore.dlna.CastStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GoogleCastSupportTest {
    @Test
    fun mimeTypes() {
        assertEquals("video/mp4", CastMime.of(MediaType.MP4))
        assertEquals("application/x-mpegURL", CastMime.of(MediaType.HLS))
    }

    @Test
    fun playingPausedLoading() {
        assertEquals(CastStatus.PLAYING, CastStateMapper.map(MediaStatus.PLAYER_STATE_PLAYING, 0).status)
        assertEquals(CastStatus.PAUSED, CastStateMapper.map(MediaStatus.PLAYER_STATE_PAUSED, 0).status)
        assertEquals(CastStatus.LOADING, CastStateMapper.map(MediaStatus.PLAYER_STATE_BUFFERING, 0).status)
        assertEquals(CastStatus.LOADING, CastStateMapper.map(MediaStatus.PLAYER_STATE_LOADING, 0).status)
    }

    @Test
    fun idleReasons() {
        val error = CastStateMapper.map(MediaStatus.PLAYER_STATE_IDLE, MediaStatus.IDLE_REASON_ERROR)
        assertEquals(CastStatus.ERROR, error.status)
        assertEquals(CastStateMapper.ERROR_TEXT, error.message)
        val done = CastStateMapper.map(MediaStatus.PLAYER_STATE_IDLE, MediaStatus.IDLE_REASON_FINISHED)
        assertEquals(CastStatus.CONNECTED, done.status)
        assertNull(CastStateMapper.map(MediaStatus.PLAYER_STATE_IDLE, MediaStatus.IDLE_REASON_NONE).status)
        assertNull(CastStateMapper.map(MediaStatus.PLAYER_STATE_UNKNOWN, 0).status)
    }
}
