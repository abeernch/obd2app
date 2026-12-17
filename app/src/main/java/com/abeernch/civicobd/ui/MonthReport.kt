package com.abeernch.civicobd.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.abeernch.civicobd.core.FuelLog
import com.abeernch.civicobd.core.MonthReport
import com.abeernch.civicobd.core.MonthReports
import com.abeernch.civicobd.core.TripRow
import com.abeernch.civicobd.core.TripStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private fun monthName(ms: Long) = SimpleDateFormat("MMMM yyyy", Locale.US).format(Date(ms))
private fun shortMonth(ms: Long) = SimpleDateFormat("MMMM", Locale.US).format(Date(ms))
private fun day(ms: Long) = SimpleDateFormat("EEE d MMM", Locale.US).format(Date(ms))

/** "8 % more than October", "3 % less", or nothing to compare with. */
private fun delta(report: MonthReport, now: Double?, before: Double?, more: String = "more", less: String = "less"): String? {
    val c = report.change(now, before) ?: return null
    val pct = (abs(c) * 100).roundToInt()
    val prev = shortMonth(MonthReports.bounds(report.startMs, 1).first)
    return if (pct == 0) "same as $prev" else "$pct % ${if (c > 0) more else less} than $prev"
}

/**
 * The monthly fuel report: last month's distance, fuel, spend, cost per km and economy beside the month
 * before, the best and worst drives, and the fill-ups. Shared as one image. Pro.
 */
