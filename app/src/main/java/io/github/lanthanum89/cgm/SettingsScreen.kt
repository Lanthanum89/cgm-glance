package io.github.lanthanum89.cgm

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings.ACTION_DREAM_SETTINGS
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

@Composable
private fun Page(content: @Composable () -> Unit) = Column(
    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).windowInsetsPadding(WindowInsets.safeDrawing)
        .verticalScroll(rememberScrollState()).padding(20.dp),
    Arrangement.spacedBy(8.dp),
) { content() }

@Composable
private fun Body(text: String) = Text(text, color = MaterialTheme.colorScheme.onBackground)

@Composable
private fun Heading(text: String) = Text(
    text, Modifier.padding(top = 16.dp).semantics { heading() },
    style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground,
)

/** Asks for the share link: on first launch, or from settings to change it. */
@Composable
fun LinkScreen(look: Look, onCancel: (() -> Unit)?, onSave: (String) -> Unit) = Page {
    var text by remember { mutableStateOf("") } // not saved with screen state, because the link is private
    var wrong by remember { mutableStateOf(false) }
    Text(if (onCancel == null) "Connect to Nocturne" else "Change share link", style = MaterialTheme.typography.headlineSmall, color = Color(look.color(Swatch.TEXT)))
    Body("Paste the Nocturne share link. It stays on this phone. Anyone with the link can see the readings, so keep it private.")
    OutlinedTextField(
        text, { text = it; wrong = false }, Modifier.fillMaxWidth(), singleLine = true, isError = wrong,
        label = { Text("Share link") },
        supportingText = if (wrong) ({ Text("That isn't a full link. It should start with https://") }) else null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
    )
    Button({ cleanLink(text)?.let(onSave) ?: run { wrong = true } }) { Text("Save link") }
    if (onCancel != null) TextButton(onCancel) { Text("Cancel") }
    Body("This app is a display and a nudge. Dexcom and the phone it's paired with stay the real alarm.")
}

@Composable
fun SettingsScreen(s: Settings, onBack: () -> Unit, onLink: (String) -> Unit) {
    var changingLink by rememberSaveable { mutableStateOf(false) }
    var night by rememberSaveable { mutableStateOf(!s.look(System.currentTimeMillis()).poster) }
    val look = if (night) s.night else s.poster
    fun edit(f: (Look) -> Look) = Store.change { if (night) it.copy(night = f(it.night)) else it.copy(poster = f(it.poster)) }

    if (changingLink) return LinkScreen(look, { changingLink = false }) { onLink(it); changingLink = false }

    Page {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text("Settings", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onBackground)
            TextButton(onBack) { Text("Done") }
        }
        Section("Which look to use", s.mode.title) {
            Mode.entries.forEach { m ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(s.mode == m, role = Role.RadioButton) { Store.change { it.copy(mode = m) } },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(s.mode == m, null, Modifier.padding(end = 12.dp))
                    Body(m.title)
                }
            }
        }
        Section("Font", look.font.title) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Font.entries.forEach { f -> FilterChip(look.font == f, { Store.change { it.withFont(f) } }, { Text(f.title, fontFamily = look.copy(font = f).font()) }) }
            }
        }
        Section("Units", s.units.label) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Units.entries.forEach { u -> FilterChip(s.units == u, { Store.change { it.copy(units = u) } }, { Text(u.label) }) }
            }
            Body("Statistics show the other unit alongside.")
        }
        Section("Nudges", if (s.nudges) "On" else "Off") {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(s.nudges, role = Role.Switch) { on -> Store.change { it.copy(nudges = on) } },
                Arrangement.SpaceBetween, Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Body("Notify me about lows, highs, fast drops, lost readings, and sensor and pod changes")
                    Body("A nudge only, not an alarm.")
                }
                Switch(s.nudges, null)
            }
        }
        Section("Screen saver", "Size ${s.saverSize}%") { ScreenSaver(s.saverSize) }
        Section("Share link") { OutlinedButton({ changingLink = true }) { Text("Change share link") } }

        // Everything below changes only the look picked here, so the choice stays in sight.
        Heading("Change a look")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!night, { night = false }, { Text("Light") })
            FilterChip(night, { night = true }, { Text("Dark") })
        }
        Section("Size and graph", "Graph of ${look.hours} h, ${if (look.dots) "dots" else "line"}") {
            Body("Reading size")
            Slider(
                look.size.toFloat(), { v -> edit { it.copy(size = v.toInt()) } }, Modifier.semantics { contentDescription = "Reading size" },
                valueRange = Look.SIZES.first.toFloat()..Look.SIZES.last.toFloat(),
            )
            Body("Graph length")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Look.HOURS.forEach { h -> FilterChip(look.hours == h, { edit { it.copy(hours = h) } }, { Text("$h h") }) }
            }
            Body("Graph style")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(look.dots, { edit { it.copy(dots = true) } }, { Text("Dots") })
                FilterChip(!look.dots, { edit { it.copy(dots = false) } }, { Text("Line") })
            }
        }
        Section("What shows, and in what order", "${look.cards.count { it.on }} of ${look.cards.size} cards") {
            Body("Drag the handle to change the order.")
            CardOrder(look.cards) { change -> edit { it.copy(cards = change(it.cards)) } }
        }
        Section("Colours") {
            Swatch.entries.forEach { sw -> key(night, sw, look.color(sw)) { ColourRow(look, sw) { c -> edit { it.copy(colors = it.colors + (sw to c)) } } } }
        }
        Section("Copy, paste or reset") {
            CopyPaste(look) { pasted -> edit { it.with(pasted) }; Store.change { it.withFont((if (night) it.night else it.poster).font) } }
            Reset(if (night) "Dark" else "Light") { edit { (if (night) Look.NIGHT else Look.POSTER).copy(font = it.font) } }
        }
    }
}

