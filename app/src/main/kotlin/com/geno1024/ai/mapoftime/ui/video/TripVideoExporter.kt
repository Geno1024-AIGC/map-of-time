package com.geno1024.ai.mapoftime.ui.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.graphics.createBitmap
import com.geno1024.ai.mapoftime.core.Basemap
import com.geno1024.ai.mapoftime.core.Gcj
import com.geno1024.ai.mapoftime.core.MapCamera
import com.geno1024.ai.mapoftime.core.TrackPoint
import com.geno1024.ai.mapoftime.data.SettingsSnapshot
import com.geno1024.ai.mapoftime.data.Trip
import com.geno1024.ai.mapoftime.ui.formatDateTimeSeconds
import com.geno1024.ai.mapoftime.ui.formatDistanceShort
import com.geno1024.ai.mapoftime.ui.formatDuration
import com.geno1024.ai.mapoftime.ui.formatSpeedValueKmh
import com.geno1024.ai.mapoftime.ui.map.TileStore
import com.geno1024.ai.mapoftime.ui.map.tileFolderName
import com.geno1024.ai.mapoftime.ui.speedGaugeMaxKmh
import com.geno1024.ai.mapoftime.ui.tripSpeedsMps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Renders a trip into a short, silent MP4: the camera follows the marker at the
 * deepest zoom the basemap has tiles for, while the clock advances from the
 * first fix to the last. Every tile the clip will show is downloaded before
 * the first frame — at maximum zoom a long trip needs a lot of them, and a
 * half-downloaded background looks broken.
 *
 * The encoder is a plain [MediaCodec] rather than a screen recording, so it
 * works without the MediaProjection permission and produces the same clip on
 * every device regardless of screen size or theme.
 */
internal object TripVideoExporter {
    private const val WIDTH = 720
    private const val HEIGHT = 1280
    private const val BITRATE = 5_000_000
    private const val I_FRAME_INTERVAL = 1
    private const val TILE_PX = MapCamera.TILE_PX

    /** The overlay panels cover the top and bottom; centre the follow camera between them. */
    private const val MAP_CENTER_Y = 620.0

    /** Far more than one frame needs, so a tile is decoded once per pass. */
    private const val EXPORT_TILE_CACHE = 192
    private const val PREFETCH_CHUNK = 16
    private const val PREFETCH_ATTEMPTS = 2

    /** Stop prefetching when the tile source is plainly dead, not merely slow. */
    private const val DEAD_SOURCE_FAILURES = 16

    suspend fun export(
        context: Context,
        trip: Trip,
        points: List<TrackPoint>,
        settings: SettingsSnapshot,
        modeLabel: String,
        plan: TripVideoPlan,
        onProgress: suspend (TripVideoProgress) -> Unit = {},
    ): File = withContext(Dispatchers.Default) {
        require(points.size >= 2) { "A video needs at least two fixes" }
        val directory = File(context.cacheDir, "exports").apply { mkdirs() }
        pruneOldExports(directory)
        val output = File(directory, "trip-video-${trip.id}-${System.currentTimeMillis()}.mp4")
        try {
            render(context, trip, points, settings, modeLabel, plan, output, onProgress)
            output
        } catch (error: Throwable) {
            output.delete()
            throw error
        }
    }

    /** A day is long enough for a share target to finish reading the file. */
    private fun pruneOldExports(directory: File) {
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        directory.listFiles { file ->
            file.name.startsWith("trip-video-") && file.lastModified() < cutoff
        }?.forEach { it.delete() }
    }

