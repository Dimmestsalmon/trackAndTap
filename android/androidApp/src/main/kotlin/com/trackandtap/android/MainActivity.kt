package com.trackandtap.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.trackandtap.network.initializeDiscovery
import com.trackandtap.ui.TrackAndTapApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initializeDiscovery(applicationContext)
        enableEdgeToEdge()
        setContent { TrackAndTapApp() }
    }
}