/** One group of settings, folded to its name and what it's set to now until it's tapped. */
@Composable
private fun Section(title: String, now: String? = null, content: @Composable () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider()
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "fold" else "unfold") { open = !open }.heightIn(min = 56.dp).padding(vertical = 8.dp)
                .semantics { heading(); stateDescription = if (open) "Open" else "Folded" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
                if (!open && now != null) Text(now, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(if (open) "Hide" else "Show", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (open) Column(Modifier.fillMaxWidth().padding(bottom = 16.dp), Arrangement.spacedBy(8.dp)) { content() }
    }
}

/** Tick to show a card, drag its handle to move it. The others make room as it passes, and the new order is saved on letting go. */
@Composable
private fun CardOrder(cards: List<CardSlot>, onChange: ((List<CardSlot>) -> List<CardSlot>) -> Unit) = Column {
    var held by remember { mutableStateOf<CardId?>(null) }
    var dragged by remember { mutableFloatStateOf(0f) }
    var rowHeight by remember { mutableIntStateOf(1) }
    val now by rememberUpdatedState(cards)
    fun from() = now.indexOfFirst { it.id == held }
    fun to() = (from() + (dragged / rowHeight).roundToInt()).coerceIn(now.indices)
    fun drop() {
        val from = from()
        val to = to()
        held = null
        dragged = 0f
        if (from >= 0 && from != to) onChange { it.moved(from, to) }
    }
    cards.forEachIndexed { i, slot ->
        key(slot.id) {
            val isHeld = held == slot.id
            val shift = when {
                held == null -> 0f
                isHeld -> dragged
                i in from() + 1..to() -> -rowHeight.toFloat()
                i in to()..<from() -> rowHeight.toFloat()
                else -> 0f
            }
            Row(
                Modifier.fillMaxWidth().zIndex(if (isHeld) 1f else 0f).graphicsLayer { translationY = shift }
                    .background(if (isHeld) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.background)
                    .onSizeChanged { rowHeight = it.height },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f).heightIn(min = 48.dp).toggleable(slot.on, role = Role.Checkbox) { on ->
                        onChange { l -> l.map { if (it.id == slot.id) it.copy(on = on) else it } }
                    }.semantics {
                        // Dragging doesn't work with a screen reader, so it gets these instead.
                        customActions = listOfNotNull(
                            CustomAccessibilityAction("Move up") { onChange { it.moved(i, i - 1) }; true }.takeIf { i > 0 },
                            CustomAccessibilityAction("Move down") { onChange { it.moved(i, i + 1) }; true }.takeIf { i < cards.lastIndex },
                        )
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(slot.on, null, Modifier.padding(end = 12.dp))
                    Body(slot.id.title)
                }
                val ink = MaterialTheme.colorScheme.onSurfaceVariant
                Canvas(
                    Modifier.size(48.dp).pointerInput(slot.id) {
                        detectVerticalDragGestures(
                            onDragStart = { held = slot.id; dragged = 0f }, onDragEnd = ::drop, onDragCancel = { held = null; dragged = 0f },
                        ) { change, by -> change.consume(); dragged += by }
                    }
                ) {
                    for (y in listOf(18.dp, 24.dp, 30.dp)) drawLine(ink, Offset(14.dp.toPx(), y.toPx()), Offset(34.dp.toPx(), y.toPx()), 2.dp.toPx())
                }
            }
        }
    }
}

