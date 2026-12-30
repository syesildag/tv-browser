package fr.salon.tv.player

/** Decisions about videos, kept free of Android so they can be tested on the Mac. */
object VideoRules {
    private const val USEFUL_WIDTH = 320

    /** Should this video fill the screen by itself? [width] and [frameWidth] are in page pixels. */
    fun autoFullscreen(allowed: Boolean, muted: Boolean, width: Int, frameWidth: Int) =
        allowed && !muted && width >= USEFUL_WIDTH && width * 10 >= frameWidth * 4

    /** Seconds to skip per press; longer when the key is held. */
    fun step(heldMs: Long): Int = when {
        heldMs < 1_500 -> 10
        heldMs < 4_000 -> 30
        else -> 60
    }

    /** Is this position worth remembering? Live video has no duration and is never kept. */
    fun keep(position: Double, duration: Double) =
        duration.isFinite() && duration >= 120 && position >= 30 && !finished(position, duration)

    fun finished(position: Double, duration: Double) =
        duration.isFinite() && duration > 0 && position >= duration * 0.95

    /** Is the video that just loaded the one we remember? An advert before the film has another length. */
    fun sameFilm(duration: Double, savedDuration: Double) =
        duration.isFinite() && savedDuration > 0 &&
            Math.abs(duration - savedDuration) <= maxOf(2.0, savedDuration * 0.02)

    fun clock(seconds: Double): String {
        val s = if (seconds.isFinite()) seconds.toLong().coerceAtLeast(0) else 0
        val rest = "%02d:%02d".format(s / 60 % 60, s % 60)
        return if (s >= 3600) "${s / 3600}:$rest" else rest
    }
}
