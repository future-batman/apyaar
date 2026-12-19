package com.apyaar.castcore.cast

import android.content.Context
import android.os.Handler
import android.os.Looper

/**
 * Keeps one [CastHub] for the whole app process, so casting does not stop when the
 * screen closes. It also starts the background service while something is playing on
 * the TV, and stops it when playback ends or the TV is disconnected.
 */
object CastHolder {
    private const val CHECK_MS = 2_000L

    private var hub: CastHub? = null
    private var running = false
    private val handler = Handler(Looper.getMainLooper())

    /** The shared hub. Call on the main thread. */
    @Synchronized
    fun get(context: Context): CastHub {
        val app = context.applicationContext
        val existing = hub
        if (existing != null) return existing
        val created = CastHub(app)
        hub = created
        CastKeepAliveService.stopHandler = { created.active?.disconnect() }
        startWatching(app, created)
        return created
    }

    private fun startWatching(app: Context, h: CastHub) {
        // Polling (not Compose observation) so this keeps working with no screen open.
        handler.post(object : Runnable {
            override fun run() {
                val casting = h.isCasting
                if (casting && !running) {
                    running = true
                    CastKeepAliveService.start(app, h.active?.deviceName)
                } else if (!casting && running) {
                    running = false
                    CastKeepAliveService.stop(app)
                }
                handler.postDelayed(this, CHECK_MS)
            }
        })
    }
}
