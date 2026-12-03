package com.royna.sched

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.util.Log
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.Executors

data class WritableCalendar(val id: Long, val name: String, val account: String)

private data class WorkEvent(
    val date: LocalDate,
    val shift: Shift,
    val start: Long,
    val end: Long,
    val zone: String,
    val title: String,
    val reminder: Long?,
)

private data class CalendarEntry(
    val id: Long,
    val calendar: Long,
    val start: Long,
    val end: Long,
    val zone: String?,
    val title: String?,
)

object Integrations {
    private const val CHANNEL = "shift_arrivals"
    private const val TAG = "ShiftIntegrations"
    private const val LAST_ALARM = "next_alarm"
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private fun ledger(c: Context) = c.getSharedPreferences("shift_integrations", Context.MODE_PRIVATE)
    private fun granted(c: Context, permission: String) =
        c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun hasCalendarAccess(context: Context) =
        granted(context, Manifest.permission.READ_CALENDAR) && granted(context, Manifest.permission.WRITE_CALENDAR)

    fun canScheduleExact(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    fun canNotify(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return (Build.VERSION.SDK_INT < 33 || granted(context, Manifest.permission.POST_NOTIFICATIONS)) &&
            manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun calendars(context: Context): List<WritableCalendar> {
        if (!hasCalendarAccess(context)) return emptyList()
        val fields = arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME)
        return buildList {
            context.contentResolver.query(Calendars.CONTENT_URI, fields,
                "${Calendars.CALENDAR_ACCESS_LEVEL} >= ?", arrayOf(Calendars.CAL_ACCESS_CONTRIBUTOR.toString()),
                Calendars.CALENDAR_DISPLAY_NAME)?.use { rows ->
                while (rows.moveToNext()) add(WritableCalendar(rows.getLong(0), rows.getString(1).orEmpty(), rows.getString(2).orEmpty()))
            }
        }
    }

    /** Reload inside the serial worker so an older save can never overtake a newer one. */
    fun refresh(context: Context, onComplete: (String?) -> Unit = {}) {
        val c = context.applicationContext
        worker.execute {
            val errors = mutableListOf<String>()
            runCatching {
                val store = Store(c)
                val prefs = store.loadPrefs()
                val events = workEvents(store.loadRosters(), prefs)
                runCatching { scheduleNext(c, events) }.onFailure {
                    Log.w(TAG, "Unable to update shift alarm", it)
                    errors += "출근 알림을 예약하지 못했어요. 알람 권한을 확인해 주세요."
                }
                runCatching { syncCalendar(c, prefs.calendarId, events) }.onFailure {
                    Log.w(TAG, "Unable to sync shift events", it)
                    errors += "캘린더를 갱신하지 못했어요. 선택한 캘린더와 쓰기 권한을 확인해 주세요."
                }
            }.onFailure {
                Log.w(TAG, "Unable to load schedule", it)
                errors += "저장된 근무표를 불러오지 못했어요."
            }
            main.post { onComplete(errors.takeIf { it.isNotEmpty() }?.joinToString("\n")) }
        }
    }

    private fun workEvents(rosters: Map<YearMonth, Roster>, prefs: Prefs): List<WorkEvent> {
        if (prefs.myName.isBlank()) return emptyList()
        val zone = ZoneId.systemDefault()
        return buildList {
            for ((month, roster) in rosters) {
                val person = roster.people.singleOrNull { it.name == prefs.myName } ?: continue
                person.marks.take(month.lengthOfMonth()).forEachIndexed { index, mark ->
                    val shift = Shift.entries.firstOrNull { it.mark == mark } ?: return@forEachIndexed
                    val day = shift == Shift.DAY
                    val date = month.atDay(index + 1)
                    val slot = Slot(date, shift)
                    val start = slot.start(prefs).atZone(zone).toInstant().toEpochMilli()
                    val end = slot.end(prefs).atZone(zone).toInstant().toEpochMilli()
                    val lead = if (day) prefs.dayAlarmMinutes else prefs.nightAlarmMinutes
                    val label = if (day) "주간" else "야간"
                    add(WorkEvent(date, shift, start, end, zone.id, prefs.titleTemplate.replace("{근무}", label),
                        lead?.takeIf { it >= 0 }?.let { start - it * 60_000L }))
                }
            }
        }
    }

    private fun syncCalendar(c: Context, calendar: Long?, events: List<WorkEvent>) {
        val prefs = ledger(c)
        if (calendar == null && !prefs.getBoolean("has_exports", false)) return
        // Keep the prior export ledger intact when access is revoked so pending changes can be retried.
        if (!hasCalendarAccess(c)) throw SecurityException("Calendar permission revoked")
        if (calendar != null) check(calendars(c).any { it.id == calendar }) { "Calendar is unavailable" }
        val namespace = prefs.getString("namespace", null) ?: UUID.randomUUID().toString().also {
            check(prefs.edit().putString("namespace", it).commit())
        }
        val prefix = "shiftplan://$namespace/"
        val resolver = c.contentResolver
        val projection = arrayOf(Events._ID, Events.CALENDAR_ID, Events.CUSTOM_APP_URI,
            Events.DTSTART, Events.DTEND, Events.EVENT_TIMEZONE, Events.TITLE)
        val existing = mutableMapOf<String, MutableList<CalendarEntry>>()
        val rows = checkNotNull(resolver.query(Events.CONTENT_URI, projection,
            "${Events.CUSTOM_APP_PACKAGE} = ? AND ${Events.CUSTOM_APP_URI} LIKE ? AND ${Events.DELETED} = 0",
            arrayOf(c.packageName, "$prefix%"), null))
        rows.use {
            while (it.moveToNext()) {
                val marker = it.getString(2) ?: continue
                if (marker.startsWith(prefix)) existing.getOrPut(marker) { mutableListOf() }.add(
                    CalendarEntry(it.getLong(0), it.getLong(1), it.getLong(3), it.getLong(4), it.getString(5), it.getString(6)))
            }
        }
        // The key lives in the provider row. A process death after applyBatch cannot duplicate an insertion on retry.
        val wanted = if (calendar == null) emptyMap() else events.associateBy { "$prefix${it.date}" }
        if (wanted.isNotEmpty() && !prefs.getBoolean("has_exports", false)) check(prefs.edit().putBoolean("has_exports", true).commit())
        val operations = arrayListOf<ContentProviderOperation>()
        fun flush() {
            if (operations.isNotEmpty()) {
                resolver.applyBatch(CalendarContract.AUTHORITY, operations)
                operations.clear()
            }
        }
        for (key in existing.keys + wanted.keys) {
            val registered = existing[key].orEmpty()
            val wantedEvent = wanted[key]
            val keeper = registered.firstOrNull { wantedEvent != null && it.calendar == calendar }
            for (entry in registered) {
                if (entry != keeper) operations += ContentProviderOperation.newDelete(ContentUris.withAppendedId(Events.CONTENT_URI, entry.id)).build()
            }
            if (wantedEvent != null && calendar != null) {
                if (keeper == null || keeper.title != wantedEvent.title || keeper.start != wantedEvent.start ||
                    keeper.end != wantedEvent.end || keeper.zone != wantedEvent.zone) {
                    val values = ContentValues().apply {
                        put(Events.TITLE, wantedEvent.title)
                        put(Events.DTSTART, wantedEvent.start)
                        put(Events.DTEND, wantedEvent.end)
                        put(Events.EVENT_TIMEZONE, wantedEvent.zone)
                        put(Events.EVENT_END_TIMEZONE, wantedEvent.zone)
                    }
                    if (keeper == null) {
                        values.put(Events.CALENDAR_ID, calendar)
                        values.put(Events.CUSTOM_APP_PACKAGE, c.packageName)
                        values.put(Events.CUSTOM_APP_URI, key)
                        operations += ContentProviderOperation.newInsert(Events.CONTENT_URI).withValues(values).build()
                    } else {
                        operations += ContentProviderOperation.newUpdate(ContentUris.withAppendedId(Events.CONTENT_URI, keeper.id)).withValues(values).build()
                    }
                }
            }
            if (operations.size >= 80) flush()
        }
        flush()
        if (wanted.isEmpty()) prefs.edit().remove("has_exports").apply()
    }

    private fun alarmIntent(c: Context, trigger: Long): PendingIntent = PendingIntent.getBroadcast(c, 0,
        Intent(c, ShiftAlarmReceiver::class.java).setData(Uri.parse("shiftplan://alarm/$trigger")), PendingIntent.FLAG_IMMUTABLE)

    @SuppressLint("ScheduleExactAlarm")
    private fun scheduleNext(c: Context, events: List<WorkEvent>, consumed: Long? = null) {
        val clock = System.currentTimeMillis()
        val manager = c.getSystemService(AlarmManager::class.java)
        val prefs = ledger(c)
        val old = prefs.getLong(LAST_ALARM, -1L)
        val next = if (canScheduleExact(c) && canNotify(c)) {
            events.mapNotNull { it.reminder }.filter {
                it > clock || (it == old && it != consumed && clock - it in 0..60_000)
            }.filter { it != consumed }.minOrNull()
        } else null
        if (old > 0 && old != next) manager.cancel(alarmIntent(c, old))
        if (next == null) {
            prefs.edit().remove(LAST_ALARM).apply()
            return
        }
        // One outstanding alarm is enough even when years of rosters have been imported.
        // Re-register the same key after reboot or restored exact-alarm access.
        check(prefs.edit().putLong(LAST_ALARM, next).commit())
        manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, alarmIntent(c, next))
    }

