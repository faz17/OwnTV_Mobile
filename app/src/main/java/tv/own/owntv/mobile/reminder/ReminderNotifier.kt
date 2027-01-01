package tv.own.owntv.mobile.reminder

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tv.own.owntv.core.database.entity.ReminderEntity
import tv.own.owntv.core.customize.CustomizationStore
import tv.own.owntv.core.database.dao.ChannelDao
import tv.own.owntv.core.database.dao.ReminderDao
import tv.own.owntv.core.reminder.ReminderAlarmReceiver
import tv.own.owntv.core.reminder.ReminderManager
import tv.own.owntv.core.reminder.ReminderSchedule
import tv.own.owntv.core.settings.SettingsRepository
import tv.own.owntv.mobile.R
import java.text.DateFormat
import java.util.Date

/**
 * Programme reminders reaching a phone that is not looking.
 *
 * Core wakes the app when a reminder is due ([ReminderManager.due]); the television draws its prompt
 * over whatever is on screen, because a television is always looking. A phone is mostly in a pocket, so
 * while no screen of the app is open — or when the setting is Notify only — the reminder becomes a
 * notification. A tap opens the app, where the shell asks (or switches) as the setting says. One on a
 * channel filed under a locked category is not posted: the shade would show what the lock keeps out of
 * sight. It stays due, and comes up in the app once the PIN opens the category.
 */
object ReminderNotifier {

    private const val CHANNEL_ID = "owntv_reminders"
    private var started = 0

    /** Whether a screen of the app is open; the shell's prompt covers that case. */
    val inForeground: Boolean get() = started > 0

    private val notified = HashSet<Long>()

    private val _unposted = MutableStateFlow<Set<Long>>(emptySet())

    /** Reminders set to notify that could not: the shell asks about these in the app instead. */
    val unposted: StateFlow<Set<Long>> = _unposted

    fun start(
        app: Application,
        scope: CoroutineScope,
        reminders: ReminderManager,
        reminderDao: ReminderDao,
        settings: SettingsRepository,
        customize: CustomizationStore,
        channels: ChannelDao,
    ) {
        suspend fun sealed(r: ReminderEntity) = customize.sealsCategory(r.profileId, channels.getById(r.channelId)?.categoryId)
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            private var timer: Job? = null

            override fun onActivityStarted(activity: Activity) {
                if (started++ != 0) return
                timer = scope.launch {
                    reminderDao.observeAll().collectLatest { rows ->
                        for (at in reminderTimes(rows, System.currentTimeMillis())) {
                            delay(at - System.currentTimeMillis())
                            // Both clocks wake the same StateFlow, so an unchanged queue emits only once.
                            app.sendBroadcast(Intent(app, ReminderAlarmReceiver::class.java).apply {
                                action = ReminderAlarmReceiver.ACTION_REMINDER_DUE
                            })
                        }
                    }
                }
            }
            override fun onActivityStopped(activity: Activity) {
                started = (started - 1).coerceAtLeast(0)
                if (started == 0) timer?.cancel()
                // Left with a prompt unanswered: what is still due goes to the notification shade.
                if (started == 0) scope.launch {
                    reminders.due.value.filter { it.id !in notified }.forEach { r ->
                        if (sealed(r)) return@forEach
                        if (post(app, r)) notified += r.id
                    }
                }
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        scope.launch {
            reminders.due.collect { due ->
                val mode = settings.reminderMode.first()
                due.filter { it.id !in notified }.forEach { r ->
                    if (sealed(r)) return@forEach
                    if (mode == SettingsRepository.ReminderMode.NOTIFY) {
                        if (post(app, r)) {
                            notified += r.id
                            reminders.dismiss(r.id)
                        } else {
                            _unposted.update { it + r.id }
                        }
                    } else if (!inForeground) {
                        if (post(app, r)) notified += r.id
                    }
                }
            }
        }
    }

    /** The prompt was answered in the app: its notification goes too. */
    fun cancel(context: Context, id: Long) = NotificationManagerCompat.from(context).cancel(id.toInt())

    /** False when the system would not show it. */
    private fun post(context: Context, r: ReminderEntity): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.settings_reminders), NotificationManager.IMPORTANCE_HIGH),
        )
        val times = DateFormat.getTimeInstance(DateFormat.SHORT)
        val text = listOf(
            context.getString(R.string.content_live_time_range_plain, times.format(Date(r.startMs)), times.format(Date(r.stopMs))),
            r.channelName,
        ).joinToString(context.getString(R.string.content_epg_bits_separator))
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, r.id.toInt(), it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.owntv_notification)
            .setContentTitle(r.title)
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        // Refused notification permission: the reminder still comes up in the app when it is opened.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        val compat = NotificationManagerCompat.from(context)
        if (!compat.areNotificationsEnabled() ||
            manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE
        ) return false
        compat.notify(r.id.toInt(), notification)
        return true
    }
}

internal fun reminderTimes(rows: List<ReminderEntity>, now: Long): List<Long> =
    rows.mapNotNull { ReminderSchedule.wakeAtFor(it, now) }.distinct().sorted()
