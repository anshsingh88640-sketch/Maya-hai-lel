package com.example.engines

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.example.model.MayaPersona
import com.example.service.MayaAssistantService
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicLong

/**
 * ENGINE 9: Focus Lock, Alarms, Exact Voice Reminders & Calendar (`SchedulerFocusEngine`).
 */
class SchedulerFocusEngine(private val context: Context) {

    companion object {
        private val focusLockEndTimeMs = AtomicLong(0L)

        private val distractingPackages = setOf(
            "com.instagram.android",
            "com.google.android.youtube",
            "com.zhiliaoapp.musically",
            "com.snapchat.android",
            "com.facebook.katana",
            "com.reddit.frontpage",
            "com.twitter.android",
            "com.pubg.imobile",
            "com.dts.freefireth",
            "com.dts.freefiremax",
            "com.supercell.clashofclans",
            "com.kiloo.subwaysurf"
        )

        fun isFocusLockActive(): Boolean {
            val end = focusLockEndTimeMs.get()
            if (end <= 0L) return false
            if (System.currentTimeMillis() >= end) {
                focusLockEndTimeMs.set(0L)
                return false
            }
            return true
        }

        fun remainingFocusMinutes(): Int {
            val diff = focusLockEndTimeMs.get() - System.currentTimeMillis()
            return if (diff > 0) ((diff / 60_000L) + 1).toInt() else 0
        }

        fun isPackageBlockedDuringFocus(pkg: String): Boolean =
            distractingPackages.contains(pkg) || pkg.contains("game", ignoreCase = true)

        fun buildPersonaScoldMessage(persona: MayaPersona, appLabel: String): String {
            val left = remainingFocusMinutes()
            return when (persona) {
                MayaPersona.DOST ->
                    "Oye Ansh! $appLabel band kar abhi! Focus Lock chal raha hai ($left min baaki) — pehle padhai/kaam nipta, phir chill karenge bro! 🔥"
                MayaPersona.GF ->
                    "Babu! $appLabel chhodo na abhi — tumne khud Focus Lock lagaya tha ($left min baaki hain). Pehle kaam khatam karo jaan, phir main khud reels dikhaungi! 😤💖"
                MayaPersona.BIWI ->
                    "Ansh! Bilkul nahi — $appLabel abhi band karo! $left minute ka focus target hai, pehle woh complete karo warna dekh lena! ✨"
            }
        }
    }

    fun enableFocusLock(minutes: Int): String {
        val safeMins = minutes.coerceIn(1, 360)
        focusLockEndTimeMs.set(System.currentTimeMillis() + safeMins * 60_000L)
        return "Exam/Work Focus Lock ON for $safeMins minutes! If you open Instagram, YouTube, or games, I'll jump right in and keep you locked on your goal, Ansh!"
    }

    fun disableFocusLock(): String {
        focusLockEndTimeMs.set(0L)
        return "Focus Lock disabled. Great work, Ansh!"
    }

