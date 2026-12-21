@file:Suppress("DEPRECATION")

package com.apyaar.app

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import android.view.ViewGroup
import android.widget.FrameLayout
import kotlinx.coroutines.delay

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * The couple's shared watch room: downloaded videos and YouTube, one shared queue, full screen,
 * and chat. Everything here only asks the ViewModel to do things; the ViewModel owns the players.
 *
 * @param partnerId   the partner's APYAAR id (the room is shared by the two of you)
 * @param partnerName shown on screen
 * @param onImmersiveChange tells the app to hide its own top bar and navigation bar while in full screen
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WatchTogetherScreen(
    partnerId: String,
    partnerName: String,
    onBack: () -> Unit,
    onImmersiveChange: (Boolean) -> Unit = {}
) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as Application
    val vm: WatchTogetherViewModel = viewModel(
        key = "watch-$partnerId",
        factory = WatchTogetherViewModelFactory(app, partnerId, partnerName, ApyaarWatchTransport(app))
    )
    val ui by vm.ui.collectAsState()
    val chat by vm.chat.ui.collectAsState()

    // Stop playing (and stop polling) whenever this screen is not on screen.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> vm.setVisible(true)
                Lifecycle.Event.ON_STOP -> vm.setVisible(false)
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        vm.setVisible(true)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            vm.setVisible(false)
        }
    }

    val pickNow = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            vm.openFile(uri)
        }
    }
    val pickQueue = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            vm.queueLocalFile(uri)
        }
    }

    var fullscreen by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var showChat by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var lastTouch by remember { mutableLongStateOf(0L) }
    fun touch() {
        controlsVisible = true
        lastTouch = System.currentTimeMillis()
    }
    fun tapOnVideo() {
        if (controlsVisible) {
            controlsVisible = false
        } else {
            touch()
        }
    }

    // Full screen: landscape, no system bars, no app bars. Everything is put back when it ends,
    // including when the screen is left some other way.
    val activity = remember(ctx) { ctx.findActivity() }
    DisposableEffect(fullscreen, activity) {
        if (!fullscreen || activity == null) return@DisposableEffect onDispose { }
        val window = activity.window
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val previous = activity.requestedOrientation
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        onImmersiveChange(true)
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            activity.requestedOrientation = previous
            onImmersiveChange(false)
        }
    }
    // Android Back leaves full screen first, and only then the room.
    BackHandler(enabled = fullscreen) { fullscreen = false }

    // Chat knows whether it is open, to count unread messages. Opening or closing it never touches the player.
    LaunchedEffect(showChat) { vm.chat.setOpen(showChat) }

    // Controls hide by themselves in full screen while a video is playing.
    LaunchedEffect(fullscreen, controlsVisible, lastTouch, ui.playing) {
        if (fullscreen && controlsVisible && ui.playing) {
            delay(3500)
            controlsVisible = false
        }
    }
    LaunchedEffect(fullscreen) { if (fullscreen) touch() }

    fun statusText() = when {
        !ui.connected -> "Reconnecting..."
        ui.partnerOnline -> "$partnerName is in the room"
        else -> "Waiting for $partnerName to join"
    }
    val statusColor = when {
        !ui.connected -> MaterialTheme.colorScheme.error
        ui.partnerOnline -> Color(0xFF3DDC97)
        else -> MaterialTheme.colorScheme.tertiary
    }

    Box(Modifier.fillMaxSize().background(if (fullscreen) Color.Black else Color.Transparent)) {
        Column(Modifier.fillMaxSize()) {
            if (!fullscreen) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    Avatar(partnerName, 36.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Watch with $partnerName", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).background(statusColor, CircleShape))
                            Spacer(Modifier.width(6.dp))
                            Text(statusText(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (ui.controlText.isNotEmpty()) {
                            Text(
                                ui.controlText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // The player is always the same call in the same place. Only its size changes between
            // inline and full screen, so the video is never rebuilt and never restarts.
            PlayerSurface(
                vm = vm,
                ui = ui,
                fullscreen = fullscreen,
                modifier = if (fullscreen) Modifier.weight(1f).fillMaxWidth()
                else Modifier.padding(horizontal = 12.dp).fillMaxWidth().aspectRatio(16f / 9f),
                onToggleFullscreen = { fullscreen = !fullscreen },
                onPickFile = { pickNow.launch(arrayOf("video/*")) },
                onAdd = { showAdd = true },
                // In full screen a tap on the video shows/hides the controls. For YouTube the tap is only
                // taken while the controls are hidden, so YouTube's own ad buttons stay tappable.
                onTapCatcher = if (fullscreen && (ui.source == WatchSource.LOCAL || !controlsVisible)) {
                    { tapOnVideo() }
                } else {
                    null
                }
            )

            if (!fullscreen) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (ui.hasVideo) {
                        Text(ui.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(
                                if (ui.source == WatchSource.YOUTUBE) "YouTube" else "Downloaded video",
                                when (ui.addedBy) { "" -> null; vm.myId -> "Added by you"; else -> "Added by $partnerName" }
                            ).joinToString(" \u2022 "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (ui.isLive) {
                        Text(
                            "Live stream: play and pause are shared and each phone stays near the live edge, " +
                                "but exact synchronisation is not possible for live streams.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary
                        )
                    } else {
                        SeekBar(ui, vm::seekTo, MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        TransportRow(ui, vm, big = false)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionButton(Icons.Filled.VideoLibrary, "Queue", ui.queue.size, Modifier.weight(1f)) { showQueue = true }
                        ActionButton(Icons.Filled.ChatBubble, "Chat", chat.unread, Modifier.weight(1f)) { showChat = true }
                        ActionButton(Icons.Filled.Add, "Add video", 0, Modifier.weight(1f)) { showAdd = true }
                        ActionButton(Icons.Filled.SkipNext, "Next video", 0, Modifier.weight(1f), enabled = ui.queue.isNotEmpty()) { vm.next() }
                    }
                    if (ui.message.isNotEmpty() && ui.source == WatchSource.LOCAL) {
                        Text(ui.message, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (ui.localFileName.isNotEmpty() && ui.source == WatchSource.LOCAL) {
                        Text("Your file: ${ui.localFileName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        if (fullscreen) {
            FullscreenControls(
                visible = controlsVisible,
                ui = ui,
                vm = vm,
                unread = chat.unread,
                queueCount = ui.queue.size,
                onTouch = { touch() },
                onExit = { fullscreen = false },
                onQueue = { showQueue = true; touch() },
                onChat = { showChat = !showChat; touch() }
            )
            // Chat as a side panel over the video. Closing it never pauses anything.
            if (showChat) {
                Box(
                    Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(340.dp)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))
                        .padding(top = 8.dp)
                ) {
                    ChatPanel(
                        chat = chat, partnerName = partnerName,
                        onSend = vm.chat::send, onRetry = vm.chat::retry,
                        onClose = { showChat = false },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        ui.notice?.let { text ->
            Card(
                modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp).clickable { vm.dismissNotice() },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            ) {
                Text(text, Modifier.padding(14.dp), color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }

    if (showQueue) {
        ModalBottomSheet(onDismissRequest = { showQueue = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            QueuePanel(
                ui = ui, myId = vm.myId, partnerName = partnerName,
                onPlay = { vm.queuePlay(it.id); showQueue = false },
                onRemove = { vm.queueRemove(it.id) },
                onMove = { item, to -> vm.queueMove(item.id, to) },
                onClear = vm::queueClear,
                onAutoplay = vm::setAutoplay,
                onAdd = { showQueue = false; showAdd = true }
            )
        }
    }
    if (showAdd) {
        ModalBottomSheet(onDismissRequest = { showAdd = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            AddVideoPanel(
                onPickLocalNow = { pickNow.launch(arrayOf("video/*")) },
                onPickLocalQueue = { pickQueue.launch(arrayOf("video/*")) },
                onAddYouTube = { input, playNow, done -> vm.addYouTube(input, playNow, done) },
                onDone = { showAdd = false }
            )
        }
    }
    // In portrait the chat is a bottom sheet. (In full screen it is the side panel above.)
    if (showChat && !fullscreen) {
        ModalBottomSheet(onDismissRequest = { showChat = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            ChatPanel(
                chat = chat, partnerName = partnerName,
                onSend = vm.chat::send, onRetry = vm.chat::retry,
                onClose = { showChat = false },
                modifier = Modifier.fillMaxWidth().fillMaxHeight(0.85f)
            )
        }
    }
}

// ------------------------------------------------------------------------------------ player

@Composable
private fun PlayerSurface(
    vm: WatchTogetherViewModel,
    ui: WatchUi,
    fullscreen: Boolean,
    modifier: Modifier,
    onToggleFullscreen: () -> Unit,
    onPickFile: () -> Unit,
    onAdd: () -> Unit,
    onTapCatcher: (() -> Unit)?
) {
    Box(modifier.background(Color.Black, if (fullscreen) RoundedCornerShape(0.dp) else RoundedCornerShape(16.dp))) {
        when {
            ui.hasVideo && ui.source == WatchSource.YOUTUBE -> YouTubeSurface(vm, ui.youtubeGeneration)
            ui.hasVideo -> AndroidView(
                factory = { c ->
                    PlayerView(c).apply {
                        useController = false
                        keepScreenOn = true
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        // Keep the last picture on screen while a jump loads, instead of a black shutter.
                        setKeepContentOnPlayerReset(true)
                        setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                        player = vm.player
                    }
                },
                // Hand the one shared player to whichever view is on screen now, and let go of it
                // when that view goes away, so the next view always gets a working picture.
                update = { v -> if (v.player !== vm.player) v.player = vm.player },
                onRelease = { v -> v.player = null },
                modifier = Modifier.fillMaxSize()
            )
        }

        if (ui.hasVideo && ui.source == WatchSource.LOCAL && ui.fileMatches && ui.buffering) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center).size(36.dp),
                color = Color.White,
                strokeWidth = 3.dp
            )
        }

        if (onTapCatcher != null) {
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onTap = { onTapCatcher() }) })
        }

        if (ui.hasVideo && ui.isLive) {
            Row(
                Modifier.align(Alignment.TopStart).padding(10.dp).background(Color(0xCCD6336F), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Filled.LiveTv, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("LIVE", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }

        when {
            !ui.hasVideo -> Overlay("Nothing to watch yet", "Add a downloaded video or a YouTube link. Your partner sees it too.") {
                Button(onClick = onAdd) { Text("Add a video") }
            }
            ui.source == WatchSource.LOCAL && !ui.fileMatches -> Overlay(
                "Choose the same file", ui.message.ifEmpty { "Pick \"${ui.roomFileName}\" from your downloads." }
            ) { Button(onClick = onPickFile) { Text("Choose file") } }
            ui.source == WatchSource.YOUTUBE && ui.playerError != null -> Overlay("This video cannot play here", ui.playerError) {
                if (ui.upNext != null) Button(onClick = { vm.next() }) { Text("Skip to next video") }
                else OutlinedButton(onClick = onAdd) { Text("Add another video") }
            }
            ui.ended && ui.upNext != null -> Overlay("Finished", "Up next: ${ui.upNext.title}") {
                Button(onClick = { vm.next() }) { Text("Play next") }
            }
            ui.ended -> Overlay("That is all for now \uD83D\uDC9C", "The queue is empty. Add something else to keep watching together.") {
                Button(onClick = onAdd) { Text("Add a video") }
            }
        }

        if (!fullscreen && ui.hasVideo) {
            IconButton(
                onClick = onToggleFullscreen,
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).size(40.dp),
                colors = IconButtonDefaults.iconButtonColors(containerColor = Color(0x99000000), contentColor = Color.White)
            ) { Icon(Icons.Filled.Fullscreen, contentDescription = "Full screen") }
        }
    }
}

@Composable
private fun Overlay(title: String, text: String?, actions: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color(0xCC0F0C1D)), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            if (text != null) {
                Text(text, color = Color(0xFFD9D4F2), style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            actions()
        }
    }
}

/** Shows the phone's one YouTube WebView. It is moved here, not recreated, so the video keeps playing. */
@Composable
private fun YouTubeSurface(vm: WatchTogetherViewModel, generation: Int) {
    // 'generation' only changes if the WebView had to be rebuilt; keying on it makes the new one appear.
    key(generation) {
        AndroidView(
            factory = { c ->
                FrameLayout(c).apply {
                    keepScreenOn = true
                    val web = vm.youtubeView()
                    (web.parent as? ViewGroup)?.removeView(web)
                    addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                }
            },
            onRelease = { it.removeAllViews() },
            modifier = Modifier.fillMaxSize()
        )
    }
}

// ------------------------------------------------------------------------------------ controls

@Composable
private fun SeekBar(ui: WatchUi, onSeek: (Long) -> Unit, textColor: Color, modifier: Modifier = Modifier) {
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val dur = ui.durationMs.coerceAtLeast(1L)
    Column(modifier) {
        Slider(
            value = if (dragging) dragValue else ui.positionMs.coerceAtMost(dur).toFloat(),
            onValueChange = { dragging = true; dragValue = it },
            onValueChangeFinished = { dragging = false; onSeek(dragValue.toLong()) },
            valueRange = 0f..dur.toFloat(),
            enabled = ui.canControl && ui.durationMs > 0
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatDuration(if (dragging) dragValue.toLong() else ui.positionMs), color = textColor, style = MaterialTheme.typography.bodySmall)
            Text(formatDuration(ui.durationMs), color = textColor, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun TransportRow(ui: WatchUi, vm: WatchTogetherViewModel, big: Boolean, onTouch: () -> Unit = {}) {
    val seekable = ui.canControl && !ui.isLive
    IconButton(onClick = { vm.previous(); onTouch() }, enabled = ui.hasVideo) {
        Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous video")
    }
    IconButton(onClick = { vm.skip(-10_000); onTouch() }, enabled = seekable) {
        Icon(Icons.Filled.Replay10, contentDescription = "Back 10 seconds")
    }
    FilledIconButton(
        onClick = { vm.togglePlay(); onTouch() }, enabled = ui.canControl,
        modifier = Modifier.size(if (big) 64.dp else 52.dp)
    ) {
        Icon(
            if (ui.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
            contentDescription = if (ui.playing) "Pause" else "Play",
            modifier = Modifier.size(if (big) 36.dp else 28.dp)
        )
    }
    IconButton(onClick = { vm.skip(10_000); onTouch() }, enabled = seekable) {
        Icon(Icons.Filled.Forward10, contentDescription = "Forward 10 seconds")
    }
    IconButton(onClick = { vm.next(); onTouch() }, enabled = ui.queue.isNotEmpty()) {
        Icon(Icons.Filled.SkipNext, contentDescription = "Next video")
    }
}

@Composable
private fun ActionButton(icon: ImageVector, label: String, badge: Int, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, enabled = enabled, modifier = modifier, contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp, 10.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            BadgedBox(badge = { if (badge > 0) Badge { Text(if (badge > 99) "99+" else badge.toString()) } }) {
                Icon(icon, contentDescription = null)
            }
            Text(label, fontSize = 11.sp, maxLines = 1)
        }
    }
}

@Composable
private fun FullscreenControls(
    visible: Boolean,
    ui: WatchUi,
    vm: WatchTogetherViewModel,
    unread: Int,
    queueCount: Int,
    onTouch: () -> Unit,
    onExit: () -> Unit,
    onQueue: () -> Unit,
    onChat: () -> Unit
) {
    AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.fillMaxSize()) {
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent)))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onExit) { Icon(Icons.Filled.FullscreenExit, contentDescription = "Exit full screen", tint = Color.White) }
                Text(ui.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                IconButton(onClick = onQueue) {
                    BadgedBox(badge = { if (queueCount > 0) Badge { Text(queueCount.toString()) } }) {
                        Icon(Icons.Filled.VideoLibrary, contentDescription = "Queue", tint = Color.White)
                    }
                }
                IconButton(onClick = onChat) {
                    BadgedBox(badge = { if (unread > 0) Badge { Text(unread.toString()) } }) {
                        Icon(Icons.Filled.ChatBubble, contentDescription = "Chat", tint = Color.White)
                    }
                }
            }
            Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TransportRow(ui, vm, big = true, onTouch = onTouch)
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                if (ui.isLive) {
                    Text("LIVE \u2022 exact sync is not possible for live streams", color = Color.White, style = MaterialTheme.typography.bodySmall)
                } else {
                    SeekBar(ui, { vm.seekTo(it); onTouch() }, Color.White)
                }
            }
        }
    }
}
