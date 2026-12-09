package com.geno1024.ai.mapoftime.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.geno1024.ai.mapoftime.R
import com.geno1024.ai.mapoftime.core.Basemap
import com.geno1024.ai.mapoftime.core.HolidayBlock
import com.geno1024.ai.mapoftime.core.Holidays
import com.geno1024.ai.mapoftime.core.parseHolidayBlock
import com.geno1024.ai.mapoftime.core.parseHolidayDates
import com.geno1024.ai.mapoftime.data.AppMode
import com.geno1024.ai.mapoftime.data.DangerCounts
import com.geno1024.ai.mapoftime.data.Trip
import com.geno1024.ai.mapoftime.data.TripStatus
import com.geno1024.ai.mapoftime.track.RecordingPhase
import com.geno1024.ai.mapoftime.update.Mirrors
import com.geno1024.ai.mapoftime.update.UpdateError
import com.geno1024.ai.mapoftime.update.UpdateState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

/** Irreversible actions in the Danger Zone, each with its own confirm. */
private enum class DangerAction {
    POINT_NAMES, PLACES, ROAD_NAMES, TRIPS, ALL;

    fun title(): Int = when (this) {
        POINT_NAMES -> R.string.settings_danger_point_names
        PLACES -> R.string.settings_danger_places
        ROAD_NAMES -> R.string.settings_danger_road_names
        TRIPS -> R.string.settings_danger_trips
        ALL -> R.string.settings_danger_all
    }

    fun confirm(): Int = when (this) {
        POINT_NAMES -> R.string.settings_danger_point_names_confirm
        PLACES -> R.string.settings_danger_places_confirm
        ROAD_NAMES -> R.string.settings_danger_road_names_confirm
        TRIPS -> R.string.settings_danger_trips_confirm
        ALL -> R.string.settings_danger_all_confirm
    }

    fun count(counts: DangerCounts): Int = when (this) {
        POINT_NAMES -> counts.pointNames
        PLACES -> counts.places
        ROAD_NAMES -> counts.roadNames
        TRIPS -> counts.trips
        ALL -> 0
    }
}