    fun setAlarm(hour24: Int, minute: Int, label: String = "Maya Alarm"): String {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour24.coerceIn(0, 23))
            putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            String.format("Alarm set for %02d:%02d (%s).", hour24.coerceIn(0, 23), minute.coerceIn(0, 59), label)
        }.getOrElse { "Could not set alarm: ${it.message}" }
    }

    fun setCountdownTimer(seconds: Int, label: String = "Maya Timer"): String {
        val safeSec = seconds.coerceAtLeast(1)
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, safeSec)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            "Countdown timer set for $safeSec seconds ($label)."
        }.getOrElse { "Could not set timer: ${it.message}" }
    }

    /**
     * Exact-Time Voice Wake-Up Reminder via AlarmManager.setExactAndAllowWhileIdle.
     */
    fun scheduleExactVoiceReminder(delaySeconds: Int, reminderText: String): String {
        val safeDelay = delaySeconds.coerceAtLeast(5)
        val triggerAt = System.currentTimeMillis() + safeDelay * 1000L
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        val reqCode = (System.currentTimeMillis() % 100_000).toInt()
        val intent = Intent(context, MayaReminderReceiver::class.java).apply {
            putExtra(MayaAssistantService.EXTRA_TEXT, reminderText)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                com.example.work.MayaBackgroundSyncWorker.scheduleReliableReminder(
                    context = context,
                    delaySeconds = safeDelay.toLong(),
                    message = reminderText
                )
            } else {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
            val humanDelay = if (safeDelay >= 60) "${safeDelay / 60} min" else "$safeDelay sec"
            "Exact voice reminder scheduled in $humanDelay: \"$reminderText\". I'll wake up and remind you out loud!"
        }.getOrElse { "Failed to schedule reminder: ${it.message}" }
    }

    fun createCalendarEvent(
        title: String,
        startMillis: Long,
        durationMinutes: Int = 60,
        description: String = ""
    ): String {
        val endMillis = startMillis + durationMinutes.coerceAtLeast(15) * 60_000L
        val hasCalPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_CALENDAR
        ) == PackageManager.PERMISSION_GRANTED

        if (hasCalPerm) {
            val inserted = runCatching {
                val calId = findPrimaryCalendarId() ?: 1L
                val values = ContentValues().apply {
                    put(CalendarContract.Events.DTSTART, startMillis)
                    put(CalendarContract.Events.DTEND, endMillis)
                    put(CalendarContract.Events.TITLE, title)
                    put(CalendarContract.Events.DESCRIPTION, description)
                    put(CalendarContract.Events.CALENDAR_ID, calId)
                    put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
                }
                context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            }.getOrNull()
            if (inserted != null) {
                return "Calendar event '$title' added directly to your calendar!"
            }
        }

        // Fallback to Calendar insert intent
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title)
            putExtra(CalendarContract.Events.DESCRIPTION, description)
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMillis)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            "Opened Calendar event draft for '$title'."
        }.getOrElse { "Could not create calendar event: ${it.message}" }
    }

    private fun findPrimaryCalendarId(): Long? {
        return runCatching {
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY),
                null,
                null,
                null
            )?.use { cursor ->
                var firstId: Long? = null
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    if (firstId == null) firstId = id
                    if (cursor.getInt(1) == 1) return id
                }
                firstId
            }
        }.getOrNull()
    }

    data class CalendarEventItem(
        val id: Long,
        val title: String,
        val startMillis: Long,
        val endMillis: Long
    )

    fun canScheduleExactAlarmsStatus(): Boolean {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else true
    }

    fun readUpcomingCalendarEvents(windowHours: Int = 24, limit: Int = 8): List<CalendarEventItem> {
        val hasReadPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CALENDAR
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasReadPerm) return emptyList()

        val now = System.currentTimeMillis()
        val end = now + windowHours.coerceIn(1, 168) * 3_600_000L
        return runCatching {
            val out = mutableListOf<CalendarEventItem>()
            context.contentResolver.query(
                CalendarContract.Events.CONTENT_URI,
                arrayOf(
                    CalendarContract.Events._ID,
                    CalendarContract.Events.TITLE,
                    CalendarContract.Events.DTSTART,
                    CalendarContract.Events.DTEND
                ),
                "${CalendarContract.Events.DTSTART} >= ? AND ${CalendarContract.Events.DTSTART} <= ?",
                arrayOf(now.toString(), end.toString()),
                "${CalendarContract.Events.DTSTART} ASC"
            )?.use { cursor ->
                while (cursor.moveToNext() && out.size < limit) {
                    val title = cursor.getString(1)?.trim().orEmpty().ifBlank { "Untitled event" }
                    val start = cursor.getLong(2)
                    val evEnd = cursor.getLong(3)
                    out.add(CalendarEventItem(cursor.getLong(0), title, start, evEnd))
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    fun buildMorningBriefing(routineTitles: List<String>, freeStorageGb: Double): String {
        val events = readUpcomingCalendarEvents(24, 5)
        val fmt = java.text.SimpleDateFormat("hh:mm a", java.util.Locale.getDefault())
        return buildString {
            append("Good morning! Here's your briefing:\n")
            if (events.isEmpty()) {
                val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
                append(if (hasPerm) "• Calendar: Clear for the next 24 hours.\n" else "• Calendar: Grant Calendar permission to read upcoming events.\n")
            } else {
                append("• Upcoming Events (${events.size}): ")
                append(events.joinToString(", ") { "${it.title} at ${fmt.format(java.util.Date(it.startMillis))}" })
                append("\n")
            }
            if (routineTitles.isNotEmpty()) {
                append("• Active Routines: ${routineTitles.take(5).joinToString(", ")}\n")
            } else {
                append("• Routines: No routines scheduled yet.\n")
            }
            append(String.format(java.util.Locale.US, "• Free Storage: %.1f GB available.", freeStorageGb))
            if (!canScheduleExactAlarmsStatus()) {
                append("\n• Note: Exact alarm permission is off; reminders may use approximate timing.")
            }
        }
    }
}
