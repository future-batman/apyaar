package com.apyaar.app

import android.app.Application
import com.apyaar.castcore.cast.CastHub

/**
 * Lives as long as the app's process. The casting hub is kept here (not inside a screen),
 * so a TV stays connected when you rotate the phone, leave the app, or close the screen.
 */
class ApyaarApplication : Application() {
    val castHub: CastHub by lazy { CastHub(this) }
}
