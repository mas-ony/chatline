package app.chatline

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64

private const val MESSAGES = "messages"
private const val FILES = "files"
private const val CONNECTION = "connection"
private const val LINKED = "linked"

/** The number of the permanent notification. */
const val PERMANENT = 1

class Notifier(private val app: Context) {
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val memory = app.getSharedPreferences(LINKED, Context.MODE_PRIVATE)

    init {
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(MESSAGES, app.getString(R.string.channel_messages), NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(FILES, app.getString(R.string.channel_files), NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(CONNECTION, app.getString(R.string.channel_connection), NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) },
            ),
        )
    }

    /** The page gives every chat a [tag] of its own, so a chat has one notification. */
    fun message(tag: String, title: String, body: String, picture: String, again: Boolean) = manager.notify(
        tag, 0,
        builder(MESSAGES, Intent(app, MainActivity::class.java).setData(Uri.fromParts("chat", tag, null)))
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setLargeIcon(Base64.decode(picture, Base64.DEFAULT).let { BitmapFactory.decodeByteArray(it, 0, it.size) })
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setOnlyAlertOnce(!again)
            .build(),
    )

    fun close(tag: String) = manager.cancel(tag, 0)

    fun saved(name: String, file: Uri, mime: String) = manager.notify(
        file.toString(), 0,
        builder(FILES, Intent(Intent.ACTION_VIEW).setDataAndType(file, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            .setContentTitle(name)
            .setContentText(app.getString(R.string.saved))
            .build(),
    )

    /** Without the alert, nobody would notice that messages have stopped. Whoever is [looking] sees the QR code. */
    fun linked(now: Boolean, looking: Boolean) {
        val before = memory.getBoolean(LINKED, false)
        memory.edit().putBoolean(LINKED, now).apply()
        manager.notify(PERMANENT, connection())
        if (now) manager.cancel(LINKED, 0)
        else if (before && !looking) manager.notify(LINKED, 0, builder(MESSAGES, Intent(app, MainActivity::class.java)).setContentTitle(app.getString(R.string.not_linked)).setContentText(app.getString(R.string.link_again)).build())
    }

    fun connection(): Notification = builder(CONNECTION, Intent(app, MainActivity::class.java))
        .setContentTitle(app.getString(if (memory.getBoolean(LINKED, false)) R.string.connected else R.string.not_linked))
        .setOngoing(true)
        .addAction(Notification.Action.Builder(null, app.getString(R.string.reload), PendingIntent.getService(app, 0, Intent(app, ConnectionService::class.java).setAction(RELOAD), PendingIntent.FLAG_IMMUTABLE)).build())
        .build()

    private fun builder(channel: String, tap: Intent) = Notification.Builder(app, channel)
        .setSmallIcon(R.drawable.ic_mark)
        .setContentIntent(PendingIntent.getActivity(app, 0, tap, PendingIntent.FLAG_IMMUTABLE))
        .setAutoCancel(true)
}
