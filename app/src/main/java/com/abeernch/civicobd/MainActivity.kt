package com.abeernch.civicobd

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import com.abeernch.civicobd.core.Car
import com.abeernch.civicobd.core.CarStatus
import com.abeernch.civicobd.core.FuelLog
import com.abeernch.civicobd.core.Tank
import com.abeernch.civicobd.ui.CarCard
import com.abeernch.civicobd.ui.FuelScreen
import com.abeernch.civicobd.ui.HudScreen
import com.abeernch.civicobd.ui.TankCard
import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import com.abeernch.civicobd.core.Backup
import com.abeernch.civicobd.ui.Appearance
import com.abeernch.civicobd.ui.Palette
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.abeernch.civicobd.core.AppSettings
import com.abeernch.civicobd.core.LiveBus
import com.abeernch.civicobd.core.Period
import com.abeernch.civicobd.core.Summary
import com.abeernch.civicobd.core.TripStore
import com.abeernch.civicobd.service.ObdService
import com.abeernch.civicobd.ui.AppShell
import com.abeernch.civicobd.ui.DriveScreen
import com.abeernch.civicobd.ui.PairedDevice
import com.abeernch.civicobd.ui.SettingsScreen
import com.abeernch.civicobd.ui.StatsScreen
import com.abeernch.civicobd.ui.Tab
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.abeernch.civicobd.core.CsvExport
import com.abeernch.civicobd.core.CsvImport
import com.abeernch.civicobd.core.ImportSummary
import com.abeernch.civicobd.core.RecordingRow
import com.abeernch.civicobd.core.Recordings
import com.abeernch.civicobd.core.TripRow
import com.abeernch.civicobd.ui.ExportKind
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private lateinit var settings: AppSettings
    private lateinit var store: TripStore
    private lateinit var recordings: Recordings
    private lateinit var fuel: FuelLog
    private lateinit var diary: com.abeernch.civicobd.core.Diary

    // Bumped when fill-ups or car settings change, so tank and service figures refresh.
    private var fuelTick by mutableStateOf(0)

    private val pickBackup =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) restoreBackup(uri) }

    // True while the app is shrunk to the floating window over another app.
    private var inPip by mutableStateOf(false)

    // Bumped whenever an appearance setting changes, so the theme is re-applied.
    private var appearanceTick by mutableStateOf(0)

    private val pickFiles =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> importFiles(uris) }

    // Asks once for Bluetooth (Android 12+) and notifications (Android 13+), then starts the service.
    private val askPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            permissionTick++
            startServiceIfAllowed()
        }

    // Bumped when a permission answer comes back, so what depends on it (the location mark) is read again.
    private var permissionTick by mutableStateOf(0)

    // The location switch can change while the app is in view (from the quick settings), so the mark follows it.
    private val locationSwitch = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: Intent) = checkLocationSwitch()
    }

    // ---- The drive welcome: played when the app is opened for a drive ----

    // True when the welcome should play: a fresh start, or back after five minutes or more away.
    private var introArmed by mutableStateOf(false)
    // When the welcome starts on the Drive tab, once the splash has gone; 0 until then.
    private var introStartMs by mutableStateOf(0L)
    // How long the welcome waits first: none after the splash, a moment when coming back, for the Drive tab to settle.
    private var introLeadMs = 0L
    // The splash has gone (or never showed), so the welcome may start.
    private var splashOver by mutableStateOf(false)
    // When the app last went out of sight; kept across rotation.
    private var stoppedAtMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = AppSettings(this)
        stoppedAtMs = savedInstanceState?.getLong("stoppedAtMs") ?: 0L
        introArmed = savedInstanceState == null
        // Map tiles are cached inside the app's own folders; the user agent identifies the app to the tile server.
        org.osmdroid.config.Configuration.getInstance().apply {
            userAgentValue = packageName
            osmdroidBasePath = File(filesDir, "osmdroid")
            osmdroidTileCache = File(cacheDir, "osmdroid-tiles")
        }
        store = TripStore.get(this)
        recordings = Recordings(store)
        fuel = FuelLog(store)
        diary = com.abeernch.civicobd.core.Diary(store, com.abeernch.civicobd.core.Diary.dir(this))
        LiveBus.update { it.copy(fuelPrice = settings.fuelPrice) }
        // An odometer reading typed during a drive by an earlier version left that drive out of the odometer.
        lifecycleScope.launch(Dispatchers.IO) { if (Car.repairReading(settings, store)) LiveBus.tripsChanged() }

        // Test build only: restores a backup from a file in the app's own folder, then restarts, as Settings does.
        // It waits for the background service to come up first: stopping it before it has started crashes the app.
        intent.getStringExtra("restore_path")?.takeIf { BuildConfig.TEST_HOOKS }?.let { path ->
            lifecycleScope.launch {
                kotlinx.coroutines.delay(6000)
                restoreBackup(Uri.fromFile(File(path)))
            }
        }
        // Automated test hooks: "demo" starts the simulated car, "import_path" imports a CSV from a file path.
        // They exist only in the emulator test build, so no other app can trigger them on the phone.
        if (BuildConfig.TEST_HOOKS && intent.hasExtra("demo")) {
            settings.demo = intent.getBooleanExtra("demo", false)
            settings.askedBattery = true
        }
        // Test build only: a full tank two days ago and one 30 L drive since, so the fuel gauge has a level to show.
        if (BuildConfig.TEST_HOOKS && intent.getBooleanExtra("seed_fuel", false) && fuel.all().isEmpty()) {
            val day = 86_400_000L
            val now = System.currentTimeMillis()
            fuel.add(com.abeernch.civicobd.core.Fillup(timeMs = now - 2 * day, litres = 45.0, price = 378.0, full = true, odometer = null), settings)
            store.insert(TripRow(startMs = now - day, endMs = now - day + 7 * 3_600_000, distanceKm = 420.0, fuelL = 30.0, driveS = 7 * 3_600.0))
        }
        // Test build only: four weeks of commuting with a carpool, a full tank and an odometer reading, so Stats,
        // Trips and the Car tab look as they do after a month of use (for filming the app).
        if (BuildConfig.TEST_HOOKS && intent.getBooleanExtra("seed_month", false) && store.between(0, Long.MAX_VALUE).isEmpty()) {
            seedMonth()
        }
        // Test build only: one diary entry with a photo of a receipt, for the walkthrough and the PDF.
        if (BuildConfig.TEST_HOOKS && intent.getBooleanExtra("seed_diary", false)) {
            lifecycleScope.launch(Dispatchers.IO) { if (diary.all().isEmpty()) seedDiary() }
        }
        intent.getStringExtra("import_path")?.takeIf { BuildConfig.TEST_HOOKS }?.let { path ->
            lifecycleScope.launch {
                val message = withContext(Dispatchers.IO) {
                    val file = File(path)
                    importFrom(file.name) { file.bufferedReader(Charsets.UTF_8) }
                }
                LiveBus.log("Import: $message")
                LiveBus.tripsChanged()
            }
        }

        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) needed += Manifest.permission.BLUETOOTH_CONNECT
        if (Build.VERSION.SDK_INT >= 33) needed += "android.permission.POST_NOTIFICATIONS"
        needed += Manifest.permission.ACCESS_FINE_LOCATION
        needed += Manifest.permission.ACCESS_COARSE_LOCATION
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) startServiceIfAllowed() else askPermissions.launch(missing.toTypedArray())

        // First run only: ask to be exempt from battery optimisation so auto-connect keeps working.
        if (!settings.askedBattery) {
            settings.askedBattery = true
            requestBatteryExemption()
        }

        // Apply the saved look before the first frame, so there is no flash of the wrong theme.
        val systemDarkNow = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        Appearance.upgradeOnce(settings)
        Appearance.apply(settings, systemDarkNow)

        handleOpen(intent)
        setContent {
            val systemDark = isSystemInDarkTheme()
            val tick = appearanceTick
            SideEffect {
                Appearance.apply(settings, systemDark)
                // Status and navigation bars follow the theme, with dark icons on the light theme.
                window.statusBarColor = Palette.Background.toArgb()
                window.navigationBarColor = Palette.Surface.toArgb()
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !Palette.isDark
                    isAppearanceLightNavigationBars = !Palette.isDark
                }
                if (tick < 0) Unit // keeps the tick read, so a change re-runs this effect
            }
            val live by LiveBus.state.collectAsState()
            var todayRows by remember { mutableStateOf(emptyList<TripRow>()) }
            var weekRows by remember { mutableStateOf(emptyList<TripRow>()) }
            var allRows by remember { mutableStateOf(emptyList<TripRow>()) }

            // Saved trips refresh whenever the service writes one (about every 10 s while driving).
            LaunchedEffect(live.tripsVersion) {
                withContext(Dispatchers.IO) {
                    todayRows = Period.Today.range().let { (a, b) -> store.between(a, b) }
                    weekRows = Period.Week.range().let { (a, b) -> store.between(a, b) }
                    allRows = Period.All.range().let { (a, b) -> store.between(a, b) }
                }
            }
            // The trip in progress is counted from live totals, not its last save, so "today" never lags the trip.
            fun withLive(rows: List<TripRow>): Summary {
                val t = live.trip
                val saved = rows.filter { it.id != t.id }
                if (!t.active) return Summary.of(saved)
                // A carpooling share already entered for the drive in progress stays with it.
                val own = rows.firstOrNull { it.id == t.id }
                return Summary.of(
                    saved + TripRow(
                        id = t.id, startMs = t.startMs, endMs = System.currentTimeMillis(),
                        distanceKm = t.distanceKm, fuelL = t.fuelL, cost = t.fuelL * live.fuelPrice,
                        driveS = t.driveS, idleS = t.idleS, maxSpeed = t.maxSpeed,
                        shared = own?.shared ?: 0.0, passengers = own?.passengers ?: 0,
                    )
                )
            }
            val today = withLive(todayRows)
            val week = withLive(weekRows)
            val total = withLive(allRows)

            // Tank, range, odometer and oil reminder, refreshed as trips are saved.
            var tank by remember { mutableStateOf<Tank?>(null) }
            var car by remember { mutableStateOf(CarStatus(null, null)) }
            LaunchedEffect(live.tripsVersion, fuelTick) {
                withContext(Dispatchers.IO) {
                    val t = live.trip
                    tank = fuel.tank(settings.tankL, if (t.active) t.fuelL else 0.0, if (t.active) t.distanceKm else 0.0, if (t.active) t.id else -1)
                    car = Car.status(settings, store, if (t.active) t.distanceKm else 0.0, if (t.active) t.id else -1)
                }
            }
            var fuelOpen by remember { mutableStateOf(false) }
            var starts by remember { mutableStateOf(emptyList<com.abeernch.civicobd.core.CarEvent>()) }
            LaunchedEffect(live.tripsVersion) {
                starts = withContext(Dispatchers.IO) { com.abeernch.civicobd.core.Events(store).recent("start") }
            }

            // Keep the screen awake while a trip runs, if chosen.
            val view = LocalView.current
            val awake = live.trip.active && settings.keepScreenOn
            DisposableEffect(awake) {
                view.keepScreenOn = awake
                onDispose { view.keepScreenOn = false }
            }
            // Jump to the Drive screen when a trip starts, if chosen.
            var driveJump by remember { mutableStateOf(0) }
            LaunchedEffect(live.trip.id) {
                if (live.trip.active && settings.showDriveOnStart) driveJump++
            }

            // Head-up display: full screen, full brightness, screen kept on.
            var hud by remember { mutableStateOf(false) }
            DisposableEffect(hud) {
                val attrs = window.attributes
                attrs.screenBrightness = if (hud) 1f else android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                window.attributes = attrs
                if (hud) view.keepScreenOn = true
                onDispose { if (hud) view.keepScreenOn = awake }
            }
            // The floating window follows the trip: it may open only while one is running.
            LaunchedEffect(live.trip.active) { updatePip() }

            // The drive that has just ended, for the goodbye on Drive. Cleared when the next one starts.
            var completed by remember { mutableStateOf<com.abeernch.civicobd.ui.CompletedDrive?>(null) }
            // Between the drive ending and its figures loading, Drive stays blank rather than flashing the cluster.
            var goodbyePending by remember { mutableStateOf(false) }
            val previousTrip = remember { longArrayOf(live.trip.id) }
            LaunchedEffect(live.trip.id) {
                val id = live.trip.id
                val ended = previousTrip[0]
                previousTrip[0] = id
                if (id >= 0) {
                    completed = null
                    goodbyePending = false
                } else if (ended >= 0) {
                    goodbyePending = true
                    // A drive under 100 m is not kept, so there is nothing to say goodbye to.
                    val row = withContext(Dispatchers.IO) { store.byId(ended) }
                    completed = row?.let {
                        com.abeernch.civicobd.ui.CompletedDrive(withContext(Dispatchers.IO) { com.abeernch.civicobd.core.TripSummary.of(it, store) }, null)
                    }
                    goodbyePending = false
                    // How it compares on its route reads every drive's end points, so it follows a moment later.
                    if (row != null) {
                        val route = withContext(Dispatchers.IO) {
                            runCatching {
                                com.abeernch.civicobd.core.RouteContexts.of(row, store, recordings, com.abeernch.civicobd.ui.routeNames(settings))
                            }.getOrNull()
                        }
                        if (route != null && completed?.summary?.trip?.id == row.id) completed = completed?.copy(route = route)
                    }
                }
            }

            // The welcome is for opening the app to set off. Not while moving (the gauges matter more), not
            // part-way through a drive or while it is parked (its own screens come first), not over a
            // goodbye not yet seen, and never over the HUD or floating window.
            LaunchedEffect(introArmed) {
                if (!introArmed) return@LaunchedEffect
                val now = LiveBus.state.value
                val moving = now.link == com.abeernch.civicobd.core.Link.Live && (now.values[0x0D] ?: 0.0) > 5
                val underway = now.trip.active && (now.trip.distanceKm >= 0.1 || now.tripPaused)
                val goodbyeWaiting = goodbyePending || completed?.played == false
                if (moving || underway || goodbyeWaiting) {
                    introArmed = false
                } else {
                    completed = null
                    introStartMs = 0L
                    driveJump++
                }
            }
            val introOn = introArmed && !hud && !inPip
            // It plays inside the Drive tab: until it starts, the cluster's place stays empty.
            LaunchedEffect(introOn, splashOver) {
                if (introOn && splashOver && introStartMs == 0L) introStartMs = System.currentTimeMillis() + introLeadMs
            }

            // The app stays composed underneath the head-up display and the floating window, so
            // leaving either returns to the same tab, without the splash playing again.
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
            // The goodbye stands on true black: the page's soft lift is turned down while it shows.
            val goodbyeShown = !live.trip.active && completed != null
            val locationOk = permissionTick >= 0 &&
                ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            AppShell(
                live, driveJump, jump, pageLift = !goodbyeShown, locationOk = locationOk, onLocation = ::openLocation,
                onSplashFinished = { splashOver = true },
            ) { tab ->
                when (tab) {
                    Tab.Drive -> DriveScreen(
                        live, today, tank, settings = settings,
                        locationOk = locationOk,
                        onHud = { hud = true },
                        completed = completed,
                        goodbyePending = goodbyePending,
                        onGoodbyePlayed = { completed = completed?.copy(played = true) },
                        onViewDrive = { id ->
                            openTripId = id
                            jump = Tab.Trips to ++jumpCount
                        },
                        introAtMs = when {
                            !introOn -> 0L
                            introStartMs == 0L -> Long.MAX_VALUE
                            else -> introStartMs
                        },
                        onIntroDone = {
                            introArmed = false
                            introStartMs = 0L
                        },
                        onLocation = ::openLocation,
                        onShare = { trip, total, count ->
                            lifecycleScope.launch {
                                withContext(Dispatchers.IO) { store.setShare(trip.id, total, count) }
                                completed = completed?.let { c ->
                                    if (c.summary.trip.id != trip.id) c
                                    else c.copy(summary = c.summary.copy(trip = c.summary.trip.copy(shared = total, passengers = count)))
                                }
                                LiveBus.tripsChanged()
                                com.abeernch.civicobd.widget.TripWidget.refresh(this@MainActivity)
                            }
                        },
                    )
                    Tab.Trips -> com.abeernch.civicobd.ui.TripsScreen(
                        store = store,
                        fuel = fuel,
                        liveTrip = live.trip,
                        recordings = recordings,
                        version = live.tripsVersion,
                        settings = settings,
                        openTripId = openTripId,
                        onOpened = { openTripId = null },
                        onExport = { rec, _, kind -> exportRecording(rec, kind) },
                        onExportRoute = { rec, pts, gpx, scale, range -> exportRoute(rec, pts, gpx, scale, range) },
                        activeTripId = live.trip.id,
                        onMerge = { picked, done ->
                            lifecycleScope.launch {
                                // Oldest first: each later drive is folded into the first one.
                                val merged = withContext(Dispatchers.IO) {
                                    val pieces = picked.sortedBy { it.startMs }
                                    pieces.reduce { acc, next -> recordings.mergeTrips(acc, next) }.also { m ->
                                        // The odometer reads the same after the merge as before it.
                                        settings.odometerKm?.let { km ->
                                            Car.readingAfterMerge(km, settings.odometerAtMs, m, pieces)?.let { settings.odometerKm = it }
                                        }
                                    }
                                }
                                LiveBus.tripsChanged()
                                com.abeernch.civicobd.widget.TripWidget.refresh(this@MainActivity)
                                done(merged)
                            }
                        },
                        onDelete = { trip, rec ->
                            lifecycleScope.launch(Dispatchers.IO) {
                                // Deleting a drive removes both its totals and its recording.
                                if (rec != null) recordings.delete(rec.id, withTrip = true) else store.delete(trip.id)
                                LiveBus.tripsChanged()
                                com.abeernch.civicobd.widget.TripWidget.refresh(this@MainActivity)
                            }
                        },
                    )
                    Tab.Stats -> StatsScreen(store, fuel, live.tripsVersion + fuelTick, onExportTrips = ::exportTrips)
                    Tab.Car -> if (fuelOpen) {
                        FuelScreen(
                            fuel = fuel, settings = settings, tank = tank, version = fuelTick,
                            onBack = { fuelOpen = false },
                            onChanged = {
                                fuelTick++
                                LiveBus.update { it.copy(fuelPrice = settings.fuelPrice) }
                            },
                        )
                    } else {
                        com.abeernch.civicobd.ui.CarScreen(
                            live = live, car = car, tank = tank, settings = settings, starts = starts,
                            today = today, week = week, total = total,
                            onOpenFuel = { fuelOpen = true },
                            onServiceChanged = { fuelTick++ },
                            diary = diary,
                            store = store,
                            onExportDiary = ::exportDiary,
                        )
                    }
                    Tab.Settings -> SettingsScreen(
                        settings = settings,
                        paired = pairedDevices(),
                        onChanged = {
                            fuelTick++
                            LiveBus.update { it.copy(fuelPrice = settings.fuelPrice) }
                        },
                        onBattery = ::requestBatteryExemption,
                        onLocationAlways = ::requestBackgroundLocation,
                        locationStatus = locationStatus(),
                        onAppearance = { appearanceTick++ },
                        onBackup = ::backupAll,
                        onFloatingChanged = ::updatePip,
                        onRestore = { pickBackup.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                        live = live,
                        onShareLog = ::shareLog,
                        onImport = { pickFiles.launch(arrayOf("text/*", "application/octet-stream", "*/*")) },
                    )
                }
            }
            if (hud) HudScreen(live) { hud = false }
            if (inPip) com.abeernch.civicobd.ui.PipView(live)
            }
        }
    }

    // ---- Opened from a notification ----

    // Which tab to show, and which drive to open, when a notification is tapped.
    private var jump by mutableStateOf<Pair<Tab, Int>?>(null)
    private var openTripId by mutableStateOf<Long?>(null)
    private var jumpCount = 0

    private fun handleOpen(intent: Intent?) {
        val tab = intent?.getStringExtra(com.abeernch.civicobd.service.Alerts.EXTRA_TAB) ?: return
        val t = Tab.entries.firstOrNull { it.name == tab } ?: return
        if (intent.hasExtra(com.abeernch.civicobd.service.Alerts.EXTRA_TRIP)) {
            openTripId = intent.getLongExtra(com.abeernch.civicobd.service.Alerts.EXTRA_TRIP, -1)
        }
        jump = t to ++jumpCount
    }

    override fun onStart() {
        super.onStart()
        startServiceIfAllowed()
        checkLocationSwitch()
        ContextCompat.registerReceiver(
            this, locationSwitch,
            android.content.IntentFilter(android.location.LocationManager.MODE_CHANGED_ACTION).apply {
                addAction(android.location.LocationManager.PROVIDERS_CHANGED_ACTION)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        permissionTick++
        // Back after five minutes or more: treat it as opening the app for a drive.
        if (stoppedAtMs > 0 && System.currentTimeMillis() - stoppedAtMs > 5 * 60_000L) {
            introLeadMs = 450
            introArmed = true
        }
    }

    override fun onStop() {
        super.onStop()
        stoppedAtMs = System.currentTimeMillis()
        runCatching { unregisterReceiver(locationSwitch) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong("stoppedAtMs", if (stoppedAtMs > 0) stoppedAtMs else System.currentTimeMillis())
    }

    /** The GPS control, when location is off or not allowed: the switch in Settings, or the permission. */
    private fun openLocation() {
        if (LiveBus.state.value.locationOff) {
            settings.locOnByApp = true
            try {
                startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            } catch (_: Exception) {
            }
        } else {
            askPermissions.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    /** Whether the phone's location switch is on, for the location mark and the GPS control. */
    private fun checkLocationSwitch() {
        val on = try {
            getSystemService(android.location.LocationManager::class.java)
                ?.let { androidx.core.location.LocationManagerCompat.isLocationEnabled(it) } ?: true
        } catch (e: Exception) {
            true
        }
        LiveBus.update { it.copy(locationOff = !on) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOpen(intent)
        // Test build only: "ignition_off" switches the demo car's ignition off (or on) with the adapter left
        // plugged in; "rearm_intro" behaves as if the app had been away for more than five minutes.
        if (BuildConfig.TEST_HOOKS) {
            if (intent.hasExtra("ignition_off")) com.abeernch.civicobd.obd.SimTransport.ignitionOff = intent.getBooleanExtra("ignition_off", false)
            if (intent.getBooleanExtra("rearm_intro", false)) {
                introLeadMs = 450
                introArmed = true
            }
        }
    }

    // ---- Floating window (picture in picture) ----

    private fun pipSupported() =
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    /** Whether leaving the app now should shrink it to the floating window. */
    private fun wantsPip() = settings.floatingWindow && LiveBus.state.value.trip.active && pipSupported()

    private fun pipParams(): android.app.PictureInPictureParams {
        val b = android.app.PictureInPictureParams.Builder().setAspectRatio(android.util.Rational(16, 9))
        // Android 12 and newer shrink the app smoothly on the home gesture when this is set.
        if (Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(wantsPip()).setSeamlessResizeEnabled(false)
        return b.build()
    }

    private fun updatePip() {
        if (!pipSupported()) return
        try { setPictureInPictureParams(pipParams()) } catch (_: Exception) { }
    }

    // Android 8 to 11: shrink when the user presses home or switches apps.
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && wantsPip()) {
            try { enterPictureInPictureMode(pipParams()) } catch (_: Exception) { }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
    }

    // ---- Backup ----

    private fun backupAll() {
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) { Backup.create(this@MainActivity, exportDir()) }
            shareFile(file, "application/zip")
        }
    }

    /** Replaces all data with the backup, then restarts the app so every part reopens the new database. */
    private fun restoreBackup(uri: Uri) {
        lifecycleScope.launch {
            val error = withContext(Dispatchers.IO) {
                try {
                    stopService(Intent(this@MainActivity, ObdService::class.java))
                    contentResolver.openInputStream(uri)!!.use { Backup.restore(this@MainActivity, it) }
                    null
                } catch (e: Exception) {
                    e.message ?: "Restore failed"
                }
            }
            if (error != null) {
                Toast.makeText(this@MainActivity, error, Toast.LENGTH_LONG).show()
                ObdService.start(this@MainActivity)
                return@launch
            }
            Toast.makeText(this@MainActivity, "Backup restored. Restarting.", Toast.LENGTH_SHORT).show()
            val again = Intent(this@MainActivity, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            startActivity(again)
            Runtime.getRuntime().exit(0)
        }
    }

    // ---- Import ----

    private fun importFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        lifecycleScope.launch {
            val messages = withContext(Dispatchers.IO) { uris.map { importOne(it) } }
            LiveBus.tripsChanged()
            Toast.makeText(this@MainActivity, messages.joinToString("\n"), Toast.LENGTH_LONG).show()
        }
    }

    private fun importOne(uri: Uri): String {
        val name = displayName(uri)
        if (name.lowercase().endsWith(".brc")) {
            return "$name: BRC is Car Scanner's closed format. Export as CSV #1 instead."
        }
        return importFrom(name) { contentResolver.openInputStream(uri)!!.bufferedReader(Charsets.UTF_8) }
    }

    private fun importFrom(name: String, open: () -> java.io.BufferedReader): String {
        return try {
            val log = open().use { CsvImport.parse(it, name) }
            if (recordings.exists(log.startMs, "Car Scanner")) return "$name: already imported"
            val trip = ImportSummary.trip(log, settings.fuelPrice)
            val tripId = store.insert(trip)
            val recId = recordings.create(log.startMs, "Car Scanner", name, tripId)
            recordings.add(recId, log.samples)
            recordings.setEnd(recId, log.endMs)
            val channels = log.samples.map { it.name }.distinct().size
            name + ": " + "%.1f km, %d parameters imported".format(trip.distanceKm, channels)
        } catch (e: Exception) {
            "$name: could not import (${e.message})"
        }
    }

    private fun displayName(uri: Uri): String {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) return c.getString(0) ?: "file"
        }
        return uri.lastPathSegment ?: "file"
    }

    // ---- Export ----

    private fun exportRecording(rec: RecordingRow, kind: ExportKind) {
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                val all = recordings.channels(rec.id).map { recordings.series(rec.id, it) }
                when (kind) {
                    ExportKind.Vertical -> CsvExport.vertical(exportDir(), rec, all)
                    ExportKind.Table -> CsvExport.horizontal(exportDir(), rec, all)
                }
            }
            shareFile(file)
        }
    }

    /** GPX or KML of a route, with the first and last stretch removed for privacy if chosen. */
    private fun exportRoute(
        rec: RecordingRow,
        points: List<com.abeernch.civicobd.core.RoutePoint>,
        gpx: Boolean,
        scale: com.abeernch.civicobd.core.ColorScale,
        range: Pair<Double, Double>,
    ) {
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                val trimmed = com.abeernch.civicobd.core.Route.trimForPrivacy(points, settings.privacyTrimM)
                val name = "civic-route_" + java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm", java.util.Locale.US).format(java.util.Date(rec.startMs))
                if (gpx) com.abeernch.civicobd.core.RouteExport.gpx(exportDir(), name, trimmed)
                else com.abeernch.civicobd.core.RouteExport.kml(exportDir(), name, trimmed, scale, range)
            }
            shareFile(file, if (gpx) "application/gpx+xml" else "application/vnd.google-earth.kml+xml")
        }
    }

    private fun exportTrips(trips: List<TripRow>) {
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) { CsvExport.trips(exportDir(), trips) }
            shareFile(file)
        }
    }

    private fun exportDir(): File = File(cacheDir, "exports").apply { mkdirs() }

    /** The diary as a PDF maintenance record, with its photos, to share or keep. */
    private fun exportDiary() {
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                val stamp = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                com.abeernch.civicobd.core.DiaryPdf.write(
                    File(exportDir(), "civic-maintenance-record_$stamp.pdf"),
                    diary.all(),
                    com.abeernch.civicobd.core.Maintenance.load(settings).associate { it.key to it.name },
                    Car.status(settings, store, 0.0).odometerKm,
                    diary::photo,
                )
            }
            shareFile(file, "application/pdf")
        }
    }

    /** Test build only: weekday commutes to work and back with three passengers, and a few weekend drives. */
    private fun seedMonth() {
        val day = 86_400_000L
        val now = System.currentTimeMillis()
        val cal = java.util.Calendar.getInstance()
        val rnd = java.util.Random(7)
        val price = settings.fuelPrice
        fun drive(start: Long, km: Double, minutes: Double, economy: Double, passengers: Int, top: Double) {
            val litres = km / economy
            store.insert(
                TripRow(
                    startMs = start, endMs = start + (minutes * 60_000).toLong() + 120_000, distanceKm = km, fuelL = litres,
                    cost = litres * price, driveS = minutes * 60 * 0.9, idleS = minutes * 60 * 0.1, maxSpeed = top,
                    passengers = passengers, shared = passengers * 250.0,
                )
            )
        }
        for (d in 27 downTo 1) {
            cal.timeInMillis = now - d * day
            cal.set(java.util.Calendar.MINUTE, 0); cal.set(java.util.Calendar.SECOND, 0)
            val dow = cal.get(java.util.Calendar.DAY_OF_WEEK)
            if (dow == java.util.Calendar.SUNDAY) {
                if (rnd.nextInt(2) == 0) { cal.set(java.util.Calendar.HOUR_OF_DAY, 17); drive(cal.timeInMillis, 12.0 + rnd.nextInt(30), 30.0 + rnd.nextInt(40), 12.0 + rnd.nextDouble() * 2, 0, 80.0 + rnd.nextInt(20)) }
                continue
            }
            cal.set(java.util.Calendar.HOUR_OF_DAY, 7); cal.set(java.util.Calendar.MINUTE, 40 + rnd.nextInt(15))
            drive(cal.timeInMillis, 27.5 + rnd.nextDouble() * 2, 38.0 + rnd.nextInt(12), 13.6 + rnd.nextDouble() * 1.8, 3, 92.0 + rnd.nextInt(18))
            cal.set(java.util.Calendar.HOUR_OF_DAY, 16); cal.set(java.util.Calendar.MINUTE, 30 + rnd.nextInt(20))
            drive(cal.timeInMillis, 28.0 + rnd.nextDouble() * 2.5, 45.0 + rnd.nextInt(20), 12.4 + rnd.nextDouble() * 1.6, 3, 88.0 + rnd.nextInt(18))
        }
        settings.carpoolPassengers = 3
        settings.carpoolEach = 250.0
        fuel.add(com.abeernch.civicobd.core.Fillup(timeMs = now - 4 * day + 3_600_000, litres = 38.0, price = price, full = true, odometer = null), settings)
        settings.odometerKm = 199_420.0
        settings.odometerAtMs = now - 28 * day
        LiveBus.tripsChanged()
    }

    /** Test build only: a dated entry with parts, a linked job and a drawn receipt as its photo. */
    private fun seedDiary() {
        val bmp = android.graphics.Bitmap.createBitmap(900, 1200, android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(bmp).apply {
            drawColor(android.graphics.Color.rgb(245, 242, 232))
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 56f; color = android.graphics.Color.DKGRAY }
            drawText("RECEIPT", 80f, 160f, p)
            p.textSize = 40f
            listOf("Timing belt kit   9,800", "Water pump   6,200", "Labour   2,500", "Total   18,500").forEachIndexed { i, t -> drawText(t, 80f, 300f + i * 90f, p) }
        }
        val tmp = File(cacheDir, "camera/seed.jpg").apply { parentFile?.mkdirs() }
        tmp.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        val photo = diary.addPhoto { tmp.inputStream() }
        val entry = diary.save(
            com.abeernch.civicobd.core.DiaryEntry(
                timeMs = System.currentTimeMillis() - 3 * 86_400_000L, title = "Timing belt and water pump",
                notes = "Belt, tensioner and pump changed together. Genuine parts.", odometerKm = 199_800.0, cost = 18_500.0,
                shop = "Workshop on GT Road",
                parts = listOf(com.abeernch.civicobd.core.Part("Timing belt", "Gates", "T224"), com.abeernch.civicobd.core.Part("Water pump", "Aisin", "WPH-036")),
                jobs = listOf("timing"), photos = listOf(photo),
            )
        )
        com.abeernch.civicobd.core.Maintenance.save(settings, com.abeernch.civicobd.core.Maintenance.fromDiary(com.abeernch.civicobd.core.Maintenance.load(settings), entry))
    }

    private fun shareFile(file: File, mime: String = "text/csv") {
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "Export ${file.name}"))
    }

    private val askBackgroundLocation =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { appearanceTick++ }

    /** Routes are recorded by the background service, so location must be allowed "all the time". */
    private fun requestBackgroundLocation() {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine) {
            askPermissions.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            askBackgroundLocation.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
    }

    private fun locationStatus(): String {
        fun has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
        return when {
            !has(Manifest.permission.ACCESS_FINE_LOCATION) -> "Off. Routes are not recorded."
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !has(Manifest.permission.ACCESS_BACKGROUND_LOCATION) ->
                "Only while the app is open. Routes may be missed when it starts on its own."
            else -> "Allowed all the time."
        }
    }

    private fun startServiceIfAllowed() {
        val ok = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
        if (ok) {
            // Opening the app is the cue to switch Bluetooth on and look for the adapter.
            ObdService.wake(this)
        } else {
            LiveBus.update { it.copy(status = "Allow Bluetooth to connect") }
        }
    }

    @SuppressLint("BatteryLife") // Personal app, never published, so the direct request is fine.
    private fun requestBatteryExemption() {
        val power = getSystemService(PowerManager::class.java)
        if (power?.isIgnoringBatteryOptimizations(packageName) == true) return
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            )
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    @SuppressLint("MissingPermission")
    private fun pairedDevices(): List<PairedDevice> = try {
        getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices
            ?.map { PairedDevice(it.name ?: "Unnamed device", it.address) }
            ?.sortedBy { it.name }
            ?: emptyList()
    } catch (e: SecurityException) {
        emptyList()
    }

    private fun shareLog() {
        val s = LiveBus.state.value
        val text = buildString {
            appendLine("Civic OBD connection log")
            appendLine("Status: ${s.status}")
            appendLine("Adapter: ${s.adapter}")
            appendLine("Protocol: ${s.protocol}")
            appendLine("Supported PIDs: " + s.supported.joinToString(" ") { "%02X".format(it) })
            appendLine("Refresh cycle: ${s.cycleMs} ms")
            appendLine()
            s.log.forEach { appendLine(it) }
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(send, "Share log"))
    }
}
