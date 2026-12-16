package com.strengthlogger.app

import android.app.Application
import android.util.Log
import android.widget.Toast
import com.strengthlogger.app.data.AppDatabase
import com.strengthlogger.app.data.BuiltInTemplates
import com.strengthlogger.app.data.WorkoutRepository
import com.strengthlogger.app.sync.ActivitiesWorker
import com.strengthlogger.app.sync.Drive
import com.strengthlogger.app.sync.GoogleAuth
import com.strengthlogger.app.sync.HealthSleep
import com.strengthlogger.app.sync.Strava
import com.strengthlogger.app.sync.Sync
import com.strengthlogger.app.sync.SyncWorker
import com.strengthlogger.app.watch.WatchLink
import io.rebble.pebblekit2.client.DefaultPebbleSender
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Goes on with the next change if one fails, after telling [onError]. */
class Writer(scope: CoroutineScope, private val onError: suspend (Exception) -> Unit = { throw it }) {
    private val jobs = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (job in jobs) {
                try {
                    job()
                } catch (e: Exception) {
                    ensureActive()
                    onError(e)
                }
            }
        }
    }

    operator fun invoke(job: suspend () -> Unit) { jobs.trySend(job) }
}

class App : Application() {
    /** Outlives any screen, so leaving one cannot cancel a write. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Runs the user's changes one at a time, in the order they were made. */
    val writer = Writer(scope) { e ->
        Log.e("Caliber", "A change wasn't saved", e)
        withContext(Dispatchers.Main) { Toast.makeText(this@App, "That couldn't be saved. Try again.", Toast.LENGTH_LONG).show() }
    }

    lateinit var repository: WorkoutRepository private set
    lateinit var watchLink: WatchLink private set
    lateinit var sync: Sync private set
    lateinit var health: HealthSleep private set

    override fun onCreate() {
        super.onCreate()
        val strava = Strava(getSharedPreferences("strava", MODE_PRIVATE), BuildConfig.STRAVA_CLIENT_ID, BuildConfig.STRAVA_CLIENT_SECRET)
        val auth = GoogleAuth(this)
        repository = WorkoutRepository(AppDatabase.builder(this, "strength.db").build(), toStrava = { strava.connected })
        val builtIn = BuiltInTemplates(repository, getSharedPreferences("templates", MODE_PRIVATE))
        writer {
            try {
                if ("templates.txt" in assets.list("").orEmpty()) builtIn.load(assets.open("templates.txt").bufferedReader().use { it.readText() })
            } catch (e: IllegalArgumentException) {
                withContext(Dispatchers.Main) { Toast.makeText(this@App, "templates.txt, ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }
        sync = Sync(this, repository, strava, Drive(auth), auth, getSharedPreferences("drive", MODE_PRIVATE), scope, replaceable = builtIn::untouched) { SyncWorker.schedule(this, it) }
        // Whenever the history or a template changes, and once at the start in case that was missed.
        // If a sync is what started the app, that one will do: another would start it again, and so on.
        scope.launch {
            var starting = true
            combine(repository.stats, repository.templates, repository.customExercises, repository.goals, combine(repository.ownShares, repository.ownSides, repository.sports, repository.sleep) { _, _, _, _ -> }) { _, _, _, _, _ -> }.collectLatest {
                delay(2000)
                if (!starting || !sync.hasRun) sync.enqueue()
                starting = false
            }
        }
        scope.launch { sync.state.map { it.strava.connected }.distinctUntilChanged().collect { ActivitiesWorker.schedule(this@App, it) } }
        health = HealthSleep(this, repository, getSharedPreferences("health", MODE_PRIVATE))
        watchLink = WatchLink(
            DefaultPebbleSender(this), repository, getSharedPreferences("watch", MODE_PRIVATE), scope,
        )
        watchLink.start()
    }
}
