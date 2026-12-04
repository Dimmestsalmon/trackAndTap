package com.trackandtap.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trackandtap.network.DiscoveredGame
import com.trackandtap.network.GameSession
import com.trackandtap.network.SessionRole
import com.trackandtap.network.SessionView

private val Ink = Color(0xFF10131C)
private val Panel = Color(0xFF1B2030)
private val Cream = Color(0xFFF4F0E5)
private val Mint = Color(0xFFB8E6CD)
private val Muted = Color(0xFFA7AEC2)
private val SeatColors = listOf(Color(0xFFB8E6CD), Color(0xFFBFCDF7), Color(0xFFF4CF9D), Color(0xFFE6BBD7))

@Composable
fun TrackAndTapApp() {
    val session = remember { GameSession() }
    DisposableEffect(session) { onDispose { session.close() } }
    val state by session.view.collectAsState()
    val games by session.discoveredGames.collectAsState()
    var joining by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("Player") }
    var confirmReset by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    val leave: () -> Unit = { session.leave(); joining = false }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Mint, onPrimary = Ink,
            background = Ink, onBackground = Cream,
            surface = Panel, onSurface = Cream,
            secondary = Muted, onSecondary = Ink,
            error = Color(0xFFFFB4AB),
        ),
    ) {
        Surface(Modifier.fillMaxSize(), color = Ink) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("TRACK & TAP", fontWeight = FontWeight.Black, letterSpacing = 2.sp, fontSize = 19.sp)
                        Text("Every life. In sync.", color = Muted, fontSize = 12.sp)
                    }
                    if (state.role != SessionRole.NONE || joining) {
                        TextButton(onClick = { confirmLeave = true }) { Text("Leave") }
                    }
                }
                Spacer(Modifier.height(20.dp))
                if (state.error != null) {
                    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp)) {
                        Row(Modifier.fillMaxWidth().padding(start = 14.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(state.error.orEmpty(), Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer)
                            TextButton(onClick = session::clearError) { Text("Dismiss", color = MaterialTheme.colorScheme.onErrorContainer) }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                when {
                    state.game.started && state.role == SessionRole.HOST -> HostGame(state, session, { confirmReset = true }, Modifier.weight(1f))
                    state.game.started && state.role == SessionRole.GUEST && state.connected -> GuestGame(state, session, Modifier.weight(1f))
                    state.role == SessionRole.HOST -> HostLobby(state, session, Modifier.weight(1f))
                    state.role == SessionRole.GUEST && state.connected -> GuestLobby(state, Modifier.weight(1f))
                    joining -> JoinScreen(name, { name = it }, games, state, session, Modifier.weight(1f))
                    else -> MainMenu(name, { name = it }, { session.host(name.trim().ifBlank { "Host" }) }, { joining = true; session.browse() }, Modifier.weight(1f))
                }
            }
        }
        if (confirmReset) {
            AlertDialog(onDismissRequest = { confirmReset = false }, title = { Text("Reset all life totals?") },
                text = { Text("All four players return to 40 life and the table returns to the lobby. Everyone stays connected.") },
                confirmButton = { TextButton(onClick = { session.resetGame(); confirmReset = false }) { Text("Reset to 40") } },
                dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } })
        }
        if (confirmLeave) {
            AlertDialog(onDismissRequest = { confirmLeave = false }, title = { Text("Leave this session?") },
                text = { Text(if (state.role == SessionRole.HOST) "Leaving as host disconnects all players." else "You can join another game from the main menu.") },
                confirmButton = { TextButton(onClick = { leave(); confirmLeave = false }) { Text("Leave") } },
                dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Stay") } })
        }
    }
}

