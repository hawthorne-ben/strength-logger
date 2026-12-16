package com.strengthlogger.app.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.strengthlogger.app.App
import com.strengthlogger.app.data.Activity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.DateTimeException
import java.util.concurrent.TimeUnit

private const val DAY = 86_400L

data class ActivitiesState(
    /** Newest first. */
    val all: List<Activity> = emptyList(),
    val busy: Boolean = false,
    /** Why the last time you asked for it didn't work. */
    val problem: String? = null,
)

/**
 * The rides, hikes and whatever else is on Strava, of the last 90 days.
 *
 * Strava lets apps keep its data for seven days, only for the one it is about, and wants deletions
 * followed within two. So this is a copy to throw away: all of it is read again every time, it is in
 * a file that no backup includes, and it goes when it gets too old or Strava is disconnected.
 */
class Activities(private val strava: Strava, private val file: File, private val now: () -> Long = { System.currentTimeMillis() / 1000 }) {
    private val lock = Mutex()
    private val _state = MutableStateFlow(ActivitiesState())
    val state: StateFlow<ActivitiesState> = _state
    private var readAt: Long? = null
    private var loaded = false

    suspend fun load() = lock.withLock { loadFile() }

    /** Reads them again, unless that was just done. [asked] if the user wants it now, who then also hears about trouble. */
    suspend fun refresh(asked: Boolean = false): Unit = lock.withLock {
        loadFile()
        if (!strava.connected) return clearFile()
        if (!asked && readAt?.let { now() - it in 0..900 } == true) return
        _state.update { it.copy(busy = true, problem = null) }
        try {
            val at = now()
            val all = strava.activities(at - 90 * DAY).sortedByDescending { it.startedAt }
            withContext(Dispatchers.IO) { write(at, all) }
            readAt = at
            _state.update { it.copy(all = all) }
        } catch (e: SignInNeeded) {
            clearFile()
            throw e
        } catch (e: IOException) {
            if (asked) _state.update { it.copy(problem = if (e is ApiError) "Strava said no: ${e.message}" else "Couldn't reach Strava.") }
            dropIfOld()
        } catch (_: JSONException) {
            senseless(asked)
        } catch (_: DateTimeException) {
            senseless(asked)
        } finally {
            _state.update { it.copy(busy = false) }
        }
    }

    private suspend fun senseless(asked: Boolean) {
        if (asked) _state.update { it.copy(problem = "Strava's answer made no sense.") }
        dropIfOld()
    }

    suspend fun clear() = lock.withLock { clearFile() }

    private suspend fun clearFile() {
        withContext(Dispatchers.IO) { file.delete() }
        readAt = null
        _state.value = ActivitiesState()
    }

    private suspend fun dropIfOld() { if (readAt?.let { now() - it >= 7 * DAY } == true) clearFile() }

    private suspend fun loadFile() {
        if (loaded) return
        loaded = true
        val saved = withContext(Dispatchers.IO) { runCatching { JSONObject(file.readText()) }.getOrNull() } ?: return
        try {
            val all = saved.getJSONArray("all").objects().map(::read)
            readAt = saved.getLong("at")
            _state.update { it.copy(all = all) }
            dropIfOld()
        } catch (_: JSONException) {
            clearFile()  // from another version, and easily read again
        }
    }

    private fun write(at: Long, all: List<Activity>) {
        val rows = all.map {
            JSONObject().put("id", it.id).put("sport", it.sport).put("name", it.name).put("at", it.startedAt).put("sec", it.movingSec)
                .put("m", it.meters).put("up", it.climbMeters).putOpt("kj", it.kilojoules).putOpt("from", it.externalId)
                .putOpt("w", it.watts).put("in", it.indoor).put("commute", it.commute)
        }
        val new = File("${file.path}.new")
        new.writeText(JSONObject().put("at", at).put("all", JSONArray(rows)).toString())
        if (!new.renameTo(file)) throw IOException("couldn't save")
    }

    private fun read(row: JSONObject) = Activity(
        row.getLong("id"), row.getString("sport"), row.getString("name"), row.getLong("at"), row.getInt("sec"), row.getDouble("m"), row.getDouble("up"),
        row.optDouble("kj").takeIf { !it.isNaN() }, row.optString("from").ifEmpty { null },
        row.optInt("w").takeIf { it > 0 }, row.optBoolean("in"), row.optBoolean("commute"),
    )
}

/** Once a day, so that what was deleted on Strava goes here too, also if you don't open the app. */
class ActivitiesWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as App).sync.refreshActivities()
        return Result.success()
    }

    companion object {
        fun schedule(context: Context, on: Boolean) {
            val work = WorkManager.getInstance(context)
            if (on) work.enqueueUniquePeriodicWork("activities", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<ActivitiesWorker>(1, TimeUnit.DAYS).build())
            else work.cancelUniqueWork("activities")
        }
    }
}
