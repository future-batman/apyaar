@file:Suppress("DEPRECATION")

package com.apyaar.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/** Downloads and remembers the small YouTube preview pictures. Only YouTube's picture host is allowed. */
object ThumbCache {
    private val cache = LruCache<String, Bitmap>(40)

    suspend fun load(url: String): ImageBitmap? {
        if (!url.startsWith("https://i.ytimg.com/vi/")) return null
        cache.get(url)?.let { return it.asImageBitmap() }
        return withContext(Dispatchers.IO) {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                val bmp = conn.inputStream.use { BitmapFactory.decodeStream(it) }
                conn.disconnect()
                if (bmp != null) cache.put(url, bmp)
                bmp?.asImageBitmap()
            } catch (e: Exception) {
                null
            }
        }
    }
}

@Composable
fun Thumb(url: String, source: WatchSource, modifier: Modifier = Modifier) {
    val image by produceState<ImageBitmap?>(null, url) { value = if (url.isEmpty()) null else ThumbCache.load(url) }
    Box(
        modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        val img = image
        if (img != null) {
            Image(img, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(
                if (source == WatchSource.YOUTUBE) Icons.Filled.LiveTv else Icons.Filled.VideoLibrary,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline
            )
        }
    }
}

fun formatDuration(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

private fun sourceLabel(item: QueueItem) = if (item.source == WatchSource.YOUTUBE) "YouTube" else "Downloaded video"

private fun addedByLabel(addedBy: String, myId: String, partnerName: String) = when {
    addedBy.isEmpty() -> ""
    addedBy == myId -> "Added by you"
    else -> "Added by $partnerName"
}

/** The small bit of maths behind drag-to-reorder, kept apart from the screen so it can be tested. */
object QueueReorder {
    /** Returns a copy of [items] with the item at [from] moved to [to] (both clamped to the list). */
    fun <T> move(items: List<T>, from: Int, to: Int): List<T> {
        if (items.isEmpty() || from !in items.indices) return items
        val target = to.coerceIn(0, items.size - 1)
        if (target == from) return items
        val out = items.toMutableList()
        val item = out.removeAt(from)
        out.add(target, item)
        return out
    }
}

/** The shared queue: what is playing, what comes next, and how to change it. Both partners can edit it. */
@Composable
fun QueuePanel(
    ui: WatchUi,
    myId: String,
    partnerName: String,
    onPlay: (QueueItem) -> Unit,
    onRemove: (QueueItem) -> Unit,
    onMove: (QueueItem, Int) -> Unit,
    onClear: () -> Unit,
    onAutoplay: (Boolean) -> Unit,
    onAdd: () -> Unit
) {
    // Drag to reorder. While a row is being dragged we show our own order; the server is told once, on release.
    var dragId by remember { mutableStateOf<String?>(null) }
    var dragOrder by remember { mutableStateOf<List<QueueItem>?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val rowHeights = remember { mutableStateMapOf<String, Int>() }
    val shownQueue = dragOrder ?: ui.queue
    // The drag gesture lives longer than one screen redraw, so it must always read the newest queue and callback.
    val latestQueue by rememberUpdatedState(ui.queue)
    val latestOnMove by rememberUpdatedState(onMove)

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Queue", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Autoplay next video", fontWeight = FontWeight.SemiBold)
                Text(
                    if (ui.autoplay) "The next video starts by itself" else "You will be asked before the next video starts",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = ui.autoplay, onCheckedChange = onAutoplay)
        }

        Text("Currently playing", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.tertiary)
        if (!ui.hasVideo) {
            Text("Nothing is playing yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Thumb(
                        if (ui.source == WatchSource.YOUTUBE) "https://i.ytimg.com/vi/${ui.videoId}/mqdefault.jpg" else "",
                        ui.source, Modifier.size(width = 96.dp, height = 54.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(ui.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                        Text(
                            listOfNotNull(
                                if (ui.source == WatchSource.YOUTUBE) "YouTube" else "Downloaded video",
                                if (ui.isLive) "Live" else if (ui.durationMs > 0) formatDuration(ui.durationMs) else null,
                                addedByLabel(ui.addedBy, myId, partnerName).ifEmpty { null }
                            ).joinToString(" \u2022 "),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Up next (${ui.queue.size})", style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.weight(1f)
            )
            if (ui.queue.isNotEmpty()) {
                TextButton(onClick = onClear) { Text("Clear queue") }
            }
        }

        if (ui.queue.isEmpty()) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.VideoLibrary, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
                    Spacer(Modifier.height(8.dp))
                    Text("The queue is empty", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Add something for the two of you to watch next.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = onAdd) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Add a video")
                    }
                }
            }
        } else {
            shownQueue.forEach { item ->
                key(item.id) {
                    val dragging = dragId == item.id
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onSizeChanged { rowHeights[item.id] = it.height }
                            .zIndex(if (dragging) 1f else 0f)
                            .graphicsLayer {
                                translationY = if (dragging) dragOffset else 0f
                                alpha = if (dragging) 0.92f else 1f
                            }
                    ) {
                        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Filled.DragHandle,
                                contentDescription = "Drag to change the order",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .size(36.dp)
                                    .padding(6.dp)
                                    .pointerInput(item.id) {
                                        detectDragGestures(
                                            onDragStart = {
                                                dragId = item.id
                                                dragOrder = latestQueue
                                                dragOffset = 0f
                                            },
                                            onDrag = { change, amount ->
                                                change.consume()
                                                dragOffset += amount.y
                                                val order = dragOrder ?: return@detectDragGestures
                                                val at = order.indexOfFirst { it.id == item.id }
                                                if (at < 0) return@detectDragGestures
                                                // Swap with the neighbour once we have dragged past half of its height.
                                                if (dragOffset > 0f && at < order.size - 1) {
                                                    val h = (rowHeights[order[at + 1].id] ?: 0).toFloat()
                                                    if (h > 0f && dragOffset > h / 2f) {
                                                        dragOrder = QueueReorder.move(order, at, at + 1)
                                                        dragOffset -= h
                                                    }
                                                } else if (dragOffset < 0f && at > 0) {
                                                    val h = (rowHeights[order[at - 1].id] ?: 0).toFloat()
                                                    if (h > 0f && -dragOffset > h / 2f) {
                                                        dragOrder = QueueReorder.move(order, at, at - 1)
                                                        dragOffset += h
                                                    }
                                                }
                                            },
                                            onDragEnd = {
                                                val order = dragOrder
                                                val finalIndex = order?.indexOfFirst { it.id == item.id } ?: -1
                                                val startIndex = latestQueue.indexOfFirst { it.id == item.id }
                                                dragId = null
                                                dragOrder = null
                                                dragOffset = 0f
                                                if (finalIndex >= 0 && startIndex >= 0 && finalIndex != startIndex) {
                                                    latestOnMove(item, finalIndex)
                                                }
                                            },
                                            onDragCancel = {
                                                dragId = null
                                                dragOrder = null
                                                dragOffset = 0f
                                            }
                                        )
                                    }
                            )
                            Thumb(item.thumb, item.source, Modifier.size(width = 80.dp, height = 45.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                                Text(
                                    listOfNotNull(
                                        sourceLabel(item),
                                        if (item.isLive) "Live" else if (item.durationMs > 0) formatDuration(item.durationMs) else null,
                                        addedByLabel(item.addedBy, myId, partnerName).ifEmpty { null }
                                    ).joinToString(" \u2022 "),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Column {
                                IconButton(onClick = { onPlay(item) }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = "Play now", tint = MaterialTheme.colorScheme.tertiary)
                                }
                                IconButton(onClick = { onRemove(item) }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Remove")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * "Add video": choose where the video comes from (Local Videos or YouTube), then play it now or queue it.
 * For YouTube the server checks the link and whether the video may be embedded, and tells us if not.
 */
@Composable
fun AddVideoPanel(
    onPickLocalNow: () -> Unit,
    onPickLocalQueue: () -> Unit,
    onAddYouTube: (input: String, playNow: Boolean, done: (String?) -> Unit) -> Unit,
    onDone: () -> Unit
) {
    var youtube by remember { mutableStateOf(true) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val parsed = YouTubeUrl.parse(input)

    fun submit(playNow: Boolean) {
        if (parsed == null || busy) return
        busy = true
        error = null
        onAddYouTube(input, playNow) { problem ->
            busy = false
            if (problem == null) {
                input = ""
                onDone()
            } else {
                error = problem
            }
        }
    }

    Column(
        Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Add a video", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !youtube, onClick = { youtube = false }, label = { Text("Local Videos") })
            FilterChip(selected = youtube, onClick = { youtube = true }, label = { Text("YouTube") })
        }
        if (youtube) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it.take(300); error = null },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Paste a YouTube link") },
                placeholder = { Text("youtube.com/watch?v=... or youtu.be/...") },
                singleLine = true,
                isError = error != null || (input.isNotBlank() && parsed == null),
                supportingText = {
                    Text(
                        error ?: if (input.isNotBlank() && parsed == null) "That does not look like a YouTube video link"
                        else "Videos, Shorts and live streams work if the owner allows embedding"
                    )
                }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { submit(true) }, enabled = parsed != null && !busy) { Text("Play now") }
                OutlinedButton(onClick = { submit(false) }, enabled = parsed != null && !busy) { Text("Add to queue") }
                if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            }
            Text(
                "Videos play inside YouTube's own player on each phone. Nothing is downloaded, and you may see YouTube's ads.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Text(
                "Each of you plays your own copy of the same downloaded file. Choose a file, and your partner will be asked to choose the same one.",
                style = MaterialTheme.typography.bodyMedium
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onPickLocalNow(); onDone() }) {
                    Icon(Icons.Filled.FolderOpen, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Play now")
                }
                OutlinedButton(onClick = { onPickLocalQueue(); onDone() }) { Text("Add to queue") }
            }
        }
    }
}
