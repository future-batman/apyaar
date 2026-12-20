package com.apyaar.app

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat

@Composable
fun ProfileScreen(vm: NudgeViewModel, onOpenNudgeTab: () -> Unit) {
    val context = LocalContext.current
    var nameInput by remember(vm.myName) { mutableStateOf(vm.myName) }
    var confirmDelete by remember { mutableStateOf(false) }
    val notificationsOn = NotificationManagerCompat.from(context).areNotificationsEnabled()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "Profile",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Your account", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (vm.registered) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(vm.myName, 48.dp)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(vm.myName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                if (vm.friends.isEmpty()) "Not paired yet" else "Paired with " + vm.friends.joinToString { it.name },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it.take(30) },
                        label = { Text("Name your partner sees") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { vm.rename(nameInput) },
                        enabled = !vm.busy && nameInput.isNotBlank() && nameInput.trim() != vm.myName
                    ) { Text("Save name") }
                } else {
                    Text("You have not created a profile yet. It takes a few seconds and needs no email or password.")
                    Button(onClick = onOpenNudgeTab) { Text("Create my profile") }
                }
                vm.status?.let { Text(it, color = MaterialTheme.colorScheme.tertiary) }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Notifications and battery", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    if (notificationsOn) "Notifications are ON for APYAAR."
                    else "Notifications are OFF. You will not get nudges until you turn them on.",
                    color = if (notificationsOn) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error
                )
                OutlinedButton(onClick = {
                    try {
                        context.startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        )
                    } catch (e: Exception) {
                        // No settings screen available on this phone.
                    }
                }) { Text("Open notification settings") }
                Text(
                    "If nudges or casting stop when your phone is locked, set APYAAR's battery to " +
                        "Unrestricted in the app settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(onClick = {
                    try {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
                        )
                    } catch (e: Exception) {
                        // No settings screen available on this phone.
                    }
                }) { Text("Open app settings") }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Privacy", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "Your videos stay on your phone and are never uploaded. " +
                        "Blocked people are listed in the Nudge tab, where you can unblock them.",
                    style = MaterialTheme.typography.bodyMedium
                )
                if (vm.registered) {
                    Button(
                        onClick = { confirmDelete = true },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        )
                    ) { Text("Delete my account") }
                }
            }
        }

        Text(
            "APYAAR ${BuildConfig.VERSION_NAME}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete your account?") },
            text = {
                Text("This removes your profile, partner and nudge history from the server. It cannot be undone.")
            },
            confirmButton = {
                TextButton(onClick = { vm.deleteAccount(); confirmDelete = false }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            }
        )
    }
}
