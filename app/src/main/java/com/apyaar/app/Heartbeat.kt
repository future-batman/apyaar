package com.apyaar.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/** A short message about the heart button (shown as a small bar). */
class HeartNotice(val id: Long, val text: String, val error: Boolean)

/** Who the top heart sends to. Pure, so it is unit tested. */
object HeartRouting {
    /** The partner to send to, or null when there is no safe choice (nobody paired, or several and none chosen). */
    fun targetId(friendIds: List<String>, selectedId: String?): String? = when {
        friendIds.isEmpty() -> null
        selectedId != null && selectedId in friendIds -> selectedId
        friendIds.size == 1 -> friendIds[0]
        else -> null
    }
}

/** Beats twice, like a heart, then fades. [pulse] going up starts it again. It never blocks touches. */
@Composable
fun HeartBurst(pulse: Int) {
    val scale = remember { Animatable(0f) }
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(pulse) {
        if (pulse <= 0) return@LaunchedEffect
        alpha.snapTo(1f)
        scale.snapTo(0.4f)
        scale.animateTo(1.15f, tween(160, easing = FastOutSlowInEasing))
        scale.animateTo(0.95f, tween(110))
        scale.animateTo(1.3f, tween(180, easing = FastOutSlowInEasing))
        alpha.animateTo(0f, tween(420))
        scale.snapTo(0f)
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (alpha.value > 0f) {
            Icon(
                Icons.Filled.Favorite,
                contentDescription = null,
                tint = ApyaarPink,
                modifier = Modifier.size(96.dp).graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                    this.alpha = alpha.value
                }
            )
        }
    }
}
