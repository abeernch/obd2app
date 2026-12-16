package com.abeernch.civicobd.service

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlin.math.cos
import kotlin.math.sin

/** One GPS fix. */
data class Fix(
    val lat: Double, val lon: Double, val speedKmh: Double?, val altitudeM: Double?, val accuracyM: Double?,
    val atMs: Long = System.currentTimeMillis(),
)

/**
 * GPS during trips only, once a second. The latest fix is read by the recorder,
 * so every recorded second carries its position next to the engine data.
 * In demo mode it drives a pretend route instead of using the real GPS.
 */
class RouteTracker(private val context: Context) {

    @Volatile var latest: Fix? = null
        private set
    private var listening = false
    private val manager = context.getSystemService(LocationManager::class.java)

    private val listener = LocationListener { loc: Location ->
        latest = Fix(
            loc.latitude, loc.longitude,
            if (loc.hasSpeed()) loc.speed * 3.6 else null,
            if (loc.hasAltitude()) loc.altitude else null,
            if (loc.hasAccuracy()) loc.accuracy.toDouble() else null,
        )
    }

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission") // checked in hasPermission()
    fun start() {
        if (listening || !hasPermission() || manager == null) return
        try {
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, Looper.getMainLooper())
            listening = true
        } catch (e: Exception) {
            listening = false
        }
    }

    fun stop() {
        if (listening) manager?.removeUpdates(listener)
        listening = false
        latest = null
    }

    // ---- Demo route: a loop through a grid of streets, driven at the simulated speed ----

    private var demoLat = 33.6844
    private var demoLon = 73.0479
    private var demoHeading = 60.0
    private var demoDistance = 0.0
    private var demoTotal = 0.0

    // A real road route for the demo car, if the test build carries one (assets/demo_route.txt, "lat,lon" a line):
    // driven out along it and back, so the route map shows streets rather than the grid below.
    private val demoPath: List<DoubleArray>? by lazy {
        runCatching {
            context.assets.open("demo_route.txt").bufferedReader().readLines()
                .mapNotNull { line -> line.split(',').takeIf { it.size == 2 }?.let { doubleArrayOf(it[0].trim().toDouble(), it[1].trim().toDouble()) } }
                .takeIf { it.size >= 2 }
        }.getOrNull()
    }
    private val demoPathKm: DoubleArray? by lazy {
        demoPath?.let { pts ->
            val acc = DoubleArray(pts.size)
            for (i in 1 until pts.size) acc[i] = acc[i - 1] + metresBetween(pts[i - 1], pts[i])
            acc
        }
    }

    private fun metresBetween(a: DoubleArray, b: DoubleArray): Double {
        val dLat = (b[0] - a[0]) * 111_320.0
        val dLon = (b[1] - a[1]) * 111_320.0 * cos(Math.toRadians((a[0] + b[0]) / 2))
        return kotlin.math.sqrt(dLat * dLat + dLon * dLon)
    }

    /** The point [along] metres down the path, going out and back. */
    private fun onPath(pts: List<DoubleArray>, acc: DoubleArray, along: Double): DoubleArray {
        val length = acc.last()
        val lap = along % (2 * length)
        val d = if (lap <= length) lap else 2 * length - lap
        var i = 1
        while (i < acc.size - 1 && acc[i] < d) i++
        val seg = (acc[i] - acc[i - 1]).takeIf { it > 0 } ?: 1.0
        val f = ((d - acc[i - 1]) / seg).coerceIn(0.0, 1.0)
        return doubleArrayOf(pts[i - 1][0] + (pts[i][0] - pts[i - 1][0]) * f, pts[i - 1][1] + (pts[i][1] - pts[i - 1][1]) * f)
    }

    fun demoStep(speedKmh: Double, dtS: Double) {
        val pts = demoPath
        val acc = demoPathKm
        if (pts != null && acc != null) {
            demoTotal += speedKmh / 3.6 * dtS
            val at = onPath(pts, acc, demoTotal)
            latest = Fix(at[0], at[1], speedKmh, 520 + 25 * sin(demoTotal / 900.0), 4.0)
            return
        }
        val metres = speedKmh / 3.6 * dtS
        demoDistance += metres
        // Turn 90 degrees every 600 m, with a gentle curve on every other leg.
        if (demoDistance > 600) {
            demoDistance = 0.0
            demoHeading = (demoHeading + 90) % 360
        }
        val curve = if (((demoHeading / 90).toInt() % 2) == 0) 0.02 * metres else 0.0
        demoHeading += curve
        val rad = Math.toRadians(demoHeading)
        demoLat += metres * cos(rad) / 111_320.0
        demoLon += metres * sin(rad) / (111_320.0 * cos(Math.toRadians(demoLat)))
        demoTotal += metres
        val altitude = 520 + 25 * sin(demoTotal / 900.0)
        latest = Fix(demoLat, demoLon, speedKmh, altitude, 4.0)
    }
}
