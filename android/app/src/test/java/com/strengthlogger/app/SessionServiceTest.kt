package com.strengthlogger.app

import android.app.AlarmManager
import android.content.Context
import android.os.Looper
import android.os.Vibrator
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.strengthlogger.app.data.SessionSet
import com.strengthlogger.app.data.newExercise
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = App::class)
class SessionServiceTest {
    private val app = ApplicationProvider.getApplicationContext<Context>() as App
    private val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))

    private fun eventually(what: String, test: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (test()) return
            Thread.sleep(25)
        }
        throw AssertionError(what)
    }

    @Test fun anAlarmEndsTheRest() = runBlocking {
        app.repository.start(null)
        app.repository.edit { newExercise("Bench Press", List(2) { SessionSet(groupId = "", exercise = "", reps = 8, weightLb = 135.0) }) }
        val service = Robolectric.buildService(SessionService::class.java).create()
        val now = System.currentTimeMillis() / 1000
        val (first, second) = app.repository.activeNow()!!.sets
        app.repository.complete(first.id, now, now - 30)
        eventually("no alarm for the rest") { alarms.scheduledAlarms.size == 1 }
        val alarm = alarms.scheduledAlarms.single()
        assertEquals(AlarmManager.RTC_WAKEUP, alarm.type)
        assertTrue(alarm.triggerAtMs > now * 1000)
        alarm.onAlarmListener!!.onAlarm()
        assertTrue("without a watch, the phone buzzes", shadowOf(app.getSystemService(Vibrator::class.java)).isVibrating)
        app.repository.startSet(second.id)
        eventually("the next set leaves no alarm") { alarms.scheduledAlarms.isEmpty() }
        service.destroy()
        Unit
    }
}
