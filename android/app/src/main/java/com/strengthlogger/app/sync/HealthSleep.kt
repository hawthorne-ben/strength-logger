package com.strengthlogger.app.sync

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.strengthlogger.app.data.Slumber
import com.strengthlogger.app.data.WorkoutRepository
import com.strengthlogger.app.data.date
import com.strengthlogger.app.data.nights
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

data class HealthState(
    /** False on phones without Health Connect. */
    val available: Boolean = false,
    val connected: Boolean = false,
    val problem: String? = null,
)

/**
 * Reads how you slept from Health Connect, where the Pebble app can put it. Nothing is ever
 * written there. Only while the app is open, as more than that takes a permission of its own.
 */
class HealthSleep(private val context: Context, private val repository: WorkoutRepository, private val prefs: SharedPreferences) {
    private val lock = Mutex()
    private var readAt = 0L
    private val _state = MutableStateFlow(
        HealthState(HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE, prefs.getBoolean(ON, false)),
    )
    val state: StateFlow<HealthState> = _state

    /** The answer to [PERMISSIONS]. */
    suspend fun answered(granted: Set<String>) {
        val on = granted.containsAll(PERMISSIONS)
        prefs.edit { putBoolean(ON, on) }
        _state.update { it.copy(connected = on, problem = if (on) null else "Health Connect didn't allow it. If it no longer asks, allow sleep for Caliber in its own settings.") }
        readAt = 0
        refresh()
    }

    suspend fun disconnect() {
        prefs.edit { putBoolean(ON, false) }
        _state.update { it.copy(connected = false, problem = null) }
        attempt { HealthConnectClient.getOrCreate(context).permissionController.revokeAllPermissions(); null }
    }

    /** Goes back [DAYS] each time, as a night can still change or arrive late. At most once a minute. */
    suspend fun refresh(): Unit = lock.withLock {
        val now = Instant.now()
        if (!state.value.available || !state.value.connected || now.epochSecond - readAt in 0..60) return
        val problem = attempt {
            val client = HealthConnectClient.getOrCreate(context)
            if (!client.permissionController.getGrantedPermissions().containsAll(PERMISSIONS)) {
                prefs.edit { putBoolean(ON, false) }
                _state.update { it.copy(connected = false) }
                return@attempt "Caliber may no longer read your sleep. Connect it again to go on."
            }
            val all = ArrayList<Slumber>()
            var page: String? = null
            do {
                val reply = client.readRecords(ReadRecordsRequest(SleepSessionRecord::class, TimeRangeFilter.between(now - Duration.ofDays(DAYS), now), pageToken = page))
                reply.records.mapTo(all) { it.slumber() }
                page = reply.pageToken
            } while (!page.isNullOrEmpty())
            // Of the first day there may only be a nap left, which would replace the whole night.
            val first = (now - Duration.ofDays(DAYS)).atZone(ZoneId.systemDefault()).toLocalDate()
            repository.saveNights(nights(all, PEBBLE).filter { it.date > first })
            readAt = now.epochSecond
            null
        }
        _state.update { it.copy(problem = problem) }
    }

    private suspend fun attempt(block: suspend () -> String?): String? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {  // it is another app, and can fail in any way
        Log.w("Caliber", "Health Connect", e)
        "Couldn't read your sleep from Health Connect."
    }

    companion object {
        val PERMISSIONS = setOf(HealthPermission.getReadPermission(SleepSessionRecord::class))
        private val PEBBLE = setOf("coredevices.coreapp")
        private const val DAYS = 30L
        private const val ON = "on"
    }
}

private val AWAKE = setOf(SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED, SleepSessionRecord.STAGE_TYPE_OUT_OF_BED)

/** Without stages, all of it counts as asleep. */
internal fun SleepSessionRecord.slumber(): Slumber {
    fun of(some: List<SleepSessionRecord.Stage>) = some.map { it.startTime.epochSecond..it.endTime.epochSecond }
    return Slumber(
        startTime.epochSecond, endTime.epochSecond,
        if (stages.isEmpty()) listOf(startTime.epochSecond..endTime.epochSecond) else of(stages.filter { it.stage !in AWAKE }),
        if (stages.isEmpty()) null else of(stages.filter { it.stage == SleepSessionRecord.STAGE_TYPE_DEEP }),
        (endZoneOffset ?: startZoneOffset ?: ZoneId.systemDefault().rules.getOffset(endTime)).totalSeconds, metadata.dataOrigin.packageName,
    )
}
