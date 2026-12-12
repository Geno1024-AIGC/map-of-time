package com.geno1024.ai.mapoftime.ui.video

/** A shareable clip is short; the whole trip is compressed into this window. */
internal const val TRIP_VIDEO_DURATION_MS = 12_000L

internal const val TRIP_VIDEO_FPS = 30

internal fun tripVideoFrameCount(): Int =
    (TRIP_VIDEO_DURATION_MS * TRIP_VIDEO_FPS / 1000L).toInt()

/**
 * Maps a video frame back to the moment on the trip. The first frame is the
 * first fix and the last frame is the last fix, so the clip never cuts off
 * either end of the recording.
 */
internal fun tripVideoAtMs(startMs: Long, endMs: Long, frame: Int, frameCount: Int): Long {
    if (frameCount <= 1) return endMs
    val span = (endMs - startMs).coerceAtLeast(0L)
    val index = frame.coerceIn(0, frameCount - 1)
    return startMs + span * index / (frameCount - 1)
}
