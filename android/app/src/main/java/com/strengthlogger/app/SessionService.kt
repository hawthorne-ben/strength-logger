package com.strengthlogger.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.strengthlogger.app.data.ActiveWorkout
import com.strengthlogger.app.data.Phase
import com.strengthlogger.app.data.isYoga
import com.strengthlogger.app.data.current
import com.strengthlogger.app.data.phase
import com.strengthlogger.app.data.summary
import com.strengthlogger.app.watch.WatchProtocol
import com.strengthlogger.app.watch.WatchStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Keeps the process alive during a workout, and stops itself when it ends. */
class SessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Active workout", NotificationManager.IMPORTANCE_LOW)
        )
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, ID, notification(null), type)
        val app = application as App
        scope.launch {
            app.repository.active.collectLatest { workout ->
                if (workout == null) {
                    stopSelf()
                    return@collectLatest
                }
                manager.notify(ID, notification(workout))
                val resting = workout.phase(System.currentTimeMillis() / 1000) as? Phase.Resting ?: return@collectLatest
                val target = resting.targetAt * 1000
                if (target <= System.currentTimeMillis()) return@collectLatest
                val restOver = AlarmManager.OnAlarmListener {
                    // The watch buzzes by itself, so only step in when it can't.
                    if (app.watchLink.status.value != WatchStatus.InSync) {
                        getSystemService(Vibrator::class.java)
                            .vibrate(VibrationEffect.createWaveform(longArrayOf(0, 300, 150, 300), -1))
                    }
                }
                // An alarm, because a delay stands still while the phone sleeps in a pocket.
                val alarms = getSystemService(AlarmManager::class.java)
                alarms.setExact(AlarmManager.RTC_WAKEUP, target, "rest", restOver, null)
                try { awaitCancellation() } finally { alarms.cancel(restOver) }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() = scope.cancel()

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(workout: ActiveWorkout?): Notification {
        val phase = workout?.phase(System.currentTimeMillis() / 1000)
        val set = workout?.sets?.current()?.let { "${it.exercise}: ${WatchProtocol.target(it)}" }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_caliper_mono)
            .setContentTitle(
                when (phase) {
                    is Phase.WarmingUp -> "Warm-up"
                    is Phase.Lifting -> if (phase.set.isYoga) "Yoga" else "Lifting"
                    is Phase.Resting -> "Resting"
                    is Phase.CoolingDown -> "Cooldown"
                    else -> workout?.session?.name ?: "Workout"
                }
            )
            .setContentText(if (phase is Phase.CoolingDown) summary(workout!!.sets) else if (set == null) "In progress" else if (phase is Phase.Lifting) set else "Next: $set")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setWhen(
                1000 * when (phase) {
                    is Phase.Lifting -> phase.since
                    is Phase.Resting -> phase.targetAt
                    is Phase.CoolingDown -> phase.since
                    else -> workout?.session?.startedAt ?: 0
                }
            )
            .setShowWhen(workout != null)
            .setUsesChronometer(workout != null)
            .setChronometerCountDown(phase is Phase.Resting)  // carries on below zero
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
                )
            )
            .build()
    }

    companion object {
        private const val CHANNEL = "workout"
        private const val ID = 1

        /** Only call while the app is on screen. */
        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, SessionService::class.java))
    }
}