@Composable
private fun ColourRow(look: Look, sw: Swatch, onChange: (Int) -> Unit) {
    var text by remember { mutableStateOf(hex(look.color(sw))) }
    val bg = look.color(Swatch.BG)
    // The Light look puts black or white text on its state colours, so those are always readable there.
    val faint = when (sw) {
        Swatch.TEXT, Swatch.MUTED -> contrast(look.color(sw), bg) < 4.5
        Swatch.G_OK, Swatch.G_HIGH, Swatch.G_LOW -> contrast(look.color(sw), bg) < 3 // shapes, not text
        Swatch.OK, Swatch.WARN, Swatch.LOW -> !look.poster && contrast(look.color(sw), bg) < 4.5
        else -> false
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.size(40.dp).background(Color(look.color(sw))).border(1.dp, MaterialTheme.colorScheme.outline)) {}
        Column(Modifier.weight(1f)) {
            Body(sw.title)
            if (faint) Body("Too faint to read easily")
        }
        OutlinedTextField(
            text, { text = it; parseHex(it)?.let(onChange) }, Modifier.width(130.dp).semantics { contentDescription = "${sw.title} colour code" },
            singleLine = true, isError = parseHex(text) == null,
        )
    }
}

/** Android only lets the person choose a screen saver, so this opens the place to do it. */
@Composable
private fun ScreenSaver(size: Int) {
    val context = LocalContext.current
    var missing by remember { mutableStateOf(false) }
    Body("Shows the reading, graph and time while the phone charges, in the Dark look. Choose Glucose in Android's screen saver settings.")
    OutlinedButton({
        try {
            context.startActivity(Intent(ACTION_DREAM_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            missing = true
        }
    }) { Text("Screen saver settings") }
    if (missing) Body("This phone doesn't offer screen saver settings.")
    Body("Size. Smaller leaves it more room to move, which is kinder to the screen.")
    Slider(
        size.toFloat(), { v -> Store.change { it.copy(saverSize = v.roundToInt()) } }, Modifier.semantics { contentDescription = "Screen saver size" },
        valueRange = SAVER_SIZES.first.toFloat()..SAVER_SIZES.last.toFloat(),
    )
    // The real thing, small, in the shape of this phone.
    val screen = LocalWindowInfo.current.containerSize
    AndroidView(
        { SaverView(it) },
        Modifier.height(200.dp).aspectRatio(screen.width.coerceAtLeast(1).toFloat() / screen.height.coerceAtLeast(1), matchHeightConstraintsFirst = true)
            .border(1.dp, MaterialTheme.colorScheme.outline).clearAndSetSemantics { contentDescription = "Preview of the screen saver" },
    )
}

@Composable
private fun CopyPaste(look: Look, onPaste: (org.json.JSONObject) -> Unit) {
    val context = LocalContext.current
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    var message by remember { mutableStateOf<String?>(null) }
    Body("Works with Copy settings on the mockup page too.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({
            clipboard.setPrimaryClip(ClipData.newPlainText("Look", look.toJson().toString(1)))
            message = "Copied"
        }) { Text("Copy look") }
        OutlinedButton({
            val o = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.let(::parseSettings)
            message = if (o == null) "The clipboard doesn't hold a copied look" else { onPaste(o); "Pasted" }
        }) { Text("Paste look") }
    }
    message?.let { Body(it) }
}

@Composable
private fun Reset(name: String, onReset: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    TextButton({ asking = true }) { Text("Reset $name") }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Reset $name?") },
        text = { Text("Your colours, sizes and card order for this look go back to the original.") },
        confirmButton = { Button({ onReset(); asking = false }) { Text("Reset look") } },
        dismissButton = { TextButton({ asking = false }) { Text("Cancel") } },
    )
}