@Composable
private fun MainMenu(name: String, onName: (String) -> Unit, host: () -> Unit, join: () -> Unit, modifier: Modifier) {
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
        Text("The table is ready.", fontSize = 38.sp, lineHeight = 44.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Text("A shared life counter for four players. Host the table or control your own seat from your phone.", color = Muted, lineHeight = 24.sp)
        Spacer(Modifier.height(32.dp))
        NameField(name, onName)
        Spacer(Modifier.height(20.dp))
        Button(onClick = host, modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp), shape = RoundedCornerShape(16.dp)) {
            Text("Create game", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = join, modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp), shape = RoundedCornerShape(16.dp)) {
            Text("Join game", fontSize = 18.sp)
        }
        Spacer(Modifier.height(28.dp))
        ConnectionHint()
    }
}

@Composable
private fun JoinScreen(name: String, onName: (String) -> Unit, games: List<DiscoveredGame>, state: SessionView, session: GameSession, modifier: Modifier) {
    var address by rememberSaveable { mutableStateOf("") }
    var inputError by remember { mutableStateOf<String?>(null) }
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ScreenTitle("Find your table", "Choose a nearby game or enter the host’s address.")
        NameField(name, onName)
        Text("NEARBY GAMES", color = Muted, fontSize = 12.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold)
        if (games.isEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp)) {
                    Text("Looking for games…", fontWeight = FontWeight.SemiBold)
                    Text("Keep the host’s game lobby open.", color = Muted, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
        games.forEach { game ->
            OutlinedButton(onClick = { session.join(game, name.trim().ifBlank { "Player" }) }, enabled = !state.busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp), shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
                    Text(game.name, fontWeight = FontWeight.Bold, color = Cream)
                    Text("${game.host}:${game.port}", color = Muted, fontSize = 12.sp)
                }
                Text("Join")
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        OutlinedTextField(value = address, onValueChange = { address = it; inputError = null }, label = { Text("Host IP address") },
            placeholder = { Text("192.168.1.23:47652") }, supportingText = { Text(inputError ?: "Find this on the host’s lobby screen.") },
            isError = inputError != null, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(onClick = {
            val raw = address.trim()
            val parts = raw.split(':')
            val port = if (parts.size == 2) parts[1].toIntOrNull() else 47652
            if (parts.size > 2 || parts.firstOrNull().isNullOrBlank() || port == null || port !in 1..65535) {
                inputError = "Enter an IP address, optionally followed by :port."
            } else session.join(parts[0], port, name.trim().ifBlank { "Player" })
        }, enabled = !state.busy && address.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(if (state.busy) "Connecting…" else "Connect to host")
        }
        StatusText(state)
        ConnectionHint()
    }
}

@Composable
private fun HostLobby(state: SessionView, session: GameSession, modifier: Modifier) {
    val peers = state.game.peers
    val canStart = peers.isNotEmpty()
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        ScreenTitle("Your table", "Invite up to four players. iOS and Android can play together.")
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("HOST ADDRESS", color = Mint, letterSpacing = 1.4.sp, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(state.address.ifBlank { "Starting…" }, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                Text("Use this address if your game doesn’t appear nearby.", color = Muted, fontSize = 13.sp)
            }
        }
        Text("PLAYERS · ${peers.size}/4", color = Muted, fontSize = 12.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold)
        if (peers.isEmpty()) Text("Waiting for players to join…", color = Muted)
        peers.forEach { peer ->
            var expanded by remember(peer.id) { mutableStateOf(false) }
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(14.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(peer.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    Box {
                        TextButton(onClick = { expanded = true }) { Text("Player ${peer.playerIndex + 1} ▾") }
                        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            (0..3).forEach { index ->
                                DropdownMenuItem(text = { Text("Player ${index + 1}") },
                                    enabled = peers.none { it.id != peer.id && it.playerIndex == index },
                                    onClick = { session.assign(peer.id, index); expanded = false })
                            }
                        }
                    }
                }
            }
        }
        Button(onClick = session::startGame, enabled = canStart, modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp), shape = RoundedCornerShape(16.dp)) {
            Text("Start game", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
        Text("40 starting life · 4 seats · Host controls every total", color = Muted, fontSize = 13.sp)
        StatusText(state)
        ConnectionHint()
    }
}

