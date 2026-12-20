package com.apyaar.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun WatchScreen(
    nudgeVm: NudgeViewModel,
    onCast: () -> Unit,
    onWatchTogether: (FriendUi) -> Unit
) {
    // Make sure we know who your partner is.
    LaunchedEffect(Unit) { nudgeVm.refresh() }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            "Watch",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Groups, contentDescription = null, tint = ApyaarViolet)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Watch with your partner",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                }
                Text(
                    "You each play your own copy of the same downloaded video, and APYAAR keeps " +
                        "you both at the same moment. Pause, play and seek together, wherever you are.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    "1. Both of you download the same video file.\n" +
                        "2. Open the room below.\n" +
                        "3. Both choose that same file. Then press play.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (nudgeVm.friends.isEmpty()) {
                    Text(
                        "Pair with your partner first. Open the Nudge tab, make a code and send it to them.",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                } else {
                    nudgeVm.friends.forEach { partner ->
                        Button(onClick = { onWatchTogether(partner) }) {
                            Text("Watch with ${partner.name}")
                        }
                    }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Cast, contentDescription = null, tint = ApyaarBlue)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Cast to your TV",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    "Play a video from this phone on your TV. Keep both on the same Wi-Fi. " +
                        "Casting keeps going when you leave the app. You can also tap the cast icon " +
                        "at the top of any screen.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Button(onClick = onCast) { Text("Choose a TV") }
            }
        }
    }
}
