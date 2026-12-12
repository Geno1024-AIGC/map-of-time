package com.geno1024.ai.mapoftime.ui.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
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
import com.geno1024.ai.mapoftime.core.Bounds
import com.geno1024.ai.mapoftime.core.Gcj
import com.geno1024.ai.mapoftime.core.Geo
import com.geno1024.ai.mapoftime.core.LatLon
import com.geno1024.ai.mapoftime.core.MapCamera
import com.geno1024.ai.mapoftime.core.TrackPoint
import com.geno1024.ai.mapoftime.data.SettingsSnapshot
import com.geno1024.ai.mapoftime.data.Trip
import com.geno1024.ai.mapoftime.ui.formatDateTimeSeconds
import com.geno1024.ai.mapoftime.ui.formatDistanceShort
import com.geno1024.ai.mapoftime.ui.formatDuration
import com.geno1024.ai.mapoftime.ui.map.TileStore
import com.geno1024.ai.mapoftime.ui.map.tileFolderName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Renders a trip into a short, silent MP4: the route draws itself while the
 * clock advances from the first fix to the last, then the file is handed to the
 * share sheet straight from the app cache.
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
    /** The overlay panels cover the top and bottom; keep the route between them. */
    private const val TOP_INSET = 220.0
    private const val BOTTOM_INSET = 260.0

    suspend fun export(
        context: Context,
        trip: Trip,
        points: List<TrackPoint>,
        settings: SettingsSnapshot,
        modeLabel: String,
        onProgress: suspend (Float) -> Unit = {},
    ): File = withContext(Dispatchers.Default) {
        require(points.size >= 2) { "A video needs at least two fixes" }
        val directory = File(context.cacheDir, "exports").apply { mkdirs() }
        pruneOldExports(directory)
        val output = File(directory, "trip-video-${trip.id}-${System.currentTimeMillis()}.mp4")
        try {
            render(context, trip, points, settings, modeLabel, output, onProgress)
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
        output: File,
        onProgress: suspend (Float) -> Unit,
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
        val bounds = Geo.bounds(displayPoints.map { it.at }) ?: throw IllegalArgumentException("No bounds")
        val camera = cameraFor(bounds, settings.basemap)
        val tiles = loadTiles(context, settings, camera)
        val frames = tripVideoFrameCount().coerceAtLeast(2)
        val start = points.first().t
        val end = points.last().t
        val bitmap = createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        try {
            val renderer = FrameRenderer(trip, displayPoints, modeLabel, camera, bitmap, tiles)
            encode(output, frames) { frame ->
                val atMs = tripVideoAtMs(start, end, frame, frames)
                renderer.draw(atMs, frame.toFloat() / (frames - 1))
                onProgress((frame + 1).toFloat() / frames)
                bitmap
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun cameraFor(bounds: Bounds, basemap: Basemap): Camera {
        val world = TILE_PX
        val widthAtZero = abs(
            MapCamera.worldX(bounds.maxLon, world) - MapCamera.worldX(bounds.minLon, world),
        )
        val heightAtZero = abs(
            MapCamera.worldY(bounds.maxLat, world) - MapCamera.worldY(bounds.minLat, world),
        )
        val fitX = if (widthAtZero > 1e-9) ln(WIDTH * 0.84 / widthAtZero) / ln(2.0) else 18.0
        val usableHeight = HEIGHT - TOP_INSET - BOTTOM_INSET
        val fitY = if (heightAtZero > 1e-9) ln(usableHeight / heightAtZero) / ln(2.0) else 18.0
        val maxZoom = basemap.maxZoom.toDouble()
        val zoom = min(fitX, fitY).coerceIn(2.0, maxZoom)
        val z = floor(zoom).toInt().coerceIn(2, basemap.maxZoom)
        return Camera(center = bounds.center, z = z, scale = 2.0.pow(zoom - z))
    }

    private suspend fun loadTiles(
        context: Context,
        settings: SettingsSnapshot,
        camera: Camera,
    ): Map<TileKey, Bitmap> {
        if (!settings.mapTiles) return emptyMap()
        val template = settings.basemap.tileTemplate ?: settings.customTileUrl
        if (template.isBlank()) return emptyMap()
        val store = TileStore(
            context,
            settings.basemap,
            settings.customTileUrl,
            tileFolderName(settings.basemap, template),
        )
        // A tile server that never answers must not block the export forever;
        // falling back to the plain background is better than no video at all.
        return withTimeoutOrNull(30_000) {
            coroutineScope {
                visibleKeys(camera).map { key ->
                    async {
                        store.load(key.z, key.x, key.y)?.let { key to it.asAndroidBitmap() }
                    }
                }.awaitAll().filterNotNull().toMap()
            }
        } ?: emptyMap()
    }

    private fun visibleKeys(camera: Camera): List<TileKey> {
        val worldTiles = 1 shl camera.z
        val halfCols = WIDTH / (2.0 * TILE_PX * camera.scale)
        val halfRows = HEIGHT / (2.0 * TILE_PX * camera.scale)
        val centerTileX = lonToTile(camera.center.lon, worldTiles)
        val centerTileY = latToTile(camera.center.lat, worldTiles)
        val minX = floor(centerTileX - halfCols).toInt() - 1
        val maxX = (centerTileX + halfCols).toInt() + 1
        val minY = floor(centerTileY - halfRows).toInt() - 1
        val maxY = (centerTileY + halfRows).toInt() + 1
        return buildList {
            for (ty in minY..maxY) {
                if (ty < 0 || ty >= worldTiles) continue
                for (tx in minX..maxX) {
                    val wrapped = ((tx % worldTiles) + worldTiles) % worldTiles
                    add(TileKey(camera.z, wrapped, ty, tx))
                }
            }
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

    private data class Camera(
        val center: LatLon,
        val z: Int,
        val scale: Double,
    ) {
        val worldPx: Double = TILE_PX * (1 shl z)
        val centerWorldX: Double = MapCamera.worldX(center.lon, worldPx)
        val centerWorldY: Double = MapCamera.worldY(center.lat, worldPx)

        fun project(point: LatLon): PointF = PointF(
            ((MapCamera.worldX(point.lon, worldPx) - centerWorldX) * scale + WIDTH / 2.0).toFloat(),
            ((MapCamera.worldY(point.lat, worldPx) - centerWorldY) * scale + HEIGHT / 2.0).toFloat(),
        )
    }

    private data class TileKey(val z: Int, val x: Int, val y: Int, val drawX: Int)

    private fun lonToTile(lon: Double, worldTiles: Int): Double =
        (lon + 180.0) / 360.0 * worldTiles

    private fun latToTile(lat: Double, worldTiles: Int): Double =
        Geo.mercatorY(lat) * worldTiles

    private class FrameRenderer(
        private val trip: Trip,
        points: List<TrackPoint>,
        modeLabel: String,
        private val camera: Camera,
        private val bitmap: Bitmap,
        private val tiles: Map<TileKey, Bitmap>,
    ) {
        private val times = LongArray(points.size) { points[it].t }
        private val xs = FloatArray(points.size)
        private val ys = FloatArray(points.size)
        private val fullPath = Path()
        private val traveledPath = Path()
        private val screen = Canvas(bitmap)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tilePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val boldText = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        private val regularText = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        private val start = points.first().t
        private val end = points.last().t
        private val totalMs = (end - start).coerceAtLeast(0L)
        private val durationText = formatDuration(totalMs)
        private val distanceText = formatDistanceShort(trip.distanceM)
        private val modeText = modeLabel

        init {
            points.forEachIndexed { index, point ->
                val projected = camera.project(point.at)
                xs[index] = projected.x
                ys[index] = projected.y
                if (index == 0) {
                    fullPath.moveTo(projected.x, projected.y)
                } else {
                    fullPath.lineTo(projected.x, projected.y)
                }
            }
        }

        fun draw(atMs: Long, progress: Float) {
            screen.drawColor(BACKGROUND)
            drawTiles()
            drawGridIfNeeded()
            drawShade()
            drawRoutes(atMs)
            drawOverlay(atMs, progress)
        }

        private fun drawTiles() {
            if (tiles.isEmpty()) return
            val tileSize = TILE_PX * camera.scale
            for ((key, tile) in tiles) {
                val left = ((key.drawX * TILE_PX - camera.centerWorldX) * camera.scale + WIDTH / 2.0).toFloat()
                val top = ((key.y * TILE_PX - camera.centerWorldY) * camera.scale + HEIGHT / 2.0).toFloat()
                // A one-pixel overlap hides hairline seams between scaled tiles.
                screen.drawBitmap(
                    tile,
                    null,
                    RectF(left, top, left + tileSize.toFloat() + 1f, top + tileSize.toFloat() + 1f),
                    tilePaint,
                )
            }
            // Some tiles may be missing; a light wash keeps the route readable.
            paint.color = 0x33000000
            paint.style = Paint.Style.FILL
            screen.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), paint)
        }

        private fun drawGridIfNeeded() {
            if (tiles.isNotEmpty()) return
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

        private fun drawRoutes(atMs: Long) {
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND

            paint.color = 0x66000000
            paint.strokeWidth = 13f
            screen.drawPath(fullPath, paint)
            paint.color = 0x664C8DFF
            paint.strokeWidth = 5f
            screen.drawPath(fullPath, paint)

            val marker = markerAt(atMs)
            val index = segmentIndex(atMs)
            traveledPath.rewind()
            traveledPath.moveTo(xs[0], ys[0])
            for (i in 1..index) traveledPath.lineTo(xs[i], ys[i])
            if (index < times.lastIndex) traveledPath.lineTo(marker.x, marker.y)

            paint.color = 0x77000000
            paint.strokeWidth = 15f
            screen.drawPath(traveledPath, paint)
            paint.color = ACCENT
            paint.strokeWidth = 7f
            screen.drawPath(traveledPath, paint)

            paint.style = Paint.Style.FILL
            paint.color = 0x33FFD166
            screen.drawCircle(marker.x, marker.y, 34f, paint)
            paint.color = Color.WHITE
            screen.drawCircle(marker.x, marker.y, 13f, paint)
            paint.color = ACCENT
            screen.drawCircle(marker.x, marker.y, 8f, paint)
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

        private fun markerAt(atMs: Long): PointF {
            val index = segmentIndex(atMs)
            if (atMs <= times.first()) return PointF(xs[0], ys[0])
            if (atMs >= times.last()) return PointF(xs.last(), ys.last())
            if (index >= times.lastIndex) return PointF(xs.last(), ys.last())
            val span = (times[index + 1] - times[index]).coerceAtLeast(1L)
            val fraction = ((atMs - times[index]).toDouble() / span).coerceIn(0.0, 1.0)
            return PointF(
                (xs[index] + (xs[index + 1] - xs[index]) * fraction).toFloat(),
                (ys[index] + (ys[index + 1] - ys[index]) * fraction).toFloat(),
            )
        }

        private fun drawOverlay(atMs: Long, progress: Float) {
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
            screen.drawText("$modeText  ·  $distanceText  ·  $durationText", 56f, 168f, textPaint)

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
        }

        private companion object {
            const val BACKGROUND = 0xFF0B1220.toInt()
            const val ACCENT = 0xFFFFD166.toInt()
        }
    }
}
