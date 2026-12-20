package com.apyaar.app

import android.content.Intent
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

internal class Confirm(val title: String, val text: String, val action: () -> Unit)

/** The full Nudge tab: your profile, adding friends, sending nudges and history. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NudgeScreen(vm: NudgeViewModel = viewModel()) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var nameInput by remember { mutableStateOf("") }
    var pairInput by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<Confirm?>(null) }

    LaunchedEffect(Unit) { vm.refresh() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "Nudge",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )

        if (!vm.registered) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
            ) {
                Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Filled.Favorite, contentDescription = null, tint = ApyaarPink)
                    Text(
                        "Create your profile",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Choose the name your partner will see. There is no email or password. " +
                            "Your profile is kept safely on this phone."
                    )
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it.take(30) },
                        label = { Text("Your name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { vm.register(nameInput) },
                        enabled = !vm.busy && nameInput.isNotBlank()
                    ) { Text(if (vm.busy) "Please wait..." else "Create profile") }
                }
            }
            vm.status?.let { Text(it, color = MaterialTheme.colorScheme.tertiary) }
        } else {
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Avatar(vm.myName, 48.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(vm.myName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "Your APYAAR profile - change it in the Profile tab",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = { vm.refresh() }) { Text("Refresh") }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Add your partner", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "1. Make a code and send it to your partner.\n2. Your partner types it on their phone.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Button(onClick = { vm.makeCode() }, enabled = !vm.busy) { Text("Make my pairing code") }
                    val code = vm.pairCode
                    if (code != null) {
                        Text(
                            code,
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            "It works for 24 hours, once.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { clipboard.setText(AnnotatedString(code)) }) { Text("Copy") }
                            OutlinedButton(onClick = {
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, "Pair with me on APYAAR! My code is $code")
                                }
                                context.startActivity(Intent.createChooser(send, "Share your code"))
                            }) { Text("Share") }
                        }
                    }
                    HorizontalDivider()
                    Text("Got a code from your partner?", style = MaterialTheme.typography.bodyMedium)
                    OutlinedTextField(
                        value = pairInput,
                        onValueChange = { pairInput = it.take(8) },
                        label = { Text("Partner's code") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { vm.pair(pairInput); pairInput = "" },
                        enabled = !vm.busy && pairInput.isNotBlank()
                    ) { Text("Pair") }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Send a nudge", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    NudgeComposer(vm) { confirm = it }
                }
            }

            vm.status?.let { Text(it, color = MaterialTheme.colorScheme.tertiary) }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Recent nudges", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (vm.history.isEmpty()) {
                        Text("Nothing yet.")
                    } else {
                        vm.history.take(10).forEach { h ->
                            val whenText = DateUtils.getRelativeTimeSpanString(
                                h.createdAtSec * 1000L,
                                System.currentTimeMillis(),
                                DateUtils.MINUTE_IN_MILLIS
                            ).toString()
                            val who = if (h.sent) "To ${h.otherName}" else "From ${h.otherName}"
                            Text("$who: ${h.message}  ($whenText)")
                        }
                    }
                }
            }

            if (vm.blocked.isNotEmpty()) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Blocked", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        vm.blocked.forEach { b ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(b.name)
                                TextButton(onClick = { vm.unblock(b.id) }) { Text("Unblock") }
                            }
                        }
                    }
                }
            }
        }
    }

    val pending = confirm
    if (pending != null) {
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(pending.title) },
            text = { Text(pending.text) },
            confirmButton = {
                TextButton(onClick = { pending.action(); confirm = null }) { Text("Yes") }
            },
            dismissButton = {
                TextButton(onClick = { confirm = null }) { Text("Cancel") }
            }
        )
    }
}

/**
 * Pick a friend, a message and a vibration, then send. Used in the Nudge tab and in the
 * quick-nudge sheet that opens from the heart icon at the top of every screen.
 * If [onConfirm] is null, the Unfriend and Block buttons are hidden.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NudgeComposer(vm: NudgeViewModel, onConfirm: ((Confirm) -> Unit)?) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (vm.friends.isEmpty()) {
            Text("You have no partner here yet. Pair with your partner using a code, then they will show up here.")
            return@Column
        }
        Text("To:", style = MaterialTheme.typography.labelLarge)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            vm.friends.forEach { f ->
                FilterChip(
                    selected = vm.selectedFriendId == f.id,
                    onClick = { vm.selectedFriendId = f.id },
                    label = { Text(f.name) }
                )
            }
        }
        val selected = vm.friends.firstOrNull { it.id == vm.selectedFriendId }
        if (selected != null && onConfirm != null) {
            Row {
                TextButton(onClick = {
                    onConfirm(
                        Confirm(
                            "Remove ${selected.name}?",
                            "You can pair again later with a new code."
                        ) { vm.unfriend(selected.id) }
                    )
                }) { Text("Unpair") }
                TextButton(onClick = {
                    onConfirm(
                        Confirm(
                            "Block ${selected.name}?",
                            "They will not be able to nudge you or pair with you."
                        ) { vm.block(selected.id) }
                    )
                }) { Text("Block") }
            }
        }
        Text("Message:", style = MaterialTheme.typography.labelLarge)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PRESET_MESSAGES.forEach { m ->
                FilterChip(
                    selected = vm.message == m,
                    onClick = { vm.message = m },
                    label = { Text(m) }
                )
            }
        }
        OutlinedTextField(
            value = vm.message,
            onValueChange = { vm.message = it.take(100) },
            label = { Text("Or write your own") },
            modifier = Modifier.fillMaxWidth()
        )
        Text("Vibration:", style = MaterialTheme.typography.labelLarge)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            VIBRATION_PRESETS.forEachIndexed { i, p ->
                FilterChip(
                    selected = vm.vibrationIndex == i,
                    onClick = { vm.vibrationIndex = i },
                    label = { Text(p.label) }
                )
            }
        }
        Button(
            onClick = { vm.send() },
            enabled = !vm.busy && vm.selectedFriendId != null && vm.message.isNotBlank()
        ) { Text(if (vm.busy) "Please wait..." else "Send nudge") }
    }
}

/** The small sheet that opens from the heart icon, so you can nudge while watching or playing. */
@Composable
fun QuickNudgeSheet(vm: NudgeViewModel, onOpenNudgeTab: () -> Unit) {
    LaunchedEffect(Unit) { vm.refresh() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "Send a nudge",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.tertiary
        )
        if (!vm.registered) {
            Text("Create your profile first. There is no email or password.")
            Button(onClick = onOpenNudgeTab) { Text("Set up Nudge") }
        } else if (vm.friends.isEmpty()) {
            Text("You have no partner here yet. Pair with your partner using a code.")
            Button(onClick = onOpenNudgeTab) { Text("Add your partner") }
        } else {
            NudgeComposer(vm, null)
            vm.status?.let { Text(it, color = MaterialTheme.colorScheme.tertiary) }
        }
    }
}
