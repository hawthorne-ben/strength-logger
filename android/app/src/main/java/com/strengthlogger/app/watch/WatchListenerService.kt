package com.strengthlogger.app.watch

import com.strengthlogger.app.App
import io.rebble.pebblekit2.client.BasePebbleListenerService
import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.ReceiveResult
import io.rebble.pebblekit2.common.model.WatchIdentifier
import java.util.UUID

/** The Pebble app binds this whenever the watchapp is open, waking us if needed. */
class WatchListenerService : BasePebbleListenerService() {
    private val app get() = application as App

    override suspend fun onMessageReceived(
        watchappUUID: UUID,
        data: PebbleDictionary,
        watch: WatchIdentifier,
    ): ReceiveResult {
        if (watchappUUID != WatchProtocol.APP_UUID) return ReceiveResult.Nack
        when (data.long(WatchProtocol.MSG_TYPE)?.toInt()) {
            WatchProtocol.SET_DONE -> {
                val setId = data.string(WatchProtocol.SET_ID) ?: return ReceiveResult.Nack
                val at = data.long(WatchProtocol.COMPLETED_TS) ?: return ReceiveResult.Nack
                val startedAt = data.long(WatchProtocol.STARTED_TS)?.takeIf { it > 0 }
                WatchProtocol.numbers(data)?.let { app.repository.setNumbers(setId, it.weightLb, it.reps) }
                app.repository.complete(
                    setId, at, startedAt, data.long(WatchProtocol.REPS_DONE)?.toInt(), data.long(WatchProtocol.REPS_LEFT)?.toInt(),
                )
                // Also sent for sets we no longer know, or the watch would retry forever.
                app.watchLink.acknowledge(setId)
            }
            WatchProtocol.SET_UPDATE -> {
                val setId = data.string(WatchProtocol.SET_ID) ?: return ReceiveResult.Nack
                val at = data.long(WatchProtocol.STARTED_TS)
                val numbers = WatchProtocol.numbers(data)
                // Zero takes back a start pressed by mistake.
                if (at != null) if (at > 0) app.repository.startSet(setId, at) else app.repository.cancelStart(setId)
                numbers?.let { app.repository.setNumbers(setId, it.weightLb, it.reps) }
                app.watchLink.acknowledgeUpdate(setId, at, numbers)
            }
            WatchProtocol.FINISH -> {
                val startedAt = data.long(WatchProtocol.WORKOUT_START) ?: return ReceiveResult.Nack
                val at = data.long(WatchProtocol.COMPLETED_TS) ?: return ReceiveResult.Nack
                app.repository.finishFromWatch(startedAt, at)
                app.watchLink.resend()  // the answer, whether it was finished or not
            }
            WatchProtocol.HELLO -> app.watchLink.resend()
            else -> return ReceiveResult.Nack
        }
        return ReceiveResult.Ack
    }

    override fun onAppOpened(watchappUUID: UUID, watch: WatchIdentifier) {
        if (watchappUUID == WatchProtocol.APP_UUID) app.watchLink.resend()
    }
}
