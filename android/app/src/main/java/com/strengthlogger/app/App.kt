package com.strengthlogger.app

import android.app.Application
import com.strengthlogger.app.data.AppDatabase
import com.strengthlogger.app.data.WorkoutRepository
import com.strengthlogger.app.sync.Drive
import com.strengthlogger.app.sync.GoogleAuth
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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class Writer(scope: CoroutineScope) {
    private val jobs = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init {
        scope.launch { for (job in jobs) job() }
    }

    operator fun invoke(job: suspend () -> Unit) { jobs.trySend(job) }
}

class App : Application() {
    /** Outlives any screen, so leaving one cannot cancel a write. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Runs the user's changes one at a time, in the order they were made. */
    val writer = Writer(scope)

    lateinit var repository: WorkoutRepository private set
    lateinit var watchLink: WatchLink private set
    lateinit var sync: Sync private set

    override fun onCreate() {
        super.onCreate()
        val strava = Strava(getSharedPreferences("strava", MODE_PRIVATE), BuildConfig.STRAVA_CLIENT_ID, BuildConfig.STRAVA_CLIENT_SECRET)
        val auth = GoogleAuth(this)
        repository = WorkoutRepository(AppDatabase.builder(this, "strength.db").build(), toStrava = { strava.connected })
        sync = Sync(this, repository, strava, Drive(auth), auth, getSharedPreferences("drive", MODE_PRIVATE), scope) { SyncWorker.schedule(this, it) }
        // Whenever the history or a template changes, and once at the start in case that was missed.
        scope.launch {
            combine(repository.stats, repository.templates, repository.customExercises) { _, _, _ -> }.collectLatest {
                delay(2000)
                sync.enqueue()
            }
        }
        watchLink = WatchLink(
            DefaultPebbleSender(this), repository, getSharedPreferences("watch", MODE_PRIVATE), scope,
        )
        watchLink.start()
    }
}
