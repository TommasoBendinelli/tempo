package org.tbend.tempo

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import java.time.LocalDate
import java.time.ZoneId
import kotlin.concurrent.thread

/** One local-midnight alarm, rearmed after clock changes, reboot and package replacement.
 * Opening Tempo also catches up if Android delayed the alarm or the phone was off.
 */
class ReminderRollover : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        thread(name = "Tempo rollover") {
            try {
                checkDay(context.applicationContext)
                Triggers.sync(context.applicationContext, anew = intent.action == Intent.ACTION_BOOT_COMPLETED ||
                    intent.action == Intent.ACTION_MY_PACKAGE_REPLACED)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "TempoRollover"

        @Synchronized
        fun checkDay(context: Context) {
            val prefs = TempoPrefs(context)
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val alarm = context.getSystemService(AlarmManager::class.java)
            val wake = PendingIntent.getBroadcast(context, 0, Intent(context, ReminderRollover::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            if (!prefs.carryReminders) {
                alarm.cancel(wake)
                return
            }
            val midnight = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            runCatching { alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, midnight, wake) }
                .onFailure { Log.w(TAG, "Could not schedule midnight check", it) }
            val store = CalendarStore(context)
            if (!store.canRead() || !store.canWrite()) return
            runCatching {
                val since = prefs.carryFrom.coerceAtMost(today)
                if (since >= today) return
                val calendars = store.calendars()
                val hidden = HiddenEvents(prefs.hideRules())
                val candidates = store.items(
                    since.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
                    today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
                    prefs.shownCalendars(calendars), calendars)
                var failed = false
                for (item in candidates.distinctBy(Item::key)) {
                    if (!ReminderDates.due(item, since, today, zone) || hidden.matches(item)) continue
                    if (!prefs.carryReminders) return
                    runCatching { store.reschedule(item, ReminderDates.move(item, today, zone)) }
                        .onFailure { failed = true; Log.w(TAG, "Could not carry a reminder", it) }
                }
                // Recheck yesterday on opening for late syncs and newly reopened reminders.
                if (!failed && prefs.carryReminders) prefs.carryFrom = today.minusDays(1)
            }.onFailure { Log.w(TAG, "Could not check unfinished reminders", it) }
        }
    }
}
