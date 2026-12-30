package dev.casttoall.app.cast

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.casttoall.app.CastToAllApp
import dev.casttoall.app.MainActivity
import dev.casttoall.app.R
import dev.casttoall.app.util.AppLog

/**
 * Foreground notification with a Stop action while casting over Google Cast or DLNA.
 * Keeps the process (and therefore the local proxy) alive when the app is in the background.
 * AirPlay uses [AirPlayPlaybackService]'s media3 notification instead.
 */
class CastKeepAliveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            AppLog.i("Cast", "stop requested from notification")
            (application as? CastToAllApp)?.castManager?.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        val device = intent?.getStringExtra(EXTRA_DEVICE) ?: "device"
        val title = intent?.getStringExtra(EXTRA_TITLE)
        val openIntent = Intent(this, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP,
        )
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = Intent(this, CastKeepAliveService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_cast)
            .setContentTitle(title?.takeIf { it.isNotBlank() } ?: getString(R.string.notif_casting_title))
            .setContentText(getString(R.string.notif_casting_text, device))
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(0, getString(R.string.notif_stop), stopPending)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        } catch (e: Exception) {
            AppLog.w("Cast", "could not start foreground keep-alive: ${e.javaClass.simpleName}: ${e.message}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_ID = "casting"
        private const val NOTIFICATION_ID = 4201
        private const val ACTION_START = "dev.casttoall.app.action.KEEP_ALIVE_START"
        private const val ACTION_STOP = "dev.casttoall.app.action.KEEP_ALIVE_STOP"
        private const val EXTRA_DEVICE = "device"
        private const val EXTRA_TITLE = "title"

        fun start(context: Context, deviceName: String, title: String?) {
            val intent = Intent(context, CastKeepAliveService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_DEVICE, deviceName)
                .putExtra(EXTRA_TITLE, title)
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { AppLog.w("Cast", "startForegroundService failed: ${it.javaClass.simpleName}: ${it.message}") }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, CastKeepAliveService::class.java)) }
        }
    }
}
