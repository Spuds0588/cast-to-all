package dev.casttoall.app.camera

/** Encoder shape for camera share. */
enum class CameraLayout(val outputWidth: Int, val outputHeight: Int) {
    HORIZONTAL(1280, 720),
    VERTICAL(720, 1280);

    companion object {
        fun fromName(value: String?): CameraLayout =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: HORIZONTAL
    }
}

/** Half-extents of the camera picture in normalized device coordinates. */
data class CameraFit(val halfWidth: Float, val halfHeight: Float)

/** Pure camera geometry helpers: orientation and aspect-fit for the live camera renderer. */
object CameraGeometry {
    /**
     * Clockwise rotation in degrees needed to show camera frames upright for the display
     * rotation. [displayRotationDegrees] uses Surface.ROTATION_* converted to 0/90/180/270.
     */
    fun rotationDegrees(
        sensorOrientation: Int,
        displayRotationDegrees: Int,
        frontFacing: Boolean,
    ): Int {
        val raw = if (frontFacing) {
            sensorOrientation + displayRotationDegrees
        } else {
            sensorOrientation - displayRotationDegrees
        }
        return ((raw % 360) + 360) % 360
    }

    /**
     * Fits a camera frame into the fixed output size after rotation, centered. The result is a
     * rectangle in normalized device coordinates (full height/width is 1).
     */
    fun fit(
        frameWidth: Int,
        frameHeight: Int,
        rotationDegrees: Int,
        outputWidth: Int,
        outputHeight: Int,
    ): CameraFit {
        if (frameWidth <= 0 || frameHeight <= 0 || outputWidth <= 0 || outputHeight <= 0) {
            return CameraFit(1f, 1f)
        }
        val swapped = rotationDegrees % 180 != 0
        val orientedWidth = if (swapped) frameHeight else frameWidth
        val orientedHeight = if (swapped) frameWidth else frameHeight
        val frameAspect = orientedWidth.toFloat() / orientedHeight.toFloat()
        val outputAspect = outputWidth.toFloat() / outputHeight.toFloat()
        return if (frameAspect < outputAspect) {
            CameraFit(halfWidth = frameAspect / outputAspect, halfHeight = 1f)
        } else {
            CameraFit(halfWidth = 1f, halfHeight = outputAspect / frameAspect)
        }
    }
}
