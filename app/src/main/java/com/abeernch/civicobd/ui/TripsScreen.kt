package com.abeernch.civicobd.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.size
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.abeernch.civicobd.core.AppSettings
import com.abeernch.civicobd.core.ColorScale
import com.abeernch.civicobd.core.RecordingRow
import com.abeernch.civicobd.core.Recordings
import com.abeernch.civicobd.core.RouteGroup
import com.abeernch.civicobd.core.RouteGroups
import com.abeernch.civicobd.core.RoutePoint
import com.abeernch.civicobd.core.Series
import com.abeernch.civicobd.core.TripEnds
import com.abeernch.civicobd.core.TripRow
import com.abeernch.civicobd.core.TripStore
import com.abeernch.civicobd.core.TripSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val dayFmt get() = SimpleDateFormat("EEE d MMM", Locale.US)
private val clockFmt get() = SimpleDateFormat("HH:mm", Locale.US)

/**
 * Every drive, and the routes driven more than once. Two views under one switch at the top,
 * so the list stays a plain list and comparisons have their own page.
 * A drive opens to its summary, route map button and charts.
 */
@Composable
fun TripsScreen(
    store: TripStore,
    fuel: com.abeernch.civicobd.core.FuelLog,
    liveTrip: com.abeernch.civicobd.core.TripTotals,
    recordings: Recordings,
    version: Int,
    settings: AppSettings,
    openTripId: Long?,
    onOpened: () -> Unit,
    onExport: (RecordingRow, List<Series>, ExportKind) -> Unit,
    onExportRoute: (RecordingRow, List<RoutePoint>, Boolean, ColorScale, Pair<Double, Double>) -> Unit,
    onDelete: (TripRow, RecordingRow?) -> Unit,
    onMerge: (List<TripRow>, (TripRow) -> Unit) -> Unit = { _, _ -> },
    activeTripId: Long = -1,
) {
    var view by rememberSaveable { mutableStateOf(0) }
    var trips by remember { mutableStateOf(emptyList<TripRow>()) }
    var recs by remember { mutableStateOf(emptyMap<Long, RecordingRow>()) }
    var open by remember { mutableStateOf<TripRow?>(null) }
    var mapFor by remember { mutableStateOf<RecordingRow?>(null) }
    var heatOpen by remember { mutableStateOf(false) }
    // The form for a drive added by hand: open, and the drive being corrected (null for a new one).
    var formOpen by remember { mutableStateOf(false) }
    var formFor by remember { mutableStateOf<TripRow?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(version) {
        withContext(Dispatchers.IO) {
            trips = store.between(0, Long.MAX_VALUE)
            recs = recordings.all().mapNotNull { r -> r.tripId?.let { it to r } }.toMap()
        }
    }
    // The open drive follows the list as it reloads (a carpooling share saved, a correction, the drive
    // in progress saved again), and closes if it is gone.
    LaunchedEffect(trips) {
        open?.let { o -> open = trips.firstOrNull { it.id == o.id } }
    }
    // Opened from a trip-summary notification.
    LaunchedEffect(openTripId, trips) {
        if (openTripId != null && trips.isNotEmpty()) {
            trips.firstOrNull { it.id == openTripId }?.let { open = it; view = 0 }
            onOpened()
        }
    }

    // Route map of one drive
    mapFor?.let { rec ->
        RouteMapFor(recordings, rec, settings, onBack = { mapFor = null }, onExportRoute = onExportRoute)
        return
    }
    // Economy of every road stretch, all drives together
    if (heatOpen) {
        AllDrivesMap(recordings, version, settings) { heatOpen = false }
        return
    }
    // Adding a drive by hand, or correcting one. Once saved, its page opens.
    if (formOpen) {
        AddDriveScreen(store, fuel, settings, liveTrip, formFor) { saved ->
            formOpen = false
            formFor = null
            if (saved != null) open = saved
        }
        return
    }
    // One drive: its figures up front, then the map or a chart, then the engine.
    open?.let { trip ->
        val rec = recs[trip.id]
        DriveDetail(
            trip, rec, store, recordings, settings,
            onBack = { open = null },
            onExport = { r, kind -> onExport(r, emptyList(), kind) },
            onDelete = { onDelete(trip, rec); open = null },
            onFullMap = { rec?.let { mapFor = it } },
            onEdit = if (trip.manual) ({ formFor = trip; formOpen = true }) else null,
            onShare = { total, count ->
                scope.launch {
                    withContext(Dispatchers.IO) { store.setShare(trip.id, total, count) }
                    open = trip.copy(shared = total, passengers = count)
                    com.abeernch.civicobd.core.LiveBus.tripsChanged()
                    com.abeernch.civicobd.widget.TripWidget.refresh(context)
                }
            },
        )
        return
    }

    Column(Modifier.fillMaxSize()) {
        // Drives picked for merging; empty when not selecting.
        var picking by remember { mutableStateOf(false) }
        var picked by remember { mutableStateOf(setOf<Long>()) }
        fun stopPicking() { picking = false; picked = emptySet() }
        if (picking) BackHandler { stopPicking() }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SegmentSwitch(listOf("Drives", "Routes"), view.toFloat()) { view = it; stopPicking() }
            Spacer(Modifier.weight(1f))
            if (view == 0 && !picking) {
                // A drive the app did not record.
                Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(20.dp))
                        .semantics { contentDescription = "Add a drive" }
                        .pressable {
                            if (com.abeernch.civicobd.core.Pro.active) { formFor = null; formOpen = true }
                            else ProNav.ask("Add a drive by hand")
                        },
                    contentAlignment = Alignment.Center,
                ) { IconPlus(Palette.Accent, 22.dp) }
            }
            if (view == 0 && trips.count { !it.manual } >= 2) {
                Text(
                    if (picking) "Cancel" else "Select",
                    style = Type.body.copy(color = Palette.Accent),
                    modifier = Modifier.pressable {
                        if (picking) stopPicking()
                        else if (com.abeernch.civicobd.core.Pro.active) picking = true
                        else ProNav.ask("Merge drives")
                    }.padding(8.dp),
                )
            }
        }
        if (view == 0) {
            // Free users see the last 30 days of drives; every drive is kept, and all of them show with Pro.
            val pro = com.abeernch.civicobd.core.Pro.active
            val cutoff = System.currentTimeMillis() - com.abeernch.civicobd.core.Pro.FREE_HISTORY_DAYS * 86_400_000L
            val shown = if (pro) trips else trips.filter { it.startMs >= cutoff || it.id == activeTripId }
            Box(Modifier.weight(1f)) {
                DriveList(
                    shown, recs, picking, picked, activeTripId, hidden = trips.size - shown.size,
                    onOpen = { t ->
                        if (picking) {
                            if (t.id != activeTripId && !t.manual) picked = if (t.id in picked) picked - t.id else picked + t.id
                        } else open = t
                    },
                    // Only recorded drives can be joined: not the one still being recorded, nor one added by hand.
                    onLongPress = { t ->
                        if (!pro) ProNav.ask("Merge drives")
                        else if (t.id != activeTripId && !t.manual) { picking = true; picked = picked + t.id }
                    },
                )
            }
            if (picking) {
                Column(Modifier.fillMaxWidth().background(Palette.Surface).padding(horizontal = 20.dp, vertical = 12.dp)) {
                    val chosen = trips.filter { it.id in picked }
                    Text(
                        if (chosen.size < 2) "Pick two or more drives to join into one."
                        else "${chosen.size} drives, ${fmt(chosen.sumOf { it.distanceKm }, 1)} km in all. Drives in between that are not picked stay separate.",
                        style = Type.label,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlineButton(
                        if (chosen.size < 2) "Merge" else "Merge ${chosen.size} drives",
                        color = if (chosen.size >= 2) Palette.Accent else Palette.Label,
                    ) {
                        if (chosen.size >= 2) onMerge(chosen.sortedBy { it.startMs }) { merged -> stopPicking(); open = merged }
                    }
                }
            }
        } else if (com.abeernch.civicobd.core.Pro.active) {
            RoutesView(trips, recs, recordings, settings, onOpen = { open = it }, onAllDrivesMap = { heatOpen = true })
        } else {
            Box(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
                ProLocked("Routes", "Your repeat drives grouped by route: the quickest, the most economical, and a fuel map of every road you drive.")
            }
        }
    }
}

