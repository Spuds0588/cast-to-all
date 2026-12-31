package dev.casttoall.app.screenshare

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
import androidx.core.content.IntentCompat
import dev.casttoall.app.CastToAllApp
import dev.casttoall.app.MainActivity
import dev.casttoall.app.R
import dev.casttoall.app.cast.CastDevice
import dev.casttoall.app.cast.CastProtocol
import dev.casttoall.app.util.AppLog

/**
 * Foreground service (mediaProjection + microphone types) that keeps a live screen share
 * running while the user is in other apps, with a Stop action in the notification. Android
 * requires the foreground service before MediaProjection is used; the controller starts the
 * capture session from here.
 */
class ScreenShareService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as CastToAllApp
        if (intent?.action == ACTION_STOP) {
            AppLog.i("ScreenShare", "stop requested from notification")
            app.screenShare.stop()
            app.castManager.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        val startEpoch = intent?.getIntExtra(EXTRA_START_EPOCH, -1) ?: -1
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_RESULT_DATA, Intent::class.java) }
        val protocol = CastProtocol.entries.firstOrNull { it.name == intent?.getStringExtra(EXTRA_PROTOCOL) }
        val deviceName = intent?.getStringExtra(EXTRA_DEVICE_NAME) ?: "device"
        val device = CastDevice(
            id = intent?.getStringExtra(EXTRA_DEVICE_ID).orEmpty(),
            name = deviceName,
            detail = intent?.getStringExtra(EXTRA_DEVICE_DETAIL).orEmpty(),
            protocol = protocol ?: CastProtocol.GOOGLE_CAST,
        )
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: getString(R.string.screen_share_label)
        val width = intent?.getIntExtra(EXTRA_WIDTH, 0) ?: 0
        val height = intent?.getIntExtra(EXTRA_HEIGHT, 0) ?: 0
        val dpi = intent?.getIntExtra(EXTRA_DPI, 0) ?: 0

        val openIntent = Intent(this, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP,
        )
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = Intent(this, ScreenShareService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_cast)
            .setContentTitle(getString(R.string.notif_screen_share_title))
            .setContentText(getString(R.string.notif_screen_share_text, deviceName))
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(0, getString(R.string.notif_stop), stopPending)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        try {
            val type = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                else -> 0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        } catch (e: Exception) {
            AppLog.w("ScreenShare", "could not start screen share foreground service: ${e.javaClass.simpleName}: ${e.message}")
            app.screenShare.fail(startEpoch, getString(R.string.status_screen_share_failed))
            stopSelf()
            return START_NOT_STICKY
        }
        if (data == null || protocol == null || width <= 0 || height <= 0) {
            AppLog.w("ScreenShare", "screen share service started with incomplete extras")
            app.screenShare.fail(startEpoch, getString(R.string.status_screen_share_failed))
            stopSelf()
            return START_NOT_STICKY
        }
        app.screenShare.beginSession(startEpoch, resultCode, data, protocol, device, title, width, height, dpi)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        val app = application as? CastToAllApp
        if (app?.screenShare?.running?.value == true) {
            AppLog.i("ScreenShare", "service destroyed; stopping screen share")
            app.screenShare.stop()
        }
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
        private const val NOTIFICATION_ID = 4202
        private const val ACTION_START = "dev.casttoall.app.action.SCREEN_SHARE_START"
        private const val ACTION_STOP = "dev.casttoall.app.action.SCREEN_SHARE_STOP"
        private const val EXTRA_START_EPOCH = "startEpoch"
        private const val EXTRA_RESULT_CODE = "resultCode"
        private const val EXTRA_RESULT_DATA = "resultData"
        private const val EXTRA_PROTOCOL = "protocol"
        private const val EXTRA_DEVICE_ID = "deviceId"
        private const val EXTRA_DEVICE_NAME = "deviceName"
        private const val EXTRA_DEVICE_DETAIL = "deviceDetail"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_WIDTH = "width"
        private const val EXTRA_HEIGHT = "height"
        private const val EXTRA_DPI = "dpi"

        fun launch(
            context: Context,
            startEpoch: Int,
            resultCode: Int,
            data: Intent,
            protocol: CastProtocol,
            device: CastDevice,
            title: String,
            width: Int,
            height: Int,
            dpi: Int,
        ) {
            val intent = Intent(context, ScreenShareService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_START_EPOCH, startEpoch)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
                .putExtra(EXTRA_PROTOCOL, protocol.name)
                .putExtra(EXTRA_DEVICE_ID, device.id)
                .putExtra(EXTRA_DEVICE_NAME, device.name)
                .putExtra(EXTRA_DEVICE_DETAIL, device.detail)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_WIDTH, width)
                .putExtra(EXTRA_HEIGHT, height)
                .putExtra(EXTRA_DPI, dpi)
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { AppLog.w("ScreenShare", "startForegroundService failed: ${it.javaClass.simpleName}: ${it.message}") }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, ScreenShareService::class.java).setAction(ACTION_STOP))
            }
        }
    }
}
