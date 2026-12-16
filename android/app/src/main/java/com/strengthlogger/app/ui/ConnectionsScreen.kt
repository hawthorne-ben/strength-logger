package com.strengthlogger.app.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.strengthlogger.app.sync.ConnectionsState
import androidx.health.connect.client.PermissionController
import com.strengthlogger.app.sync.GoogleAuth
import com.strengthlogger.app.sync.HealthSleep
import com.strengthlogger.app.sync.Sync
import kotlinx.coroutines.launch

@Composable
fun ConnectionsScreen(state: ConnectionsState, sync: Sync, health: HealthSleep?, templatesText: () -> String, nav: Navigator) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var connect by remember { mutableStateOf({}) }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        if (it.resultCode == Activity.RESULT_OK) connect() else sync.consentFailed(GoogleAuth.failure(context, it.data))
    }
    connect = { scope.launch { sync.connectDrive()?.let { consent.launch(IntentSenderRequest.Builder(it.intentSender).build()) } } }

    Page("Connections", nav::back) { item {

        val strava = state.strava
        Service(
            "Strava",
            when {
                !strava.configured -> "This build has no Strava keys. The README explains how to add them."
                strava.connected -> "Connected. Finished workouts are sent a couple of minutes later, for followers only and kept out of their feeds. Your other activities of the last 90 days are on Week, and Today goes by them."
                else -> "Shows your rides, hikes and runs on Week, and sends finished workouts with every set. They count towards your streak, but only followers can see them and they stay out of feeds."
            },
            strava.problem,
        ) {
            if (strava.connected) {
                BoxButton("Disconnect") { sync.disconnectStrava() }
            } else if (strava.configured) {
                BoxButton("Connect", solid = true) {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(sync.stravaUrl())))
                    } catch (_: ActivityNotFoundException) {
                        // No browser and no Strava app, so there is nowhere to sign in.
                    }
                }
            }
        }

        val drive = state.drive
        Service(
            "Google Drive",
            when {
                drive.found != null ->
                    "There is already a backup from ${whenText(drive.found)}. Restoring adds its workouts and templates to this phone and removes nothing."
                drive.on -> "Your workouts are copied to a Strength Logger folder after every change. " +
                    (drive.lastBackup?.let { "Last backup: ${whenText(it)}." } ?: "Nothing is backed up yet.")
                else -> "Keeps a copy of all your workouts in your own Drive. The app can only see files it made itself."
            },
            drive.problem,
        ) {
            when {
                drive.busy -> Note("Working…", style = type.bodyLarge)
                drive.found != null -> {
                    BoxButton("Restore", solid = true) { sync.restore() }
                    BoxButton("Start a new one") { sync.startNewBackup() }
                }
                drive.on && drive.problem == null -> {
                    BoxButton("Back up now") { sync.backUpNow() }
                    BoxButton("Disconnect") { sync.disconnectDrive() }
                }
                drive.on -> {
                    BoxButton("Reconnect", solid = true) { connect() }
                    BoxButton("Disconnect") { sync.disconnectDrive() }
                }
                else -> BoxButton("Connect", solid = true) { connect() }
            }
        }

        if (health != null) Sleep(health)

        Service("Templates", "Your templates as plain text, to keep somewhere or to build into the app. The README has the details.", null) {
            BoxButton("Share") {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "templates.txt").putExtra(Intent.EXTRA_TEXT, templatesText())
                context.startActivity(Intent.createChooser(send, null))
            }
        }
    } }
}

/** Asks Health Connect for nothing but sleep. Only there on phones that have it. */
@Composable
private fun Sleep(health: HealthSleep) {
    val scope = rememberCoroutineScope()
    val state by health.state.collectAsStateWithLifecycle()
    val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { scope.launch { health.answered(it) } }
    if (!state.available) return
    Service(
        "Sleep",
        if (state.connected) "Read from Health Connect whenever you open the app."
        else "Shows how you slept on Week and in your workouts, and Today goes easier after a bad night. It is read from Health Connect, where the Pebble app can put it.",
        state.problem,
    ) {
        if (state.connected) BoxButton("Disconnect") { scope.launch { health.disconnect() } }
        else BoxButton("Connect", solid = true) { ask.launch(HealthSleep.PERMISSIONS) }
    }
}

@Composable
private fun Service(name: String, about: String, problem: String?, buttons: @Composable RowScope.() -> Unit) {
    Column(Modifier.padding(horizontal = MARGIN)) {
        Rule()
        Text(name, Modifier.padding(top = 18.dp), style = type.headlineSmall)
        Note(about, Modifier.padding(top = 6.dp), type.bodyLarge)
        problem?.let { Text(it, Modifier.padding(top = 12.dp), style = type.bodyLarge) }
        Row(Modifier.padding(top = 16.dp, bottom = 28.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), content = buttons)
    }
}

private fun whenText(epochSec: Long) =
    dayText(epochSec).replace("Today", "today").replace("Yesterday", "yesterday") + " at " + timeText(epochSec)
