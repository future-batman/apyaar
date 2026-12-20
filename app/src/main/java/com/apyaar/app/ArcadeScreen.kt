package com.apyaar.app

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** A game that can be played today, or one that is planned. Planned games are clearly labelled. */
private class GameEntry(val id: String?, val title: String, val blurb: String)

private class Zone(val name: String, val tagline: String, val games: List<GameEntry>)

private val ZONES = listOf(
    Zone(
        "BATTLE ZONE", "Head to head", listOf(
            GameEntry("tictactoe", "Tic-Tac-Toe", "Best of 3 or 5, X or O, rematch"),
            GameEntry(null, "Connect Four", ""),
            GameEntry(null, "Ludo Duo", ""),
            GameEntry(null, "Word Battle", "")
        )
    ),
    Zone(
        "COUPLE ZONE", "Know each other better", listOf(
            GameEntry(null, "How Well Do You Know Me?", ""),
            GameEntry(null, "Truth or Dare", ""),
            GameEntry(null, "Mind Reader", ""),
            GameEntry(null, "Remember Us", "")
        )
    ),
    Zone(
        "TOGETHER ZONE", "Team up", listOf(
            GameEntry(null, "Draw & Guess", ""),
            GameEntry(null, "Escape Together", ""),
            GameEntry(null, "Our Little World", "")
        )
    ),
    Zone(
        "QUICK PLAY", "A few minutes of fun", listOf(
            GameEntry(null, "Emoji Decoder", ""),
            GameEntry(null, "Rapid Fire", ""),
            GameEntry(null, "Date Night Wheel", ""),
            GameEntry(null, "Memory Match", ""),
            GameEntry(null, "Never Have I Ever", "")
        )
    )
)

/** The Games tab: invitations, games in progress, and the list of games. */
@Composable
fun ArcadeScreen(nudgeVm: NudgeViewModel, gameVm: GameViewModel) {
    val room = gameVm.current
    if (room != null) {
        BackHandler { gameVm.close() }
        TicTacToeScreen(gameVm, room)
        return
    }

    // The list is refreshed every few seconds by the app itself (see ApyaarApp).
    LaunchedEffect(Unit) { gameVm.refreshList() }

    var picking by remember { mutableStateOf<GameEntry?>(null) }
    val me = Session.userId(gameVm.getApplication<Application>())

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Games Arcade", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
        Text(
            "Two players, one private room. Your partner gets an invitation and can answer any time.",
            style = MaterialTheme.typography.bodyMedium
        )

        if (!nudgeVm.registered) {
            NoticeCard("Create your profile first", "Open the Nudge tab, enter your name and pair with your partner. Then come back to play.")
            return@Column
        }
        if (nudgeVm.friends.isEmpty()) {
            NoticeCard("Pair with your partner", "Games are played with a paired partner. Open the Nudge tab to make or enter a pairing code.")
        }

        gameVm.error?.let { NoticeCard("Something went wrong", it) }
        if (gameVm.offline) NoticeCard("No connection", "Reconnecting. Your games are safe on the server.")

        val invites = gameVm.rooms.filter { it.status == "invited" && it.guestId == me }
        val sent = gameVm.rooms.filter { it.status == "invited" && it.hostId == me }
        val active = gameVm.rooms.filter { it.status == "active" }
        val past = gameVm.rooms.filter { !it.isOpen }.take(10)

        if (invites.isNotEmpty()) SectionTitle("Invitations for you")
        for (r in invites) {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${r.hostName} invited you to ${r.title}", fontWeight = FontWeight.SemiBold)
                    Text("Best of ${r.bestOf}", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { gameVm.respond(r, true) }, enabled = !gameVm.busy) { Text("Accept") }
                        OutlinedButton(onClick = { gameVm.respond(r, false, openAfter = false) }, enabled = !gameVm.busy) { Text("Decline") }
                    }
                }
            }
        }

        if (active.isNotEmpty() || sent.isNotEmpty()) SectionTitle("In progress")
        for (r in active) {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
                Row(
                    Modifier.padding(16.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("${r.title} with ${r.opponentName}", fontWeight = FontWeight.SemiBold)
                        Text(
                            if (r.myTurn) "Your turn" else "Waiting for ${r.opponentName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (r.myTurn) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(onClick = { gameVm.open(r) }) { Text("Open") }
                }
            }
        }
        for (r in sent) {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
                Row(
                    Modifier.padding(16.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("${r.title} invitation to ${r.guestName}", fontWeight = FontWeight.SemiBold)
                        Text("Waiting for an answer", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { gameVm.open(r) }) { Text("Open") }
                    TextButton(onClick = { gameVm.cancelInvite(r) }) { Text("Cancel") }
                }
            }
        }

        for (zone in ZONES) {
            SectionTitle(zone.name, zone.tagline)
            for (g in zone.games) {
                if (g.id != null) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                    ) {
                        Row(
                            Modifier.padding(16.dp).fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(g.title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                Text(g.blurb, style = MaterialTheme.typography.bodySmall)
                            }
                            Button(onClick = { picking = g }, enabled = nudgeVm.friends.isNotEmpty()) { Text("Play") }
                        }
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(g.title, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Coming soon", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }

        if (past.isNotEmpty()) {
            SectionTitle("Match history")
            for (r in past) {
                val outcome = when {
                    r.status == "finished" || r.status == "abandoned" ->
                        if (r.winnerId == me) "You won" else if (r.winnerId == null) "Draw" else "${r.opponentName} won"
                    r.status == "declined" -> "Declined"
                    r.status == "cancelled" -> "Cancelled"
                    else -> "Expired"
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${r.title} vs ${r.opponentName}")
                    Text(outcome, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    val game = picking
    if (game != null && game.id != null) {
        InviteDialog(
            nudgeVm = nudgeVm,
            gameTitle = game.title,
            busy = gameVm.busy,
            onDismiss = { picking = null },
            onSend = { friendId, bestOf, mark ->
                picking = null
                gameVm.invite(friendId, game.id, bestOf, mark)
            }
        )
    }
}

@Composable
private fun SectionTitle(title: String, sub: String? = null) {
    Column(Modifier.padding(top = 8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun NoticeCard(title: String, text: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun InviteDialog(
    nudgeVm: NudgeViewModel,
    gameTitle: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSend: (friendId: String, bestOf: Int, mark: String) -> Unit
) {
    var friendId by remember { mutableStateOf(nudgeVm.friends.firstOrNull()?.id) }
    var bestOf by remember { mutableStateOf(3) }
    var mark by remember { mutableStateOf("X") }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Play $gameTitle") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Play with", style = MaterialTheme.typography.labelLarge)
                for (f in nudgeVm.friends) {
                    FilterChip(
                        selected = friendId == f.id,
                        onClick = { friendId = f.id },
                        label = { Text(f.name) }
                    )
                }
                Text("Match length", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = bestOf == 3, onClick = { bestOf = 3 }, label = { Text("Best of 3") })
                    FilterChip(selected = bestOf == 5, onClick = { bestOf = 5 }, label = { Text("Best of 5") })
                }
                Text("You play as", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = mark == "X", onClick = { mark = "X" }, label = { Text("X (goes first)") })
                    FilterChip(selected = mark == "O", onClick = { mark = "O" }, label = { Text("O") })
                }
            }
        },
        confirmButton = {
            Button(onClick = { friendId?.let { onSend(it, bestOf, mark) } }, enabled = friendId != null && !busy) {
                Text("Send invitation")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
