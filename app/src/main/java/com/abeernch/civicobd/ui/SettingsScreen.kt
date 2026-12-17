package com.abeernch.civicobd.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.abeernch.civicobd.core.AppSettings

data class PairedDevice(val name: String, val address: String)

@Composable
fun SettingsScreen(
    settings: AppSettings,
    paired: List<PairedDevice>,
    onChanged: () -> Unit,
    onBattery: () -> Unit,
    onAppearance: () -> Unit,
    onLocationAlways: () -> Unit = {},
    locationStatus: String = "",
    onBackup: () -> Unit,
    onRestore: () -> Unit,
    onFloatingChanged: () -> Unit = {},
    live: com.abeernch.civicobd.core.LiveState? = null,
    onShareLog: () -> Unit = {},
    onImport: () -> Unit = {},
    onImportOwnerKey: () -> Unit = {},
) {
    var price by remember { mutableStateOf(fmt(settings.fuelPrice, 0)) }
    var factor by remember { mutableStateOf(fmt(settings.fuelFactor, 2)) }
    var adapter by remember { mutableStateOf(settings.adapterAddress) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        ProSection(onImportOwnerKey)

        Section("Appearance") {
            // Re-read on every change so the chips always show what is saved.
            var tick by remember { mutableStateOf(0) }
            fun changed() { tick++; onAppearance() }
            key(tick) {
                Spacer(Modifier.height(10.dp))
                Text("Presets", style = Type.label)
                Spacer(Modifier.height(8.dp))
                val current = Preset.entries.firstOrNull {
                    it.mode == Appearance.mode(settings) && it.size == Appearance.size(settings) &&
                        it.accent == Appearance.accent(settings) && it.face == Appearance.face(settings)
                }
                // Night is free; the other looks, and choosing mode, accent and typeface, are Pro.
                val pro = com.abeernch.civicobd.core.Pro.active
                val shownPreset = if (pro) current else Preset.Night
                Chips<Preset?>(Preset.entries.toList(), shownPreset, { if (!pro && it != Preset.Night) "${it?.label}  ·  Pro" else it?.label ?: "" }, inset = 0.dp) { p ->
                    if (p == null) Unit
                    else if (!pro && p != Preset.Night) ProNav.ask("${p.label} look")
                    else { Appearance.applyPreset(settings, p); changed() }
                }
                fun proOnly(name: String, set: () -> Unit) { if (pro) { set(); changed() } else ProNav.ask(name) }
                OptionRow("Mode", pro) {
                    Chips(Mode.entries.toList(), Appearance.mode(settings), { it.label }, inset = 0.dp) {
                        proOnly("Light and auto mode") { settings.mode = it.name }
                    }
                }
                OptionRow("Text size") {
                    Chips(TextSize.entries.toList(), Appearance.size(settings), { it.label }, inset = 0.dp) {
                        settings.textSize = it.name; changed()
                    }
                }
                OptionRow("Accent", pro) {
                    Chips(Accent.entries.toList(), Appearance.accent(settings), { it.label }, inset = 0.dp) {
                        proOnly("Accent colours") { settings.accent = it.name }
                    }
                }
                OptionRow("Typeface", pro) {
                    Chips(Face.entries.toList(), Appearance.face(settings), { it.label }, inset = 0.dp) {
                        proOnly("Typefaces") { settings.face = it.name }
                    }
                }
            }
        }

        Section("Fuel") {
            NumberField("Petrol price", price, "PKR/L") {
                price = it
                it.toDoubleOrNull()?.let { p -> settings.fuelPrice = p; onChanged() }
            }
            NumberField("Fuel correction factor", factor, "×") {
                factor = it
                it.toDoubleOrNull()?.takeIf { f -> f in 0.5..2.0 }?.let { f -> settings.fuelFactor = f }
            }
            Text(
                "The factor corrects itself each time you log a full tank in Stats > Fuel tank. " +
                    "Change it here only to undo a bad calibration.",
                style = Type.label,
                modifier = Modifier.padding(top = 6.dp),
            )
            var tank by remember { mutableStateOf(fmt(settings.tankL, 0)) }
            NumberField("Tank size", tank, "L") {
                tank = it
                it.toDoubleOrNull()?.takeIf { t -> t in 20.0..120.0 }?.let { t -> settings.tankL = t; onChanged() }
            }
        }

        Section("Car") {
            var odo by remember { mutableStateOf(settings.odometerKm?.let { fmt(it, 0) } ?: "") }
            NumberField("Odometer now", odo, "km") {
                odo = it
                it.toDoubleOrNull()?.let { km ->
                    // Typed during a recorded drive, it is kept as of that drive's start, so the drive counts once.
                    val (reading, at) = com.abeernch.civicobd.core.Car.readingAt(
                        km, System.currentTimeMillis(), com.abeernch.civicobd.core.LiveBus.state.value.trip,
                    )
                    settings.odometerKm = reading
                    settings.odometerAtMs = at
                    onChanged()
                }
            }
            Text(
                "Enter the odometer once. Every logged drive is added to it, so the service reminders in the Car tab stay current.",
                style = Type.label,
                modifier = Modifier.padding(top = 6.dp),
            )
        }

        Section("Route recording") {
            ReadingRow("Location", locationStatus)
            Text(
                "GPS is used only while a trip is running. Routes stay on this phone.",
                style = Type.label,
                modifier = Modifier.padding(vertical = 6.dp),
            )
            OutlineButton("Allow location all the time", color = Palette.Accent, onClick = onLocationAlways)
            Spacer(Modifier.height(14.dp))
            Text("Leave out the start and end of routes in GPX and KML exports", style = Type.label)
            Spacer(Modifier.height(8.dp))
            var trim by remember { mutableStateOf(settings.privacyTrimM) }
            Chips(listOf(0.0, 200.0, 500.0), trim, { if (it == 0.0) "Off" else "${it.toInt()} m" }, inset = 0.dp) {
                trim = it; settings.privacyTrimM = it
            }
        }

        Section("While driving") {
            var screenOn by remember { mutableStateOf(settings.keepScreenOn) }
            var driveOnStart by remember { mutableStateOf(settings.showDriveOnStart) }
            Spacer(Modifier.height(8.dp))
            Text("Keep the screen on during a trip", style = Type.label)
            Spacer(Modifier.height(8.dp))
            Chips(listOf(true, false), screenOn, { if (it) "On" else "Off" }, inset = 0.dp) {
                screenOn = it; settings.keepScreenOn = it
            }
            Spacer(Modifier.height(14.dp))
            Text("Jump to the Drive screen when a trip starts", style = Type.label)
            Spacer(Modifier.height(8.dp))
            Chips(listOf(true, false), driveOnStart, { if (it) "On" else "Off" }, inset = 0.dp) {
                driveOnStart = it; settings.showDriveOnStart = it
            }
            Spacer(Modifier.height(14.dp))
            var floating by remember { mutableStateOf(settings.floatingWindow) }
            ProLabel("Small floating window of key numbers when you switch to another app, like Google Maps, during a trip")
            Spacer(Modifier.height(8.dp))
            Chips(listOf(true, false), floating, { if (it) "On" else "Off" }, inset = 0.dp) {
                floating = it; settings.floatingWindow = it; onFloatingChanged()
            }
        }

        Section("OBD adapter") {
            if (paired.isEmpty()) {
                Text("No paired devices. Pair the adapter in Android Bluetooth settings.", style = Type.label)
            }
            paired.forEach { d ->
                val on = d.address == adapter
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .pressable {
                            adapter = d.address
                            settings.adapterAddress = d.address
                            settings.adapterName = d.name
                            settings.protocol = null
                        }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconBluetooth(if (on) Palette.Accent else Palette.Label, 18.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(d.name, style = Type.body.copy(color = if (on) Palette.Value else Palette.Label))
                        Text(d.address, style = Type.label)
                    }
                    if (on) Text("in use", style = Type.label.copy(color = Palette.Accent))
                }
            }
        }

        Section("Import") {
            Text(
                "Add drives logged with Car Scanner (its CSV export). They join your trips and statistics.",
                style = Type.label,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            OutlineButton("Import Car Scanner CSV", onClick = onImport)
        }

        Section("Backup") {
            Text(
                "One file with every trip, recording, fill-up and setting. Keep a copy in Drive, " +
                    "and restore it after reinstalling or on a new phone.",
                style = Type.label,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            OutlineButton("Back up everything", onClick = onBackup)
            Spacer(Modifier.height(10.dp))
            OutlineButton("Restore from a backup", color = Palette.Label, onClick = onRestore)
        }

        live?.let { ConnectionSection(it, onShareLog) }

        Section("Demo") {
            var demo by remember { mutableStateOf(settings.demo) }
            Text(
                "Drives a simulated Civic instead of the real adapter, to try the app at home. " +
                    "Demo drives are recorded like real ones, so delete them in Logs afterwards.",
                style = Type.label,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            OutlineButton(
                if (demo) "Stop demo drive" else "Start demo drive",
                color = if (demo) Palette.Accent else Palette.Value,
            ) {
                demo = !demo
                settings.demo = demo
                // The demo car's fault codes are not this car's: they go the moment the demo is switched off.
                if (!demo) com.abeernch.civicobd.core.Diagnostics.forgetDemo()
            }
        }

        Section("Background") {
            Text(
                "To connect on its own every time you start the car, the app must be allowed " +
                    "to run without battery restrictions.",
                style = Type.label,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, Palette.Hairline, RoundedCornerShape(10.dp))
                    .pressable(onClick = onBattery)
                    .padding(vertical = 14.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                Text("Allow unrestricted battery", style = Type.body)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
fun NumberField(name: String, value: String, unit: String, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = Type.label.copy(fontSize = Type.body.fontSize), modifier = Modifier.weight(1f))
        BasicTextField(
            value = value,
            onValueChange = { text -> onChange(text.filter { it.isDigit() || it == '.' }) },
            singleLine = true,
            textStyle = Type.body.copy(textAlign = TextAlign.End),
            cursorBrush = SolidColor(Palette.Accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier
                .width(96.dp)
                .border(1.dp, Palette.Hairline, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
        )
        Text("  $unit", style = Type.label)
    }
}

@Composable
private fun OptionRow(name: String, free: Boolean = true, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        if (free) Text(name, style = Type.label) else ProLabel(name)
        Spacer(Modifier.height(8.dp))
        content()
    }
}
