package com.strengthlogger.app.sync

import android.app.PendingIntent
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.core.content.edit
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.strengthlogger.app.App
import com.strengthlogger.app.data.Cardio
import com.strengthlogger.app.data.StravaUpload
import com.strengthlogger.app.data.TemplateWithSets
import com.strengthlogger.app.data.WorkoutRepository
import com.strengthlogger.app.data.label
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

data class StravaState(
    /** False if the app was built without a client id and secret. */
    val configured: Boolean = false,
    val connected: Boolean = false,
    val problem: String? = null,
)

data class DriveState(
    val on: Boolean = false,
    val busy: Boolean = false,
    /** Epoch seconds. */
    val lastBackup: Long? = null,
    /** When an earlier backup was made, while the user decides what to do with it. */
    val found: Long? = null,
    val problem: String? = null,
    /** Since when backups have failed in a way that may pass by itself, or 0 if it won't. */
    val failingSince: Long? = null,
) {
    /** Whether it takes you to get it going again. Being offline for a while doesn't. */
    fun isStuck(now: Long = System.currentTimeMillis() / 1000) = on && failingSince != null && now - failingSince >= 86_400
}

data class ConnectionsState(
    val strava: StravaState = StravaState(),
    val drive: DriveState = DriveState(),
    /** By workout id. */
    val uploads: Map<String, StravaUpload> = emptyMap(),
)

