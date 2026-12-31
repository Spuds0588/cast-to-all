package dev.casttoall.app.camera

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
import dev.casttoall.app.cast.CastDestination
import dev.casttoall.app.cast.CastDevice
import dev.casttoall.app.cast.CastProtocol
import dev.casttoall.app.util.AppLog

/**
 * Foreground service (camera + microphone types) that keeps a live camera share running while
 * the user is in other apps, with a Stop action in the notification. Android requires the
 * foreground service before the camera and microphone are used from the background; the
 * controller starts capture from here.
 */
class CameraShareService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as CastToAllApp
        if (intent?.action == ACTION_STOP) {
            AppLog.i(CameraShareController.LOG_TAG, "stop requested from notification")
            app.cameraShare.stop()
            app.castManager.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        val startEpoch = intent?.getIntExtra(EXTRA_START_EPOCH, -1) ?: -1
        val protocols = intent?.getStringArrayListExtra(EXTRA_PROTOCOLS).orEmpty()
        val ids = intent?.getStringArrayListExtra(EXTRA_IDS).orEmpty()
        val names = intent?.getStringArrayListExtra(EXTRA_NAMES).orEmpty()
        val details = intent?.getStringArrayListExtra(EXTRA_DETAILS).orEmpty()
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: getString(R.string.camera_share_title)
        val cameraId = intent?.getStringExtra(EXTRA_CAMERA_ID)
        val layout = CameraLayout.fromName(intent?.getStringExtra(EXTRA_LAYOUT))
        val destinations = ArrayList<CastDestination>()
        for (index in protocols.indices) {
            val protocol = CastProtocol.entries.firstOrNull { it.name == protocols[index] } ?: continue
            val name = names.getOrNull(index).orEmpty()
            if (name.isBlank()) continue
            val device = CastDevice(
                id = ids.getOrNull(index).orEmpty(),
                name = name,
                detail = details.getOrNull(index).orEmpty(),
                protocol = protocol,
            )
            destinations.add(CastDestination(protocol, device))
        }
        val targetLabel = if (destinations.size == 1) {
            destinations.first().device.name
        } else {
            getString(R.string.camera_share_target_count, destinations.size.toString())
        }

        val openIntent = Intent(this, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP,
        )
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = Intent(this, CameraShareService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_cast)
            .setContentTitle(getString(R.string.notif_camera_share_title))
            .setContentText(getString(R.string.notif_camera_share_text, targetLabel))
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(0, getString(R.string.notif_stop), stopPending)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        } catch (e: Exception) {
            AppLog.w(
                CameraShareController.LOG_TAG,
                "could not start camera share foreground service: ${e.javaClass.simpleName}: ${e.message}",
            )
            app.cameraShare.fail(startEpoch, getString(R.string.status_camera_share_failed))
            stopSelf()
            return START_NOT_STICKY
        }
        if (destinations.isEmpty() || startEpoch < 0) {
            AppLog.w(CameraShareController.LOG_TAG, "camera share service started with incomplete extras")
            app.cameraShare.fail(startEpoch, getString(R.string.status_camera_share_failed))
            stopSelf()
            return START_NOT_STICKY
        }
        app.cameraShare.beginSession(startEpoch, destinations, title, cameraId, layout)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        val app = application as? CastToAllApp
        if (app?.cameraShare?.running?.value == true) {
            AppLog.i(CameraShareController.LOG_TAG, "service destroyed; stopping camera share")
            app.cameraShare.stop()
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
        private const val NOTIFICATION_ID = 4205
        private const val ACTION_START = "dev.casttoall.app.action.CAMERA_SHARE_START"
        private const val ACTION_STOP = "dev.casttoall.app.action.CAMERA_SHARE_STOP"
        private const val EXTRA_START_EPOCH = "startEpoch"
        private const val EXTRA_PROTOCOLS = "protocols"
        private const val EXTRA_IDS = "ids"
        private const val EXTRA_NAMES = "names"
        private const val EXTRA_DETAILS = "details"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_CAMERA_ID = "cameraId"
        private const val EXTRA_LAYOUT = "layout"

        fun launch(
            context: Context,
            startEpoch: Int,
            destinations: List<CastDestination>,
            title: String,
            cameraId: String?,
            layout: CameraLayout,
        ) {
            val protocols = ArrayList<String>()
            val ids = ArrayList<String>()
            val names = ArrayList<String>()
            val details = ArrayList<String>()
            for (destination in destinations) {
                protocols.add(destination.protocol.name)
                ids.add(destination.device.id)
                names.add(destination.device.name)
                details.add(destination.device.detail)
            }
            val intent = Intent(context, CameraShareService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_START_EPOCH, startEpoch)
                .putStringArrayListExtra(EXTRA_PROTOCOLS, protocols)
                .putStringArrayListExtra(EXTRA_IDS, ids)
                .putStringArrayListExtra(EXTRA_NAMES, names)
                .putStringArrayListExtra(EXTRA_DETAILS, details)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_CAMERA_ID, cameraId)
                .putExtra(EXTRA_LAYOUT, layout.name)
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure {
                    AppLog.w(
                        CameraShareController.LOG_TAG,
                        "startForegroundService failed: ${it.javaClass.simpleName}: ${it.message}",
                    )
                    (context.applicationContext as? CastToAllApp)?.cameraShare?.fail(
                        startEpoch,
                        context.getString(R.string.status_camera_share_failed),
                    )
                }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, CameraShareService::class.java).setAction(ACTION_STOP))
            }
        }
    }
}