// ---- Drives ----

@Composable
private fun DriveList(
    trips: List<TripRow>,
    recs: Map<Long, RecordingRow>,
    picking: Boolean,
    picked: Set<Long>,
    activeTripId: Long,
    hidden: Int = 0,
    onOpen: (TripRow) -> Unit,
    onLongPress: (TripRow) -> Unit,
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (trips.isEmpty() && hidden == 0) {
            item { Text("No drives yet. They are recorded automatically once the car connects.", style = Type.label) }
        } else if (!picking && com.abeernch.civicobd.core.Pro.active && trips.count { !it.manual } >= 2) {
            item { Text("Hold a drive to select drives to merge.", style = Type.label.copy(fontSize = Type.sz(13f))) }
        }
        items(trips, key = { it.id }) { t ->
            DriveCard(
                t, recs[t.id]?.source,
                picking = picking,
                picked = t.id in picked,
                lock = when {
                    !picking -> null
                    t.id == activeTripId -> "live"
                    t.manual -> "by hand"
                    else -> null
                },
                onClick = { onOpen(t) },
                onLongClick = { onLongPress(t) },
            )
        }
        if (hidden > 0) {
            item {
                ProLocked(
                    "$hidden older drive${if (hidden == 1) "" else "s"}",
                    "Free shows the last ${com.abeernch.civicobd.core.Pro.FREE_HISTORY_DAYS} days. Every drive is kept, and Pro shows them all.",
                )
            }
        }
    }
}