/** Sends finished workouts to Strava, reads what else is there, and keeps a copy of the database in Google Drive. */
class Sync(
    private val context: Context,
    private val repository: WorkoutRepository,
    private val strava: Strava,
    private val drive: Drive,
    private val auth: DriveAuth,
    private val prefs: SharedPreferences,
    private val scope: CoroutineScope,
    private val pollMs: Long = 1500,
    /** Templates a backup may replace. */
    private val replaceable: (TemplateWithSets) -> Boolean = { false },
    /** Arranges for [run] to be called after so many seconds. */
    private val schedule: (Long) -> Unit,
) {
    private val running = Mutex()

    /** Whether [run] has been called since the app started. */
    @Volatile var hasRun = false
        private set

    private val stravaState = MutableStateFlow(StravaState(strava.configured, strava.connected))
    private val driveState = MutableStateFlow(
        DriveState(
            on = prefs.getBoolean(ON, false), lastBackup = prefs.getLong(LAST, 0).takeIf { it > 0 },
            problem = prefs.getString(PROBLEM, null), failingSince = if (PROBLEM in prefs) prefs.getLong(FAILING, 0) else null,
        ),
    )
    private var found: Drive.Found? = null

    private val activities = Activities(strava, File(context.noBackupFilesDir, "strava-activities.json"))
    val activitiesState = activities.state

    init { scope.launch { activities.load() } }

    val state = combine(stravaState, driveState, repository.uploads) { s, d, u -> ConnectionsState(s, d, u.associateBy { it.sessionId }) }
        .stateIn(scope, SharingStarted.Eagerly, ConnectionsState(stravaState.value, driveState.value))

    /**
     * Runs once there is a network, and again later if that fails. The wait lets sets
     * that are still on the watch arrive first. Scheduling cancels a sync that is under
     * way, so this lets it finish.
     */
    suspend fun enqueue(delaySec: Long = 120) {
        if (!strava.connected && !driveState.value.on) return
        running.withLock { schedule(delaySec) }
    }

    /** Returns false if it is worth trying again later. Strava goes first, so the backup knows what was sent. */
    suspend fun run(): Boolean = running.withLock {
        hasRun = true
        val sent = sendWorkouts()
        val saved = if (driveState.value.on) backUp() else true
        sent && saved
    }

    // ---- Strava ----

    fun stravaUrl() = strava.authorizeUrl()

    fun finishStrava(redirect: Uri) = scope.launch {
        val problem = attempt { strava.finishConnecting(redirect) }
        stravaState.value = StravaState(strava.configured, strava.connected, problem)
        enqueue(0)
        refreshActivities()
    }

    fun disconnectStrava() = scope.launch {
        strava.disconnect()
        activities.clear()
        repository.clearWaitingUploads()
        stravaState.value = StravaState(strava.configured, strava.connected)
    }

    /** Reads your activities from Strava, at most every 15 minutes unless you [asked] for it. */
    suspend fun refreshActivities(asked: Boolean = false) = try {
        activities.refresh(asked)
    } catch (e: SignInNeeded) {
        stravaState.value = StravaState(strava.configured, strava.connected, e.message)
    }

    fun refreshNow() = scope.launch { refreshActivities(asked = true) }

    /** For workouts from before Strava was connected, or that failed. */
    fun send(sessionId: String) = scope.launch {
        repository.queueUpload(sessionId)
        enqueue(0)
    }

    private suspend fun sendWorkouts(): Boolean {
        if (!strava.connected) return true
        for (waiting in repository.waitingUploads()) {
            try {
                send(waiting)
                stravaState.update { it.copy(problem = null) }
            } catch (e: SignInNeeded) {
                stravaState.value = StravaState(strava.configured, strava.connected, e.message)
                return true
            } catch (e: ApiError) {
                if (e.temporary) return false
                // The same request would fail again. It can be retried by hand, unless the workout has been deleted meanwhile.
                repository.upload(waiting.sessionId)?.let {
                    repository.saveUpload(it.copy(finished = true, error = "Strava said no: ${e.message}"))
                }
            } catch (e: IOException) {
                return false
            }
        }
        return sendCardio()
    }

    private suspend fun sendCardio(): Boolean {
        for (waiting in repository.waitingCardio()) {
            var one = waiting
            suspend fun step(next: suspend () -> Cardio) = withContext(NonCancellable) { one = next().also { repository.saveCardio(it) } }
            try {
                if (one.activityId == null) {
                    val start = DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(Instant.ofEpochSecond(one.startedAt).atZone(ZoneId.systemDefault()).toLocalDateTime()) + "Z"
                    step { one.copy(activityId = strava.create(one.kind.name, one.label, one.effort.name, start, one.minutes * 60L, one.indoor)) }
                }
                val problem = mute(one.activityId!!)
                step { one.copy(toStrava = false, error = problem?.let { "It's on Strava, but couldn't be kept out of feeds: $it" }) }
            } catch (e: SignInNeeded) {
                stravaState.value = StravaState(strava.configured, strava.connected, e.message)
                return true
            } catch (e: ApiError) {
                if (e.temporary) return false
                step { one.copy(toStrava = false, error = "Strava said no: ${e.message}") }
            } catch (e: IOException) {
                return false
            }
        }
        return true
    }

    private suspend fun send(waiting: StravaUpload) {
        val past = repository.past(waiting.sessionId) ?: return
        val workout = StravaWorkout(past)
        var upload = waiting
        // Each step is saved before the next, so being interrupted can't send a workout twice.
        suspend fun step(next: suspend () -> StravaUpload) = withContext(NonCancellable) {
            upload = next().also { repository.saveUpload(it) }
        }
        if (upload.activityId == null && upload.uploadId == null && workout.json != null) {
            try {
                step { upload.copy(uploadId = strava.upload(past.session.id, workout.name, workout.description, workout.json)) }
            } catch (e: ApiError) {
                if (e.temporary) throw e  // otherwise it goes without its sets, below
            }
        }
        val uploadId = upload.uploadId
        if (upload.activityId == null && uploadId != null) {
            var status = strava.uploadStatus(uploadId)
            var tries = 0
            while (status.activityId == null && status.error == null && tries++ < 20) {
                delay(pollMs)
                status = strava.uploadStatus(uploadId)
            }
            if (status.error?.contains("duplicate") == true) {
                // Perhaps recorded by another app, so leave that one alone.
                step { upload.copy(uploadId = null, finished = true, error = "Strava already has an activity at that time.") }
                return
            }
            if (status.activityId == null && status.error == null) throw IOException("Strava is still working on it.")
            status.activityId?.let { id -> step { upload.copy(activityId = id) } }
        }
        if (upload.activityId == null) {
            step { upload.copy(activityId = strava.create(workout.sport, workout.name, workout.fullDescription, workout.startLocal, workout.elapsedSec)) }
        }
        val problem = mute(upload.activityId!!)
        step { upload.copy(finished = true, error = problem?.let { "It's on Strava, but couldn't be kept out of feeds: $it" }) }
    }

    /** Strava can take a moment to find an activity it has only just made. Returns why it can't be done. */
    private suspend fun mute(activityId: Long): String? {
        var tries = 0
        while (true) {
            try {
                strava.mute(activityId)
                return null
            } catch (e: ApiError) {
                if (e.temporary) throw e
                if (e.code != 404 || ++tries == 6) return e.message
            }
            delay(pollMs * tries)
        }
    }

    // ---- Google Drive ----

    /** Returns a screen of Google's to show first, if it needs one. Call again once the user has been through it. */
    suspend fun connectDrive(): PendingIntent? {
        driveState.update { it.copy(busy = true, problem = null) }
        var consent: PendingIntent? = null
        val problem = attempt {
            consent = auth.ask().consent
            if (consent == null) {
                found = drive.find()
                if (found == null) turnOn(null)
            }
        }
        driveState.update { it.copy(busy = false, found = found?.modifiedAt, problem = problem) }
        return consent
    }

    fun consentFailed(reason: String) = driveState.update { it.copy(busy = false, problem = reason) }

    /** Adds what is in the backup that was found to what is on the phone, then carries on with that file. */
    fun restore() = scope.launch {
        val backup = found ?: return@launch
        driveState.update { it.copy(busy = true, problem = null) }
        val problem = attempt {
            repository.restore(context, drive.download(backup.id), replaceable)
            turnOn(backup.id)
        }
        driveState.update { it.copy(busy = false, found = found?.modifiedAt, problem = problem) }
    }

    /** Leaves the backup that was found as it is, and starts a new file. */
    fun startNewBackup() { turnOn(null) }

    fun backUpNow() = scope.launch { if (!running.withLock { backUp() }) enqueue() }

    fun disconnectDrive() {
        found = null
        prefs.edit { clear() }
        driveState.value = DriveState()
    }

    private fun turnOn(fileId: String?) {
        found = null
        prefs.edit { putBoolean(ON, true).putString(FILE, fileId).remove(HASH) }
        driveState.update { it.copy(on = true, found = null) }
        backUpNow()
    }

    private suspend fun backUp(): Boolean {
        driveState.update { it.copy(busy = true) }  // what was wrong still is, until it works
        var retry = false
        val problem = attempt({ retry = it }) {
            val copy = File(context.cacheDir, "backup.db")
            val content = try { repository.copyTo(copy); copy.readBytes() } finally { copy.delete() }
            val hash = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
            if (hash != prefs.getString(HASH, null)) {
                val id = prefs.getString(FILE, null)
                val kept = if (id != null && drive.update(id, content)) id else drive.create(content)
                prefs.edit { putString(FILE, kept).putString(HASH, hash) }
            }
            val now = System.currentTimeMillis() / 1000
            prefs.edit { putLong(LAST, now) }
            driveState.update { it.copy(lastBackup = now) }
        }
        val since = if (problem == null) null else if (!retry) 0 else driveState.value.failingSince ?: (System.currentTimeMillis() / 1000)
        // Kept, as nothing may try again before the app is next started.
        prefs.edit { if (since == null) remove(PROBLEM).remove(FAILING) else putString(PROBLEM, problem).putLong(FAILING, since) }
        driveState.update { it.copy(busy = false, problem = problem, failingSince = since) }
        return !retry
    }

    /** Returns what went wrong, in words for the user. */
    private suspend fun attempt(retry: ((Boolean) -> Unit)? = null, block: suspend () -> Unit): String? = try {
        block()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: SignInNeeded) {
        e.message
    } catch (e: ApiError) {
        retry?.invoke(e.temporary)
        "That didn't work (${e.message})"
    } catch (e: IOException) {
        retry?.invoke(true)
        if (retry == null) "Couldn't connect. Try again in a moment." else "Couldn't connect. It will be tried again."
    } catch (e: Exception) {
        "That didn't work (${e.message})"
    }

    private companion object {
        const val ON = "on"
        const val FILE = "file"
        const val HASH = "hash"
        const val LAST = "last"
        const val PROBLEM = "problem"
        const val FAILING = "failing"
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = when {
        (applicationContext as App).sync.run() -> Result.success()
        runAttemptCount < 10 -> Result.retry()
        else -> Result.failure()
    }

    companion object {
        fun schedule(context: Context, delaySec: Long) {
            val work = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .setInitialDelay(delaySec, TimeUnit.SECONDS).build()
            WorkManager.getInstance(context).enqueueUniqueWork("sync", ExistingWorkPolicy.REPLACE, work)
        }
    }
}
