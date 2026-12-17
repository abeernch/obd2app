package com.abeernch.civicobd.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.abeernch.civicobd.core.License
import com.abeernch.civicobd.core.Pro

/** Opens the Pro page from anywhere, and the "this is Pro" prompt. Set up by MainActivity. */
object ProNav {
    var prompt by mutableStateOf<String?>(null)
    var openPro: () -> Unit = {}
    /** Settings → Pro opens expanded when reached from a prompt. */
    var expand by mutableStateOf(false)

    /** For a Pro feature a free user tapped: says so, and offers the Pro page. */
    fun ask(feature: String) { prompt = feature }
}

/** What Pro adds, for the prompt and the Settings page. */
val PRO_LIST = listOf(
    "Full drive history, charts and route maps",
    "Stats for any month, year or tank",
    "Fuel: fill-ups, tank, range and calibration",
    "Monthly fuel report",
    "Carpooling share and net cost",
    "All 16 service jobs, unlimited diary, PDF record",
    "HUD, floating window, home-screen widget",
    "Every sensor, all four looks, exports",
)

/** A small "PRO" mark beside a locked feature. */
@Composable
fun ProTag(modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(5.dp))
            .border(1.dp, Palette.Accent, RoundedCornerShape(5.dp))
            .padding(horizontal = 6.dp, vertical = 1.dp)
            .semantics { contentDescription = "Pro" },
    ) {
        Text("PRO", style = Type.label.copy(color = Palette.Accent, fontWeight = FontWeight.SemiBold, fontSize = Type.sz(11f)))
    }
}

/** Takes the place of a Pro feature for free users: its name, the tag, one line, and the way to Pro. */
@Composable
fun ProLocked(feature: String, detail: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.Surface)
            .border(1.dp, Palette.Hairline, RoundedCornerShape(14.dp))
            .pressable { ProNav.ask(feature) }
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(feature, style = Type.section.copy(color = Palette.Value), modifier = Modifier.weight(1f))
            ProTag()
        }
        Spacer(Modifier.height(6.dp))
        Text(detail, style = Type.label)
    }
}

/** A row label with the tag after it, for options that only Pro can change. */
@Composable
fun ProLabel(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = Type.label)
        if (!Pro.active) { Spacer(Modifier.width(8.dp)); ProTag() }
    }
}

/** The prompt a free user sees on tapping a Pro feature. */
@Composable
fun ProPrompt() {
    val feature = ProNav.prompt ?: return
    Dialog(onDismissRequest = { ProNav.prompt = null }) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Palette.Surface)
                .padding(22.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(feature, style = Type.title.copy(fontSize = Type.sz(22f)), modifier = Modifier.weight(1f))
                ProTag()
            }
            Spacer(Modifier.height(8.dp))
            Text("This is part of Pro. Pro also adds:", style = Type.label)
            Spacer(Modifier.height(10.dp))
            PRO_LIST.forEach { Text("·  $it", style = Type.body.copy(fontSize = Type.sz(15f)), modifier = Modifier.padding(vertical = 3.dp)) }
            Spacer(Modifier.height(18.dp))
            OutlineButton("Get Pro", color = Palette.Accent) { ProNav.prompt = null; ProNav.expand = true; ProNav.openPro() }
            Spacer(Modifier.height(8.dp))
            OutlineButton("Not now", color = Palette.Label) { ProNav.prompt = null }
        }
    }
}

