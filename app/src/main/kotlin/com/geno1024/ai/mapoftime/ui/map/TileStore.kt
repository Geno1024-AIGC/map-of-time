package com.geno1024.ai.mapoftime.ui.map

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.geno1024.ai.mapoftime.core.Basemap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** The cache directory a basemap writes into, shared by the map and video export. */
internal fun tileFolderName(basemap: Basemap, customTemplate: String): String =
    if (basemap == Basemap.CUSTOM) {
        "tiles-custom-" + Integer.toHexString(customTemplate.hashCode())
    } else {
        "tiles-" + basemap.id
    }

/**
 * Downloads raster tiles into a small disk cache. Memory is an LRU so panning
 * never decodes the same PNG twice, and the directory is per source so
 * switching basemaps cannot serve one provider's tile under another's name.
 */
internal class TileStore(
    context: Context,
    private val basemap: Basemap,
    private val customTemplate: String,
    folder: String,
) {
    private val cacheDir = File(context.cacheDir, folder)
    private val memory = object : LruCache<String, ImageBitmap>(64) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = 1
    }
    private val semaphore = Semaphore(4)

    suspend fun load(z: Int, x: Int, y: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val key = "$z/$x/$y"
        memory.get(key)?.let { return@withContext it }
        val file = File(cacheDir, "$z/$x/$y.png")
        val bytes = if (file.isFile && file.length() > 0) {
            runCatching { file.readBytes() }.getOrNull()
        } else {
            semaphore.withPermit { download(z, x, y, file) }
        }
        if (bytes == null || bytes.isEmpty()) return@withContext null
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@withContext null
        bitmap.asImageBitmap().also { memory.put(key, it) }
    }

    private fun download(z: Int, x: Int, y: Int, target: File): ByteArray? {
        val url = basemap.tileUrl(customTemplate, z, x, y)
        if (url.isEmpty()) return null
        return runCatching {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "image/png,image/*")
            }
            try {
                if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
                val bytes = connection.inputStream.use { it.readBytes() }
                if (bytes.size > MAX_TILE_BYTES) return null
                target.parentFile?.mkdirs()
                val temp = File(target.parentFile, "${target.name}.tmp")
                temp.writeBytes(bytes)
                if (!temp.renameTo(target)) temp.delete()
                bytes
            } finally {
                connection.disconnect()
            }
        }.getOrNull()
    }

    private companion object {
        const val USER_AGENT = "map-of-time/0.1 (https://github.com/Geno1024-AIGC/map-of-time)"
        const val MAX_TILE_BYTES = 2 * 1024 * 1024
    }
}
