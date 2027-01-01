package com.geno1024.ai.mapoftime.ui

import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.geno1024.ai.mapoftime.R
import com.geno1024.ai.mapoftime.core.TrackPoint
import com.geno1024.ai.mapoftime.data.Trip
import com.geno1024.ai.mapoftime.ui.video.TRIP_VIDEO_DURATION_PRESETS_MS
import com.geno1024.ai.mapoftime.ui.video.TRIP_VIDEO_HOLD_PRESETS_MS
import com.geno1024.ai.mapoftime.ui.video.TRIP_VIDEO_MAX_DURATION_MS
import com.geno1024.ai.mapoftime.ui.video.TRIP_VIDEO_MIN_DURATION_MS
import com.geno1024.ai.mapoftime.ui.video.TRIP_VIDEO_SPEED_PRESETS
import com.geno1024.ai.mapoftime.ui.video.TripVideoExporter
import com.geno1024.ai.mapoftime.ui.video.TripVideoLengthMode
import com.geno1024.ai.mapoftime.ui.video.TripVideoPhase
import com.geno1024.ai.mapoftime.ui.video.TripVideoProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * The export page for one trip. The config is shared across trips (saved in
 * preferences) so a choice like "30x, hold arrival, show overview" carries over
 * to the next export without being re-entered.
 */