/** Settings → Pro: the state, this phone's ID, the code box; on the owner's copy, making codes for others. */
@Composable
fun ProSection(onImportOwnerKey: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val phoneId = remember { Pro.phoneId(context) }
    fun share(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, null))
    }
    Section("Pro") {
        Spacer(Modifier.height(8.dp))
        val (state, color) = when (Pro.why) {
            Pro.Why.Owner -> "Pro, owner's copy" to Palette.Accent
            Pro.Why.Code -> "Pro, unlocked on this phone" to Palette.Accent
            Pro.Why.Trial -> "Pro trial: ${Pro.trialDaysLeft} day${if (Pro.trialDaysLeft == 1) "" else "s"} left" to Palette.Caution
            Pro.Why.None -> "Free" to Palette.Value
        }
        // One line until opened, so Settings stays short.
        Row(
            Modifier.fillMaxWidth().pressable { ProNav.expand = !ProNav.expand }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(state, style = Type.title.copy(fontSize = Type.sz(22f), color = color), modifier = Modifier.weight(1f))
            val action = when {
                Pro.owner -> "Make a code"
                Pro.why == Pro.Why.Code -> ""
                else -> "Unlock Pro"
            }
            if (action.isNotEmpty()) Text(if (ProNav.expand) "Close" else action, style = Type.body.copy(color = Palette.Accent))
        }
        if (!ProNav.expand) return@Section
        if (!Pro.owner && Pro.why != Pro.Why.Code) {
            Spacer(Modifier.height(10.dp))
            Text("Pro adds:", style = Type.label)
            PRO_LIST.forEach { Text("·  $it", style = Type.body.copy(fontSize = Type.sz(15f)), modifier = Modifier.padding(vertical = 2.dp)) }
            Spacer(Modifier.height(14.dp))
            Text("To unlock Pro, send this phone's ID to the app's owner. They send back a code for this phone.", style = Type.label)
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(License.showId(phoneId), style = Type.body.copy(fontSize = Type.sz(20f)), modifier = Modifier.weight(1f).semantics { contentDescription = "Phone ID" })
                Text("Copy", style = Type.body.copy(color = Palette.Accent), modifier = Modifier.pressable {
                    clipboard.setText(AnnotatedString(License.showId(phoneId)))
                    Toast.makeText(context, "Phone ID copied", Toast.LENGTH_SHORT).show()
                }.padding(8.dp))
                Text("Send", style = Type.body.copy(color = Palette.Accent), modifier = Modifier.pressable {
                    share("Civic OBD Pro, my phone ID: ${License.showId(phoneId)}")
                }.padding(8.dp))
            }
            Spacer(Modifier.height(12.dp))
            var code by remember { mutableStateOf("") }
            var wrong by remember { mutableStateOf(false) }
            Text("Unlock code", style = Type.label)
            Spacer(Modifier.height(6.dp))
            BasicTextField(
                value = code,
                onValueChange = { code = it; wrong = false },
                textStyle = Type.body.copy(fontSize = Type.sz(14f)),
                cursorBrush = SolidColor(Palette.Accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, if (wrong) Palette.Warning else Palette.Hairline, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 10.dp)
                    .semantics { contentDescription = "Code box" },
            )
            if (wrong) Text("That code is not for this phone. Check it was made for the ID above.", style = Type.label.copy(color = Palette.Warning), modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f)) {
                    OutlineButton("Paste") { clipboard.getText()?.text?.let { code = it; wrong = false } }
                }
                Box(Modifier.weight(1f)) {
                    OutlineButton("Unlock", color = Palette.Accent) {
                        if (code.isBlank()) return@OutlineButton
                        if (Pro.enterCode(context, code)) Toast.makeText(context, "Pro unlocked", Toast.LENGTH_SHORT).show()
                        else wrong = true
                    }
                }
            }
        }
        if (Pro.owner) {
            Spacer(Modifier.height(16.dp))
            Text("Make a code for another phone. Ask them for the phone ID shown in their Settings → Pro.", style = Type.label)
            var other by remember { mutableStateOf("") }
            var made by remember { mutableStateOf<String?>(null) }
            Spacer(Modifier.height(8.dp))
            BasicTextField(
                value = other,
                onValueChange = { other = it; made = null },
                singleLine = true,
                textStyle = Type.body,
                cursorBrush = SolidColor(Palette.Accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, Palette.Hairline, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 10.dp)
                    .semantics { contentDescription = "Their phone ID" },
            )
            Spacer(Modifier.height(10.dp))
            val validId = other.count { it.isLetterOrDigit() } == 16 && other.filter { it.isLetterOrDigit() }.all { it.isDigit() || it.uppercaseChar() in 'A'..'F' }
            OutlineButton("Issue a code", color = if (validId) Palette.Accent else Palette.Label) {
                if (validId) made = Pro.issue(context, other)
                else Toast.makeText(context, "A phone ID is 16 letters and digits, 0-9 and A-F", Toast.LENGTH_SHORT).show()
            }
            made?.let { c ->
                Spacer(Modifier.height(10.dp))
                Text(c, style = Type.mono.copy(fontSize = Type.sz(13f), color = Palette.Value), modifier = Modifier.semantics { contentDescription = "Issued code" })
                Spacer(Modifier.height(8.dp))
                OutlineButton("Send the code", color = Palette.Accent) {
                    share("Your Civic OBD Pro code. In the app, open Settings → Pro, paste it and tap Unlock:\n\n$c")
                }
            }
        } else {
            Spacer(Modifier.height(16.dp))
            Text(
                "Owner key file",
                style = Type.label.copy(color = Palette.Label),
                modifier = Modifier.pressable(onClick = onImportOwnerKey).padding(vertical = 6.dp),
            )
        }
    }
}
