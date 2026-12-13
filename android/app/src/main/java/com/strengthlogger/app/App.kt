package com.strengthlogger.app

import android.app.Application
import androidx.room.Room
import com.strengthlogger.app.data.AppDatabase
import com.strengthlogger.app.data.WorkoutRepository
import com.strengthlogger.app.watch.WatchLink
import io.rebble.pebblekit2.client.DefaultPebbleSender
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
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

    override fun onCreate() {
        super.onCreate()
        val db = Room.databaseBuilder(this, AppDatabase::class.java, "strength.db")
            .addMigrations(AppDatabase.MIGRATION_1_2)
            .build()
        repository = WorkoutRepository(db)
        watchLink = WatchLink(
            DefaultPebbleSender(this), repository, getSharedPreferences("watch", MODE_PRIVATE), scope,
        )
        watchLink.start()
    }
}
