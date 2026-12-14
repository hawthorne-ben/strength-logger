package com.strengthlogger.app.watch

import android.content.SharedPreferences
import androidx.core.content.edit
import com.strengthlogger.app.data.WorkoutRepository
import io.rebble.pebblekit2.client.PebbleSender
import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.PebbleDictionaryItem
import io.rebble.pebblekit2.common.model.TransmissionResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class WatchStatus { Unknown, InSync, AppNotOpen, NotConnected, NoPebbleApp, Failed }

/**
 * Keeps the watch showing the current state of the workout. Sends are made one
 * at a time, and the state is read inside the lock, so the watch can never be
 * sent something older than what it already has.
 */
class WatchLink(
    private val sender: PebbleSender,
    private val repository: WorkoutRepository,
    private val prefs: SharedPreferences,
    private val scope: CoroutineScope,
) {
    private val lock = Mutex()
    private var lastSent: PebbleDictionary? = null

    private val _status = MutableStateFlow(WatchStatus.Unknown)
    val status = _status.asStateFlow()

    /** Pushes on every change. If a push fails, the watch asks again when it is back. */
    fun start() {
        scope.launch { repository.active.collect { push(force = false) } }
    }

    fun openWatchApp() {
        scope.launch { record(sender.startAppOnTheWatch(WatchProtocol.APP_UUID)) }
    }

    /** Called once the set is safely stored. */
    fun acknowledge(setId: String) = answer(WatchProtocol.ack(setId))

    fun acknowledgeUpdate(setId: String, startedAt: Long?, numbers: WatchProtocol.Numbers?) =
        answer(WatchProtocol.ackUpdate(setId, startedAt, numbers))

    private fun answer(ack: PebbleDictionary) {
        scope.launch {
            lock.withLock { sender.sendDataToPebble(WatchProtocol.APP_UUID, ack) }
            push(force = false)
        }
    }

    fun resend() {
        scope.launch { push(force = true) }
    }

    private suspend fun push(force: Boolean) = lock.withLock {
        val state = repository.activeNow().let { workout ->
            WatchProtocol.state(workout, repository.pastSets(workout?.sets.orEmpty().mapTo(HashSet()) { it.exercise }))
        }
        if (!force && state == lastSent) return@withLock
        val message = state + (WatchProtocol.STATE_SEQ to PebbleDictionaryItem.Int32(nextSeq()))
        val ok = record(sender.sendDataToPebble(WatchProtocol.APP_UUID, message))
        lastSent = if (ok) state else null
    }

    private fun record(results: Map<*, TransmissionResult>?): Boolean {
        val values = results?.values
        _status.value = when {
            values == null -> WatchStatus.NoPebbleApp
            TransmissionResult.Success in values -> WatchStatus.InSync
            TransmissionResult.FailedDifferentAppOpen in values -> WatchStatus.AppNotOpen
            values.all { it == TransmissionResult.FailedWatchNotConnected } -> WatchStatus.NotConnected
            else -> WatchStatus.Failed
        }
        return _status.value == WatchStatus.InSync
    }

    /** Based on the clock so it keeps rising even if the app is reinstalled. */
    private fun nextSeq(): Int {
        val seq = maxOf(prefs.getInt(KEY_SEQ, 0) + 1, (System.currentTimeMillis() / 1000).toInt())
        prefs.edit { putInt(KEY_SEQ, seq) }
        return seq
    }

    private companion object {
        const val KEY_SEQ = "state_seq"
    }
}