/**
 * One drive in the list. While selecting, [picked] says whether it is chosen, and [lock] why it cannot be
 * (the drive still being recorded, or one added by hand), shown in place of its tick box.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun DriveCard(
    t: TripRow,
    source: String?,
    picking: Boolean,
    picked: Boolean,
    lock: String?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    // A drive added by hand has no measured economy, and a time only if one was entered.
    val kml = if (!t.manual && t.fuelL > 0.01 && t.distanceKm > 0.05) t.distanceKm / t.fuelL else null
    val minutes = ((t.endMs - t.startMs) / 60_000).coerceAtLeast(0)
    val on = picking && picked
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (on) Palette.AccentSoft else androidx.compose.ui.graphics.Color.Transparent)
            .border(1.dp, if (on) Palette.Accent else Palette.Hairline, RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (picking) {
            if (lock == null) {
                // A round tick box.
                Box(
                    Modifier.size(22.dp).clip(androidx.compose.foundation.shape.CircleShape)
                        .background(if (on) Palette.Accent else androidx.compose.ui.graphics.Color.Transparent)
                        .border(1.5.dp, if (on) Palette.Accent else Palette.Label, androidx.compose.foundation.shape.CircleShape)
                )
            } else {
                Text(lock, style = Type.label.copy(fontSize = Type.sz(12f)))
            }
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(dayFmt.format(Date(t.startMs)), style = Type.body)
                val tag = if (t.manual) "Added by hand" else source?.takeIf { it != "Live" }
                if (tag != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(tag, style = Type.label.copy(fontSize = Type.sz(12f)))
                }
            }
            val line = androidx.compose.ui.text.buildAnnotatedString {
                append(clockFmt.format(Date(t.startMs)))
                append("  ·  ${fmt(t.distanceKm, 1)} km")
                if (!t.manual || t.driveS > 0) append("  ·  $minutes min")
                // An estimate is marked as one; with a carpooling share, what the drive came to after it.
                val approx = if (t.manual && t.fuelEstimated) "≈\u00A0" else ""
                if (t.shared > 0) {
                    append("  ·  net\u00A0")
                    withStyle(androidx.compose.ui.text.SpanStyle(color = if (t.netCost < 0) Lux.Green else Palette.Label)) {
                        append(approx + rupees(t.netCost))
                    }
                } else {
                    append("  ·  " + approx + rupees(t.cost))
                }
            }
            Text(line, style = Type.label)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(fmt(kml), style = Type.value.copy(fontSize = Type.sz(26f), lineHeight = Type.sz(28f), color = if (kml == null) Palette.Label else Palette.Value))
            Text("km/L", style = Type.label.copy(fontSize = Type.sz(12f)))
        }
    }
}

// ---- Routes ----

@Composable
private fun RoutesView(
    trips: List<TripRow>,
    recs: Map<Long, RecordingRow>,
    recordings: Recordings,
    settings: AppSettings,
    onOpen: (TripRow) -> Unit,
    onAllDrivesMap: () -> Unit,
) {
    var groups by remember { mutableStateOf<List<RouteGroup>?>(null) }
    var namesVersion by remember { mutableStateOf(0) }
    LaunchedEffect(trips, recs, namesVersion) {
        groups = withContext(Dispatchers.IO) {
            val ends = trips.mapNotNull { t ->
                val rec = recs[t.id] ?: return@mapNotNull null
                val e = recordings.endpoints(rec.id) ?: return@mapNotNull null
                TripEnds(t, e[0], e[1], e[2], e[3])
            }
            RouteGroups.build(ends, routeNames(settings))
        }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { OutlineButton("Fuel map of all drives", color = Palette.Accent, onClick = onAllDrivesMap) }
        val list = groups
        when {
            list == null -> item { Text("Finding repeated routes...", style = Type.label) }
            list.isEmpty() -> item {
                Text(
                    "A route appears here once you have driven between the same two places twice, " +
                        "with GPS on. Drives are compared by time, economy and cost.",
                    style = Type.label,
                )
            }
            else -> items(list, key = { it.key }) { g ->
                RouteCard(g, onOpen, onRename = { name ->
                    saveRouteName(settings, g.key, name); namesVersion++
                })
            }
        }
    }
}

internal fun routeNames(settings: AppSettings): Map<Long, String> = try {
    val o = JSONObject(settings.routeNames)
    o.keys().asSequence().associate { it.toLong() to o.getString(it) }
} catch (_: Exception) {
    emptyMap()
}

private fun saveRouteName(settings: AppSettings, key: Long, name: String) {
    val o = try { JSONObject(settings.routeNames) } catch (_: Exception) { JSONObject() }
    if (name.isBlank()) o.remove(key.toString()) else o.put(key.toString(), name.trim())
    settings.routeNames = o.toString()
}

/** One repeated route: averages up front, best and worst, and the drives behind it on request. */
@Composable
private fun RouteCard(g: RouteGroup, onOpen: (TripRow) -> Unit, onRename: (String) -> Unit) {
    var expanded by rememberSaveable(g.key) { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var name by remember(g.name) { mutableStateOf(g.name) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, Palette.Hairline, RoundedCornerShape(14.dp))
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (editing) {
                BasicTextField(
                    value = name, onValueChange = { name = it }, singleLine = true,
                    textStyle = Type.title, cursorBrush = SolidColor(Palette.Accent),
                    modifier = Modifier.weight(1f).border(1.dp, Palette.Hairline, RoundedCornerShape(8.dp)).padding(8.dp),
                )
                Text(
                    "Save", style = Type.body.copy(color = Palette.Accent),
                    modifier = Modifier.pressable { editing = false; onRename(name) }.padding(start = 12.dp),
                )
            } else {
                Text(g.name, style = Type.title, modifier = Modifier.weight(1f), maxLines = 1)
                Text(
                    "Rename", style = Type.label.copy(color = Palette.Accent),
                    modifier = Modifier.pressable { editing = true }.padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
                )
            }
        }
        Text("${g.trips.size} drives  ·  about ${fmt(g.distanceKm, 1)} km", style = Type.label)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Tile("Economy", fmt(g.avgKmL), "km/L", Modifier.weight(1f))
            Tile("Time", "${g.avgMinutes.toInt()}", "min", Modifier.weight(1f))
            Tile("Cost", "%,d".format(g.avgCost.toLong()), "Rs", Modifier.weight(1f))
        }
        Text("Averages", style = Type.label.copy(fontSize = Type.sz(12f)))
        Spacer(Modifier.height(8.dp))
        g.best?.let { ReadingRow("Best economy", "${fmt(it.distanceKm / it.fuelL)} km/L  ${dayFmt.format(Date(it.startMs))}", color = Palette.Accent) }
        g.worst?.let { ReadingRow("Worst economy", "${fmt(it.distanceKm / it.fuelL)} km/L  ${dayFmt.format(Date(it.startMs))}") }
        g.fastest?.let { ReadingRow("Quickest", "${(it.endMs - it.startMs) / 60_000} min  ${dayFmt.format(Date(it.startMs))}") }
        Text(
            if (expanded) "Hide drives" else "Show the ${g.trips.size} drives",
            style = Type.body.copy(color = Palette.Accent),
            modifier = Modifier.pressable { expanded = !expanded }.padding(vertical = 10.dp),
        )
        if (expanded) {
            val top = g.trips.maxOf { if (it.fuelL > 0.01) it.distanceKm / it.fuelL else 0.0 }.coerceAtLeast(1.0)
            g.trips.forEach { t -> RouteDriveRow(t, top) { onOpen(t) } }
        }
    }
}

