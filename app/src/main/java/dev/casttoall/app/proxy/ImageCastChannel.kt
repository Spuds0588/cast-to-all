package dev.casttoall.app.proxy

/**
 * In-memory holder for the current slide image of a page cast. Each published PNG gets a new
 * generation number; the receiver fetches `/<token>/img/<id>/<gen>.png`, so every new slide has
 * a unique URL (the receiver never reuses a cached image) and older generations return 404.
 */
class ImageCastChannel(val id: String) {
    private val lock = Object()
    private var generation = 0
    private var png: ByteArray? = null

    val currentGeneration: Int
        get() = synchronized(lock) { generation }

    /** Stores [data] as the newest image and returns its generation number (starts at 1). */
    fun publish(data: ByteArray): Int {
        synchronized(lock) {
            generation++
            png = data
            return generation
        }
    }

    /** Returns the image bytes only when [gen] is the newest generation. */
    fun image(gen: Int): ByteArray? = synchronized(lock) {
        if (gen == generation) png else null
    }
}
