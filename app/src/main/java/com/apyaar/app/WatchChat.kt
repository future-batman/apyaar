@file:Suppress("DEPRECATION")

package com.apyaar.app

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.UUID

data class ChatUi(
    val messages: List<ChatMessage> = emptyList(),
    val unread: Int = 0,
    val open: Boolean = false,
    val loaded: Boolean = false
)

/**
 * The chat of one watch room. It never polls by itself: the room poll reports the id of the newest
 * message, and only when that is newer than ours do we ask for what we missed. So a phone that was
 * offline simply catches up on its next successful poll.
 */
class WatchChatController(
    context: Context,
    private val partnerId: String,
    private val transport: WatchTransport,
    private val scope: CoroutineScope
) {
    private val prefs = context.applicationContext.getSharedPreferences("apyaar-chat", Context.MODE_PRIVATE)
    private val readKey = "read-$partnerId"

    private val _ui = MutableStateFlow(ChatUi())
    val ui: StateFlow<ChatUi> = _ui.asStateFlow()

    private var lastServerId = 0L
    private var fetching = false
    private var lastRead = prefs.getLong(readKey, 0L)

    /** Called with every room poll. */
    fun onLatest(latestId: Long) {
        if (latestId > lastServerId && !fetching) fetch()
    }

    fun setOpen(open: Boolean) {
        _ui.update { it.copy(open = open) }
        if (open) {
            markRead()
            if (!_ui.value.loaded) fetch()
        }
    }

    private fun markRead() {
        val newest = _ui.value.messages.filter { it.id > 0 }.maxOfOrNull { it.id } ?: lastServerId
        if (newest > lastRead) {
            lastRead = newest
            prefs.edit().putLong(readKey, lastRead).apply()
        }
        _ui.update { it.copy(unread = 0) }
    }

    private fun fetch() {
        fetching = true
        scope.launch {
            try {
                val page = transport.chatFetch(partnerId, lastServerId)
                merge(page.messages)
                if (page.latestId > lastServerId && page.messages.isEmpty()) lastServerId = page.latestId
                _ui.update { it.copy(loaded = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Offline or server trouble: the next room poll will try again.
            } finally {
                fetching = false
            }
        }
    }

    /** Adds server messages, replacing our "sending" copies and never showing a message twice. */
    private fun merge(incoming: List<ChatMessage>) {
        if (incoming.isEmpty()) return
        _ui.update { cur ->
            val byClient = incoming.associateBy { it.clientId }
            val known = cur.messages.filter { it.id > 0 }.map { it.id }.toSet()
            // Keep unsent / sending messages unless the server now has them.
            val kept = cur.messages.filter { it.id > 0 || !byClient.containsKey(it.clientId) }
            val fresh = incoming.filter { it.id !in known }
            val all = (kept.filter { it.id > 0 } + fresh).sortedBy { it.id } + kept.filter { it.id <= 0 }
            lastServerId = maxOf(lastServerId, all.filter { it.id > 0 }.maxOfOrNull { it.id } ?: 0L)
            val unread = all.count { !it.mine && it.id > lastRead }
            cur.copy(messages = all, unread = if (cur.open) 0 else unread)
        }
        if (_ui.value.open) markRead()
    }

    private var pendingCounter = 0L

    fun send(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val clientId = UUID.randomUUID().toString().replace("-", "").take(32)
        pendingCounter += 1
        val temp = ChatMessage(-pendingCounter, clientId, true, clean, System.currentTimeMillis(), sending = true)
        _ui.update { it.copy(messages = it.messages + temp) }
        post(temp)
    }

    fun retry(message: ChatMessage) {
        if (!message.failed) return
        replaceTemp(message.clientId) { it.copy(failed = false, sending = true) }
        post(message)
    }

    private fun post(temp: ChatMessage) {
        scope.launch {
            try {
                val saved = transport.chatSend(partnerId, temp.clientId, temp.text)
                _ui.update { cur ->
                    val without = cur.messages.filter { it.clientId != temp.clientId }
                    val already = without.any { it.id == saved.id }
                    val all = if (already) without else (without.filter { it.id > 0 } + saved).sortedBy { it.id } +
                        without.filter { it.id <= 0 }
                    lastServerId = maxOf(lastServerId, saved.id)
                    cur.copy(messages = all)
                }
                if (_ui.value.open) markRead()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                replaceTemp(temp.clientId) { it.copy(sending = false, failed = true) }
            }
        }
    }

    private fun replaceTemp(clientId: String, change: (ChatMessage) -> ChatMessage) {
        _ui.update { cur -> cur.copy(messages = cur.messages.map { if (it.clientId == clientId) change(it) else it }) }
    }
}

private val QUICK_REACTIONS = listOf(
    "\u2764\uFE0F", "\uD83D\uDE18", "\uD83E\uDD70", "\uD83D\uDE02", "\uD83E\uDD17", "\uD83D\uDD25",
    "Miss you \uD83D\uDC95", "Love you \u2764\uFE0F"
)

/**
 * The chat panel. Used as a bottom sheet in portrait and as a side panel over the video in full
 * screen. It only reads and sends messages: it never touches the player, so playback keeps going.
 */
@Composable
fun ChatPanel(
    chat: ChatUi,
    partnerName: String,
    onSend: (String) -> Unit,
    onRetry: (ChatMessage) -> Unit,
    onClose: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    var draft by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    LaunchedEffect(chat.messages.size) {
        if (chat.messages.isNotEmpty()) listState.animateScrollToItem(chat.messages.size - 1)
    }
    fun submit() {
        if (draft.isBlank()) return
        onSend(draft)
        draft = ""
    }
    Column(modifier = modifier.imePadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Chat with $partnerName",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            if (onClose != null) {
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close chat") }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (chat.messages.isEmpty()) {
                Text(
                    if (chat.loaded) "No messages yet. Say hi to $partnerName \uD83D\uDC9C" else "Loading messages...",
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(chat.messages, key = { it.clientId.ifEmpty { it.id.toString() } }) { m ->
                        Bubble(m, partnerName, onRetry)
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            QUICK_REACTIONS.forEach { r ->
                AssistChip(onClick = { onSend(r) }, label = { Text(r) })
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it.take(500) },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Message") },
                maxLines = 4,
                shape = RoundedCornerShape(24.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() })
            )
            IconButton(onClick = { submit() }, enabled = draft.isNotBlank()) {
                Icon(
                    Icons.Filled.Send,
                    contentDescription = "Send",
                    tint = if (draft.isNotBlank()) MaterialTheme.colorScheme.tertiary
                    else MaterialTheme.colorScheme.outline
                )
            }
        }
    }
}

@Composable
private fun Bubble(m: ChatMessage, partnerName: String, onRetry: (ChatMessage) -> Unit) {
    val mine = m.mine
    val container = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start
    ) {
        if (!mine) {
            Text(partnerName, fontSize = 11.sp, color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.SemiBold)
        }
        Box(
            Modifier
                .widthIn(max = 280.dp)
                .background(
                    container,
                    RoundedCornerShape(
                        topStart = 18.dp, topEnd = 18.dp,
                        bottomStart = if (mine) 18.dp else 4.dp, bottomEnd = if (mine) 4.dp else 18.dp
                    )
                )
                .then(if (m.failed) Modifier.clickable { onRetry(m) } else Modifier)
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Text(m.text, color = MaterialTheme.colorScheme.onSurface)
        }
        Text(
            when {
                m.failed -> "Not sent. Tap to try again"
                m.sending -> "Sending..."
                else -> DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(m.createdAtMs))
            },
            fontSize = 10.sp,
            color = if (m.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
