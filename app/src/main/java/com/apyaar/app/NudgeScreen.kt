package com.apyaar.app

import android.content.Intent
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

private class Confirm(val title: String, val text: String, val action: () -> Unit)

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
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("What should your friends call you?", style = MaterialTheme.typography.titleMedium)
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
                    ) { Text(if (vm.busy) "Please wait..." else "Get started") }
                }
            }
            vm.status?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Hi, ${vm.myName}", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { vm.refresh() }) { Text("Refresh") }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Pair with a friend", style = MaterialTheme.typography.titleMedium)
                    Button(onClick = { vm.makeCode() }, enabled = !vm.busy) { Text("Make my pairing code") }
                    val code = vm.pairCode
                    if (code != null) {
                        Text(
                            code,
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text("Your friend types this code on their phone. It works for 24 hours, once.")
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
                    Text("Got a code from a friend?")
                    OutlinedTextField(
                        value = pairInput,
                        onValueChange = { pairInput = it.take(8) },
                        label = { Text("Friend's code") },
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
                    Text("Send a nudge", style = MaterialTheme.typography.titleMedium)
                    if (vm.friends.isEmpty()) {
                        Text("Pair with a friend first. Then they will show up here.")
                    } else {
                        Text("To:")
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
                        if (selected != null) {
                            Row {
                                TextButton(onClick = {
                                    confirm = Confirm(
                                        "Remove ${selected.name}?",
                                        "You can pair again later with a new code."
                                    ) { vm.unfriend(selected.id) }
                                }) { Text("Unfriend") }
                                TextButton(onClick = {
                                    confirm = Confirm(
                                        "Block ${selected.name}?",
                                        "They will not be able to nudge you or pair with you."
                                    ) { vm.block(selected.id) }
                                }) { Text("Block") }
                            }
                        }
                        Text("Message:")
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
                        Text("Vibration:")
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
            }

            vm.status?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Recent nudges", style = MaterialTheme.typography.titleMedium)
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
                        Text("Blocked", style = MaterialTheme.typography.titleMedium)
                        vm.blocked.forEach { b ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(b.name, modifier = Modifier.padding(top = 12.dp))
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
