package com.geno1024.ai.mapoftime.ui

import android.content.Intent
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.geno1024.ai.mapoftime.R
import com.geno1024.ai.mapoftime.analysis.OsmOutcome
import com.geno1024.ai.mapoftime.core.Geo
import com.geno1024.ai.mapoftime.core.Polyline
import com.geno1024.ai.mapoftime.core.TrackPoint
import com.geno1024.ai.mapoftime.data.Leg
import com.geno1024.ai.mapoftime.data.MatchKind
import com.geno1024.ai.mapoftime.data.Edge
import com.geno1024.ai.mapoftime.data.RoadNames
import com.geno1024.ai.mapoftime.data.Trip
import com.geno1024.ai.mapoftime.data.traversalEndNames
import com.geno1024.ai.mapoftime.ui.map.MapMarker
import com.geno1024.ai.mapoftime.ui.map.TrackMap
import com.geno1024.ai.mapoftime.ui.video.TRIP_VIDEO_DEFAULT_DURATION_MS
import com.geno1024.ai.mapoftime.ui.video.TRIP_VIDEO_DEFAULT_SPEED
import com.geno1024.ai.mapoftime.ui.video.TRIP_VIDEO_DURATION_PRESETS_MS
import com.geno1024.ai.mapoftime.ui.video.TRIP_VIDEO_MAX_DURATION_MS
import com.geno1024.ai.mapoftime.ui.video.TRIP_VIDEO_MIN_DURATION_MS
import com.geno1024.ai.mapoftime.ui.video.TRIP_VIDEO_SPEED_PRESETS
import com.geno1024.ai.mapoftime.ui.video.TripVideoExporter
import com.geno1024.ai.mapoftime.ui.video.TripVideoLengthMode
import com.geno1024.ai.mapoftime.ui.video.TripVideoPhase
import com.geno1024.ai.mapoftime.ui.video.TripVideoProgress
import com.geno1024.ai.mapoftime.ui.video.clampTripVideoDuration
import com.geno1024.ai.mapoftime.ui.video.tripVideoDurationForSpeed
import com.geno1024.ai.mapoftime.ui.video.tripVideoTotalDurationMs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

