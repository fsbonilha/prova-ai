package ai.prova.tryon.engine.work

import ai.prova.tryon.engine.R
import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** Tells the user a background try-on finished (design §2.4, §4.6). */
interface TryOnNotifier {
    fun notifyFinished(jobId: String, succeeded: Boolean)
}

/** The (generic) texts of the try-on notification. */
interface NotificationTexts {
    val channelName: String
    val title: String
    val ready: String
    val failed: String
}

/** [NotificationTexts] from string resources, so they can be translated. */
class ResourceNotificationTexts @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : NotificationTexts {
    override val channelName: String get() = context.getString(R.string.tryon_notification_channel)
    override val title: String get() = context.getString(R.string.tryon_notification_title)
    override val ready: String get() = context.getString(R.string.tryon_notification_ready)
    override val failed: String get() = context.getString(R.string.tryon_notification_failed)
}

/**
 * Local notification (no FCM). The text is generic: no photo, garment or error details
 * appear on the lock screen.
 */
class LocalTryOnNotifier @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val texts: NotificationTexts,
) : TryOnNotifier {

    override fun notifyFinished(jobId: String, succeeded: Boolean) {
        if (!canNotify()) return
        val manager = NotificationManagerCompat.from(context)
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName(texts.channelName)
                .build(),
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_tryon)
            .setContentTitle(texts.title)
            .setContentText(if (succeeded) texts.ready else texts.failed)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(openApp())
            .build()
        // Permission checked in canNotify().
        @Suppress("MissingPermission")
        manager.notify(jobId.hashCode(), notification)
    }

    private fun canNotify(): Boolean {
        // The runtime permission exists from Android 13; before that notifications are on by default.
        val permitted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        return permitted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun openApp(): PendingIntent? =
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

    private companion object {
        const val CHANNEL_ID = "tryon_results"
    }
}