    private suspend fun render(
        context: Context,
        trip: Trip,
        points: List<TrackPoint>,
        settings: SettingsSnapshot,
        modeLabel: String,
        plan: TripVideoPlan,
        output: File,
        onProgress: suspend (TripVideoProgress) -> Unit,
    ) {
        val mapVisible = settings.mapTiles
        val usesGcj = if (settings.basemap == Basemap.CUSTOM) {
            settings.customTilesGcj02
        } else {
            settings.basemap.gcj02
        }
        val displayPoints = if (mapVisible && usesGcj) {
            points.map { it.copy(at = Gcj.toGcj02(it.at)) }
        } else {
            points
        }
        val frames = plan.frameCount
        val bitmap = createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        try {
            // During the middle the camera is always at the basemap's deepest
            // zoom, with the marker pinned to the middle; the closing shot can
            // pull back until the whole route fits.
            val renderer = FrameRenderer(
                trip = trip,
                points = displayPoints,
                speeds = tripSpeedsMps(points),
                modeLabel = modeLabel,
                z = settings.basemap.maxZoom,
                plan = plan,
                bitmap = bitmap,
            )
            val store = createTileStore(context, settings)
            if (store != null) prefetchTiles(renderer, frames, store, onProgress)
            onProgress(TripVideoProgress(TripVideoPhase.FRAMES, 0f))
            encode(output, frames) { frame ->
                currentCoroutineContext().ensureActive()
                val atMs = plan.atMs(renderer.start, renderer.end, frame)
                val progress = if (renderer.end <= renderer.start) {
                    1f
                } else {
                    ((atMs - renderer.start).toFloat() / (renderer.end - renderer.start))
                        .coerceIn(0f, 1f)
                }
                renderer.draw(atMs, frame, progress, store)
                onProgress(
                    TripVideoProgress(TripVideoPhase.FRAMES, (frame + 1).toFloat() / frames),
                )
                bitmap
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun createTileStore(context: Context, settings: SettingsSnapshot): TileStore? {
        if (!settings.mapTiles) return null
        val template = settings.basemap.tileTemplate ?: settings.customTileUrl
        if (template.isBlank()) return null
        return TileStore(
            context,
            settings.basemap,
            settings.customTileUrl,
            tileFolderName(settings.basemap, template),
            memoryTiles = EXPORT_TILE_CACHE,
        )
    }

    /**
     * Gathers every tile the clip can show and downloads it up front. The
     * frame loop then only touches memory or disk, so a slow tile server shows
     * as a longer "tiles" stage instead of a stuttering render.
     */
    private suspend fun prefetchTiles(
        renderer: FrameRenderer,
        frameCount: Int,
        store: TileStore,
        onProgress: suspend (TripVideoProgress) -> Unit,
    ) {
        val needed = renderer.neededTiles(frameCount).toList()
        if (needed.isEmpty()) return
        var done = 0
        var consecutiveFailures = 0
        onProgress(TripVideoProgress(TripVideoPhase.TILES, 0f))
        for (chunk in needed.chunked(PREFETCH_CHUNK)) {
            currentCoroutineContext().ensureActive()
            val results = coroutineScope {
                chunk.map { tile ->
                    async(Dispatchers.IO) {
                        store.ensure(tile.z, tile.x, tile.y, attempts = PREFETCH_ATTEMPTS)
                    }
                }.awaitAll()
            }
            for (ok in results) {
                consecutiveFailures = if (ok) 0 else consecutiveFailures + 1
            }
            done += chunk.size
            onProgress(TripVideoProgress(TripVideoPhase.TILES, done.toFloat() / needed.size))
            if (consecutiveFailures >= DEAD_SOURCE_FAILURES) break
        }
    }

    private suspend fun encode(
        output: File,
        frameCount: Int,
        drawFrame: suspend (Int) -> Bitmap,
    ) {
        val codecInfo = chooseEncoder()
        val colorFormat = chooseColorFormat(codecInfo)
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, colorFormat)
            setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
            setInteger(MediaFormat.KEY_FRAME_RATE, TRIP_VIDEO_FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL)
        }
        val codec = MediaCodec.createByCodecName(codecInfo.name)
        var muxer: MediaMuxer? = null
        var trackIndex = -1
        var muxerStarted = false
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val info = MediaCodec.BufferInfo()
            val pixels = IntArray(WIDTH * HEIGHT)
            val yuv = if (colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible) {
                null
            } else {
                ByteArray(WIDTH * HEIGHT * 3 / 2)
            }

            fun drain(waitUs: Long): Boolean {
                while (true) {
                    when (val index = codec.dequeueOutputBuffer(info, waitUs)) {
                        MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (!muxerStarted) {
                                trackIndex = muxer.addTrack(codec.outputFormat)
                                muxer.start()
                                muxerStarted = true
                            }
                        }
                        else -> {
                            if (index >= 0) {
                                val buffer = codec.getOutputBuffer(index)
                                val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                                if (buffer != null && info.size > 0 && !config && muxerStarted) {
                                    buffer.position(info.offset)
                                    buffer.limit(info.offset + info.size)
                                    muxer.writeSampleData(trackIndex, buffer, info)
                                }
                                val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                                codec.releaseOutputBuffer(index, false)
                                if (eos) return true
                            }
                        }
                    }
                }
            }

            for (frame in 0 until frameCount) {
                val inputIndex = awaitInputBuffer(codec)
                val bitmap = drawFrame(frame)
                val pts = frame * 1_000_000L / TRIP_VIDEO_FPS
                if (colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible) {
                    val image = codec.getInputImage(inputIndex)
                        ?: throw IllegalStateException("Encoder cannot expose an input image")
                    bitmap.getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
                    fillImage(image, pixels)
                    codec.queueInputBuffer(inputIndex, 0, WIDTH * HEIGHT * 3 / 2, pts, 0)
                } else {
                    bitmap.getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
                    rgbToYuv(pixels, yuv!!, colorFormat)
                    val input = codec.getInputBuffer(inputIndex)
                        ?: throw IllegalStateException("Encoder cannot expose an input buffer")
                    input.clear()
                    input.put(yuv)
                    codec.queueInputBuffer(inputIndex, 0, yuv.size, pts, 0)
                }
                drain(0)
            }

            val eosIndex = awaitInputBuffer(codec)
            codec.queueInputBuffer(
                eosIndex,
                0,
                0,
                frameCount * 1_000_000L / TRIP_VIDEO_FPS,
                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
            )
            var done = false
            while (!done) done = drain(10_000)
        } finally {
            runCatching { codec.stop() }
            codec.release()
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
        }
    }

    private fun awaitInputBuffer(codec: MediaCodec): Int {
        while (true) {
            val index = codec.dequeueInputBuffer(10_000)
            if (index >= 0) return index
        }
    }

    private fun chooseEncoder(): MediaCodecInfo {
        val preferred = listOf(
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar,
        )
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        return list.codecInfos.firstOrNull { info ->
            if (!info.isEncoder) return@firstOrNull false
            if (info.supportedTypes.none { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }) {
                return@firstOrNull false
            }
            val capabilities = info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
            capabilities.colorFormats.any { it in preferred } &&
                capabilities.videoCapabilities?.isSizeSupported(WIDTH, HEIGHT) == true
        } ?: throw IllegalStateException("No H.264 encoder is available")
    }

    private fun chooseColorFormat(codecInfo: MediaCodecInfo): Int {
        val formats = codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).colorFormats
        return listOf(
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar,
        ).firstOrNull { it in formats }
            ?: throw IllegalStateException("The H.264 encoder has no YUV420 format")
    }

    private fun fillImage(image: Image, pixels: IntArray) {
        val yPlane = image.planes[0]
        fillY(yPlane, pixels)
        when {
            image.planes.size >= 3 -> {
                fillUv(image.planes[1], pixels, wantU = true)
                fillUv(image.planes[2], pixels, wantU = false)
            }
            // Semi-planar flexible images interleave U and V in one plane; the
            // pixel stride tells us where the second byte lives.
            image.planes.size == 2 -> fillInterleavedUv(image.planes[1], pixels)
        }
    }

    private fun fillY(plane: Image.Plane, pixels: IntArray) {
        val buffer = plane.buffer
        val base = buffer.position()
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        for (y in 0 until HEIGHT) {
            var offset = base + y * rowStride
            val row = y * WIDTH
            for (x in 0 until WIDTH) {
                buffer.put(offset, yuvY(pixels[row + x]))
                offset += pixelStride
            }
        }
    }

    private fun fillUv(plane: Image.Plane, pixels: IntArray, wantU: Boolean) {
        val buffer = plane.buffer
        val base = buffer.position()
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val uvWidth = WIDTH / 2
        val uvHeight = HEIGHT / 2
        for (y in 0 until uvHeight) {
            var offset = base + y * rowStride
            for (x in 0 until uvWidth) {
                buffer.put(offset, yuvChroma(pixels, x * 2, y * 2, wantU))
                offset += pixelStride
            }
        }
    }

    private fun fillInterleavedUv(plane: Image.Plane, pixels: IntArray) {
        val buffer = plane.buffer
        val base = buffer.position()
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val uvWidth = WIDTH / 2
        val uvHeight = HEIGHT / 2
        for (y in 0 until uvHeight) {
            var offset = base + y * rowStride
            for (x in 0 until uvWidth) {
                buffer.put(offset, yuvChroma(pixels, x * 2, y * 2, wantU = true))
                if (pixelStride > 1) {
                    buffer.put(offset + 1, yuvChroma(pixels, x * 2, y * 2, wantU = false))
                }
                offset += pixelStride
            }
        }
    }

    private fun rgbToYuv(pixels: IntArray, out: ByteArray, colorFormat: Int) {
        var yIndex = 0
        for (index in pixels.indices) {
            out[yIndex++] = yuvY(pixels[index])
        }
        val chromaStart = WIDTH * HEIGHT
        if (colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar) {
            var outIndex = chromaStart
            for (y in 0 until HEIGHT step 2) {
                for (x in 0 until WIDTH step 2) {
                    out[outIndex++] = yuvChroma(pixels, x, y, wantU = true)
                    out[outIndex++] = yuvChroma(pixels, x, y, wantU = false)
                }
            }
        } else {
            val quarter = WIDTH * HEIGHT / 4
            var uIndex = chromaStart
            var vIndex = chromaStart + quarter
            for (y in 0 until HEIGHT step 2) {
                for (x in 0 until WIDTH step 2) {
                    out[uIndex++] = yuvChroma(pixels, x, y, wantU = true)
                    out[vIndex++] = yuvChroma(pixels, x, y, wantU = false)
                }
            }
        }
    }

    private fun yuvY(color: Int): Byte {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16)
            .coerceIn(0, 255).toByte()
    }

    private fun yuvChroma(pixels: IntArray, x: Int, y: Int, wantU: Boolean): Byte {
        var r = 0
        var g = 0
        var b = 0
        for (dy in 0..1) {
            val row = (y + dy).coerceAtMost(HEIGHT - 1) * WIDTH
            for (dx in 0..1) {
                val color = pixels[row + (x + dx).coerceAtMost(WIDTH - 1)]
                r += (color shr 16) and 0xFF
                g += (color shr 8) and 0xFF
                b += color and 0xFF
            }
        }
        r /= 4
        g /= 4
        b /= 4
        val value = if (wantU) {
            ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
        } else {
            ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
        }
        return value.coerceIn(0, 255).toByte()
    }

    private data class Center(val x: Double, val y: Double)

    /** A frame's projection: [x]/[y] are max-zoom world pixels, [scale] is 1 at max zoom. */
    private data class Camera(
        val x: Double,
        val y: Double,
        val scale: Double,
        val zoom: Double,
    )

    private data class TileId(val z: Int, val x: Int, val y: Int)

    private data class TilePlacement(val id: TileId, val drawX: Int)

    private class FrameRenderer(
        private val trip: Trip,
        points: List<TrackPoint>,
        private val speeds: DoubleArray,
        modeLabel: String,
        private val z: Int,
        private val plan: TripVideoPlan,
        private val bitmap: Bitmap,
    ) {
        private val worldPx = TILE_PX * (1 shl z)
        private val times = LongArray(points.size) { points[it].t }
        private val worldXs = DoubleArray(points.size) {
            MapCamera.worldX(points[it].at.lon, worldPx)
        }
        private val worldYs = DoubleArray(points.size) {
            MapCamera.worldY(points[it].at.lat, worldPx)
        }
        private val fullPath = Path()
        private val traveledPath = Path()
        private val screen = Canvas(bitmap)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tilePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val boldText = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        private val regularText = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        private val missIds = ArrayList<TileId>()
        val start = points.first().t
        val end = points.last().t
        private val totalMs = (end - start).coerceAtLeast(0L)
        private val durationText = formatDuration(totalMs)
        private val distanceText = formatDistanceShort(trip.distanceM)
        private val modeText = modeLabel

        /** One dial range for the whole clip, so the gauge never rescales mid-replay. */
        private val gaugeMaxKmh = speedGaugeMaxKmh(speeds.maxOrNull() ?: 0.0)

        /** The closing shot centres the route's bounding box between the panels. */
        private val overviewCenter = Center(
            x = ((worldXs.minOrNull() ?: 0.0) + (worldXs.maxOrNull() ?: 0.0)) / 2.0,
            y = ((worldYs.minOrNull() ?: 0.0) + (worldYs.maxOrNull() ?: 0.0)) / 2.0,
        )
        private val overviewZoom = tripVideoOverviewZoom(
            maxZoom = z,
            spanXPx = (worldXs.maxOrNull() ?: 0.0) - (worldXs.minOrNull() ?: 0.0),
            spanYPx = (worldYs.maxOrNull() ?: 0.0) - (worldYs.minOrNull() ?: 0.0),
            halfWidthPx = WIDTH / 2.0 - OVERVIEW_MARGIN_PX,
            halfHeightPx = MAP_CENTER_Y - OVERVIEW_TOP_CLEARANCE_PX,
        )
        private val overviewScale = 2.0.pow(overviewZoom - z)

        /** Playback rate badge drawn in the header when the user asks for it. */
        private val multiplierBadge: String? = if (plan.showMultiplier) {
            formatTripVideoMultiplier(
                tripVideoPlaybackMultiplier((end - start).coerceAtLeast(0L), plan.movingMs),
            ) + "×"
        } else {
            null
        }

        /** Every tile any frame of the clip can see, in visit order. */
        fun neededTiles(frameCount: Int): Set<TileId> {
            val needed = LinkedHashSet<TileId>()
            for (frame in 0 until frameCount) {
                val atMs = plan.atMs(start, end, frame)
                for (placement in tilesAround(cameraAt(atMs, frame))) needed += placement.id
            }
            return needed
        }

        suspend fun draw(atMs: Long, frame: Int, progress: Float, store: TileStore?) {
            val camera = cameraAt(atMs, frame)
            screen.drawColor(BACKGROUND)
            if (store != null) drawTiles(camera, store) else drawGrid()
            drawShade()
            drawRoutes(camera, atMs)
            drawOverlay(atMs, progress, speedAt(atMs))
        }

        /**
         * The camera is pinned to the marker for the whole middle of the clip.
         * During the closing overview it blends the *world window* between the
         * follow shot and the full-route shot, so panning and zooming share one
         * timeline instead of panning first and zooming afterwards.
         */
        private fun cameraAt(atMs: Long, frame: Int): Camera {
            val follow = centerAt(atMs)
            val progress = plan.overviewProgress(frame)
                ?: return Camera(follow.x, follow.y, 1.0, z.toDouble())
            val eased = tripVideoOverviewEase(progress)
            val scale = tripVideoOverviewScale(eased, overviewScale)
            return Camera(
                x = follow.x + (overviewCenter.x - follow.x) * eased,
                y = follow.y + (overviewCenter.y - follow.y) * eased,
                scale = scale,
                zoom = z + log2(scale),
            )
        }

        /** Tiles are drawn at the next deeper integer zoom and scaled down. */
        private fun tileLevel(camera: Camera): Int =
            ceil(camera.zoom).toInt().coerceIn(0, z)

        private fun levelCenter(camera: Camera, level: Int): Center {
            val ratio = 2.0.pow(z - level)
            return Center(camera.x / ratio, camera.y / ratio)
        }

        private fun levelScale(camera: Camera, level: Int): Double =
            2.0.pow(camera.zoom - level)

        private fun centerAt(atMs: Long): Center {
            val index = segmentIndex(atMs)
            if (atMs <= times.first()) return Center(worldXs[0], worldYs[0])
            if (atMs >= times.last() || index >= times.lastIndex) {
                return Center(worldXs.last(), worldYs.last())
            }
            val span = (times[index + 1] - times[index]).coerceAtLeast(1L)
            val fraction = ((atMs - times[index]).toDouble() / span).coerceIn(0.0, 1.0)
            return Center(
                worldXs[index] + (worldXs[index + 1] - worldXs[index]) * fraction,
                worldYs[index] + (worldYs[index + 1] - worldYs[index]) * fraction,
            )
        }

        private fun speedAt(atMs: Long): Double {
            if (atMs <= times.first()) return speeds.getOrElse(0) { 0.0 }
            val index = segmentIndex(atMs)
            if (atMs >= times.last() || index >= times.lastIndex) {
                return speeds.getOrElse(times.lastIndex) { 0.0 }
            }
            val span = (times[index + 1] - times[index]).coerceAtLeast(1L)
            val fraction = ((atMs - times[index]).toDouble() / span).coerceIn(0.0, 1.0)
            val from = speeds.getOrElse(index) { 0.0 }
            val to = speeds.getOrElse(index + 1) { 0.0 }
            return from + (to - from) * fraction
        }

        private fun tilesAround(camera: Camera): List<TilePlacement> {
            val level = tileLevel(camera)
            val worldTiles = 1 shl level
            val scale = levelScale(camera, level)
            val center = levelCenter(camera, level)
            val centerTileX = center.x / TILE_PX
            val centerTileY = center.y / TILE_PX
            val halfCols = WIDTH / (2.0 * TILE_PX * scale)
            val rowsAbove = MAP_CENTER_Y / (TILE_PX * scale)
            val rowsBelow = (HEIGHT - MAP_CENTER_Y) / (TILE_PX * scale)
            val minX = floor(centerTileX - halfCols).toInt() - 1
            val maxX = floor(centerTileX + halfCols).toInt() + 1
            val minY = floor(centerTileY - rowsAbove).toInt() - 1
            val maxY = floor(centerTileY + rowsBelow).toInt() + 1
            return buildList {
                for (ty in minY..maxY) {
                    if (ty < 0 || ty >= worldTiles) continue
                    for (tx in minX..maxX) {
                        val wrapped = ((tx % worldTiles) + worldTiles) % worldTiles
                        add(TilePlacement(TileId(level, wrapped, ty), tx))
                    }
                }
            }
        }

        private suspend fun drawTiles(camera: Camera, store: TileStore) {
            val level = tileLevel(camera)
            val scale = levelScale(camera, level)
            val center = levelCenter(camera, level)
            val tilePx = TILE_PX * scale
            val placements = tilesAround(camera)
            missIds.clear()
            for (placement in placements) {
                val id = placement.id
                if (store.peek(id.z, id.x, id.y) == null) missIds += id
            }
            if (missIds.isNotEmpty()) {
                // All misses are already on disk; decode them together so a
                // long fast-moving clip does not decode 30 tiles serially.
                coroutineScope {
                    missIds.map { id ->
                        async(Dispatchers.IO) { store.loadCached(id.z, id.x, id.y) }
                    }.awaitAll()
                }
            }
            var drawn = false
            for (placement in placements) {
                val id = placement.id
                val tile = store.peek(id.z, id.x, id.y) ?: continue
                val left = (placement.drawX * TILE_PX - center.x) * scale + WIDTH / 2.0
                val top = (id.y * TILE_PX - center.y) * scale + MAP_CENTER_Y
                screen.drawBitmap(
                    tile.asAndroidBitmap(),
                    null,
                    RectF(
                        left.toFloat(),
                        top.toFloat(),
                        (left + tilePx + 1.0).toFloat(),
                        (top + tilePx + 1.0).toFloat(),
                    ),
                    tilePaint,
                )
                drawn = true
            }
            if (drawn) {
                // Slightly darken the map so the route keeps its contrast.
                paint.color = 0x33000000
                paint.style = Paint.Style.FILL
                screen.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), paint)
            } else {
                drawGrid()
            }
        }

        private fun drawGrid() {
            paint.color = 0x334D6B8A
            paint.strokeWidth = 1f
            paint.style = Paint.Style.STROKE
            var x = 0f
            while (x < WIDTH) {
                screen.drawLine(x, 0f, x, HEIGHT.toFloat(), paint)
                x += 64f
            }
            var y = 0f
            while (y < HEIGHT) {
                screen.drawLine(0f, y, WIDTH.toFloat(), y, paint)
                y += 64f
            }
        }

        private fun drawShade() {
            val top = Paint().apply {
                shader = LinearGradient(
                    0f, 0f, 0f, 260f,
                    intArrayOf(0xD90A101C.toInt(), 0x000A101C),
                    null,
                    Shader.TileMode.CLAMP,
                )
            }
            screen.drawRect(0f, 0f, WIDTH.toFloat(), 260f, top)
            val bottom = Paint().apply {
                shader = LinearGradient(
                    0f, HEIGHT - 240f, 0f, HEIGHT.toFloat(),
                    intArrayOf(0x000A101C, 0xD90A101C.toInt()),
                    null,
                    Shader.TileMode.CLAMP,
                )
            }
            screen.drawRect(0f, HEIGHT - 240f, WIDTH.toFloat(), HEIGHT.toFloat(), bottom)
        }

        private fun drawRoutes(camera: Camera, atMs: Long) {
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND

            // The route keeps its on-screen width while the closing overview
            // zooms out; scaling it down too would make it invisible.
            buildVisiblePath(fullPath, camera, 0, worldXs.lastIndex)
            paint.color = 0x66000000
            paint.strokeWidth = 13f
            screen.drawPath(fullPath, paint)
            paint.color = 0x664C8DFF
            paint.strokeWidth = 5f
            screen.drawPath(fullPath, paint)

            val index = segmentIndex(atMs)
            val reachedMarker = buildVisiblePath(traveledPath, camera, 0, index)
            val marker = centerAt(atMs)
            val markerX = ((marker.x - camera.x) * camera.scale + WIDTH / 2.0).toFloat()
            val markerY = ((marker.y - camera.y) * camera.scale + MAP_CENTER_Y).toFloat()
            if (reachedMarker) {
                traveledPath.lineTo(markerX, markerY)
            }

            paint.color = 0x77000000
            paint.strokeWidth = 15f
            screen.drawPath(traveledPath, paint)
            paint.color = ACCENT
            paint.strokeWidth = 7f
            screen.drawPath(traveledPath, paint)

            // The follow camera pins the marker to the screen centre; during
            // the closing overview it drifts with the route instead.
            paint.style = Paint.Style.FILL
            paint.color = 0x33FFD166
            screen.drawCircle(markerX, markerY, (34.0 * camera.scale).toFloat().coerceAtLeast(10f), paint)
            paint.color = Color.WHITE
            screen.drawCircle(markerX, markerY, (13.0 * camera.scale).toFloat().coerceAtLeast(4f), paint)
            paint.color = ACCENT
            screen.drawCircle(markerX, markerY, (8.0 * camera.scale).toFloat().coerceAtLeast(3f), paint)
        }

        /**
         * Projects the points in [from]..[to] through [camera]. Points far
         * outside the viewport are skipped and break the path, so at max zoom
         * a long trip still hands the canvas only the handful of segments that
         * are actually on screen. Returns whether the last point was kept.
         */
        private fun buildVisiblePath(path: Path, camera: Camera, from: Int, to: Int): Boolean {
            path.rewind()
            if (from > to) return false
            val margin = 400.0
            var started = false
            for (i in from..to) {
                val sx = (worldXs[i] - camera.x) * camera.scale + WIDTH / 2.0
                val sy = (worldYs[i] - camera.y) * camera.scale + MAP_CENTER_Y
                if (sx < -margin || sx > WIDTH + margin || sy < -margin || sy > HEIGHT + margin) {
                    started = false
                    continue
                }
                if (started) {
                    path.lineTo(sx.toFloat(), sy.toFloat())
                } else {
                    path.moveTo(sx.toFloat(), sy.toFloat())
                    started = true
                }
            }
            return started
        }

        private fun segmentIndex(atMs: Long): Int {
            if (atMs <= times.first()) return 0
            if (atMs >= times.last()) return times.lastIndex
            var low = 0
            var high = times.lastIndex
            while (low < high) {
                val mid = (low + high + 1) / 2
                if (times[mid] <= atMs) low = mid else high = mid - 1
            }
            return low
        }

        private fun drawOverlay(atMs: Long, progress: Float, speedMps: Double) {
            val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xC70B1220.toInt()
                style = Paint.Style.FILL
            }
            screen.drawRoundRect(RectF(28f, 30f, WIDTH - 28f, 198f), 26f, 26f, panel)
            screen.drawRoundRect(RectF(28f, HEIGHT - 154f, WIDTH - 28f, HEIGHT - 30f), 26f, 26f, panel)

            textPaint.textAlign = Paint.Align.LEFT
            textPaint.typeface = boldText
            textPaint.color = 0xFF7FB6FF.toInt()
            textPaint.textSize = 21f
            screen.drawText("MAP OF TIME", 56f, 76f, textPaint)

            textPaint.color = Color.WHITE
            textPaint.textSize = 38f
            screen.drawText(formatDateTimeSeconds(atMs), 56f, 128f, textPaint)

            textPaint.typeface = regularText
            textPaint.color = 0xFFB9C6DA.toInt()
            textPaint.textSize = 22f
            screen.drawText("$modeText  ·  $distanceText", 56f, 168f, textPaint)

            if (multiplierBadge != null) {
                textPaint.textAlign = Paint.Align.RIGHT
                textPaint.typeface = boldText
                textPaint.color = ACCENT
                textPaint.textSize = 28f
                screen.drawText(multiplierBadge, WIDTH - 56f, 78f, textPaint)
            }

            textPaint.textAlign = Paint.Align.RIGHT
            textPaint.typeface = boldText
            textPaint.color = ACCENT
            textPaint.textSize = 22f
            screen.drawText("${(progress * 100).roundToInt()}%", WIDTH - 56f, 128f, textPaint)

            textPaint.typeface = regularText
            textPaint.color = 0xFFB9C6DA.toInt()
            textPaint.textSize = 19f
            screen.drawText("${formatDuration((atMs - start).coerceAtLeast(0L))} / $durationText", WIDTH - 56f, 168f, textPaint)

            // A thin timeline at the bottom makes the clip feel like a replay.
            paint.style = Paint.Style.FILL
            paint.color = 0x334D6B8A
            screen.drawRoundRect(RectF(56f, HEIGHT - 78f, WIDTH - 56f, HEIGHT - 72f), 3f, 3f, paint)
            paint.color = ACCENT
            screen.drawRoundRect(
                RectF(56f, HEIGHT - 78f, 56f + (WIDTH - 112f) * progress.coerceIn(0f, 1f), HEIGHT - 72f),
                3f,
                3f,
                paint,
            )

            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = 0x99FFFFFF.toInt()
            textPaint.textSize = 17f
            screen.drawText("map-of-time", 56f, HEIGHT - 102f, textPaint)
            textPaint.textAlign = Paint.Align.RIGHT
            screen.drawText(
                formatDuration((times.last() - times.first()).coerceAtLeast(0L)),
                WIDTH - 56f,
                HEIGHT - 102f,
                textPaint,
            )

            drawSpeedGauge(speedMps)
        }

        /**
         * A round speed dial above the bottom bar: the trip's smoothed speed
         * fills a 240° arc, with the number inside. The scale comes from
         * [gaugeMaxKmh], so it does not jump between frames.
         */
        private fun drawSpeedGauge(speedMps: Double) {
            val cx = WIDTH - 120f
            val cy = HEIGHT - 340f
            val radius = 76f
            val stroke = 9f
            val oval = RectF(cx - radius, cy - radius, cx + radius, cy + radius)

            paint.style = Paint.Style.FILL
            paint.color = 0xC70B1220.toInt()
            screen.drawCircle(cx, cy, radius, paint)

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = stroke
            paint.strokeCap = Paint.Cap.ROUND
            paint.color = 0x334D6B8A
            screen.drawArc(oval, GAUGE_START_ANGLE, GAUGE_SWEEP_ANGLE, false, paint)

            val kmh = (speedMps.coerceAtLeast(0.0) * 3.6).coerceAtMost(gaugeMaxKmh)
            val fraction = (kmh / gaugeMaxKmh).toFloat().coerceIn(0f, 1f)
            if (fraction > 0f) {
                paint.color = ACCENT
                screen.drawArc(oval, GAUGE_START_ANGLE, GAUGE_SWEEP_ANGLE * fraction, false, paint)
            }

            paint.strokeWidth = 4f
            paint.color = 0xFF7FB6FF.toInt()
            for (i in 0..4) {
                val angle = Math.toRadians((GAUGE_START_ANGLE + GAUGE_SWEEP_ANGLE * i / 4f).toDouble())
                val dx = cos(angle).toFloat()
                val dy = sin(angle).toFloat()
                screen.drawLine(
                    cx + dx * (radius - stroke - 2f),
                    cy + dy * (radius - stroke - 2f),
                    cx + dx * (radius - stroke - 12f),
                    cy + dy * (radius - stroke - 12f),
                    paint,
                )
            }

            textPaint.textAlign = Paint.Align.CENTER
            textPaint.typeface = boldText
            textPaint.color = Color.WHITE
            textPaint.textSize = 30f
            screen.drawText(formatSpeedValueKmh(speedMps), cx, cy + 10f, textPaint)
            textPaint.typeface = regularText
            textPaint.color = 0xFFB9C6DA.toInt()
            textPaint.textSize = 15f
            screen.drawText("km/h", cx, cy + 32f, textPaint)
        }

        private companion object {
            const val BACKGROUND = 0xFF0B1220.toInt()
            const val ACCENT = 0xFFFFD166.toInt()
            const val GAUGE_START_ANGLE = 150f
            const val GAUGE_SWEEP_ANGLE = 240f
            const val OVERVIEW_MARGIN_PX = 56.0
            const val OVERVIEW_TOP_CLEARANCE_PX = 240.0
        }
    }
}