@Composable
fun TripVideoScreen(
    viewModel: AppViewModel,
    tripId: Long,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val settings by viewModel.settings.state.collectAsStateWithLifecycle()
    val videoConfig by viewModel.videoSettings.state.collectAsStateWithLifecycle()

    var trip by remember(tripId) { mutableStateOf<Trip?>(null) }
    var points by remember(tripId) { mutableStateOf<List<TrackPoint>>(emptyList()) }
    var exporting by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(TripVideoProgress(TripVideoPhase.TILES, 0f)) }
    var job by remember { mutableStateOf<Job?>(null) }
    var failure by remember { mutableStateOf<Pair<String, String>?>(null) }

    val shareTitle = stringResource(R.string.trip_video_share)
    val failedText = stringResource(R.string.trip_video_failed)
    val noShareText = stringResource(R.string.trip_video_no_share)
    val modeLabel = trip?.let { modeLabel(it.mode) } ?: ""
    val tripMs = if (points.size >= 2) (points.last().t - points.first().t).coerceAtLeast(0L) else 0L
    val plan = videoConfig.plan(tripMs)
    val clamped = videoConfig.durationClamped(tripMs)

    LaunchedEffect(tripId) {
        trip = viewModel.trip(tripId)
        points = viewModel.points(tripId)
    }

    failure?.let { (title, text) ->
        AlertDialog(
            onDismissRequest = { failure = null },
            title = { Text(title) },
            text = { Text(text) },
            confirmButton = {
                TextButton(onClick = { failure = null }) {
                    Text(stringResource(R.string.action_ok))
                }
            },
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        ScreenHeader(
            title = stringResource(R.string.trip_video_title),
            subtitle = trip?.let { formatDateTime(it.startedAt) },
            onBack = onBack,
        )

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SectionCard(
                    title = stringResource(R.string.trip_video_middle),
                    subtitle = stringResource(R.string.trip_video_middle_hint),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = videoConfig.lengthMode == TripVideoLengthMode.DURATION,
                            onClick = {
                                viewModel.videoSettings.update { it.copy(lengthMode = TripVideoLengthMode.DURATION) }
                            },
                            enabled = !exporting,
                            label = { Text(stringResource(R.string.trip_video_mode_duration)) },
                        )
                        FilterChip(
                            selected = videoConfig.lengthMode == TripVideoLengthMode.SPEED,
                            onClick = {
                                viewModel.videoSettings.update { it.copy(lengthMode = TripVideoLengthMode.SPEED) }
                            },
                            enabled = !exporting,
                            label = { Text(stringResource(R.string.trip_video_mode_speed)) },
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (videoConfig.lengthMode == TripVideoLengthMode.DURATION) {
                            TRIP_VIDEO_DURATION_PRESETS_MS.forEach { preset ->
                                FilterChip(
                                    selected = videoConfig.durationMs == preset,
                                    onClick = { viewModel.videoSettings.update { it.copy(durationMs = preset) } },
                                    enabled = !exporting,
                                    label = {
                                        Text(stringResource(R.string.trip_video_duration_seconds, (preset / 1000L).toInt()))
                                    },
                                )
                            }
                        } else {
                            TRIP_VIDEO_SPEED_PRESETS.forEach { speed ->
                                FilterChip(
                                    selected = videoConfig.speed == speed,
                                    onClick = { viewModel.videoSettings.update { it.copy(speed = speed) } },
                                    enabled = !exporting,
                                    label = { Text(stringResource(R.string.trip_video_speed_x, speed)) },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.trip_video_limit), style = MaterialTheme.typography.bodyMedium)
                            Text(
                                stringResource(
                                    R.string.trip_video_limit_hint,
                                    (TRIP_VIDEO_MIN_DURATION_MS / 1000L).toInt(),
                                    (TRIP_VIDEO_MAX_DURATION_MS / 1000L).toInt(),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = videoConfig.limitDuration,
                            onCheckedChange = { checked ->
                                viewModel.videoSettings.update { it.copy(limitDuration = checked) }
                            },
                            enabled = !exporting,
                        )
                    }
                    if (clamped) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(
                                R.string.trip_video_clamped,
                                (TRIP_VIDEO_MIN_DURATION_MS / 1000L).toInt(),
                                (TRIP_VIDEO_MAX_DURATION_MS / 1000L).toInt(),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            item {
                SectionCard(
                    title = stringResource(R.string.trip_video_holds),
                    subtitle = stringResource(R.string.trip_video_holds_hint),
                ) {
                    HoldRow(
                        label = stringResource(R.string.trip_video_start_hold),
                        selectedMs = videoConfig.startHoldMs,
                        enabled = !exporting,
                        onSelect = { ms -> viewModel.videoSettings.update { it.copy(startHoldMs = ms) } },
                    )
                    Spacer(Modifier.height(10.dp))
                    HoldRow(
                        label = stringResource(R.string.trip_video_end_hold),
                        selectedMs = videoConfig.endHoldMs,
                        enabled = !exporting,
                        onSelect = { ms -> viewModel.videoSettings.update { it.copy(endHoldMs = ms) } },
                    )
                }
            }

            item {
                SectionCard(title = stringResource(R.string.trip_video_overview)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.trip_video_overview_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = videoConfig.overviewOutro,
                            onCheckedChange = { checked ->
                                viewModel.videoSettings.update { it.copy(overviewOutro = checked) }
                            },
                            enabled = !exporting,
                        )
                    }
                }
            }

            item {
                SectionCard(title = stringResource(R.string.trip_video_show_multiplier)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.trip_video_show_multiplier_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = videoConfig.showSpeedMultiplier,
                            onCheckedChange = { checked ->
                                viewModel.videoSettings.update { it.copy(showSpeedMultiplier = checked) }
                            },
                            enabled = !exporting,
                        )
                    }
                }
            }

            item {
                SectionCard {
                    Text(
                        text = stringResource(R.string.trip_video_estimated, formatSeconds(plan.totalMs)),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            val currentTrip = trip ?: return@Button
                            exporting = true
                            progress = TripVideoProgress(TripVideoPhase.TILES, 0f)
                            job = scope.launch {
                                try {
                                    val file = TripVideoExporter.export(
                                        context = context,
                                        trip = currentTrip,
                                        points = points,
                                        settings = settings,
                                        modeLabel = modeLabel,
                                        plan = videoConfig.plan(tripMs),
                                        onProgress = { value ->
                                            withContext(Dispatchers.Main) { progress = value }
                                        },
                                    )
                                    runCatching {
                                        val uri = FileProvider.getUriForFile(
                                            context,
                                            "${context.packageName}.files",
                                            file,
                                        )
                                        val send = Intent(Intent.ACTION_SEND).apply {
                                            type = "video/mp4"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(send, shareTitle))
                                    }.onFailure {
                                        failure = shareTitle to noShareText
                                    }
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (error: Throwable) {
                                    failure = failedText to (error.message ?: failedText)
                                } finally {
                                    exporting = false
                                    job = null
                                }
                            }
                        },
                        enabled = !exporting && trip != null && points.size >= 2,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            if (exporting) {
                                stringResource(R.string.trip_video_exporting, (progress.overall * 100).roundToInt())
                            } else {
                                stringResource(R.string.trip_video_export)
                            },
                        )
                    }
                    if (exporting) {
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(progress = { progress.overall }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(
                                when (progress.phase) {
                                    TripVideoPhase.TILES -> R.string.trip_video_phase_tiles
                                    TripVideoPhase.FRAMES -> R.string.trip_video_phase_frames
                                },
                                (progress.fraction.coerceIn(0f, 1f) * 100).roundToInt(),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = { job?.cancel() }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.trip_video_cancel))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HoldRow(
    label: String,
    selectedMs: Long,
    enabled: Boolean,
    onSelect: (Long) -> Unit,
) {
    Column {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TRIP_VIDEO_HOLD_PRESETS_MS.forEach { preset ->
                FilterChip(
                    selected = selectedMs == preset,
                    onClick = { onSelect(preset) },
                    enabled = enabled,
                    label = { Text(stringResource(R.string.trip_video_hold_seconds, (preset / 1000L).toInt())) },
                )
            }
        }
    }
}
