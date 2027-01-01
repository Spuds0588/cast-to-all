package dev.casttoall.app

import android.app.Application
import android.content.ComponentName
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import dev.casttoall.app.cast.AirPlayPlaybackService
import dev.casttoall.app.camera.CameraShareController
import dev.casttoall.app.cast.CastManager
import dev.casttoall.app.cast.VideoGalleryCastController
import dev.casttoall.app.pagecast.PageCastController
import dev.casttoall.app.proxy.LocalHttpProxy
import dev.casttoall.app.smb.SmbMediaManager
import dev.casttoall.app.screenshare.ScreenShareController
import dev.casttoall.app.util.AppLog
import io.github.aivanyuk.airkast.Airkast
import io.github.aivanyuk.airkast.android.Airkast as airkastClient
import io.github.aivanyuk.airkast.android.ReceiverDiscovery
import io.github.aivanyuk.airkast.media3.AirkastPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Process-wide singletons: airkast client, AirkastPlayer, receiver discovery, local proxy, and
 * cast manager. Keeping these here (never in an Activity or SessionService) satisfies airkast's
 * lifecycle rule and keeps casts alive across activity destroys.
 */
class CastToAllApp : Application() {
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val airkastLogger = Airkast.Logger { level, tag, message, error ->
        val text = "[airkast/$tag] $message"
        when (level) {
            Airkast.Logger.Level.Error -> AppLog.e("AirPlay", text, error)
            Airkast.Logger.Level.Warn -> AppLog.w("AirPlay", text, error)
            Airkast.Logger.Level.Info -> AppLog.i("AirPlay", text)
            else -> AppLog.d("AirPlay", text)
        }
    }

    val airkast: Airkast by lazy {
        airkastClient(this) { logger = airkastLogger }
    }

    val airkastPlayer: AirkastPlayer by lazy {
        AirkastPlayer(this, airkast) { logger = airkastLogger }
    }

    val receiverDiscovery: ReceiverDiscovery by lazy {
        ReceiverDiscovery(this, airkastLogger)
    }

    val localHttpProxy: LocalHttpProxy by lazy { LocalHttpProxy(this) }

    val smbMedia: SmbMediaManager by lazy { SmbMediaManager() }

    val castManager: CastManager by lazy { CastManager(this) }

    val pageCast: PageCastController by lazy { PageCastController(this) }

    val videoGallery: VideoGalleryCastController by lazy { VideoGalleryCastController(this) }

    val screenShare: ScreenShareController by lazy { ScreenShareController(this) }

    val cameraShare: CameraShareController by lazy { CameraShareController(this) }

    private var controllerFuture: ListenableFuture<MediaController>? = null

    override fun onCreate() {
        super.onCreate()
        AppLog.i("Ingress", "Cast to All started")
        connectPlaybackService()
    }

    /**
     * A connected MediaController starts AirPlayPlaybackService (per the airkast sample), so
     * media3 holds a MediaSession over the app-wide player and shows the cast notification.
     */
    private fun connectPlaybackService() {
        runCatching {
            val token = SessionToken(this, ComponentName(this, AirPlayPlaybackService::class.java))
            val future = MediaController.Builder(this, token).buildAsync()
            controllerFuture = future
            future.addListener(
                {
                    runCatching { future.get() }
                        .onSuccess { AppLog.i("AirPlay", "playback service ready") }
                        .onFailure { AppLog.w("AirPlay", "playback service unavailable", it) }
                },
                ContextCompat.getMainExecutor(this),
            )
        }.onFailure { AppLog.w("AirPlay", "could not connect playback service", it) }
    }
}
