package com.geno1024.ai.mapoftime.data

import com.geno1024.ai.mapoftime.core.Basemap
import com.geno1024.ai.mapoftime.core.HolidayBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class BackupSettingsTest {
    @Test
    fun settingsSurviveARoundTrip() {
        val original = BackupSettings(
            appMode = AppMode.GRAPH,
            osmMatching = false,
            mapTiles = false,
            basemap = Basemap.CUSTOM,
            overpassEndpoint = "https://example.test/overpass",
            customTileUrl = "https://tiles.test/{z}/{x}/{y}.png",
            customTilesGcj02 = true,
            osmCacheDays = 30,
            junctionSnapMeters = 45,
            includePartial = true,
            updateMirrorPrefix = "https://ghfast.top",
            customHolidays = listOf(
                HolidayBlock(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 7)),
            ),
            customWorkdays = setOf(LocalDate.of(2026, 10, 10)),
        )

        val parsed = BackupSettings.parse(original.toJson())

        assertEquals(original, parsed)
    }

    @Test
    fun restoringKeepsTheUpdateBookkeepingOfThisInstall() {
        val saved = BackupSettings(appMode = AppMode.GRAPH, osmCacheDays = 30)
        val current = SettingsSnapshot(
            appMode = AppMode.CLASSIC,
            osmCacheDays = 120,
            lastUpdateCheckAt = 123456789L,
            dismissedVersion = "0.1.219.344.adf724a2",
        )

        val next = saved.applyTo(current)

        assertEquals(AppMode.GRAPH, next.appMode)
        assertEquals(30, next.osmCacheDays)
        assertEquals(123456789L, next.lastUpdateCheckAt)
        assertEquals("0.1.219.344.adf724a2", next.dismissedVersion)
    }

    @Test
    fun missingSettingsAreNotABackup() {
        assertNull(BackupSettings.parse(null))
    }

    @Test
    fun outOfRangeValuesAreClampedOnRead() {
        val parsed = BackupSettings.parse(
            org.json.JSONObject()
                .put("osmCacheDays", -5)
                .put("junctionSnapMeters", 500),
        )!!

        assertEquals(0, parsed.osmCacheDays)
        assertEquals(60, parsed.junctionSnapMeters)
    }
}
