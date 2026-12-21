package com.apyaar.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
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
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.navArgument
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

@OptIn(ExperimentalMaterial3Api::class)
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
    // One Nudge helper shared by the Nudge tab, the Profile tab and the heart icon at the top.
    val nudgeVm: NudgeViewModel = viewModel()
    val gameVm: GameViewModel = viewModel()
    var showCast by remember { mutableStateOf(false) }
    var showNudge by remember { mutableStateOf(false) }
    // True while the watch room is in full screen: the app's own bars are hidden then.
    var immersive by remember { mutableStateOf(false) }
    val snackbarHost = remember { SnackbarHostState() }
    val haptics = LocalHapticFeedback.current
    // The top heart reports problems (no partner, not delivered) in a small bar.
    val heartNotice = nudgeVm.heartNotice
    LaunchedEffect(heartNotice?.id) {
        if (heartNotice != null) {
            snackbarHost.currentSnackbarData?.dismiss()
            snackbarHost.showSnackbar(heartNotice.text)
        }
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    fun goTo(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    val casting = castHub.active != null

    // While the app is on screen, keep checking for games so a game your partner starts opens
    // on this phone too, and so the server knows you are online.
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                gameVm.refreshList()
                kotlinx.coroutines.delay(3000)
            }
        }
    }
    // A game started by itself: show the Games tab.
    LaunchedEffect(gameVm.requestGamesTab) {
        if (gameVm.requestGamesTab) {
            goTo(Destination.GAMES.route)
            gameVm.requestGamesTab = false
        }
    }
    // A tapped notification: show the Games tab and the game it is about.
    val link = AppLinks.gameLink
    LaunchedEffect(link?.stamp) {
        if (link != null) {
            goTo(Destination.GAMES.route)
            link.roomId?.let { gameVm.openById(it) }
            AppLinks.gameLink = null
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHost) },
        topBar = {
            if (!immersive) TopAppBar(
                title = {
                    Text("APYAAR", fontWeight = FontWeight.Bold)
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.primary
                ),
                actions = {
                    // The heart sends a heartbeat vibration to your partner at once. The full message
                    // composer is still in the Nudge tab (and the "Send a nudge" tile on Home).
                    IconButton(onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        nudgeVm.sendHeartbeat()
                    }) {
                        Icon(
                            Icons.Filled.Favorite,
                            contentDescription = "Send a heartbeat to your partner",
                            tint = if (nudgeVm.heartSending) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f)
                            else MaterialTheme.colorScheme.tertiary
                        )
                    }
                    IconButton(onClick = { showCast = true }) {
                        Icon(
                            if (casting) Icons.Filled.CastConnected else Icons.Filled.Cast,
                            contentDescription = "Cast to TV",
                            tint = if (casting) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            )
        },
        bottomBar = {
            if (!immersive) NavigationBar {
                Destination.entries.forEach { dest ->
                    NavigationBarItem(
                        selected = currentRoute == dest.route,
                        onClick = { goTo(dest.route) },
                        icon = { Icon(dest.icon, contentDescription = dest.label) },
                        label = { Text(dest.label) }
                    )
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
        NavHost(
            navController = navController,
            startDestination = Destination.HOME.route,
            modifier = Modifier.fillMaxSize()
        ) {
            composable(Destination.HOME.route) {
                HomeScreen(
                    onCast = { showCast = true },
                    onNudge = { showNudge = true },
                    onWatch = { goTo(Destination.WATCH.route) },
                    onGames = { goTo(Destination.GAMES.route) }
                )
            }
            composable(Destination.WATCH.route) {
                WatchScreen(
                    nudgeVm = nudgeVm,
                    onCast = { showCast = true },
                    onWatchTogether = { partner -> navController.navigate("watchtogether/${partner.id}") }
                )
            }
            composable(
                route = "watchtogether/{partnerId}",
                arguments = listOf(navArgument("partnerId") { type = NavType.StringType })
            ) { entry ->
                val partnerId = entry.arguments?.getString("partnerId").orEmpty()
                val partnerName = nudgeVm.friends.firstOrNull { it.id == partnerId }?.name ?: "your partner"
                WatchTogetherScreen(
                    partnerId = partnerId,
                    partnerName = partnerName,
                    onBack = { navController.popBackStack() },
                    onImmersiveChange = { immersive = it }
                )
            }
            composable(Destination.NUDGE.route) { NudgeScreen(nudgeVm) }
            composable(Destination.GAMES.route) { ArcadeScreen(nudgeVm, gameVm) }
            composable(Destination.PROFILE.route) {
                ProfileScreen(nudgeVm, onOpenNudgeTab = { goTo(Destination.NUDGE.route) })
            }
        }
        // A heart that beats when a heartbeat was really delivered. It does not catch touches.
        HeartBurst(nudgeVm.heartPulse)
        }
    }

    if (showCast) {
        ModalBottomSheet(
            onDismissRequest = { showCast = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Box(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
                CastScreen(castHub)
            }
        }
    }
    if (showNudge) {
        ModalBottomSheet(
            onDismissRequest = { showNudge = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            QuickNudgeSheet(
                vm = nudgeVm,
                onOpenNudgeTab = {
                    showNudge = false
                    goTo(Destination.NUDGE.route)
                }
            )
        }
    }
}
