package com.geno1024.ai.mapoftime.data

import com.geno1024.ai.mapoftime.core.Basemap
import com.geno1024.ai.mapoftime.core.HolidayBlock
import com.geno1024.ai.mapoftime.core.formatHolidayBlocks
import com.geno1024.ai.mapoftime.core.parseHolidayBlocks
import com.geno1024.ai.mapoftime.core.parseHolidayDates
import com.geno1024.ai.mapoftime.osm.OverpassClient
import com.geno1024.ai.mapoftime.update.Mirrors
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * The preferences that travel with a complete backup.
 *
 * Update bookkeeping is intentionally absent: the last check timestamp and the
 * dismissed version describe one install, and carrying them to a fresh phone
 * would either suppress a real update or force an unnecessary check.
 */
data class BackupSettings(
    val appMode: AppMode = AppMode.CLASSIC,
    val osmMatching: Boolean = true,
    val mapTiles: Boolean = true,
    val basemap: Basemap = Basemap.OSM,
    val overpassEndpoint: String = OverpassClient.DEFAULT_ENDPOINT,
    val customTileUrl: String = Basemap.OSM.tileTemplate.orEmpty(),
    val customTilesGcj02: Boolean = false,
    val osmCacheDays: Int = 120,
    val junctionSnapMeters: Int = 30,
    val includePartial: Boolean = false,
    val updateMirrorPrefix: String = "",
    val customHolidays: List<HolidayBlock> = emptyList(),
    val customWorkdays: Set<LocalDate> = emptySet(),
) {
    /** Applies the backed-up values while leaving this install's update bookkeeping alone. */
    fun applyTo(current: SettingsSnapshot): SettingsSnapshot = current.copy(
        appMode = appMode,
        osmMatching = osmMatching,
        mapTiles = mapTiles,
        basemap = basemap,
        overpassEndpoint = overpassEndpoint,
        customTileUrl = customTileUrl,
        customTilesGcj02 = customTilesGcj02,
        osmCacheDays = osmCacheDays,
        junctionSnapMeters = junctionSnapMeters,
        includePartial = includePartial,
        updateMirrorPrefix = updateMirrorPrefix,
        customHolidays = customHolidays,
        customWorkdays = customWorkdays,
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("appMode", appMode.id)
        put("osmMatching", osmMatching)
        put("mapTiles", mapTiles)
        put("basemap", basemap.id)
        put("overpassEndpoint", overpassEndpoint)
        put("customTileUrl", customTileUrl)
        put("customTilesGcj02", customTilesGcj02)
        put("osmCacheDays", osmCacheDays)
        put("junctionSnapMeters", junctionSnapMeters)
        put("includePartial", includePartial)
        put("updateMirrorPrefix", updateMirrorPrefix)
        put("customHolidays", formatHolidayBlocks(customHolidays))
        put("customWorkdays", JSONArray(customWorkdays.map { it.toString() }.sorted()))
    }

    companion object {
        fun from(settings: SettingsSnapshot): BackupSettings = BackupSettings(
            appMode = settings.appMode,
            osmMatching = settings.osmMatching,
            mapTiles = settings.mapTiles,
            basemap = settings.basemap,
            overpassEndpoint = settings.overpassEndpoint,
            customTileUrl = settings.customTileUrl,
            customTilesGcj02 = settings.customTilesGcj02,
            osmCacheDays = settings.osmCacheDays,
            junctionSnapMeters = settings.junctionSnapMeters,
            includePartial = settings.includePartial,
            updateMirrorPrefix = settings.updateMirrorPrefix,
            customHolidays = settings.customHolidays,
            customWorkdays = settings.customWorkdays,
        )

        fun parse(objectValue: JSONObject?): BackupSettings? {
            if (objectValue == null) return null
            val customUrl = objectValue.optString("customTileUrl").takeIf { it.isNotBlank() }
            return BackupSettings(
                appMode = AppMode.of(objectValue.optString("appMode")),
                osmMatching = objectValue.optBoolean("osmMatching", true),
                mapTiles = objectValue.optBoolean("mapTiles", true),
                basemap = Basemap.of(objectValue.optString("basemap")),
                overpassEndpoint = objectValue.optString("overpassEndpoint")
                    .takeIf { it.isNotBlank() } ?: OverpassClient.DEFAULT_ENDPOINT,
                customTileUrl = customUrl ?: Basemap.OSM.tileTemplate.orEmpty(),
                customTilesGcj02 = objectValue.optBoolean("customTilesGcj02", false),
                osmCacheDays = objectValue.optInt("osmCacheDays", 120).coerceIn(0, 3650),
                junctionSnapMeters = objectValue.optInt("junctionSnapMeters", 30).coerceIn(10, 60),
                includePartial = objectValue.optBoolean("includePartial", false),
                updateMirrorPrefix = Mirrors.resolve(
                    objectValue.optString("updateMirrorPrefix"),
                ).prefix,
                // A damaged custom calendar should fall back to the shipped one
                // instead of leaving half of the holidays applied.
                customHolidays = parseHolidayBlocks(objectValue.optString("customHolidays")).orEmpty(),
                customWorkdays = parseHolidayWorkdays(objectValue),
            )
        }

        private fun parseHolidayWorkdays(objectValue: JSONObject): Set<LocalDate> {
            val array = objectValue.optJSONArray("customWorkdays")
            if (array != null) {
                return buildSet {
                    for (i in 0 until array.length()) {
                        val text = array.optString(i).trim()
                        if (text.isEmpty()) continue
                        runCatching { LocalDate.parse(text) }.getOrNull()?.let(::add)
                    }
                }
            }
            // Early backups stored the compact "2026-10-01,2026-10-02" string.
            return parseHolidayDates(objectValue.optString("customWorkdays")).orEmpty()
        }
    }
}
