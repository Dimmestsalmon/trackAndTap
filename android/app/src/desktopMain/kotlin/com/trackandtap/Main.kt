package com.trackandtap

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.trackandtap.ui.TrackAndTapApp

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "Track & Tap",
        state = rememberWindowState(width = 940.dp, height = 800.dp),
    ) { TrackAndTapApp() }
}
