package com.geno1024.ai.mapoftime.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.geno1024.ai.mapoftime.R
import com.geno1024.ai.mapoftime.data.AppMode
import com.geno1024.ai.mapoftime.ui.agg.AggApp

private enum class Tab(val labelRes: Int, val glyph: String) {
    RECORD(R.string.nav_record, "◉"),
    TRIPS(R.string.nav_trips, "≡"),
    NETWORK(R.string.nav_network, "⌗"),
    SETTINGS(R.string.nav_settings, "⚙"),
}

/**
 * Top-level navigation: four tabs plus a one-level detail stack.
 *
 * A detail route is stored as a string (`trip:7`, `edge:12`) so it survives
 * a rotation without needing a custom `Saver` for a sealed hierarchy.
 *
 * There is no NavHost, so opening a detail disposes the list screen. A
 * [rememberSaveableStateHolder] keeps each screen's saveable state (including
 * `LazyColumn` / `verticalScroll` offsets) under its own key, so pressing Back
 * restores the list exactly where it was instead of jumping to the top.
 */
@Composable
fun App(viewModel: AppViewModel, appMode: AppMode = AppMode.CLASSIC) {
    // The alternative shell is a different app over the same trips. Nothing
    // here is shared with the classic navigation: one preference decides which
    // tree composes, so switching feels like opening another application.
    if (appMode == AppMode.GRAPH) {
        AggApp(viewModel)
        return
    }
    var tab by rememberSaveable { mutableStateOf(Tab.RECORD.name) }
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    var detailStack by rememberSaveable { mutableStateOf<ArrayList<String>>(arrayListOf()) }
    // An edge endpoint can ask the network tab to preselect its node. It is a
    // one-shot request: NetworkScreen consumes it, so coming back later restores
    // whatever selection the user made there instead of snapping to it again.
    var networkNode by rememberSaveable { mutableStateOf<String?>(null) }
    val stateHolder = rememberSaveableStateHolder()

    // Announced by TalkBack in place of the unlabelled dot.
    val updateBadge = stringResource(R.string.update_badge)
    fun pushDetail(route: String) {
        val current = detail
        detailStack = ArrayList(detailStack).apply { if (current != null) add(current) }
        detail = route
    }
    fun popDetail() {
        val stack = ArrayList(detailStack)
        detail = stack.removeLastOrNull()
        detailStack = stack
    }
    val closeDetail = { popDetail() }
    val openNode: (String) -> Unit = { key ->
        val current = detail
        detailStack = ArrayList(detailStack).apply { if (current != null) add(current) }
        networkNode = key
        tab = Tab.NETWORK.name
        detail = null
    }
    BackHandler(enabled = detail != null) { popDetail() }
    BackHandler(enabled = detail == null && detailStack.isNotEmpty()) { popDetail() }

    Surface(color = MaterialTheme.colorScheme.background) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    Tab.entries.forEach { entry ->
                        val selected = tab == entry.name && detail == null
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                detail = null
                                detailStack = arrayListOf()
                                tab = entry.name
                                if (entry == Tab.SETTINGS) viewModel.recheckIfStale()
                            },
                            icon = {
                                // The update lives in Settings, so point there.
                                if (entry == Tab.SETTINGS && viewModel.hasUpdate) {
                                    BadgedBox(badge = { Badge() }) {
                                        Text(
                                            text = entry.glyph,
                                            modifier = Modifier.semantics {
                                                stateDescription = updateBadge
                                            },
                                        )
                                    }
                                } else {
                                    Text(entry.glyph)
                                }
                            },
                            label = { Text(stringResource(entry.labelRes)) },
                        )
                    }
                }
            },
        ) { padding ->
            val route = detail
            val tripId = route?.takeIf { it.startsWith("trip:") }
                ?.removePrefix("trip:")?.toLongOrNull()
            val splitTripId = route?.takeIf { it.startsWith("tripSplit:") }
                ?.removePrefix("tripSplit:")?.toLongOrNull()
            val edgeId = route?.takeIf { it.startsWith("edge:") }
                ?.substringAfter(':')?.toLongOrNull()
            val legRoute = route?.takeIf { it.startsWith("tripLeg:") }?.removePrefix("tripLeg:")
            val legTripId = legRoute?.substringBefore(':')?.toLongOrNull()
            val legId = legRoute?.substringAfter(':')?.toLongOrNull()

            // Each tab and each detail gets its own bucket. A detail never
            // shares a key with the list it was opened from, so saving one
            // cannot overwrite the other's scroll offset or filters.
            val screenKey = detail ?: "tab:$tab"
            stateHolder.SaveableStateProvider(screenKey) {
                when {
                    tripId != null -> TripDetailScreen(
                        viewModel = viewModel,
                        tripId = tripId,
                        onBack = closeDetail,
                        onEditLeg = { tId, lId -> pushDetail("tripLeg:$tId:$lId") },
                        onExportVideo = { id -> pushDetail("tripVideo:$id") },
                        modifier = Modifier.padding(padding),
                    )

                    splitTripId != null -> TripDetailScreen(
                        viewModel = viewModel,
                        tripId = splitTripId,
                        onBack = closeDetail,
                        onEditLeg = { tId, lId -> pushDetail("tripLeg:$tId:$lId") },
                        onExportVideo = { id -> pushDetail("tripVideo:$id") },
                        startSplitInto = true,
                        modifier = Modifier.padding(padding),
                    )

                    legTripId != null && legId != null -> LegEditScreen(
                        viewModel = viewModel,
                        tripId = legTripId,
                        legId = legId,
                        onBack = closeDetail,
                        onOpenNode = openNode,
                        modifier = Modifier.padding(padding),
                    )

                    edgeId != null -> EdgeDetailScreen(
                        viewModel = viewModel,
                        edgeId = edgeId,
                        onBack = closeDetail,
                        onOpenNode = openNode,
                        modifier = Modifier.padding(padding),
                    )

                    route?.startsWith("tripVideo:") == true -> {
                        val videoTripId = route.removePrefix("tripVideo:").toLongOrNull()
                        if (videoTripId != null) {
                            TripVideoScreen(
                                viewModel = viewModel,
                                tripId = videoTripId,
                                onBack = closeDetail,
                                modifier = Modifier.padding(padding),
                            )
                        }
                    }

                    else -> when (Tab.entries.firstOrNull { it.name == tab } ?: Tab.RECORD) {
                        Tab.RECORD -> RecordScreen(
                            viewModel = viewModel,
                            modifier = Modifier.padding(padding),
                        )

                        Tab.TRIPS -> TripsScreen(
                            viewModel = viewModel,
                            onOpenTrip = { id -> detail = "trip:$id" },
                            modifier = Modifier.padding(padding),
                        )

                        Tab.NETWORK -> NetworkScreen(
                            viewModel = viewModel,
                            onOpenEdge = { id -> detail = "edge:$id" },
                            requestedNode = networkNode,
                            onNodeRequestHandled = { networkNode = null },
                            modifier = Modifier.padding(padding),
                        )

                        Tab.SETTINGS -> SettingsScreen(
                            viewModel = viewModel,
                            onOpenTripForSplit = { id -> detail = "tripSplit:$id" },
                            modifier = Modifier.padding(padding),
                        )
                    }
                }
            }
        }
    }
}
