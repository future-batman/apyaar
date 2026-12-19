package com.apyaar.app

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import com.apyaar.castcore.dlna.CastStatus
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController

enum class Destination(
    val route: String,
    val label: String,
    val icon: ImageVector
) {
    HOME("home", "Home", Icons.Filled.Home),
    WATCH("watch", "Watch", Icons.Filled.PlayCircle),
    NUDGE("nudge", "Nudge", Icons.Filled.Favorite),
    GAMES("games", "Games", Icons.Filled.SportsEsports),
    PROFILE("profile", "Profile", Icons.Filled.Person)
}

@Composable
fun ApyaarApp() {
    val navController = rememberNavController()
    // One casting hub for the whole app (it lives in ApyaarApplication), so a TV stays
    // connected when you change tabs, rotate the phone or leave the app.
    val context = LocalContext.current
    val castHub = (context.applicationContext as ApyaarApplication).castHub
    // When casting starts, start the background service that keeps it alive.
    LaunchedEffect(castHub) {
        var wasBusy = false
        snapshotFlow { castHub.active?.status }.collect { status ->
            val busy = status == CastStatus.LOADING || status == CastStatus.PLAYING || status == CastStatus.PAUSED
            if (busy && !wasBusy) CastService.start(context)
            wasBusy = busy
        }
    }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    Scaffold(
        bottomBar = {
            NavigationBar {
                Destination.entries.forEach { dest ->
                    NavigationBarItem(
                        selected = currentRoute == dest.route,
                        onClick = {
                            navController.navigate(dest.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(dest.icon, contentDescription = dest.label) },
                        label = { Text(dest.label) }
                    )
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = Destination.HOME.route,
            modifier = Modifier.padding(padding)
        ) {
            composable(Destination.HOME.route) { HomeScreen() }
            composable(Destination.WATCH.route) { CastScreen(castHub) }
            composable(Destination.NUDGE.route) { NudgeScreen() }
            composable(Destination.GAMES.route) {
                PlaceholderScreen("Games Arcade", "Multiplayer games are coming soon")
            }
            composable(Destination.PROFILE.route) {
                PlaceholderScreen("Profile", "Settings and friends are coming soon")
            }
        }
    }
}
