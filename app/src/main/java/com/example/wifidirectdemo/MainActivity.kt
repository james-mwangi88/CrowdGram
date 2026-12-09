package com.example.wifidirectdemo

import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private lateinit var wifiDirectManager: WifiDirectManager

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                wifiDirectManager.discoverPeers()
            } else {
                wifiDirectManager.onPermissionDenied()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        wifiDirectManager = WifiDirectManager(applicationContext)

        setContent {
            val state by wifiDirectManager.uiState.collectAsState()

            MaterialTheme {
                WifiDirectScreen(
                    state = state,
                    onDiscoverClick = {
                        val permission = WifiDirectManager.requiredRuntimePermission()
                        if (ContextCompat.checkSelfPermission(
                                this,
                                permission
                            ) == PackageManager.PERMISSION_GRANTED
                        ) {
                            wifiDirectManager.discoverPeers()
                        } else {
                            permissionLauncher.launch(permission)
                        }
                    },
                    onPeerClick = wifiDirectManager::connect
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::wifiDirectManager.isInitialized) {
            wifiDirectManager.registerReceiver()
        }
    }

    override fun onPause() {
        if (::wifiDirectManager.isInitialized) {
            wifiDirectManager.unregisterReceiver()
        }
        super.onPause()
    }
}