@Composable
fun SettingsScreen(
    viewModel: AppViewModel,
    onOpenTripForSplit: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by viewModel.settings.state.collectAsStateWithLifecycle()
    val recording by viewModel.recording.collectAsStateWithLifecycle()
    // Both recording and the short post-processing step write into the trip
    // tables, so restore stays disabled until the recorder is fully idle.
    val recorderBusy = recording.phase != RecordingPhase.IDLE

    var tileCount by remember { mutableStateOf<Int?>(null) }
    var cacheMessage by remember { mutableStateOf<String?>(null) }
    var exportMessage by remember { mutableStateOf<String?>(null) }
    var importMessage by remember { mutableStateOf<String?>(null) }
    var backupMessage by remember { mutableStateOf<String?>(null) }
    var restoreBusy by remember { mutableStateOf(false) }
    /** The selected backup file, waiting for the destructive confirmation. */
    var pendingRestore by remember { mutableStateOf<String?>(null) }
    var dangerCounts by remember { mutableStateOf(DangerCounts()) }
    var dangerMessage by remember { mutableStateOf<String?>(null) }
    var confirmDanger by remember { mutableStateOf<DangerAction?>(null) }
    // Destructive actions stay out of the way until the user asks for them.
    var dangerExpanded by remember { mutableStateOf(false) }
    // Hidden trip surgery: splitting one trip and joining two. The list is
    // loaded from disk when a picker opens, not reused from the dashboard.
    var splitPickerOpen by remember { mutableStateOf(false) }
    var mergePickerOpen by remember { mutableStateOf(false) }
    var toolTrips by remember { mutableStateOf<List<Trip>?>(null) }
    var mergeSelected by remember { mutableStateOf(emptySet<Long>()) }
    var tripToolsBusy by remember { mutableStateOf(false) }
    var tripToolsMessage by remember { mutableStateOf<String?>(null) }
    // Hoisted: reading resources through LocalContext inside a click handler is
    // not configuration-aware and would survive a locale change with stale text.
    val clearedText = stringResource(R.string.settings_cleared)
    val exportErrorText = stringResource(R.string.settings_export_error)
    val exportTitle = stringResource(R.string.settings_export)
    val importErrorText = stringResource(R.string.settings_import_error)
    val importDoneFormat = stringResource(R.string.settings_import_done)
    val backupTitle = stringResource(R.string.settings_backup)
    val backupErrorText = stringResource(R.string.settings_backup_error)
    val restoreErrorText = stringResource(R.string.settings_restore_error)
    val restoreDoneFormat = stringResource(R.string.settings_restore_done)
    val dangerPointDoneFormat = stringResource(R.string.settings_danger_point_names_done)
    val dangerPlacesDoneFormat = stringResource(R.string.settings_danger_places_done)
    val dangerRoadNamesDoneFormat = stringResource(R.string.settings_danger_road_names_done)
    val dangerTripsDoneFormat = stringResource(R.string.settings_danger_trips_done)
    val dangerAllDoneText = stringResource(R.string.settings_danger_all_done)
    val mergeDoneText = stringResource(R.string.settings_trip_tools_merge_done)
    val mergeFailedText = stringResource(R.string.settings_trip_tools_merge_failed)

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            importMessage = null
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    // The grant is per-activity by default; persisting it keeps
                    // the read valid even if this coroutine is slow.
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                    context.contentResolver.openInputStream(uri)
                        ?.bufferedReader()
                        ?.use { it.readText() }
                }.getOrNull()
            }
            if (text == null) {
                importMessage = importErrorText
                return@launch
            }
            val result = runCatching { viewModel.importJson(text) }.getOrNull()
            importMessage = if (result == null) {
                importErrorText
            } else {
                String.format(importDoneFormat, result.tripsAdded, result.tripsSkipped)
            }
        }
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            backupMessage = null
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                    context.contentResolver.openInputStream(uri)
                        ?.bufferedReader()
                        ?.use { it.readText() }
                }.getOrNull()
            }
            if (text == null) {
                backupMessage = restoreErrorText
            } else {
                pendingRestore = text
            }
        }
    }

    LaunchedEffect(Unit) {
        tileCount = viewModel.cachedTileCount()
    }

    // Counts come from the database, not from the cached lists: a dialog must
    // never quote a number that a deletion on another screen has invalidated.
    LaunchedEffect(Unit) {
        dangerCounts = viewModel.dangerCounts()
    }
    val reloadDangerCounts = {
        scope.launch { dangerCounts = viewModel.dangerCounts() }
    }

    Column(modifier.fillMaxSize()) {
        ScreenHeader(title = stringResource(R.string.settings_title))

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // The two shells share trip data but not a point model. Switching
            // only writes a preference: both App and the theme observe it, so
            // the whole interface changes on the next composition.
            SectionCard(
                title = stringResource(R.string.settings_app_mode),
                subtitle = stringResource(R.string.settings_app_mode_desc),
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.appMode == AppMode.CLASSIC,
                        onClick = { viewModel.settings.update { it.copy(appMode = AppMode.CLASSIC) } },
                        label = { Text(stringResource(R.string.settings_app_mode_classic)) },
                    )
                    FilterChip(
                        selected = settings.appMode == AppMode.GRAPH,
                        onClick = { viewModel.settings.update { it.copy(appMode = AppMode.GRAPH) } },
                        label = { Text(stringResource(R.string.settings_app_mode_graph)) },
                    )
                }
            }

            SectionCard(title = stringResource(R.string.settings_matching)) {
                SwitchRow(
                    title = stringResource(R.string.settings_matching),
                    description = stringResource(R.string.settings_matching_desc),
                    checked = settings.osmMatching,
                    onCheckedChange = { enabled ->
                        viewModel.settings.update { it.copy(osmMatching = enabled) }
                    },
                )
                Spacer(Modifier.height(8.dp))
                SettingField(
                    label = stringResource(R.string.settings_endpoint),
                    value = settings.overpassEndpoint,
                    onCommit = { text ->
                        viewModel.settings.update { it.copy(overpassEndpoint = text) }
                    },
                )
                Spacer(Modifier.height(8.dp))
                val days = remember(settings.osmCacheDays) { settings.osmCacheDays.toFloat() }
                SliderRow(
                    label = stringResource(R.string.settings_cache_days),
                    value = days,
                    range = 0f..365f,
                    format = { picked ->
                        pluralStringResource(R.plurals.settings_cache_days_value, picked.toInt(), picked.toInt())
                    },
                    onCommit = { picked ->
                        viewModel.settings.update { it.copy(osmCacheDays = picked.toInt()) }
                    },
                )
                val snap = remember(settings.junctionSnapMeters) {
                    settings.junctionSnapMeters.toFloat()
                }
                SliderRow(
                    label = stringResource(R.string.settings_snap),
                    value = snap,
                    range = 10f..60f,
                    format = { picked ->
                        stringResource(R.string.settings_snap_value, picked.toInt())
                    },
                    onCommit = { picked ->
                        viewModel.settings.update { it.copy(junctionSnapMeters = picked.toInt()) }
                    },
                )
                Spacer(Modifier.height(8.dp))
                SwitchRow(
                    title = stringResource(R.string.settings_partial),
                    description = stringResource(R.string.settings_partial_desc),
                    checked = settings.includePartial,
                    onCheckedChange = { include ->
                        viewModel.settings.update { it.copy(includePartial = include) }
                        viewModel.refresh()
                    },
                )
            }

            HolidayCard(
                customHolidays = settings.customHolidays,
                customWorkdays = settings.customWorkdays,
                onHolidays = { next ->
                    viewModel.settings.update { it.copy(customHolidays = next) }
                    // The buckets are keyed by calendar: a changed table means
                    // a changed "now" number until the next refresh.
                    viewModel.refresh()
                },
                onWorkdays = { next ->
                    viewModel.settings.update { it.copy(customWorkdays = next) }
                    viewModel.refresh()
                },
            )

            SectionCard(title = stringResource(R.string.settings_tiles)) {
                SwitchRow(
                    title = stringResource(R.string.settings_tiles),
                    description = stringResource(R.string.settings_tiles_desc),
                    checked = settings.mapTiles,
                    onCheckedChange = { enabled ->
                        viewModel.settings.update { it.copy(mapTiles = enabled) }
                    },
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.settings_basemap),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Basemap.entries.forEach { source ->
                        FilterChip(
                            selected = settings.basemap == source,
                            onClick = {
                                viewModel.settings.update { it.copy(basemap = source) }
                            },
                            label = { Text(stringResource(source.labelRes())) },
                        )
                    }
                }
                if (settings.basemap == Basemap.CUSTOM) {
                    Spacer(Modifier.height(8.dp))
                    SettingField(
                        label = stringResource(R.string.settings_tile_url),
                        value = settings.customTileUrl,
                        onCommit = { text ->
                            viewModel.settings.update { it.copy(customTileUrl = text) }
                        },
                    )
                    SwitchRow(
                        title = stringResource(R.string.settings_custom_gcj02),
                        description = stringResource(R.string.settings_custom_gcj02_desc),
                        checked = settings.customTilesGcj02,
                        onCheckedChange = { gcj ->
                            viewModel.settings.update { it.copy(customTilesGcj02 = gcj) }
                        },
                    )
                }
                Spacer(Modifier.height(8.dp))
                val attribution = when (settings.basemap) {
                    Basemap.OSM -> stringResource(R.string.settings_attribution)
                    Basemap.AMAP -> stringResource(R.string.settings_attribution_amap)
                    Basemap.CUSTOM -> null
                }
                if (attribution != null) {
                    Text(
                        text = attribution,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SectionCard {
                Text(
                    text = pluralStringResource(
                        R.plurals.settings_clear_cache_value,
                        tileCount ?: 0,
                        tileCount ?: 0,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                TextButton(
                    onClick = {
                        viewModel.clearOsmCache {
                            tileCount = 0
                            cacheMessage = clearedText
                        }
                    },
                ) {
                    Text(stringResource(R.string.settings_clear_cache))
                }
                cacheMessage?.let { text ->
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SectionCard(title = stringResource(R.string.settings_export)) {
                Text(
                    text = stringResource(R.string.settings_export_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        scope.launch {
                            val json = runCatching { viewModel.exportJson() }.getOrNull()
                            if (json == null) {
                                exportMessage = exportErrorText
                                return@launch
                            }
                            if (!shareJson(context, json, "map-of-time", exportTitle)) {
                                exportMessage = exportErrorText
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.settings_export))
                }
                exportMessage?.let { text ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        importLauncher.launch(
                            arrayOf("application/json", "text/plain", "application/octet-stream"),
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.settings_import))
                }
                importMessage?.let { text ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SectionCard(
                title = stringResource(R.string.settings_backup),
                subtitle = stringResource(R.string.settings_backup_desc),
            ) {
                Button(
                    onClick = {
                        scope.launch {
                            backupMessage = null
                            val json = runCatching { viewModel.backupJson() }.getOrNull()
                            if (json == null) {
                                backupMessage = backupErrorText
                                return@launch
                            }
                            if (!shareJson(context, json, "map-of-time-backup", backupTitle)) {
                                backupMessage = backupErrorText
                            }
                        }
                    },
                    enabled = !restoreBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.settings_backup_create))
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        backupMessage = null
                        restoreLauncher.launch(
                            arrayOf("application/json", "text/plain", "application/octet-stream"),
                        )
                    },
                    enabled = !restoreBusy && !recorderBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.settings_restore))
                }
                if (recorderBusy) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.settings_restore_recording),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (restoreBusy) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = stringResource(R.string.settings_restore_busy),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                backupMessage?.let { text ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // The only card with a network call of its own. The Danger Zone
            // follows it so the destructive actions stay at the very bottom.
            UpdateCard(
                viewModel = viewModel,
                currentVersion = rememberVersionName(),
                mirrorPrefix = settings.updateMirrorPrefix,
                onSelectMirror = { prefix ->
                    viewModel.settings.update { it.copy(updateMirrorPrefix = prefix) }
                },
            )

            // Small, deliberate, and easy to miss: these two operations rewrite
            // trip identity, so they live at the bottom next to the Danger
            // Zone instead of in the normal trip flow.
            SectionCard(
                title = stringResource(R.string.settings_trip_tools),
                subtitle = stringResource(R.string.settings_trip_tools_desc),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            tripToolsMessage = null
                            mergeSelected = emptySet()
                            toolTrips = null
                            splitPickerOpen = true
                            scope.launch { toolTrips = viewModel.toolTrips() }
                        },
                        enabled = !tripToolsBusy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.settings_trip_tools_split))
                    }
                    OutlinedButton(
                        onClick = {
                            tripToolsMessage = null
                            mergeSelected = emptySet()
                            toolTrips = null
                            mergePickerOpen = true
                            scope.launch { toolTrips = viewModel.toolTrips() }
                        },
                        enabled = !tripToolsBusy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.settings_trip_tools_merge))
                    }
                }
                if (tripToolsBusy) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = stringResource(R.string.settings_trip_tools_busy),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                tripToolsMessage?.let { text ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Red on red on purpose: this is the one card the user should
            // notice but not trigger by accident, hence collapsed by default.
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.error,
                        shape = RoundedCornerShape(20.dp),
                    ),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.errorContainer,
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(
                                onClickLabel = stringResource(R.string.settings_danger_toggle),
                                onClick = { dangerExpanded = !dangerExpanded },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_danger_zone),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Text(
                                text = stringResource(R.string.settings_danger_zone_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                        Spacer(Modifier.size(8.dp))
                        Text(
                            text = if (dangerExpanded) "▴" else "▾",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                    if (dangerExpanded) {
                        Spacer(Modifier.height(12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = stringResource(R.string.settings_danger_warning),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            DangerButton(
                                text = "${stringResource(DangerAction.POINT_NAMES.title())} (${dangerCounts.pointNames})",
                                onClick = { confirmDanger = DangerAction.POINT_NAMES },
                            )
                            DangerButton(
                                text = "${stringResource(DangerAction.PLACES.title())} (${dangerCounts.places})",
                                onClick = { confirmDanger = DangerAction.PLACES },
                            )
                            DangerButton(
                                text = "${stringResource(DangerAction.ROAD_NAMES.title())} (${dangerCounts.roadNames})",
                                onClick = { confirmDanger = DangerAction.ROAD_NAMES },
                            )
                            DangerButton(
                                text = "${stringResource(DangerAction.TRIPS.title())} (${dangerCounts.trips})",
                                onClick = { confirmDanger = DangerAction.TRIPS },
                            )
                            DangerButton(
                                text = stringResource(DangerAction.ALL.title()),
                                onClick = { confirmDanger = DangerAction.ALL },
                            )
                            dangerMessage?.let { text ->
                                Text(
                                    text = text,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                            }
                        }
                    }
                }
            }
        }

        pendingRestore?.let { json ->
            AlertDialog(
                onDismissRequest = { if (!restoreBusy) pendingRestore = null },
                title = { Text(stringResource(R.string.settings_restore_confirm_title)) },
                text = { Text(stringResource(R.string.settings_restore_confirm)) },
                confirmButton = {
                    TextButton(
                        enabled = !restoreBusy,
                        onClick = {
                            pendingRestore = null
                            restoreBusy = true
                            backupMessage = null
                            scope.launch {
                                val result = runCatching { viewModel.restoreBackupJson(json) }.getOrNull()
                                restoreBusy = false
                                backupMessage = if (result == null) {
                                    restoreErrorText
                                } else {
                                    String.format(restoreDoneFormat, result.tripsAdded, result.fixesAdded)
                                }
                                reloadDangerCounts()
                                tileCount = viewModel.cachedTileCount()
                            }
                        },
                    ) {
                        Text(
                            text = stringResource(R.string.settings_restore_confirm_action),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                },
                dismissButton = {
                    TextButton(
                        enabled = !restoreBusy,
                        onClick = { pendingRestore = null },
                    ) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }

        confirmDanger?.let { action ->
            AlertDialog(
                onDismissRequest = { confirmDanger = null },
                title = { Text(stringResource(action.title())) },
                text = {
                    Text(
                        if (action == DangerAction.ALL) {
                            stringResource(action.confirm())
                        } else {
                            stringResource(action.confirm(), action.count(dangerCounts))
                        },
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmDanger = null
                            when (action) {
                                DangerAction.POINT_NAMES -> viewModel.clearPointNames { removed ->
                                    dangerMessage = String.format(dangerPointDoneFormat, removed)
                                    reloadDangerCounts()
                                }
                                DangerAction.PLACES -> viewModel.clearPlaces { removed ->
                                    dangerMessage = String.format(dangerPlacesDoneFormat, removed)
                                    reloadDangerCounts()
                                }
                                DangerAction.ROAD_NAMES -> viewModel.clearRoadNames { removed ->
                                    dangerMessage = String.format(dangerRoadNamesDoneFormat, removed)
                                    reloadDangerCounts()
                                }
                                DangerAction.TRIPS -> viewModel.clearTrips { removed ->
                                    dangerMessage = String.format(dangerTripsDoneFormat, removed)
                                    reloadDangerCounts()
                                }
                                DangerAction.ALL -> viewModel.clearAllData {
                                    dangerMessage = dangerAllDoneText
                                    reloadDangerCounts()
                                    tileCount = 0
                                    cacheMessage = clearedText
                                }
                            }
                        },
                    ) {
                        Text(
                            text = stringResource(R.string.action_delete),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmDanger = null }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }

        if (splitPickerOpen) {
            val candidates = toolTrips?.filter {
                it.status != TripStatus.RECORDING && it.pointCount >= 3
            }
            AlertDialog(
                onDismissRequest = { splitPickerOpen = false },
                title = { Text(stringResource(R.string.settings_trip_tools_split)) },
                text = {
                    when {
                        toolTrips == null -> Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        }
                        candidates.isNullOrEmpty() -> Text(
                            stringResource(R.string.settings_trip_tools_none),
                        )
                        else -> Column(
                            modifier = Modifier
                                .heightIn(max = 360.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            Text(
                                text = stringResource(R.string.settings_trip_tools_split_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(8.dp))
                            candidates.forEach { trip ->
                                TripToolRow(trip = trip) {
                                    splitPickerOpen = false
                                    onOpenTripForSplit(trip.id)
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { splitPickerOpen = false }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }

        if (mergePickerOpen) {
            val candidates = toolTrips?.filter {
                it.status != TripStatus.RECORDING && it.pointCount >= 2
            }
            val selectedTrips = candidates.orEmpty().filter { it.id in mergeSelected }
            val canMerge = selectedTrips.size == 2 &&
                selectedTrips[0].mode == selectedTrips[1].mode
            AlertDialog(
                onDismissRequest = { mergePickerOpen = false },
                title = { Text(stringResource(R.string.settings_trip_tools_merge)) },
                text = {
                    when {
                        toolTrips == null -> Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        }
                        candidates.isNullOrEmpty() -> Text(
                            stringResource(R.string.settings_trip_tools_none),
                        )
                        else -> Column(
                            modifier = Modifier
                                .heightIn(max = 360.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            Text(
                                text = stringResource(R.string.settings_trip_tools_merge_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(8.dp))
                            candidates.forEach { trip ->
                                TripToolRow(
                                    trip = trip,
                                    selected = trip.id in mergeSelected,
                                ) {
                                    mergeSelected = if (trip.id in mergeSelected) {
                                        mergeSelected - trip.id
                                    } else {
                                        mergeSelected + trip.id
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = canMerge && !tripToolsBusy,
                        onClick = {
                            if (selectedTrips.size != 2) return@TextButton
                            val pair = selectedTrips
                            mergePickerOpen = false
                            mergeSelected = emptySet()
                            tripToolsBusy = true
                            scope.launch {
                                val kept = viewModel.mergeTrips(pair[0].id, pair[1].id)
                                tripToolsBusy = false
                                tripToolsMessage = if (kept != null) mergeDoneText else mergeFailedText
                                reloadDangerCounts()
                            }
                        },
                    ) {
                        Text(stringResource(R.string.settings_trip_tools_merge_confirm))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { mergePickerOpen = false }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }
    }
}

/** One trip in the hidden surgery pickers. */
@Composable
private fun TripToolRow(
    trip: Trip,
    selected: Boolean? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected != null) {
            Checkbox(checked = selected, onCheckedChange = { onClick() })
            Spacer(Modifier.size(4.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = formatDateTime(trip.startedAt),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(
                    R.string.settings_trip_tools_meta,
                    modeLabel(trip.mode),
                    formatDuration(trip.durationMs),
                    formatDistance(trip.distanceM),
                    trip.pointCount,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** One destructive action. Error colours make the bottom card unmistakable. */
@Composable
private fun DangerButton(text: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = MaterialTheme.colorScheme.error,
        ),
    ) {
        Text(text)
    }
}

/**
 * The whole update flow in one card: what is installed, what is published, and
 * the single next action. Every state maps to exactly one button, so the user
 * never has to guess whether to check, download or install.
 */
@Composable
private fun UpdateCard(
    viewModel: AppViewModel,
    currentVersion: String,
    mirrorPrefix: String,
    onSelectMirror: (String) -> Unit,
) {
    val state = viewModel.update
    SectionCard(title = stringResource(R.string.settings_update)) {
        KeyValueRow(
            label = stringResource(R.string.update_current),
            value = currentVersion,
        )
        when (state) {
            UpdateState.Idle -> Unit

            UpdateState.Checking -> {
                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Text(
                        text = stringResource(R.string.update_checking),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            is UpdateState.UpToDate -> UpdateHint(stringResource(R.string.update_up_to_date))

            is UpdateState.Available -> {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.update_available, state.release.version.base),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                state.release.notes.takeIf { it.isNotBlank() }?.let { notes ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.update_notes),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (state.release.publishedAt > 0) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(
                            R.string.update_published,
                            formatDateTime(state.release.publishedAt),
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { viewModel.downloadUpdate() },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.update_download))
                    }
                    TextButton(onClick = { viewModel.dismissUpdate() }) {
                        Text(stringResource(R.string.update_ignore))
                    }
                }
            }

            is UpdateState.Downloading -> {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.update_downloading, state.percent),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { state.percent / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            is UpdateState.Ready -> {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.update_ready),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (state.needsPermission) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.update_needs_permission),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { viewModel.installUpdate() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.update_install))
                }
            }

            is UpdateState.Failed -> {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(
                        when (state.error) {
                            UpdateError.NETWORK -> R.string.update_failed_network
                            UpdateError.RATE_LIMIT -> R.string.update_failed_rate_limit
                            UpdateError.UNPUBLISHED -> R.string.update_failed_unpublished
                            UpdateError.UNREADABLE -> R.string.update_failed_unreadable
                            UpdateError.VERSION -> R.string.update_failed_version
                            UpdateError.DOWNLOAD -> R.string.update_failed_download
                            UpdateError.INSTALL -> R.string.update_failed_install
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        // A download owns the card; checking over it would throw the bytes away.
        val busy = state is UpdateState.Downloading
        TextButton(
            onClick = { viewModel.checkForUpdate(manual = true) },
            enabled = !busy && state !is UpdateState.Checking,
        ) {
            Text(stringResource(R.string.update_check))
        }

        // Only the APK transfer is mirrored; release metadata stays on the API.
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.update_source),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Mirrors.PRESETS.forEach { mirror ->
                FilterChip(
                    selected = mirror.prefix == mirrorPrefix,
                    onClick = { onSelectMirror(mirror.prefix) },
                    label = { Text(mirror.label) },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        SettingField(
            label = stringResource(R.string.update_source_custom),
            value = mirrorPrefix,
            onCommit = onSelectMirror,
        )
    }
}

@Composable
private fun UpdateHint(text: String) {
    Spacer(Modifier.height(8.dp))
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/**
 * Text field that only writes to preferences once editing ends, so typing a URL
 * does not create one preference write per keystroke.
 */
@Composable
private fun SettingField(
    label: String,
    value: String,
    onCommit: (String) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    var text by remember(value) { mutableStateOf(value) }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { state ->
                if (!state.isFocused && text != value && text.isNotBlank()) {
                    onCommit(text.trim())
                }
            },
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            imeAction = ImeAction.Done,
        ),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(
            onDone = { focusManager.clearFocus() },
        ),
    )
}

@Composable
private fun SliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    format: @Composable (Float) -> String,
    onCommit: (Float) -> Unit,
) {
    var local by remember(value) { mutableStateOf(value) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = format(local),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(
            value = local,
            onValueChange = { local = it },
            onValueChangeFinished = { onCommit(local) },
            valueRange = range,
        )
    }
}

/**
 * The shipped table is right for the years it was written for and wrong the
 * moment the State Council publishes the next one. Fetching a calendar would
 * let a bad one silently relabel a year of trips, so the exceptions are typed
 * in here instead: days off the table does not know, and weekends spent at work.
 *
 * Additions only ever add. A company that gives two extra days just extends the
 * range, and the two blocks that touch are read as one stretch — one departure,
 * one return.
 */
@Composable
private fun HolidayCard(
    customHolidays: List<HolidayBlock>,
    customWorkdays: Set<LocalDate>,
    onHolidays: (List<HolidayBlock>) -> Unit,
    onWorkdays: (Set<LocalDate>) -> Unit,
) {
    var first by remember { mutableStateOf("") }
    var last by remember { mutableStateOf("") }
    var workdayText by remember { mutableStateOf("") }
    var badBlock by remember { mutableStateOf(false) }
    var badWorkday by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val badDate = stringResource(R.string.settings_holidays_bad_date)

    SectionCard(title = stringResource(R.string.settings_holidays)) {
        Text(
            text = stringResource(R.string.settings_holidays_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        KeyValueRow(
            label = stringResource(R.string.settings_holidays_builtin),
            value = "${Holidays.coveredYears.first}–${Holidays.coveredYears.last}",
        )

        if (customHolidays.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.settings_holidays_extra),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (block in customHolidays) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = formatHolidayBlock(block),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = { onHolidays(customHolidays - block) }) {
                        Text(stringResource(R.string.settings_holidays_remove))
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = first,
                onValueChange = { first = it; badBlock = false },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text(stringResource(R.string.settings_holidays_first)) },
            )
            OutlinedTextField(
                value = last,
                onValueChange = { last = it; badBlock = false },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text(stringResource(R.string.settings_holidays_last)) },
            )
        }
        if (badBlock) FieldError(badDate)
        Spacer(Modifier.height(6.dp))
        Button(
            onClick = {
                val text = if (last.isBlank()) first.trim() else "${first.trim()}..${last.trim()}"
                val block = parseHolidayBlock(text)
                if (block == null) {
                    badBlock = true
                } else {
                    onHolidays((customHolidays + block).distinct())
                    first = ""
                    last = ""
                    focus.clearFocus()
                }
            },
            enabled = first.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.settings_holidays_add))
        }

        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.settings_holidays_workdays),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = stringResource(R.string.settings_holidays_workdays_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        for (day in customWorkdays.sorted()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = formatHolidayDay(day),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = { onWorkdays(customWorkdays - day) }) {
                    Text(stringResource(R.string.settings_holidays_remove))
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = workdayText,
                onValueChange = { workdayText = it; badWorkday = false },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text(stringResource(R.string.settings_holidays_workday_label)) },
            )
            Button(
                onClick = {
                    val days = parseHolidayDates(workdayText)
                    if (days == null) {
                        badWorkday = true
                    } else {
                        onWorkdays(customWorkdays + days)
                        workdayText = ""
                        focus.clearFocus()
                    }
                },
                enabled = workdayText.isNotBlank(),
            ) {
                Text(stringResource(R.string.settings_holidays_add_short))
            }
        }
        if (badWorkday) FieldError(badDate)

        if (customHolidays.isNotEmpty() || customWorkdays.isNotEmpty()) {
            TextButton(
                onClick = {
                    onHolidays(emptyList())
                    onWorkdays(emptySet())
                },
            ) {
                Text(stringResource(R.string.settings_holidays_clear))
            }
        }
    }
}

@Composable
private fun FieldError(text: String) {
    Spacer(Modifier.height(4.dp))
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.error,
    )
}

/**
 * Writes [json] to the cache and hands it to the system share sheet. The
 * chooser is started on the caller's dispatcher; only file I/O runs on IO.
 */
private suspend fun shareJson(
    context: android.content.Context,
    json: String,
    fileNamePrefix: String,
    chooserTitle: String,
): Boolean {
    val shared = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "exports")
            dir.mkdirs()
            val file = File(dir, "$fileNamePrefix-${System.currentTimeMillis()}.json")
            file.writeText(json)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.files",
                file,
            )
            Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }.getOrNull()
    } ?: return false
    return runCatching { context.startActivity(Intent.createChooser(shared, chooserTitle)) }.isSuccess
}

@Composable
private fun rememberVersionName(): String {
    val context = LocalContext.current
    return remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "?"
    }
}

private fun Basemap.labelRes(): Int = when (this) {
    Basemap.OSM -> R.string.basemap_osm
    Basemap.AMAP -> R.string.basemap_amap
    Basemap.CUSTOM -> R.string.basemap_custom
}
