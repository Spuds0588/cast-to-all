package dev.casttoall.app.cast

import dev.casttoall.app.CastToAllApp
import io.github.aivanyuk.airkast.media3.AirkastPlayer
import io.github.aivanyuk.airkast.media3.AirkastSessionService

/**
 * media3 MediaSessionService over the app-wide AirPlay player: keeps the cast alive with the app
 * in the background and shows the cast notification with a Stop casting button.
 */
class AirPlayPlaybackService : AirkastSessionService() {
    override val player: AirkastPlayer
        get() = (application as CastToAllApp).airkastPlayer
}
