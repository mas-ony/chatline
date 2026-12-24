package app.chatline

import android.app.AlarmManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock

const val RELOAD = "reload"
private const val ASLEEP = 5 * 60_000L

/** WhatsApp checks its connection every 15 seconds, waits 20 for the answer, and then makes a new one. */
private const val AWAKE = 40_000L

/** Keeps the app alive, and with it WhatsApp's page. Messages only reach a page that is loaded: no push service knows about this app. */
class ConnectionService : Service() {
    private val page get() = (application as ChatlineApp).page
    private val alarms by lazy { getSystemService(AlarmManager::class.java) }
    private val lock by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "chatline:connection") }

    /** While the phone sleeps, the page's clock stands still and its connection can end unnoticed. So the phone wakes up for it now and then. */
    private val wake = object : AlarmManager.OnAlarmListener {
        override fun onAlarm() {
            lock.acquire(AWAKE)
            alarms.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + ASLEEP, "connection", this, null)
        }
    }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        try {
            startForeground(PERMANENT, (application as ChatlineApp).notifier.connection())
        } catch (_: IllegalStateException) {
            // Not from the background. It starts when the app is opened.
            return stopSelf()
        }
        page // After a restart of the phone nobody else loads it.
        wake.onAlarm()
    }

    override fun onDestroy() {
        alarms.cancel(wake)
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == RELOAD) page.reload()
        return START_STICKY
    }

    companion object {
        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, ConnectionService::class.java))
            } catch (_: IllegalStateException) {
                // Android does not count the app as open yet. It works the next time.
            }
        }
    }
}

/** Connects again after the phone was restarted or the app was updated. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) ConnectionService.start(context)
    }
}