@Composable
fun MonthReportScreen(store: TripStore, fuel: FuelLog, version: Int, onBack: () -> Unit, onShare: (File) -> Unit) {
    BackHandler(onBack = onBack)
    val context = androidx.compose.ui.platform.LocalContext.current
    var back by remember { mutableStateOf(1) }   // 1 = last month, 0 = this month so far
    var report by remember { mutableStateOf<MonthReport?>(null) }
    var firstMs by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(back, version) {
        report = withContext(Dispatchers.IO) {
            val (a, b) = MonthReports.bounds(System.currentTimeMillis(), back)
            val trips = store.between(0, Long.MAX_VALUE)
            firstMs = trips.lastOrNull()?.startMs
            MonthReports.of(a, b, trips, fuel.all())
        }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Back", style = Type.body.copy(color = Palette.Accent), modifier = Modifier.pressable(onClick = onBack).padding(end = 16.dp, top = 4.dp, bottom = 4.dp))
            Text("Fuel report", style = Type.title, modifier = Modifier.weight(1f))
            report?.takeIf { !it.empty }?.let { r ->
                Text("Share", style = Type.body.copy(color = Palette.Accent), modifier = Modifier.pressable {
                    onShare(ReportImage.write(context.cacheDir, r))
                }.padding(8.dp))
            }
        }
        val r = report ?: return@Column
        val canBack = firstMs?.let { it < r.startMs } ?: false
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).semantics { contentDescription = "Previous month" }.pressable(enabled = canBack) { back++ }, contentAlignment = Alignment.Center) {
                IconChevron(if (canBack) Palette.Accent else Palette.Hairline, left = true, size = 20.dp)
            }
            Text(monthName(r.startMs) + if (back == 0) ", so far" else "", style = Type.section.copy(color = Palette.Value), modifier = Modifier.weight(1f))
            Box(Modifier.size(40.dp).semantics { contentDescription = "Next month" }.pressable(enabled = back > 0) { back-- }, contentAlignment = Alignment.Center) {
                IconChevron(if (back > 0) Palette.Accent else Palette.Hairline, left = false, size = 20.dp)
            }
        }
        if (r.empty) {
            Text("No drives or fill-ups this month.", style = Type.label)
            return@Column
        }
        val n = r.now; val b = r.before
        Column {
            Text("Fuel spend" + if (n.shared > 0) ", after carpooling" else "", style = Type.label)
            Text(rupees(n.net), style = Type.hero.copy(fontSize = Type.sz(64f), lineHeight = Type.sz(70f)))
            delta(r, n.net, b.net)?.let { Text(it, style = Type.label.copy(color = Palette.Value)) }
        }
        Section("The month") {
            Row(Modifier.fillMaxWidth()) {
                Tile("Distance", fmt(n.km, 0), "km", Modifier.weight(1f))
                Tile("Fuel", fmt(n.litres, 1), "L", Modifier.weight(1f))
                Tile("Drives", n.drives.toString(), "", Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth()) {
                Tile("Economy", fmt(n.kmPerL), "km/L", Modifier.weight(1f))
                Tile("Per km", fmt(n.costPerKm, 1), "PKR", Modifier.weight(1f))
                Tile("Fuel cost", fmt(n.cost, 0), "PKR", Modifier.weight(1f))
            }
            listOfNotNull(
                delta(r, n.km, b.km, "further", "less far")?.let { "Distance: $it" },
                delta(r, n.kmPerL, b.kmPerL, "better", "worse")?.let { "Economy: $it" },
                delta(r, n.costPerKm, b.costPerKm, "dearer", "cheaper")?.let { "Cost per km: $it" },
                if (n.shared > 0) "Carpooling share ${rupees(n.shared)} against ${rupees(n.cost)} of fuel." else null,
            ).forEach { Text(it, style = Type.label.copy(fontSize = Type.sz(14f)), modifier = Modifier.padding(top = 4.dp)) }
        }
        if (r.best != null) {
            Section("Drives") {
                DriveLine("Best", r.best)
                r.worst?.let { DriveLine("Worst", it) }
            }
        }
        Section("Fill-ups") {
            if (r.fills.isEmpty()) Text("None logged this month.", style = Type.label, modifier = Modifier.padding(vertical = 8.dp))
            else {
                Row(Modifier.fillMaxWidth()) {
                    Tile("Fill-ups", r.fills.size.toString(), "", Modifier.weight(1f))
                    Tile("Pumped", fmt(r.fills.sumOf { it.litres }, 1), "L", Modifier.weight(1f))
                    Tile("Paid", fmt(r.fills.sumOf { it.litres * it.price }, 0), "PKR", Modifier.weight(1f))
                }
                r.fills.forEach { f ->
                    ReadingRow(day(f.timeMs) + if (f.full) ", full" else "", "${fmt(f.litres, 1)} L at ${fmt(f.price, 0)}")
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun DriveLine(name: String, t: TripRow) {
    ReadingRow("$name  ·  ${day(t.startMs)}, ${fmt(t.distanceKm, 1)} km", fmt(t.distanceKm / t.fuelL), "km/L")
}

/** The report as one shareable picture, 1080 × 1350. */
object ReportImage {
    fun write(dir: File, r: MonthReport): File {
        val w = 1080; val h = 1350
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFF0B0B0D.toInt())
        val accent = 0xFFFF8000.toInt(); val ink = 0xFFF5F5F2.toInt(); val quiet = 0xFFA6A6AD.toInt()
        fun paint(size: Float, color: Int, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size; this.color = color; typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        val n = r.now; val b = r.before
        var y = 120f
        c.drawText("FUEL REPORT", 80f, y, paint(34f, accent, true)); y += 70
        c.drawText(monthName(r.startMs), 80f, y, paint(56f, ink, true)); y += 150
        c.drawText(rupees(n.net).replace('\u00A0', ' '), 80f, y, paint(120f, ink, true)); y += 56
        c.drawText("fuel spend" + if (n.shared > 0) " after carpooling" else "", 80f, y, paint(34f, quiet)); y += 46
        delta(r, n.net, b.net)?.let { c.drawText(it, 80f, y, paint(34f, accent)) }
        y += 110
        val cells = listOf(
            fmt(n.km, 0) to "km", fmt(n.litres, 1) to "litres", fmt(n.kmPerL) to "km/L",
            fmt(n.costPerKm, 1) to "PKR per km", n.drives.toString() to "drives", r.fills.size.toString() to "fill-ups",
        )
        cells.forEachIndexed { i, (v, u) ->
            val x = 80f + (i % 3) * 320f
            val yy = y + (i / 3) * 190f
            c.drawText(v, x, yy, paint(72f, ink, true))
            c.drawText(u, x, yy + 48f, paint(32f, quiet))
        }
        y += 420
        listOfNotNull(
            delta(r, n.kmPerL, b.kmPerL, "better", "worse")?.let { "Economy $it" },
            if (n.shared > 0) "Carpooling share ${rupees(n.shared).replace('\u00A0', ' ')}" else null,
            r.best?.let { "Best drive ${fmt(it.distanceKm / it.fuelL)} km/L, ${day(it.startMs)}" },
        ).forEach { c.drawText(it, 80f, y, paint(36f, ink)); y += 58 }
        c.drawText("Civic OBD", 80f, h - 80f, paint(32f, accent, true))
        val file = File(File(dir, "exports").apply { mkdirs() }, "fuel-report_${MonthReports.key(r.startMs)}.png")
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return file
    }
}

/** The way into the report, at the top of Stats. */
@Composable
fun ReportLink(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).pressable(onClick = onClick).padding(vertical = 6.dp)
            .semantics { contentDescription = "Monthly fuel report" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Monthly fuel report", style = Type.body.copy(color = Palette.Accent), modifier = Modifier.weight(1f))
        if (com.abeernch.civicobd.core.Pro.active) IconChevron(Palette.Accent, left = false, size = 18.dp) else ProTag()
    }
}
