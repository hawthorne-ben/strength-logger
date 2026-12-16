package com.strengthlogger.app

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.strengthlogger.app.sync.Strava
import com.strengthlogger.app.ui.StrengthApp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        backFromStrava(intent)
    }

    private fun backFromStrava(intent: Intent) {
        val link = intent.data ?: return
        if ("$link".startsWith(Strava.REDIRECT)) (application as App).sync.finishStrava(link)
    }

    private val askForNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as App
        setContent { StrengthApp(app.repository, app.watchLink, app.writer, app.sync, app.health) }
        if (savedInstanceState == null) backFromStrava(intent)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                app.scope.launch { app.sync.refreshActivities() }
                app.scope.launch { app.health.refresh() }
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
