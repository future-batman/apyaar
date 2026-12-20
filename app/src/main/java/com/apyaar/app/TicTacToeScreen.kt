package com.apyaar.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One Tic-Tac-Toe room: waiting for an answer, playing, or finished. */
@Composable
fun TicTacToeScreen(vm: GameViewModel, room: RoomUi) {
    var confirmLeave by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            TextButton(onClick = { vm.close() }) { Text("← Back") }
            PresenceDot(room)
        }
        Text(
            "${room.title} with ${room.opponentName}",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.primary
        )

        if (vm.offline) Banner("No connection. Reconnecting… The game is saved on the server.")
        vm.error?.let { Banner(it, onClose = { vm.clearError() }) }

        when (room.status) {
            "invited" -> InvitedPanel(vm, room)
            "active", "finished" -> BoardPanel(vm, room)
            "abandoned" -> {
                BoardPanel(vm, room)
                Banner(
                    if (room.leftId == room.you) "You left this game."
                    else "${room.opponentName} left the game."
                )
            }
            "declined" -> EndedPanel(vm, room, "${room.opponentName} declined the invitation.")
            "cancelled" -> EndedPanel(vm, room, "This invitation was cancelled.")
            else -> EndedPanel(vm, room, "This game expired.")
        }

        if (room.status == "active") {
            TextButton(onClick = { confirmLeave = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("Leave game")
            }
        }
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("Leave this game?") },
            text = { Text("${room.opponentName} will win by default. You can always start a new game.") },
            confirmButton = {
                Button(onClick = { confirmLeave = false; vm.leave(room) }) { Text("Leave") }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Stay") } }
        )
    }
}

@Composable
private fun PresenceDot(room: RoomUi) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(10.dp)
                .background(if (room.peerOnline) ApyaarTeal else MaterialTheme.colorScheme.outline, CircleShape)
        )
        Text(
            "  ${room.opponentName} is ${if (room.peerOnline) "online" else "away"}",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun Banner(text: String, onClose: (() -> Unit)? = null) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            if (onClose != null) TextButton(onClick = onClose) { Text("OK") }
        }
    }
}

@Composable
private fun InvitedPanel(vm: GameViewModel, room: RoomUi) {
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (room.isHost) {
                Text("Waiting for ${room.guestName} to accept…", fontWeight = FontWeight.SemiBold)
                Text(
                    "They got a notification. You can leave this screen; the game starts when they accept.",
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedButton(onClick = { vm.cancelInvite(room) }) { Text("Cancel invitation") }
            } else {
                Text("${room.hostName} invited you", fontWeight = FontWeight.SemiBold)
                Text("Best of ${room.bestOf}.", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.respond(room, true) }, enabled = !vm.busy) { Text("Accept") }
                    OutlinedButton(onClick = { vm.respond(room, false, openAfter = false); vm.close() }, enabled = !vm.busy) {
                        Text("Decline")
                    }
                }
            }
        }
    }
}

@Composable
private fun EndedPanel(vm: GameViewModel, room: RoomUi, text: String) {
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(text)
            Button(onClick = { vm.close() }) { Text("Back to the arcade") }
        }
    }
}

@Composable
private fun BoardPanel(vm: GameViewModel, room: RoomUi) {
    val st = room.state ?: return
    val me = room.you
    val oppId = room.opponentId
    val myName = "You"
    val oppName = room.opponentName

    // Scoreboard
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
        Row(Modifier.padding(16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            ScoreBox(myName, st.marks[me] ?: "", st.scores[me] ?: 0, highlight = st.turnId == me && st.phase == "playing")
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Round ${st.round}", style = MaterialTheme.typography.labelLarge)
                Text("Best of ${st.bestOf}", style = MaterialTheme.typography.bodySmall)
                Text("Draws ${st.draws}", style = MaterialTheme.typography.bodySmall)
            }
            ScoreBox(oppName, st.marks[oppId] ?: "", st.scores[oppId] ?: 0, highlight = st.turnId == oppId && st.phase == "playing")
        }
    }

    val headline = when {
        st.phase == "match_over" ->
            if (st.matchWinnerId == me) "You won the match! 🎉" else "${oppName} won the match"
        st.phase == "round_over" ->
            when (st.winnerOfRound) {
                me -> "You won this round!"
                null -> "It's a draw"
                else -> "$oppName won this round"
            }
        st.turnId == me -> "Your turn (${st.marks[me]})"
        else -> "Waiting for $oppName (${st.marks[oppId]})"
    }
    Text(
        headline,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
        color = if (st.phase == "playing" && st.turnId == me) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onBackground
    )

    // Board
    Column(
        modifier = Modifier.fillMaxWidth().aspectRatio(1f),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        for (row in 0 until 3) {
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (col in 0 until 3) {
                    val cell = row * 3 + col
                    val mark = st.board[cell]
                    val inLine = cell in st.winLine
                    val canTap = room.myTurn && mark.isEmpty() && !vm.busy
                    Cell(
                        mark = mark,
                        highlighted = inLine,
                        enabled = canTap,
                        description = "Square ${cell + 1}, ${if (mark.isEmpty()) "empty" else mark}",
                        modifier = Modifier.weight(1f).fillMaxSize(),
                        onClick = { vm.placeMark(cell) }
                    )
                }
            }
        }
    }

    if (st.phase == "round_over" && room.status == "active") {
        Button(onClick = { vm.nextRound() }, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) { Text("Next round") }
    }
    if (room.status != "active" && room.status != "invited") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = {
                    // Rematch starts a new game and links it to this one, so your partner's phone follows too. Marks swap.
                    val myMark = st.marks[me] ?: "X"
                    vm.invite(oppId, room.game, room.bestOf, if (myMark == "X") "O" else "X", rematchOf = room.id)
                },
                enabled = !vm.busy,
                modifier = Modifier.weight(1f)
            ) { Text("Rematch") }
            OutlinedButton(onClick = { vm.close() }, modifier = Modifier.weight(1f)) { Text("Close") }
        }
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun ScoreBox(name: String, mark: String, score: Int, highlight: Boolean) {
    val border = if (highlight) ApyaarPink else Color.Transparent
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(12.dp))
            .then(Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
    ) {
        Text("$name ($mark)", style = MaterialTheme.typography.labelLarge, color = if (highlight) ApyaarPink else MaterialTheme.colorScheme.onSurface)
        Text("$score", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = border.takeIf { it != Color.Transparent } ?: MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun Cell(
    mark: String,
    highlighted: Boolean,
    enabled: Boolean,
    description: String,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val bg by animateColorAsState(
        when {
            highlighted -> ApyaarAmber.copy(alpha = 0.35f)
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        },
        label = "cellBg"
    )
    val pop by animateFloatAsState(
        if (mark.isEmpty()) 0.6f else if (highlighted) 1.15f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "cellPop"
    )
    Box(
        modifier = modifier
            .background(bg, RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        if (mark.isNotEmpty()) {
            Text(
                mark,
                fontSize = 56.sp,
                fontWeight = FontWeight.Black,
                color = if (mark == "X") ApyaarPink else ApyaarTeal,
                modifier = Modifier.scale(pop)
            )
        }
    }
}