@Composable
private fun GuestLobby(state: SessionView, modifier: Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("You’re at the table.", fontSize = 30.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Text(state.assignedPlayerIndex?.let { "Player ${it + 1}" } ?: "Waiting for a seat…", color = Mint, fontSize = 24.sp)
        Spacer(Modifier.height(12.dp))
        Text("The host will start the game when everyone is ready.", color = Muted, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        StatusText(state)
    }
}

@Composable
private fun HostGame(state: SessionView, session: GameSession, reset: () -> Unit, modifier: Modifier) {
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("THE TABLE", color = Muted, fontSize = 12.sp, letterSpacing = 1.5.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = reset) { Text("Reset life") }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val columns = if (maxWidth > 600.dp && maxHeight < 460.dp) 4 else 2
            val rows = 4 / columns
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                (0 until rows).forEach { row ->
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        (0 until columns).forEach { column ->
                            val index = row * columns + column
                            LifeCard(index, state.game.totals.getOrElse(index) { 40 }, state.game.peers.firstOrNull { it.playerIndex == index }?.name,
                                true, { session.changeLife(index, it) }, Modifier.weight(1f).fillMaxHeight())
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("${state.game.peers.size} players connected · All life totals synchronized", color = Muted, fontSize = 12.sp)
    }
}

@Composable
private fun GuestGame(state: SessionView, session: GameSession, modifier: Modifier) {
    val index = state.assignedPlayerIndex
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("YOUR HEALTH", color = Muted, fontSize = 12.sp, letterSpacing = 1.5.sp)
        if (index != null && index in state.game.totals.indices) {
            LifeCard(index, state.game.totals[index], null, state.connected, { session.changeLife(index, it) }, Modifier.weight(1f).fillMaxWidth())
        } else {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Text("Waiting for player assignment…", color = Muted) }
        }
        StatusText(state)
    }
}

@Composable
private fun LifeCard(index: Int, total: Int, playerName: String?, enabled: Boolean, change: (Int) -> Unit, modifier: Modifier) {
    val accent = SeatColors[index % SeatColors.size]
    Card(modifier, shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = accent)) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(12.dp)) {
            val compact = maxHeight < 230.dp || maxWidth < 220.dp
            val cardWidth = maxWidth.value
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("PLAYER ${index + 1}", color = Ink.copy(alpha = .7f), fontSize = 11.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold)
                if (playerName != null && !compact) Text(playerName, color = Ink.copy(alpha = .7f), fontSize = 12.sp, maxLines = 1)
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(total.toString(), color = Ink, fontSize = (cardWidth * 1.4f / total.toString().length.coerceAtLeast(2)).coerceIn(24f, if (compact) 56f else 88f).sp, fontWeight = FontWeight.Black, maxLines = 1)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(-1, 1).forEach { delta ->
                        Button(onClick = { change(delta) }, enabled = enabled,
                            modifier = Modifier.weight(1f).heightIn(min = 54.dp).semantics { contentDescription = "${if (delta < 0) "Decrease" else "Increase"} Player ${index + 1} life" },
                            shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = Ink, contentColor = accent)) {
                            Text(if (delta < 0) "−" else "+", fontSize = 30.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NameField(name: String, change: (String) -> Unit) {
    OutlinedTextField(value = name, onValueChange = { change(it.take(40)) }, label = { Text("Your name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun ScreenTitle(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Text(subtitle, color = Muted, lineHeight = 22.sp)
    }
}

@Composable
private fun StatusText(state: SessionView) {
    Text(state.status, color = if (state.connected || state.role == SessionRole.HOST) Mint else Muted, fontSize = 13.sp)
}

@Composable
private fun ConnectionHint() {
    Text("Connect every device to the same Wi-Fi network. Allow local network access when prompted. Keep the host app open while playing.", color = Muted, fontSize = 12.sp, lineHeight = 18.sp)
}
