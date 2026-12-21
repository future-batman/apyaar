package com.apyaar.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.util.Locale

/** YouTube IFrame player states. */
object YtState {
    const val ENDED = 0
    const val PLAYING = 1
    const val PAUSED = 2
    const val BUFFERING = 3
    const val CUED = 5
}

/** A friendly sentence for an IFrame player error code. */
fun youtubeErrorMessage(code: Int): String = when (code) {
    2 -> "That does not look like a valid YouTube video."
    5 -> "YouTube's player had a problem. Try again in a moment."
    100 -> "This video was removed or is private."
    101, 150 -> "The owner does not allow this video to play outside YouTube. It may also be age- or region-restricted."
    153 -> "YouTube could not start its player here. Check your internet and try again."
    else -> "This video cannot be played here (error $code)."
}

/**
 * One YouTube IFrame player inside one WebView, created once and kept for the whole watch room.
 *
 * Changing video, play, pause and seek are JavaScript calls into the SAME page. The page is never
 * reloaded to stay in sync, and entering or leaving full screen only moves this view, so the video
 * does not restart. Everything plays inside YouTube's own player: nothing is downloaded and no ads
 * or restrictions are touched. Only videos whose owners allow embedding can play.
 */
class YouTubePlayerController(
    private val context: Context,
    private val callbacks: Callbacks
) {
    /** All callbacks arrive on the main thread. */
    interface Callbacks {
        fun onPlayerReady()
        fun onPlayerState(state: Int)
        fun onTick(positionMs: Long, durationMs: Long, live: Boolean, state: Int, title: String)
        fun onPlayerError(code: Int)
        fun onPlayerCrashed()
    }

    private val main = Handler(Looper.getMainLooper())

    @Volatile var isReady: Boolean = false
        private set

    private var pendingLoad: String? = null
    private var tickWanted = false

    @SuppressLint("SetJavaScriptEnabled")
    val view: WebView = WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(Color.BLACK)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.setSupportMultipleWindows(false)
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                // Never let the player page navigate away (ads, end cards). Open it in the browser instead.
                if (request.isForMainFrame) {
                    val scheme = request.url.scheme
                    if (scheme == "https" || scheme == "http") {
                        try {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        } catch (e: Exception) {
                            // No browser: ignore.
                        }
                    }
                    return true
                }
                return false
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // The WebView's helper process died (usually low memory). The ViewModel builds a new player.
                isReady = false
                main.post { callbacks.onPlayerCrashed() }
                return true
            }
        }
        addJavascriptInterface(Bridge(), "Bridge")
        // The base URL matters: YouTube refuses to start (error 153) when the page sends no Referer.
        loadDataWithBaseURL(PLAYER_ORIGIN + "/", PAGE.replace("__ORIGIN__", PLAYER_ORIGIN), "text/html", "utf-8", null)
    }

    /** Load a video. [play] false means "show it, but wait". Safe to call before the player is ready. */
    fun load(videoId: String, startMs: Long, play: Boolean) {
        if (!YouTubeUrl.isValidId(videoId)) return // also keeps odd text out of the JavaScript below
        val sec = String.format(Locale.US, "%.2f", startMs.coerceAtLeast(0L) / 1000.0)
        val js = "apy.load('$videoId', $sec, $play)"
        if (!isReady) { pendingLoad = js; return }
        run(js)
    }

    fun play() = run("apy.play()")
    fun pause() = run("apy.pause()")
    fun seekToMs(ms: Long) = run("apy.seek(" + String.format(Locale.US, "%.2f", ms.coerceAtLeast(0L) / 1000.0) + ")")
    fun seekToLiveEdge() = run("apy.liveEdge()")

    /** The page reports the position twice a second while this is on. Off while the screen is hidden. */
    fun setTicking(on: Boolean) {
        tickWanted = on
        if (isReady) run("apy.tick($on)")
    }

    fun onPause() = view.onPause()
    fun onResume() = view.onResume()

    fun destroy() {
        isReady = false
        try {
            view.removeJavascriptInterface("Bridge")
            view.stopLoading()
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
        } catch (e: Exception) {
            // Already gone.
        }
    }

    private fun run(js: String) {
        if (!isReady) return
        view.evaluateJavascript(js, null)
    }

    private inner class Bridge {
        @JavascriptInterface
        fun onReady() {
            main.post {
                isReady = true
                pendingLoad?.let { run(it) }
                pendingLoad = null
                run("apy.tick($tickWanted)")
                callbacks.onPlayerReady()
            }
        }

        @JavascriptInterface
        fun onState(state: Int) {
            main.post { callbacks.onPlayerState(state) }
        }

        @JavascriptInterface
        fun onError(code: Int) {
            main.post { callbacks.onPlayerError(code) }
        }

        @JavascriptInterface
        fun onTick(seconds: Double, durationSeconds: Double, live: Boolean, state: Int, title: String) {
            val pos = (seconds * 1000).toLong()
            val dur = (durationSeconds * 1000).toLong()
            val clean = title.take(200)
            main.post { callbacks.onTick(pos, dur, live, state, clean) }
        }
    }

    companion object {
        /** Identifies this app to YouTube (sent as the page's Referer / origin). */
        const val PLAYER_ORIGIN = "https://com.apyaar.app"

        private const val PAGE = """<!DOCTYPE html><html><head>
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}#player{position:absolute;top:0;left:0;width:100%;height:100%}</style>
</head><body><div id="player"></div>
<script>
var player = null, ready = false, timer = null;
function onYouTubeIframeAPIReady() {
  player = new YT.Player('player', {
    width: '100%', height: '100%',
    playerVars: { playsinline: 1, controls: 0, fs: 0, rel: 0, iv_load_policy: 3, disablekb: 1, enablejsapi: 1, origin: '__ORIGIN__' },
    events: {
      onReady: function () { ready = true; Bridge.onReady(); },
      onStateChange: function (e) { Bridge.onState(e.data); },
      onError: function (e) { Bridge.onError(e.data); }
    }
  });
}
var apy = {
  load: function (id, startSec, play) {
    if (!ready) return;
    var o = { videoId: id, startSeconds: startSec };
    if (play) { player.loadVideoById(o); } else { player.cueVideoById(o); }
  },
  play: function () { if (ready) player.playVideo(); },
  pause: function () { if (ready) player.pauseVideo(); },
  seek: function (sec) { if (ready) player.seekTo(sec, true); },
  liveEdge: function () { if (!ready) return; var d = player.getDuration(); if (d > 0) player.seekTo(d, true); },
  tick: function (on) {
    if (timer) { clearInterval(timer); timer = null; }
    if (on) { timer = setInterval(report, 500); }
  }
};
function report() {
  if (!ready) return;
  var t = 0, d = 0, live = false, title = '';
  try { t = player.getCurrentTime(); d = player.getDuration(); } catch (e) {}
  try { var v = player.getVideoData(); if (v) { live = !!v.isLive; title = v.title || ''; } } catch (e) {}
  Bridge.onTick(t, d, live, player.getPlayerState(), title);
}
</script>
<script src="https://www.youtube.com/iframe_api"></script>
</body></html>"""
    }
}