    internal fun onAlarm(c: Context, trigger: Long, done: () -> Unit) {
        worker.execute {
            try {
                val store = Store(c)
                val events = workEvents(store.loadRosters(), store.loadPrefs())
                val now = System.currentTimeMillis()
                if (trigger == ledger(c).getLong(LAST_ALARM, -1L) && now >= trigger && canNotify(c)) {
                    for (event in events) {
                        if (event.reminder == trigger && now < event.start + 60_000) postNotification(c, event, now)
                    }
                }
                scheduleNext(c, events, consumed = trigger.takeIf { now >= trigger })
            } catch (error: Exception) {
                Log.w(TAG, "Unable to deliver shift reminder", error)
            } finally {
                done()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun postNotification(c: Context, event: WorkEvent, now: Long) {
        val manager = c.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "출근 알림", NotificationManager.IMPORTANCE_HIGH))
        val minutes = ((event.start - now + 59_999) / 60_000).coerceAtLeast(0)
        val lead = buildList {
            if (minutes >= 60) add("${minutes / 60}시간")
            if (minutes % 60 > 0) add("${minutes % 60}분")
        }.joinToString(" ")
        val label = if (event.shift == Shift.DAY) "주간" else "야간"
        val message = if (minutes == 0L) "지금 $label 출근" else "$lead 뒤 $label 출근"
        val builder = Notification.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(message).setCategory(Notification.CATEGORY_REMINDER).setAutoCancel(true)
        c.packageManager.getLaunchIntentForPackage(c.packageName)?.let { intent ->
            builder.setContentIntent(PendingIntent.getActivity(c, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        }
        manager.notify(event.date.toString(), 1, builder.build())
    }
}

class ShiftAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val trigger = intent.data?.lastPathSegment?.toLongOrNull() ?: return
        val result = goAsync()
        Integrations.onAlarm(context.applicationContext, trigger, result::finish)
    }
}

class ScheduleRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        Integrations.refresh(context.applicationContext) { result.finish() }
    }
}