/** A drive within a route: date, time taken, and its economy as a bar against the route's best. */
@Composable
private fun RouteDriveRow(t: TripRow, best: Double, onClick: () -> Unit) {
    val kml = if (t.fuelL > 0.01 && t.distanceKm > 0.05) t.distanceKm / t.fuelL else null
    Column(Modifier.fillMaxWidth().pressable(onClick = onClick).padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${dayFmt.format(Date(t.startMs))}  ${clockFmt.format(Date(t.startMs))}", style = Type.label, modifier = Modifier.weight(1f))
            Text("${(t.endMs - t.startMs) / 60_000} min", style = Type.label)
            Spacer(Modifier.width(14.dp))
            Text(fmt(kml), style = Type.body)
        }
        Box(Modifier.fillMaxWidth().padding(top = 4.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Palette.Hairline)) {
            Box(
                Modifier.fillMaxWidth(((kml ?: 0.0) / best).toFloat().coerceIn(0f, 1f)).height(3.dp)
                    .clip(RoundedCornerShape(2.dp)).background(Palette.Accent)
            )
        }
    }
}

// ---- Maps opened from here ----

@Composable
private fun RouteMapFor(
    recordings: Recordings,
    rec: RecordingRow,
    settings: AppSettings,
    onBack: () -> Unit,
    onExportRoute: (RecordingRow, List<RoutePoint>, Boolean, ColorScale, Pair<Double, Double>) -> Unit,
) {
    var route by remember(rec.id) { mutableStateOf<List<RoutePoint>?>(null) }
    LaunchedEffect(rec.id) { route = withContext(Dispatchers.IO) { com.abeernch.civicobd.core.Route.load(recordings, rec.id) } }
    val loaded = route
    if (loaded == null || loaded.size < 2) {
        BackHandler(onBack = onBack)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(if (loaded == null) "Loading route..." else "This drive has no usable GPS track.", style = Type.label)
        }
    } else {
        RouteMapScreen(
            loaded,
            SimpleDateFormat("d MMM, HH:mm", Locale.US).format(Date(rec.startMs)),
            settings,
            onBack = onBack,
            onExport = { gpx, scale, range -> onExportRoute(rec, loaded, gpx, scale, range) },
        )
    }
}

@Composable
private fun AllDrivesMap(recordings: Recordings, version: Int, settings: AppSettings, onBack: () -> Unit) {
    var heat by remember { mutableStateOf<List<com.abeernch.civicobd.core.HeatCell>?>(null) }
    LaunchedEffect(version) {
        heat = withContext(Dispatchers.IO) {
            com.abeernch.civicobd.core.Heatmap.build(recordings.all().map { com.abeernch.civicobd.core.Route.load(recordings, it.id) })
        }
    }
    val cells = heat
    if (cells == null) {
        BackHandler(onBack = onBack)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Building the fuel map...", style = Type.label) }
    } else {
        HeatMapScreen(cells, settings, onBack)
    }
}
