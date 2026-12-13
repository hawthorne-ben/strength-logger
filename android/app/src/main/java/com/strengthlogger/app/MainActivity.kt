package com.strengthlogger.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.strengthlogger.app.ui.StrengthApp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val askForNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as App
        setContent { StrengthApp(app.repository, app.watchLink, app.writer) }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                app.repository.active.map { it != null }.distinctUntilChanged().collect { active ->
                    if (!active) return@collect
                    if (Build.VERSION.SDK_INT >= 33) {
                        askForNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    SessionService.start(this@MainActivity)
                }
            }
        }
    }
}
