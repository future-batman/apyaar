package com.apyaar.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Where a tapped notification wants to go. Set by MainActivity, used (once) by the app screen. */
class GameLink(val roomId: String?, val stamp: Long = System.nanoTime())

object AppLinks {
    var gameLink by mutableStateOf<GameLink?>(null)
}