@Composable
fun TripDetailScreen(
    viewModel: AppViewModel,
    tripId: Long,
    onBack: () -> Unit,
    onEditLeg: (Long, Long) -> Unit = { _, _ -> },
    /** Opened from the hidden split tool: start with the cut picker showing. */
    startSplitInto: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val settings by viewModel.settings.state.collectAsStateWithLifecycle()
    val analysisDoneFormat = stringResource(R.string.trip_analysis_done)
    val noPointsText = stringResource(R.string.trip_no_points)
    val splitIntoDoneText = stringResource(R.string.trip_split_into_done)
    val splitIntoFailedText = stringResource(R.string.trip_split_into_failed)
    val osmStatus = mapOf(
        OsmOutcome.MATCHED to stringResource(R.string.osm_matched),
        OsmOutcome.DISABLED to stringResource(R.string.osm_disabled),
        OsmOutcome.TOO_LARGE to stringResource(R.string.osm_too_large),
        OsmOutcome.UNAVAILABLE to stringResource(R.string.osm_unavailable),
        OsmOutcome.NO_DATA to stringResource(R.string.osm_no_data),
    )

    var trip by remember(tripId) { mutableStateOf<Trip?>(null) }
    var legs by remember(tripId) { mutableStateOf<List<Leg>>(emptyList()) }
    var points by remember(tripId) { mutableStateOf<List<TrackPoint>>(emptyList()) }
    var identities by remember(tripId) { mutableStateOf<Map<Long, MatchKind>>(emptyMap()) }
    var markPositions by remember(tripId) { mutableStateOf<List<com.geno1024.ai.mapoftime.core.LatLon>>(emptyList()) }
    var markTimes by remember(tripId) { mutableStateOf<List<Long>>(emptyList()) }
    var analyzing by remember { mutableStateOf(false) }
    var changingMode by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var editingNote by remember { mutableStateOf(false) }
    var noteDraft by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }
    var selectedLegId by remember(tripId) { mutableStateOf<Long?>(null) }
    var selectedEdge by remember(tripId) { mutableStateOf<Edge?>(null) }
    var edgesById by remember(tripId) { mutableStateOf<Map<Long, Edge>>(emptyMap()) }
    var trimming by remember(tripId) { mutableStateOf(false) }
    var trimSide by remember(tripId) { mutableStateOf(TrimSide.TAIL) }
    var cutIndex by remember(tripId) { mutableStateOf<Int?>(null) }
    var trimmingBusy by remember { mutableStateOf(false) }
    var splitting by remember(tripId) { mutableStateOf(startSplitInto) }
    var splitInto by remember(tripId) { mutableStateOf(startSplitInto) }
    var splitIndex by remember(tripId) { mutableStateOf<Int?>(null) }
    var splittingBusy by remember { mutableStateOf(false) }
    var adjustingMark by remember(tripId) { mutableStateOf<Long?>(null) }
    var markBusy by remember { mutableStateOf(false) }
    var playbackActive by remember(tripId) { mutableStateOf(false) }
    var playbackRunning by remember(tripId) { mutableStateOf(false) }
    var playbackMs by remember(tripId) { mutableStateOf(0L) }
    var playbackSpeed by remember(tripId) { mutableStateOf(1f) }
    var videoExporting by remember { mutableStateOf(false) }
    var videoLengthMode by remember { mutableStateOf(TripVideoLengthMode.DURATION) }
    var videoDurationMs by remember { mutableLongStateOf(TRIP_VIDEO_DEFAULT_DURATION_MS) }
    var videoSpeed by remember { mutableIntStateOf(TRIP_VIDEO_DEFAULT_SPEED) }
    var videoProgress by remember {
        mutableStateOf(TripVideoProgress(TripVideoPhase.TILES, 0f))
    }
    var videoJob by remember { mutableStateOf<Job?>(null) }
    var videoFailure by remember { mutableStateOf<Pair<String, String>?>(null) }
    val context = LocalContext.current
    val videoShareTitle = stringResource(R.string.trip_video_share)
    val videoFailedText = stringResource(R.string.trip_video_failed)
    val videoNoShareText = stringResource(R.string.trip_video_no_share)
    val videoModeLabel = trip?.let { modeLabel(it.mode) } ?: ""
    val videoTripMs = if (points.size >= 2) {
        (points.last().t - points.first().t).coerceAtLeast(0L)
    } else {
        0L
    }
    val videoDuration = when (videoLengthMode) {
        TripVideoLengthMode.DURATION -> clampTripVideoDuration(videoDurationMs)
        TripVideoLengthMode.SPEED -> tripVideoDurationForSpeed(videoTripMs, videoSpeed)
    }
    // Say so when the speed preset was held back by the allowed window,
    // instead of silently rendering a clip that is not the requested speed.
    val videoDurationClamped = videoLengthMode == TripVideoLengthMode.SPEED &&
        videoTripMs / videoSpeed.coerceAtLeast(1) !in
        TRIP_VIDEO_MIN_DURATION_MS..TRIP_VIDEO_MAX_DURATION_MS

    LaunchedEffect(tripId, reload) {
        val tripValue = viewModel.trip(tripId)
        val legsValue = viewModel.legs(tripId)
        trip = tripValue
        legs = legsValue
        points = viewModel.points(tripId)
        markPositions = viewModel.markPositions(tripId)
        markTimes = viewModel.markTimes(tripId)
        val edgeIds = legsValue.mapNotNull { it.edgeId }.distinct()
        identities = viewModel.identities(edgeIds)
        edgesById = edgeIds.mapNotNull { id -> viewModel.edge(id)?.let { id to it } }.toMap()
        // Re-analysis replaces every leg, so an old selection would point at
        // an id that no longer exists.
        if (legsValue.none { it.id == selectedLegId }) selectedLegId = null
    }

    val tracks = remember(points, legs) {
        if (points.size >= 2) {
            listOf(points.map { it.at })
        } else {
            legs.map { Polyline.decode(it.polyline) }.filter { it.size >= 2 }
        }
    }
    val selectedLeg = remember(legs, selectedLegId) { legs.firstOrNull { it.id == selectedLegId } }
    val selectedTrack = remember(selectedLeg) {
        selectedLeg?.let { Polyline.decode(it.polyline) }?.takeIf { it.size >= 2 }
    }
    // Naming the ends needs the edge, not just the leg: the names belong to
    // the two points, and the leg only says which way this trip went.
    LaunchedEffect(selectedLeg, reload) {
        selectedEdge = selectedLeg?.edgeId?.let { viewModel.edge(it) }
    }

    // Replay advances by wall-clock delta * speed, so 10x really means 10x and
    // a dropped frame just makes a longer step instead of slowing the clock.
    LaunchedEffect(playbackActive, playbackRunning, playbackSpeed, points) {
        if (!playbackActive || !playbackRunning || points.size < 2) return@LaunchedEffect
        var lastNanos = 0L
        var ms = playbackMs
        val end = points.last().t
        while (true) {
            val reachedEnd = withFrameNanos { nanos ->
                if (lastNanos == 0L) {
                    lastNanos = nanos
                    false
                } else {
                    val deltaMs = ((nanos - lastNanos) / 1_000_000L).coerceAtMost(200L)
                    lastNanos = nanos
                    ms = (ms + playbackAdvance(deltaMs, playbackSpeed)).coerceAtMost(end)
                    playbackMs = ms
                    ms >= end
                }
            }
            if (reachedEnd) {
                playbackRunning = false
                break
            }
        }
    }
    val selectedIdentity = remember(selectedLeg, identities) {
        selectedLeg?.let { leg ->
            when {
                leg.partial -> MatchKind.PARTIAL
                leg.edgeId == null -> MatchKind.UNMATCHED
                else -> identities[leg.edgeId] ?: MatchKind.UNMATCHED
            }
        }
    }
    val fromLabel = stringResource(R.string.edge_from)
    val toLabel = stringResource(R.string.edge_to)
    // The two ends of the selected leg, labelled with the edge's own
    // orientation so "from" and "to" mean the same thing here and in the
    // naming dialog. A partial leg stops at a junction inside the edge, so
    // its own ends are not the edge's ends and get no label.
    val endMarkers = remember(selectedLeg, selectedEdge, selectedTrack, fromLabel, toLabel) {
        val leg = selectedLeg
        val edge = selectedEdge
        val track = selectedTrack
        if (leg == null || edge == null || track == null || leg.partial) {
            emptyList()
        } else {
            val (startLabel, endLabel) = traversalEndNames(edge, leg.direction, fromLabel, toLabel)
            listOf(
                MapMarker(track.first(), emphasized = false, label = startLabel),
                MapMarker(track.last(), emphasized = true, label = endLabel),
            )
        }
    }
    val markers = remember(tracks, markPositions, endMarkers) {
        val endpoints = tracks.flatMap { track ->
            listOf(
                MapMarker(track.first(), emphasized = false),
                MapMarker(track.last(), emphasized = true),
            )
        }
        // Manually split points are worth seeing after the fact: they are the
        // only boundaries that do not come from the algorithm.
        endpoints + markPositions.map { MapMarker(it, emphasized = false) } + endMarkers
    }
    // While trimming, every raw fix is tappable so the tap index maps straight
    // back to `points`. The end about to be discarded fades out.
    val trimMarkers = remember(points, cutIndex, trimSide) {
        val cut = cutIndex
        points.mapIndexed { index, point ->
            val discarded = when (trimSide) {
                TrimSide.TAIL -> cut != null && index > cut
                TrimSide.HEAD -> cut != null && index < cut
            }
            MapMarker(
                at = point.at,
                emphasized = index == cut,
                alpha = if (discarded) 0.25f else 1f,
            )
        }
    }
    // Post-hoc splitting uses the same raw dots as trimming, without fading
    // anything: the user is picking a cut, not deciding what to throw away.
    val splitMarkers = remember(points, splitIndex) {
        points.mapIndexed { index, point -> MapMarker(point.at, emphasized = index == splitIndex) }
    }
    // Only the kept stretch is highlighted; the discarded end stays on the map
    // as context so the choice can be judged in place.
    val cutPath = remember(points, cutIndex, trimSide) {
        cutIndex?.let { index ->
            val kept = when (trimSide) {
                TrimSide.TAIL -> points.take(index + 1)
                TrimSide.HEAD -> points.drop(index)
            }
            kept.map { it.at }.takeIf { it.size >= 2 }
        }
    }

    // While trimming, zoom to the end being worked on so the user can pick
    // points there; as the cut moves the window follows the discarded region.
    val trimFocusBounds = remember(trimming, trimSide, cutIndex, points) {
        if (!trimming) null else trimFocusWindow(points, cutIndex, trimSide)
    }

    val playbackSpeeds = remember(points) { tripSpeedsMps(points) }
    val playbackGaugeMaxKmh = remember(playbackSpeeds) {
        speedGaugeMaxKmh(playbackSpeeds.maxOrNull() ?: 0.0)
    }
    val activePlaybackFrame = remember(playbackActive, playbackMs, points, playbackSpeeds) {
        if (!playbackActive) null else playbackFrame(points, playbackMs, playbackSpeeds)
    }
    val playbackFocusBounds = remember(activePlaybackFrame) {
        activePlaybackFrame?.let { playbackFocusWindow(it.at) }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.trip_delete)) },
            text = { Text(stringResource(R.string.trip_delete_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        scope.launch {
                            viewModel.deleteTrip(tripId)
                            onBack()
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
                TextButton(onClick = { confirmDelete = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (editingNote) {
        AlertDialog(
            onDismissRequest = { editingNote = false },
            title = { Text(stringResource(R.string.trip_note)) },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = noteDraft,
                    onValueChange = { noteDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.trip_note_hint)) },
                    minLines = 3,
                    maxLines = 6,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        editingNote = false
                        scope.launch {
                            viewModel.setTripNote(tripId, noteDraft)
                            reload += 1
                        }
                    },
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { editingNote = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }


    videoFailure?.let { (title, text) ->
        AlertDialog(
            onDismissRequest = { videoFailure = null },
            title = { Text(title) },
            text = { Text(text) },
            confirmButton = {
                TextButton(onClick = { videoFailure = null }) {
                    Text(stringResource(R.string.action_ok))
                }
            },
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        ScreenHeader(
            title = stringResource(R.string.trip_detail_title),
            subtitle = trip?.let { tripValue ->
                // While replaying, the header clock is the moment being
                // replayed; stopped, it goes back to when the trip started.
                activePlaybackFrame?.let { frame -> formatDateTimeSeconds(frame.t) }
                    ?: formatDateTime(tripValue.startedAt)
            },
            onBack = onBack,
            actions = {
                if (points.size >= 2) {
                    TextButton(
                        onClick = {
                            if (playbackActive) {
                                playbackActive = false
                                playbackRunning = false
                            } else {
                                playbackActive = true
                                playbackRunning = true
                                playbackMs = points.first().t
                                trimming = false
                                splitting = false
                                splitInto = false
                                adjustingMark = null
                                cutIndex = null
                                selectedLegId = null
                                scope.launch { listState.animateScrollToItem(0) }
                            }
                        },
                    ) {
                        Text(
                            stringResource(
                                if (playbackActive) R.string.trip_playback_stop else R.string.trip_playback,
                            ),
                        )
                    }
                }
            },
        )

        // Pinned: the map and the selected leg stay in place while the list
        // below scrolls. Picking a leg then never means scrolling back up to
        // look at the map, which is exactly what comparing legs is about.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(240.dp),
        ) {
            TrackMap(
                tracks = tracks,
                modifier = Modifier.fillMaxSize(),
                markers = when {
                    playbackActive -> activePlaybackFrame?.let {
                        listOf(MapMarker(it.at, emphasized = true))
                    } ?: emptyList()
                    trimming -> trimMarkers
                    splitting || adjustingMark != null -> splitMarkers
                    else -> markers
                },
                tilesEnabled = settings.mapTiles,
                basemap = settings.basemap,
                customTileUrl = settings.customTileUrl,
                customTilesGcj02 = settings.customTilesGcj02,
                highlight = when {
                    playbackActive -> activePlaybackFrame?.path
                    else -> cutPath ?: selectedTrack
                },
                onMarkerTap = when {
                    playbackActive -> null
                    trimming -> { index -> cutIndex = index }
                    splitting || adjustingMark != null -> { index -> splitIndex = index }
                    else -> null
                },
                focusBounds = playbackFocusBounds ?: trimFocusBounds,
            )
            if (!trimming && !splitting && adjustingMark == null && !playbackActive) {
                selectedLeg?.let { leg ->
                    LegOverlay(
                        leg = leg,
                        identity = selectedIdentity,
                        edgeLabel = selectedEdge?.endpointPairDisplay,
                        onClear = { selectedLegId = null },
                        onEdit = if (selectedEdge != null) {
                            { onEditLeg(tripId, leg.id) }
                        } else {
                            null
                        },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(8.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // The picker sits right under the map: drag the arrow or tap a dot,
            // either moves the same selected fix. The mark uses its timestamp,
            // so the segmenter sees it exactly like one pressed while recording.
            if ((splitting || adjustingMark != null) && points.size >= 2) {
                item {
                    SectionCard(
                        title = stringResource(
                            when {
                                adjustingMark != null -> R.string.trip_mark_adjust_title
                                splitInto -> R.string.trip_split_into
                                else -> R.string.trip_split
                            },
                        ),
                        subtitle = stringResource(
                            when {
                                adjustingMark != null -> R.string.trip_mark_adjust_hint
                                splitInto -> R.string.trip_split_into_hint
                                else -> R.string.trip_split_hint
                            },
                        ),
                    ) {
                        PointScrubber(points, splitIndex, onIndexChange = { splitIndex = it })
                        val selected = splitIndex
                        if (selected == null) {
                            Text(
                                text = stringResource(
                                    if (splitInto) R.string.trip_split_into_pick else R.string.trip_split_pick,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Text(
                                text = if (splitInto) {
                                    stringResource(
                                        R.string.trip_split_into_summary,
                                        formatDateTime(points[selected].t),
                                        selected + 1,
                                        points.size - selected,
                                    )
                                } else {
                                    stringResource(
                                        if (splitting) R.string.trip_split_summary else R.string.trip_mark_adjust_summary,
                                        formatDateTime(points[selected].t),
                                    )
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    splitting = false
                                    splitInto = false
                                    adjustingMark = null
                                    splitIndex = null
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(stringResource(R.string.action_cancel))
                            }
                            Button(
                                onClick = {
                                    val index = splitIndex ?: return@Button
                                    splittingBusy = true
                                    scope.launch {
                                        if (splitInto && adjustingMark == null) {
                                            val newTripId = viewModel.splitTripInTwo(tripId, index)
                                            splittingBusy = false
                                            if (newTripId != null) {
                                                splitting = false
                                                splitInto = false
                                                splitIndex = null
                                                message = splitIntoDoneText
                                                reload += 1
                                            } else {
                                                message = splitIntoFailedText
                                            }
                                        } else {
                                            val result = adjustingMark?.let { old ->
                                                viewModel.moveSplitAt(tripId, old, points[index].t)
                                            } ?: viewModel.splitTripAt(tripId, points[index].t)
                                            splittingBusy = false
                                            splitting = false
                                            splitInto = false
                                            adjustingMark = null
                                            splitIndex = null
                                            message = result?.let {
                                                String.format(
                                                    Locale.getDefault(),
                                                    analysisDoneFormat,
                                                    it.legCount,
                                                    it.osmLegs,
                                                    osmStatus.getValue(it.osmOutcome),
                                                )
                                            } ?: noPointsText
                                            reload += 1
                                        }
                                    }
                                },
                                enabled = splitIndex != null && !splittingBusy,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    stringResource(
                                        if (splitInto && adjustingMark == null) {
                                            R.string.trip_split_into_confirm
                                        } else {
                                            R.string.trip_split_confirm
                                        },
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            if (playbackActive && points.size >= 2) {
                item {
                    val start = points.first().t
                    val end = points.last().t
                    val duration = (end - start).coerceAtLeast(1L)
                    val current = playbackMs.coerceIn(start, end)
                    SectionCard(
                        title = stringResource(R.string.trip_playback),
                        subtitle = stringResource(R.string.trip_playback_hint),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = formatDuration(current - start),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = formatDuration(end - start),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Slider(
                            value = (current - start).toFloat(),
                            valueRange = 0f..duration.toFloat(),
                            onValueChange = { value ->
                                playbackRunning = false
                                playbackMs = start + value.toLong()
                            },
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            SpeedGauge(
                                metersPerSecond = activePlaybackFrame?.speedMps ?: 0.0,
                                maxKmh = playbackGaugeMaxKmh,
                                modifier = Modifier.size(42.dp),
                            )
                            Text(
                                text = stringResource(
                                    R.string.trip_playback_speed,
                                    formatSpeedKmh(activePlaybackFrame?.speedMps ?: 0.0),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    if (playbackMs >= end) playbackMs = start
                                    playbackRunning = !playbackRunning
                                },
                            ) {
                                Text(
                                    stringResource(
                                        if (playbackRunning) R.string.trip_playback_pause
                                        else R.string.trip_playback_play,
                                    ),
                                )
                            }
                            PLAYBACK_SPEEDS.forEach { speed ->
                                FilterChip(
                                    selected = playbackSpeed == speed,
                                    onClick = { playbackSpeed = speed },
                                    label = { Text("${speed.toInt()}x") },
                                )
                            }
                        }
                    }
                }
            }

            // A one-tap export: the clip is rendered offline, so it looks the
            // same on every device and needs no screen-recording permission.
            // The camera follows the marker at the deepest zoom, so the whole
            // tile corridor is downloaded before the first frame is drawn.
            if (points.size >= 2 && !playbackActive && !trimming && !splitting && adjustingMark == null) {
                item {
                    SectionCard(
                        title = stringResource(R.string.trip_video),
                        subtitle = stringResource(R.string.trip_video_hint),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = videoLengthMode == TripVideoLengthMode.DURATION,
                                onClick = { videoLengthMode = TripVideoLengthMode.DURATION },
                                enabled = !videoExporting,
                                label = { Text(stringResource(R.string.trip_video_mode_duration)) },
                            )
                            FilterChip(
                                selected = videoLengthMode == TripVideoLengthMode.SPEED,
                                onClick = { videoLengthMode = TripVideoLengthMode.SPEED },
                                enabled = !videoExporting,
                                label = { Text(stringResource(R.string.trip_video_mode_speed)) },
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (videoLengthMode == TripVideoLengthMode.DURATION) {
                                TRIP_VIDEO_DURATION_PRESETS_MS.forEach { preset ->
                                    FilterChip(
                                        selected = videoDurationMs == preset,
                                        onClick = { videoDurationMs = preset },
                                        enabled = !videoExporting,
                                        label = {
                                            Text(
                                                stringResource(
                                                    R.string.trip_video_duration_seconds,
                                                    (preset / 1000L).toInt(),
                                                ),
                                            )
                                        },
                                    )
                                }
                            } else {
                                TRIP_VIDEO_SPEED_PRESETS.forEach { speed ->
                                    FilterChip(
                                        selected = videoSpeed == speed,
                                        onClick = { videoSpeed = speed },
                                        enabled = !videoExporting,
                                        label = {
                                            Text(stringResource(R.string.trip_video_speed_x, speed))
                                        },
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(
                                R.string.trip_video_estimated,
                                formatSeconds(tripVideoTotalDurationMs(videoDuration)),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (videoDurationClamped) {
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
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                trip?.let { currentTrip ->
                                    videoExporting = true
                                    videoProgress = TripVideoProgress(TripVideoPhase.TILES, 0f)
                                    val shareTitle = videoShareTitle
                                    videoJob = scope.launch {
                                        try {
                                            val file = TripVideoExporter.export(
                                                context = context,
                                                trip = currentTrip,
                                                points = points,
                                                settings = settings,
                                                modeLabel = videoModeLabel,
                                                durationMs = videoDuration,
                                                onProgress = { value ->
                                                    withContext(Dispatchers.Main) {
                                                        videoProgress = value
                                                    }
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
                                                context.startActivity(
                                                    Intent.createChooser(send, shareTitle),
                                                )
                                            }.onFailure {
                                                videoFailure = shareTitle to videoNoShareText
                                            }
                                        } catch (cancel: CancellationException) {
                                            throw cancel
                                        } catch (error: Throwable) {
                                            videoFailure = videoFailedText to
                                                (error.message ?: videoFailedText)
                                        } finally {
                                            videoExporting = false
                                            videoJob = null
                                        }
                                    }
                                }
                            },
                            enabled = !videoExporting && trip != null,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                if (videoExporting) {
                                    stringResource(
                                        R.string.trip_video_exporting,
                                        (videoProgress.overall * 100).roundToInt(),
                                    )
                                } else {
                                    stringResource(R.string.trip_video_export)
                                },
                            )
                        }
                        if (videoExporting) {
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { videoProgress.overall },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(
                                    when (videoProgress.phase) {
                                        TripVideoPhase.TILES -> R.string.trip_video_phase_tiles
                                        TripVideoPhase.FRAMES -> R.string.trip_video_phase_frames
                                    },
                                    (videoProgress.fraction.coerceIn(0f, 1f) * 100).roundToInt(),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { videoJob?.cancel() },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.trip_video_cancel))
                            }
                        }
                    }
                }
            }

            // The scrubber sits right under the map so both views of the same
            // cut stay on screen: drag the arrow or tap a dot, either updates
            // the other. The end about to be discarded fades on the map.
            if (trimming && points.size >= 2) {
                item {
                    SectionCard(
                        title = stringResource(R.string.trip_trim),
                        subtitle = stringResource(
                            if (trimSide == TrimSide.TAIL) R.string.trip_trim_hint
                            else R.string.trip_trim_hint_head,
                        ),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = trimSide == TrimSide.HEAD,
                                onClick = { trimSide = TrimSide.HEAD; cutIndex = null },
                                label = { Text(stringResource(R.string.trip_trim_head)) },
                            )
                            FilterChip(
                                selected = trimSide == TrimSide.TAIL,
                                onClick = { trimSide = TrimSide.TAIL; cutIndex = null },
                                label = { Text(stringResource(R.string.trip_trim_tail)) },
                            )
                        }
                        PointScrubber(
                            points,
                            cutIndex,
                            onIndexChange = { cutIndex = it },
                            defaultIndex = if (trimSide == TrimSide.HEAD) 0 else points.lastIndex,
                        )
                        if (cutIndex == null) {
                            Text(
                                text = stringResource(R.string.trip_trim_pick),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            val plan = trimPlan(trimSide, cutIndex!!, points.size)
                            if (plan != null) {
                                Text(
                                    text = stringResource(
                                        if (trimSide == TrimSide.TAIL) R.string.trip_trim_summary
                                        else R.string.trip_trim_summary_head,
                                        plan.keepCount,
                                        plan.dropCount,
                                        formatDateTime(points[plan.boundaryIndex].t),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { trimming = false; cutIndex = null },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(stringResource(R.string.action_cancel))
                            }
                            Button(
                                onClick = {
                                    cutIndex?.let { index ->
                                        val plan = trimPlan(trimSide, index, points.size) ?: return@let
                                        trimmingBusy = true
                                        scope.launch {
                                            val result = when (trimSide) {
                                                TrimSide.TAIL -> viewModel.trimTripTail(tripId, plan.repositoryCount)
                                                TrimSide.HEAD -> viewModel.trimTripHead(tripId, plan.repositoryCount)
                                            }
                                            trimmingBusy = false
                                            trimming = false
                                            cutIndex = null
                                            message = result?.let {
                                                String.format(
                                                    Locale.getDefault(),
                                                    analysisDoneFormat,
                                                    it.legCount,
                                                    it.osmLegs,
                                                    osmStatus.getValue(it.osmOutcome),
                                                )
                                            } ?: noPointsText
                                            reload += 1
                                        }
                                    }
                                },
                                enabled = cutIndex != null &&
                                    trimPlan(trimSide, cutIndex!!, points.size) != null && !trimmingBusy,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(stringResource(R.string.trip_trim_confirm))
                            }
                        }
                    }
                }
            }

            item {
                SectionCard {
                    val value = trip
                    if (value == null) {
                        Text(stringResource(R.string.samples_none))
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = modeLabel(value.mode),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = stringResource(
                                        when (value.status) {
                                            com.geno1024.ai.mapoftime.data.TripStatus.RECORDING ->
                                                R.string.trip_status_recording
                                            com.geno1024.ai.mapoftime.data.TripStatus.INTERRUPTED ->
                                                R.string.trip_status_interrupted
                                            com.geno1024.ai.mapoftime.data.TripStatus.FINISHED ->
                                                R.string.trip_status_finished
                                        },
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Pill(
                                text = pluralStringResource(R.plurals.trip_legs_count, value.legCount, value.legCount),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        StatRow(
                            stringResource(R.string.record_distance) to formatDistance(value.distanceM),
                            stringResource(R.string.trip_duration) to formatDuration(value.durationMs),
                            stringResource(R.string.trip_points) to value.pointCount.toString(),
                        )
                        if (markTimes.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = stringResource(R.string.trip_marks),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = stringResource(R.string.trip_marks_hint),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            markTimes.forEach { t ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = formatDateTime(t),
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = {
                                            if (markBusy) return@TextButton
                                            val nearest = points.indices.minByOrNull { abs(points[it].t - t) }
                                                ?: return@TextButton
                                            trimming = false
                                            splitting = false
                                            splitInto = false
                                            adjustingMark = t
                                            splitIndex = nearest
                                            scope.launch { listState.animateScrollToItem(0) }
                                        },
                                        enabled = !markBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                    ) {
                                        Text(stringResource(R.string.trip_mark_adjust))
                                    }
                                    TextButton(
                                        onClick = {
                                            if (markBusy) return@TextButton
                                            markBusy = true
                                            scope.launch {
                                                val result = viewModel.removeSplitAt(tripId, t)
                                                markBusy = false
                                                message = result?.let {
                                                    String.format(
                                                        Locale.getDefault(),
                                                        analysisDoneFormat,
                                                        it.legCount,
                                                        it.osmLegs,
                                                        osmStatus.getValue(it.osmOutcome),
                                                    )
                                                } ?: noPointsText
                                                reload += 1
                                            }
                                        },
                                        enabled = !markBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                    ) {
                                        Text(stringResource(R.string.trip_mark_remove))
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = value.note ?: stringResource(R.string.trip_note_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (value.note == null) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    noteDraft = value.note.orEmpty()
                                    editingNote = true
                                },
                            ) {
                                Text(
                                    stringResource(
                                        if (value.note == null) R.string.trip_note_add else R.string.action_edit,
                                    ),
                                )
                            }
                        } 
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.trip_mode),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(4.dp))
                        ModeFilter(
                            selected = value.mode,
                            includeAll = false,
                            onSelect = { picked ->
                                if (picked == null || picked == value.mode || changingMode) {
                                    return@ModeFilter
                                }
                                scope.launch {
                                    changingMode = true
                                    val result = viewModel.setTripMode(tripId, picked)
                                    changingMode = false
                                    message = result?.let {
                                        String.format(
                                            Locale.getDefault(),
                                            analysisDoneFormat,
                                            it.legCount,
                                            it.osmLegs,
                                            osmStatus.getValue(it.osmOutcome),
                                        )
                                    } ?: noPointsText
                                    reload += 1
                                }
                            },
                        )
                        if (changingMode) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.trip_analyzing),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            item {
                Text(
                    text = stringResource(R.string.trip_legs_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                )
                if (legs.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.trip_legs_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }

            if (legs.isEmpty()) {
                item {
                    SectionCard {
                        Text(
                            text = stringResource(R.string.trip_no_legs),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                itemsIndexed(legs, key = { _, leg -> leg.id }) { index, leg ->
                    LegRow(
                        index = index,
                        leg = leg,
                        identity = when {
                            leg.partial -> MatchKind.PARTIAL
                            leg.edgeId == null -> MatchKind.UNMATCHED
                            else -> identities[leg.edgeId] ?: MatchKind.UNMATCHED
                        },
                        edgeLabel = leg.edgeId?.let { edgesById[it]?.endpointPairDisplay },
                        selected = leg.id == selectedLegId,
                        onClick = {
                            selectedLegId = if (selectedLegId == leg.id) null else leg.id
                        },
                    )
                }
            }

            message?.let { text ->
                item {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }

            // Trimming only makes sense for a recording with raw fixes; an
            // imported trip has legs but nothing to cut, and cutting a live
            // recording would race the service still writing points.
            if (points.size >= 2 &&
                trip?.status != com.geno1024.ai.mapoftime.data.TripStatus.RECORDING
            ) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                playbackActive = false
                                playbackRunning = false
                                trimSide = TrimSide.HEAD
                                trimming = true
                                splitting = false
                                splitInto = false
                                adjustingMark = null
                                cutIndex = null
                                selectedLegId = null
                                // The picker is the first item; make sure it is
                                // in view even if the leg list was scrolled down.
                                scope.launch { listState.animateScrollToItem(0) }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(R.string.trip_trim_head))
                        }
                        OutlinedButton(
                            onClick = {
                                playbackActive = false
                                playbackRunning = false
                                trimSide = TrimSide.TAIL
                                trimming = true
                                splitting = false
                                splitInto = false
                                adjustingMark = null
                                cutIndex = null
                                selectedLegId = null
                                scope.launch { listState.animateScrollToItem(0) }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(R.string.trip_trim_tail))
                        }
                        OutlinedButton(
                            onClick = {
                                playbackActive = false
                                playbackRunning = false
                                splitting = true
                                trimming = false
                                splitInto = false
                                adjustingMark = null
                                splitIndex = null
                                selectedLegId = null
                                scope.launch { listState.animateScrollToItem(0) }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(R.string.trip_split))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }

            // Re-analysing and deleting are rare, destructive or slow actions;
            // they belong after the data, not between it and the map.
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = {
                            if (analyzing) return@Button
                            scope.launch {
                                analyzing = true
                                val result = viewModel.analyze(tripId)
                                analyzing = false
                                message = result?.let {
                                    String.format(
                                        Locale.getDefault(),
                                        analysisDoneFormat,
                                        it.legCount,
                                        it.osmLegs,
                                        osmStatus.getValue(it.osmOutcome),
                                    )
                                } ?: noPointsText
                                reload += 1
                            }
                        },
                        modifier = Modifier.weight(1f),
                        enabled = !analyzing,
                    ) {
                        if (analyzing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(Modifier.size(8.dp))
                            Text(stringResource(R.string.trip_analyzing))
                        } else {
                            Text(stringResource(R.string.trip_reanalyze))
                        }
                    }
                    OutlinedButton(
                        onClick = { confirmDelete = true },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    ) {
                        Text(stringResource(R.string.trip_delete))
                    }
                }
            }
        }
    }
}

/**
 * Clock row plus the draggable arrow, shared by trimming and post-hoc splits.
 * The value is a fix index rather than an epoch millisecond: timestamps are
 * ~1.7e12 and lose precision as a Float, while dense tail fixes are much
 * easier to pick apart by index.
 */
@Composable
private fun PointScrubber(
    points: List<TrackPoint>,
    index: Int?,
    onIndexChange: (Int) -> Unit,
    defaultIndex: Int = points.lastIndex,
    modifier: Modifier = Modifier,
) {
    val shown = index ?: defaultIndex
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = formatClock(points.first().t),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = formatClock(points[shown].t),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.error,
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = formatClock(points.last().t),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    val previousLabel = stringResource(R.string.trip_scrub_previous)
    val nextLabel = stringResource(R.string.trip_scrub_next)
    Row(verticalAlignment = Alignment.CenterVertically) {
        ScrubStepButton(
            arrow = "←",
            label = previousLabel,
            enabled = shown > 0,
            points = points,
            shown = shown,
            direction = -1,
            onIndexChange = onIndexChange,
        )
        Slider(
            value = shown.toFloat(),
            valueRange = 0f..points.lastIndex.toFloat(),
            onValueChange = { value -> onIndexChange(value.toInt().coerceIn(0, points.lastIndex)) },
            modifier = modifier.weight(1f),
        )
        ScrubStepButton(
            arrow = "→",
            label = nextLabel,
            enabled = shown < points.lastIndex,
            points = points,
            shown = shown,
            direction = +1,
            onIndexChange = onIndexChange,
        )
    }
}

/** Held this long before an arrow starts repeating instead of tapping once. */
private const val SCRUB_HOLD_DELAY_MS = 400L

/** First repeat interval; it shrinks by a quarter on every step after that. */
private const val SCRUB_HOLD_START_MS = 120L

/** Floor for the accelerating repeat, so a long recording can be crossed fast. */
private const val SCRUB_HOLD_MIN_MS = 25L

/** Each held repeat interval is a quarter shorter than the last, down to the floor. */
internal fun nextScrubInterval(currentMs: Long): Long =
    (currentMs * 3 / 4).coerceAtLeast(SCRUB_HOLD_MIN_MS)

/**
 * How soon after a held step a click is treated as that hold's release rather
 * than a fresh tap. The release always lands within one repeat interval of the
 * last step (at most [SCRUB_HOLD_START_MS]).
 */
private const val SCRUB_RELEASE_GRACE_MS = 160L

/**
 * True when a click arriving at [now] is the release of a held run rather than
 * a fresh tap. Both timestamps are [SystemClock.uptimeMillis] values; 0 means
 * no held step has been recorded.
 */
internal fun isHeldRelease(lastRepeatAt: Long, now: Long): Boolean =
    lastRepeatAt != 0L && now - lastRepeatAt <= SCRUB_RELEASE_GRACE_MS

/**
 * One scrubber arrow. A tap steps once on release, exactly like before;
 * keeping the finger down starts repeating after [SCRUB_HOLD_DELAY_MS] and
 * keeps accelerating, so trimming a two-hour recording does not mean dozens
 * of taps. The click that ends a hold is ignored so releasing does not tack
 * one extra step onto the run.
 *
 * The ignore test is a timestamp, not a boolean. A boolean has to be cleared
 * when the next press starts, and that clearing runs in a [LaunchedEffect]
 * keyed on the pressed state: on a quick tap during a janky frame the press
 * and release can both land before a recomposition, the effect never sees the
 * press, and the flag stays set — which used to swallow every later tap. A
 * timestamp expires on its own, so a missed press can only ever cost the one
 * click that already happened.
 */
@Composable
private fun ScrubStepButton(
    arrow: String,
    label: String,
    enabled: Boolean,
    points: List<TrackPoint>,
    shown: Int,
    direction: Int,
    onIndexChange: (Int) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    // Uptime of the last step a held arrow produced; 0 means "not holding".
    val lastRepeatAt = remember { AtomicLong(0L) }
    LaunchedEffect(pressed, enabled) {
        if (!pressed || !enabled) return@LaunchedEffect
        delay(SCRUB_HOLD_DELAY_MS)
        // Track the index locally: the parent's recomposition lands after the
        // delay, so reading `shown` back right away would still see the old
        // index and stop after a single repeat.
        var at = shown
        var interval = SCRUB_HOLD_START_MS
        while (true) {
            val next = stepScrubIndex(points, at, direction)
            if (next == at) break
            at = next
            onIndexChange(next)
            lastRepeatAt.set(SystemClock.uptimeMillis())
            delay(interval)
            interval = nextScrubInterval(interval)
        }
    }
    TextButton(
        onClick = {
            val last = lastRepeatAt.get()
            if (isHeldRelease(last, SystemClock.uptimeMillis())) {
                // Release of a hold: consume the marker so the next tap is
                // never mistaken for another release.
                lastRepeatAt.set(0L)
            } else {
                onIndexChange(stepScrubIndex(points, shown, direction))
            }
        },
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 8.dp),
        interactionSource = interaction,
        modifier = Modifier.semantics { contentDescription = label },
    ) {
        Text(arrow)
    }
}

/** Below this average speed the fixes are a standstill, not travel. */
private const val STATIONARY_SPEED_MPS = 0.35

/** Fixes on either side used to decide whether a point is standing still. */
private const val STATIONARY_WINDOW = 2

/** One tap never skips more than this many fixes, even in a very long stop. */
private const val MAX_SCRUB_STEP = 100

/**
 * A phone lying still still jitters a metre or two between fixes. Comparing
 * fixes a couple of steps apart cancels that noise: over a window a standstill
 * goes nowhere, while even slow travel keeps moving away. The window looks
 * back the way we came ([direction]) so the first moving fix after a stop is
 * not mistaken for part of it.
 */
private fun isStationary(points: List<TrackPoint>, index: Int, direction: Int): Boolean {
    val last = points.lastIndex
    var first: Int
    var end: Int
    if (direction > 0) {
        first = (index - STATIONARY_WINDOW).coerceAtLeast(0)
        end = index
        if (end == first && first < last) end = (index + STATIONARY_WINDOW).coerceAtMost(last)
    } else {
        first = index
        end = (index + STATIONARY_WINDOW).coerceAtMost(last)
        if (end == first && first > 0) first = (index - STATIONARY_WINDOW).coerceAtLeast(0)
    }
    if (end <= first) return false
    val seconds = (points[end].t - points[first].t) / 1000.0
    if (seconds <= 0.0) return false
    val distance = Geo.distanceMeters(points[first].at, points[end].at)
    return distance / seconds <= STATIONARY_SPEED_MPS && distance <= 6.0
}

/**
 * Where an arrow tap lands. Moving through ordinary fixes is one step at a
 * time; once the fixes around [from] stop moving, one tap crosses the whole
 * standstill instead of stepping through a pile of GPS noise.
 */
internal fun stepScrubIndex(points: List<TrackPoint>, from: Int, direction: Int): Int {
    val last = points.lastIndex
    if (last <= 0) return 0
    var step = 1
    if (isStationary(points, from, direction)) {
        while (step < MAX_SCRUB_STEP) {
            val next = from + direction * step
            if (next !in 0..last || !isStationary(points, next, direction)) break
            step++
        }
    }
    return (from + direction * step).coerceIn(0, last)
}

@Composable
private fun LegOverlay(
    leg: Leg,
    identity: MatchKind?,
    edgeLabel: String?,
    onClear: () -> Unit,
    onEdit: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
        shadowElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, top = 6.dp, end = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = leg.label ?: edgeLabel ?: stringResource(R.string.leg_unnamed),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    identity?.let {
                        Spacer(Modifier.width(8.dp))
                        MatchBadge(it)
                    }
                }
                Text(
                    text = buildString {
                        append(stringResource(R.string.leg_time_short, formatDuration(leg.durationMs)))
                        append(" · ")
                        append(formatDistance(leg.distanceM))
                        if (leg.stoppedMs > 0) {
                            append(" · ")
                            append(stringResource(R.string.leg_wait_short, formatSeconds(leg.stoppedMs)))
                        }
                        if (leg.signalWaitMs > 0) {
                            append(" · ")
                            append(stringResource(R.string.leg_signal_short, formatSeconds(leg.signalWaitMs)))
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(
                        R.string.leg_window,
                        formatClock(leg.startMs),
                        formatClock(leg.endMs),
                    ) + " · " + stringResource(
                        if (leg.direction > 0) R.string.edge_forward else R.string.edge_backward,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (onEdit != null) {
                TextButton(
                    onClick = onEdit,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Text("✎")
                }
            }
            TextButton(
                onClick = onClear,
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text("✕")
            }
        }
    }
}

@Composable
private fun LegRow(
    index: Int,
    leg: Leg,
    identity: MatchKind,
    edgeLabel: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    val decoration = if (selected) {
        Modifier.border(2.dp, MaterialTheme.colorScheme.secondary, shape)
    } else {
        Modifier
    }
    SectionCard(modifier = decoration.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "%02d".format(index + 1),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 12.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = leg.label ?: edgeLabel ?: stringResource(R.string.leg_unnamed),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                )
                Text(
                    text = buildString {
                        append(formatDistance(leg.distanceM))
                        append(" · ")
                        append(formatDuration(leg.durationMs))
                        if (leg.stoppedMs > 0) {
                            append(" · ")
                            append(stringResource(R.string.sample_waiting, formatSeconds(leg.stoppedMs)))
                        }
                        if (leg.signalWaitMs > 0) {
                            append(" · ")
                            append(stringResource(R.string.sample_signal_wait, formatSeconds(leg.signalWaitMs)))
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            MatchBadge(identity)
        }
    }
}

/**
 * A compact speed dial for the replay card: one 240° arc whose filled part is
 * the current speed against the trip-wide [maxKmh]. It shares the exported
 * video's scale, so both read the same.
 */
@Composable
private fun SpeedGauge(
    metersPerSecond: Double,
    maxKmh: Double,
    modifier: Modifier = Modifier,
) {
    val trackColor = MaterialTheme.colorScheme.outlineVariant
    val accentColor = MaterialTheme.colorScheme.primary
    val kmh = (metersPerSecond.coerceAtLeast(0.0) * 3.6).coerceAtMost(maxKmh)
    val fraction = if (maxKmh <= 0.0) 0f else (kmh / maxKmh).toFloat().coerceIn(0f, 1f)
    Canvas(modifier) {
        val stroke = 4.dp.toPx()
        val radius = (size.minDimension - stroke) / 2f
        val center = Offset(size.width / 2f, size.height / 2f)
        val topLeft = Offset(center.x - radius, center.y - radius)
        val arcSize = Size(radius * 2f, radius * 2f)
        drawArc(
            color = trackColor,
            startAngle = PLAYBACK_GAUGE_START_ANGLE,
            sweepAngle = PLAYBACK_GAUGE_SWEEP_ANGLE,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        if (fraction > 0f) {
            drawArc(
                color = accentColor,
                startAngle = PLAYBACK_GAUGE_START_ANGLE,
                sweepAngle = PLAYBACK_GAUGE_SWEEP_ANGLE * fraction,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
        for (i in 0..4) {
            val angle = (PLAYBACK_GAUGE_START_ANGLE + PLAYBACK_GAUGE_SWEEP_ANGLE * i / 4f) * PI / 180.0
            val dx = cos(angle).toFloat()
            val dy = sin(angle).toFloat()
            drawLine(
                color = trackColor,
                start = center + Offset(dx * (radius - stroke * 1.5f), dy * (radius - stroke * 1.5f)),
                end = center + Offset(dx * (radius - stroke * 3f), dy * (radius - stroke * 3f)),
                strokeWidth = stroke * 0.6f,
                cap = StrokeCap.Round,
            )
        }
    }
}

private const val PLAYBACK_GAUGE_START_ANGLE = 150f
private const val PLAYBACK_GAUGE_SWEEP_ANGLE = 240f

