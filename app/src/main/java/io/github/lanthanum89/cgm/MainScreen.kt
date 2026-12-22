package io.github.lanthanum89.cgm

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Calendar

private val regular = Font.entries.associateWith { FontFamily(Faces.of(it)) }
private val bold = Font.entries.associateWith { FontFamily(Faces.of(it, true)) }

fun Look.font(heavy: Boolean = false) = (if (heavy) bold else regular).getValue(font)
fun Look.c(s: Swatch) = Color(color(s))

@Composable
fun MainScreen(
    look: Look, s: Snapshot, settings: Settings, now: Long, batteryOk: Boolean, notifyOk: Boolean,
    onBattery: () -> Unit, onNotify: () -> Unit, onRefresh: () -> Unit, onSettings: () -> Unit, onRecheck: (Boolean) -> Unit,
    onFold: (CardId?, Boolean) -> Unit, onChange: ((Settings) -> Settings) -> Unit,
) {
    val c = s.current(now)
    Column(Modifier.fillMaxSize().background(look.c(Swatch.BG))) {
    // Stays put, so scrolled text never runs behind the clock.
    Spacer(Modifier.fillMaxWidth().background(if (look.poster) Color(look.tier(c.tier)) else look.c(Swatch.BG)).windowInsetsTopHeight(WindowInsets.statusBars))
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Hero(look, c, now, onSettings)
        Column(Modifier.padding(horizontal = 20.dp).windowInsetsPadding(WindowInsets.navigationBars)) {
            s.error?.let { Notice(look, it, "Try again", onRefresh) }
            s.detailsError?.let { Notice(look, it, null) {} }
            if (!batteryOk) Notice(look, "Readings may stop updating while the phone sleeps.", "Allow updates", onBattery)
            if (!notifyOk) Notice(look, "Notifications are off, so the reading won't show there.", "Turn on", onNotify)
            Recheck(look, recheckLeft(settings.recheckAt, now), onRecheck)
            val shown = look.cards.filter { it.on }
            Row(Modifier.fillMaxWidth(), Arrangement.End) {
                TextButton({ onFold(null, true) }, enabled = shown.any { !it.open }) { Text("Show all", fontFamily = look.font()) }
                TextButton({ onFold(null, false) }, enabled = shown.any { it.open }) { Text("Hide all", fontFamily = look.font()) }
            }
            shown.forEach { Card(look, it, s, settings, c, now, { onFold(it.id, !it.open) }, onChange) }
            Spacer(Modifier.height(24.dp))
        }
    }
    }
}

@Composable
private fun Hero(look: Look, c: Current, now: Long, onSettings: () -> Unit) {
    val tier = Color(look.tier(c.tier))
    val ink = if (look.poster) Color(inkOn(look.tier(c.tier))) else tier
    val quiet = if (look.poster) ink else look.c(Swatch.MUTED)
    val ago = c.reading?.let { duration(now - it.t) }
    val sub = when {
        c.reading == null -> ""
        c.stale -> "Last reading ${mmol(c.reading.mgdl)} at ${dayClock(c.reading.t)}"
        else -> listOfNotNull(c.trend.delta?.let { "${signedMmol(it)} mmol/L" }, "$ago ago").joinToString(", ")
    }
    Column(
        Modifier.fillMaxWidth().background(if (look.poster) tier else look.c(Swatch.BG))
            .padding(start = 20.dp, end = 20.dp, bottom = 18.dp)
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text("mmol/L", color = quiet, fontFamily = look.font(), fontSize = 15.sp)
            TextButton(onSettings) { Text("Settings", color = quiet, fontFamily = look.font(), fontSize = 15.sp) }
        }
        val spoken = if (c.stale) "${c.label}. $sub" else "${c.value} millimoles per litre, ${c.trend.arrow?.words ?: "no trend yet"}. ${c.label}. $sub"
        Column(Modifier.clearAndSetSemantics { contentDescription = spoken }) {
            val labelSize = if (look.poster) 28 else 18
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon((labelSize + 2).dp) { drawIcon(it, size.width, c.tier == Tier.OK, colorInt(ink)) }
                Spacer(Modifier.size(8.dp))
                Text(c.label, color = ink, fontFamily = look.font(true), fontWeight = FontWeight.Bold, fontSize = labelSize.sp, lineHeight = (labelSize + 4).sp)
            }
            Row(Modifier.fillMaxWidth().height((look.size * 1.12f).dp), if (look.poster) Arrangement.spacedBy(14.dp) else Arrangement.SpaceBetween, Alignment.CenterVertically) {
                val max = with(LocalDensity.current) { look.size.dp.toSp() }
                BasicText(
                    c.value, Modifier.weight(1f, fill = false),
                    style = TextStyle(color = if (look.poster || c.tier != Tier.OK) ink else look.c(Swatch.TEXT), fontFamily = look.font(look.poster), fontWeight = if (look.poster) FontWeight.Bold else FontWeight.Normal),
                    maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(minFontSize = 40.sp, maxFontSize = max),
                )
                if (!c.stale) c.trend.arrow?.let { a -> Icon((look.size * 0.42f).dp) { drawArrow(it, size.width, a, colorInt(ink)) } }
            }
            Text(sub, color = quiet, fontFamily = look.font(), fontSize = 17.sp)
        }
    }
}

private fun colorInt(c: Color) = android.graphics.Color.argb(c.alpha, c.red, c.green, c.blue)

@Composable
private fun Icon(size: Dp, draw: androidx.compose.ui.graphics.drawscope.DrawScope.(android.graphics.Canvas) -> Unit) =
    Canvas(Modifier.size(size)) { drawIntoCanvas { draw(it.nativeCanvas) } }

@Composable
private fun Notice(look: Look, message: String, action: String?, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Text(message, color = look.c(Swatch.TEXT), fontFamily = look.font(), fontSize = 15.sp)
        if (action != null) OutlinedButton(onClick, Modifier.padding(top = 4.dp)) { Text(action, fontFamily = look.font()) }
    }
}

@Composable
private fun Recheck(look: Look, left: Int?, onRecheck: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        when (left) {
            null -> OutlinedButton({ onRecheck(true) }) { Text("Treated, recheck in 15 min", fontFamily = look.font()) }
            else -> {
                Text(
                    if (left == 0) "Recheck now" else "Recheck in $left min",
                    color = look.c(Swatch.TEXT), fontFamily = look.font(true), fontWeight = FontWeight.Bold, fontSize = 20.sp,
                )
                OutlinedButton({ onRecheck(false) }) { Text(if (left == 0) "Done" else "Cancel", fontFamily = look.font()) }
            }
        }
    }
}

/** Midnight today, and last night as 22:00 to 07:00. */
private fun midnight(now: Long) = Calendar.getInstance().apply {
    timeInMillis = now
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

private fun atHour(midnight: Long, hour: Int, dayOffset: Int = 0) = Calendar.getInstance().apply {
    timeInMillis = midnight
    add(Calendar.DAY_OF_YEAR, dayOffset); set(Calendar.HOUR_OF_DAY, hour)
}.timeInMillis

/** A card with a heading that folds it away. Folded, the heading still shows the main figure. */
@Composable
private fun Card(
    look: Look, slot: CardSlot, s: Snapshot, settings: Settings, c: Current, now: Long,
    onToggle: () -> Unit, onChange: ((Settings) -> Settings) -> Unit,
) {
    val today = midnight(now)
    val sensor = settings.sensor(s)
    val pod = settings.pod(s)
    val sensorLife = sensorLife(sensor?.t, now)
    val podLife = podLife(pod?.t, now)
    val insulin = s.insulin?.takeIf { now - it.at < STALE_MS && now - s.fetchedAt < STALE_MS }
    val iob = insulin?.iob?.let { "%.2f U".format(it) }
    val (title, summary) = when (slot.id) {
        CardId.GRAPH -> "Last ${look.hours} hours" to null
        CardId.INSULIN -> "Insulin and carbs" to (iob ?: "--")
        CardId.RANGE -> "In range today" to (stats(s.readings, s.band, today)?.let { "${it.inRange}%" } ?: "--")
        CardId.SENSOR -> sensorLife.title to sensorLife.value
        CardId.POD -> podLife.title to podLife.value
        CardId.CHANGE -> "Delta" to (c.trend.delta?.takeIf { !c.stale }?.let(::signedMmol) ?: "--")
        CardId.STATS -> "Statistics" to (stats(s.readings, s.band, now - DAY)?.let { "average ${mmol(it.meanMgdl)}" } ?: "--")
        CardId.DETAILS -> "Details" to null
    }
    Column(Modifier.fillMaxWidth()) {
        Spacer(Modifier.fillMaxWidth().height(if (look.poster) 3.dp else 1.dp).background(look.c(if (look.poster) Swatch.TEXT else Swatch.TRACK)))
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = if (slot.open) "fold" else "unfold", onClick = onToggle).heightIn(min = 48.dp)
                .semantics { heading(); stateDescription = if (slot.open) "Open" else "Folded" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title, Modifier.weight(1f), color = look.c(if (look.poster) Swatch.TEXT else Swatch.MUTED), fontFamily = look.font(look.poster),
                fontWeight = if (look.poster) FontWeight.Bold else FontWeight.Normal, fontSize = if (look.poster) 19.sp else 16.sp,
            )
            if (!slot.open && summary != null) Number(look, summary, Modifier)
            // As wide for Hide as for Show, so the figures beside it line up from card to card.
            Text(if (slot.open) "Hide" else "Show", Modifier.widthIn(min = 52.dp), textAlign = TextAlign.End, color = look.c(Swatch.MUTED), fontFamily = look.font(), fontSize = 14.sp)
        }
        if (!slot.open && slot.id == CardId.RANGE) stats(s.readings, s.band, today)?.let { RangeBar(look, it, Modifier.padding(bottom = 14.dp)) }
        if (slot.open) Column(Modifier.fillMaxWidth().padding(bottom = 14.dp)) {
            when (slot.id) {
                CardId.GRAPH -> {
                    val words = "Graph of the last ${look.hours} hours"
                    Canvas(Modifier.fillMaxWidth().height(190.dp).semantics { contentDescription = words }) {
                        drawIntoCanvas { drawGraph(it.nativeCanvas, size.width, size.height, density, look, s.readings, s.band, now, look.hours) }
                    }
                }
                CardId.INSULIN -> {
                    Pair(look, "Insulin on board", iob)
                    Pair(look, "Carbs on board", if (insulin == null) null else insulin.cob?.let { "%.0f g".format(it) } ?: "None logged")
                }
                CardId.RANGE -> RangeCard(look, s, now, today)
                CardId.SENSOR -> {
                    LifeBody(look, sensorLife, sensor, SENSOR_MS, now)
                    val feedStart = sensor?.takeIf { !it.byHand && now - it.t < DAY }
                    // A start logged with no new sensor: set it aside and go back to the one before.
                    if (feedStart != null) Confirm(look, "Not a new sensor", "Set this sensor start aside?", "The countdown goes back to the sensor before it.", "Set aside") {
                        onChange { it.copy(sensorIgnored = feedStart.t) }
                    }
                    MarkRow(look, "sensor", sensor?.byHand == true || settings.sensorIgnored in s.sensorFeed,
                        onMark = { t -> onChange { it.copy(sensorMark = t) } },
                        onUndo = { onChange { it.copy(sensorMark = null, sensorIgnored = null) } })
                }
                CardId.POD -> {
                    LifeBody(look, podLife, pod, POD_MS, now)
                    MarkRow(look, "pod", pod?.byHand == true, onMark = { t -> onChange { it.copy(podMark = t) } }, onUndo = { onChange { it.copy(podMark = null) } })
                }
                CardId.CHANGE -> {
                    Pair(look, "5 min", c.trend.delta?.takeIf { !c.stale }?.let(::signedMmol))
                    Pair(look, "15 min", c.trend.delta15?.takeIf { !c.stale }?.let(::signedMmol))
                }
                CardId.STATS -> StatsCard(look, s, now)
                CardId.DETAILS -> {
                    Pair(look, "Last reading", c.reading?.let { dayClock(it.t) })
                    Pair(look, "Feed last checked", s.fetchedAt.takeIf { it > 0 }?.let(::dayClock))
                    Pair(look, "Insulin worked out at", s.insulin?.let { dayClock(it.at) })
                    Pair(look, "Source", "Nocturne")
                }
            }
        }
    }
}

/** Below, in and above range as one bar. */
@Composable
private fun RangeBar(look: Look, st: Stats, modifier: Modifier) = Row(modifier.fillMaxWidth().height(12.dp).background(look.c(Swatch.TRACK))) {
    listOf(st.below to Swatch.G_LOW, st.inRange to Swatch.G_OK, st.above to Swatch.G_HIGH).forEach { (pct, sw) ->
        if (pct > 0) Spacer(Modifier.weight(pct.toFloat()).fillMaxHeight().background(look.c(sw)))
    }
}

@Composable
private fun RangeCard(look: Look, s: Snapshot, now: Long, midnight: Long) {
    val day = stats(s.readings, s.band, midnight)
    Big(look, day?.let { "${it.inRange}%" } ?: "--")
    if (day != null) {
        RangeBar(look, day, Modifier.padding(vertical = 8.dp))
        Pair(look, "Below ${mmol(s.band.low)}", "${day.below}%")
        Pair(look, "Above ${mmol(s.band.high)}", "${day.above}%")
        val coverage = (day.count * 100 / ((now - midnight) / (5 * MIN)).coerceAtLeast(1)).coerceAtMost(100)
        if (coverage < 80) Small(look, "Only $coverage% of today has readings")
    }
    Row(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Spacer(Modifier.weight(1.3f))
        listOf("In range", "Under 3.9").forEach {
            Text(it, Modifier.weight(1f), color = look.c(Swatch.MUTED), fontFamily = look.font(), fontSize = 14.sp, textAlign = TextAlign.End)
        }
    }
    RangeRow(look, "Today", day)
    RangeRow(look, "Last night", stats(s.readings, s.band, atHour(midnight, 22, -1), atHour(midnight, 7)))
    RangeRow(look, "Last 7 days", stats(s.readings, s.band, now - 7 * DAY))
    if (day != null && day.hypo >= HYPO_WARN_PCT) Small(look, "Under 3.9 today is over the 4% target")
    Small(look, "Last night is 22:00 to 07:00")
}

@Composable
private fun StatsCard(look: Look, s: Snapshot, now: Long) {
    var days by rememberSaveable { mutableStateOf(1) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(1 to "24 hours", 3 to "3 days", 7 to "7 days").forEach { (d, name) ->
            FilterChip(days == d, { days = d }, { Text(name, fontFamily = look.font()) })
        }
    }
    val st = stats(s.readings, s.band, now - days * DAY)
    Pair(look, "Average", st?.let { "${mmol(it.meanMgdl)} mmol/L" })
    val ready = st != null && estimateReady(st.count, days)
    Pair(look, "GMI", st?.takeIf { ready }?.let { "%.1f%% (%d mmol/mol)".format(it.gmi, it.gmiMmol) })
    Pair(look, "HbA1c, estimated", st?.takeIf { ready }?.let { "%.1f%% (%d mmol/mol)".format(it.hba1c, it.hba1cMmol) })
    Small(
        look,
        when {
            ready -> "From 7 days, so a rough guide. GMI is meant for 14 days or more."
            days < ESTIMATE_DAYS -> "GMI and HbA1c are only worked out on the 7 days view."
            else -> "GMI and HbA1c need 7 days with most of the readings there."
        },
    )
    BarRow(look, "Variation (CV)", st?.cv, if ((st?.cv ?: 0.0) > CV_TARGET) Swatch.G_HIGH else Swatch.G_OK)
    ZONES.forEachIndexed { i, name -> BarRow(look, name, st?.zones?.get(i), when (i) { 2 -> Swatch.G_OK; 0, 1 -> Swatch.G_HIGH; else -> Swatch.G_LOW }) }
}

@Composable
private fun BarRow(look: Look, name: String, pct: Double?, sw: Swatch) = Column(Modifier.fillMaxWidth()) {
    Pair(look, name, pct?.let { "%.1f%%".format(it) })
    Row(Modifier.fillMaxWidth().padding(top = 3.dp).height(8.dp).background(look.c(Swatch.TRACK))) {
        Spacer(Modifier.fillMaxWidth(((pct ?: 0.0) / 100).toFloat().coerceIn(0f, 1f)).fillMaxHeight().background(look.c(sw)))
    }
}

@Composable
private fun LifeBody(look: Look, life: Life, start: Start?, session: Long, now: Long) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (life.tier != Tier.OK) {
            // Drawn in the text colour: on Poster's pale background the amber is too faint for a thin icon.
            Icon(22.dp) { drawIcon(it, size.width, false, look.color(Swatch.TEXT)) }
            Spacer(Modifier.size(8.dp))
        }
        Big(look, life.value)
    }
    if (life.used != null) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(12.dp).background(look.c(Swatch.TRACK))) {
        Spacer(Modifier.fillMaxWidth(life.used).fillMaxHeight().background(Color(look.tier(life.tier))))
    }
    val end = start?.let { it.t + session }
    if (end == null) Small(look, "No change found in the feed")
    else {
        Pair(look, if (end > now) "Ends" else "Ended", dayClock(end))
        if (start.byHand) Small(look, "Marked by hand")
    }
}

/** For a change the feed hasn't logged. The later of the feed and the mark wins. */
@Composable
private fun MarkRow(look: Look, what: String, canUndo: Boolean, onMark: (Long) -> Unit, onUndo: () -> Unit) =
    if (canUndo) OutlinedButton(onUndo, Modifier.padding(top = 6.dp)) { Text("Go back to the feed's time", fontFamily = look.font()) }
    else Confirm(look, "Changed now", "Mark the $what as changed now?", "The countdown restarts from now. This is only on this phone.", "Mark changed") { onMark(System.currentTimeMillis()) }

@Composable
private fun Confirm(look: Look, button: String, title: String, text: String, action: String, onYes: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    OutlinedButton({ asking = true }, Modifier.padding(top = 6.dp)) { Text(button, fontFamily = look.font()) }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false }, title = { Text(title) }, text = { Text(text) },
        confirmButton = { Button({ asking = false; onYes() }) { Text(action) } },
        dismissButton = { TextButton({ asking = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Big(look: Look, text: String) =
    Text(text, color = look.c(Swatch.TEXT), fontFamily = look.font(true), fontSize = 26.sp, fontWeight = FontWeight.Bold)

@Composable
private fun Small(look: Look, text: String) = Text(text, color = look.c(Swatch.MUTED), fontFamily = look.font(), fontSize = 15.sp)

@Composable
private fun Pair(look: Look, name: String, value: String?) = Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), Arrangement.spacedBy(12.dp)) {
    Text(name, Modifier.weight(1f).alignByBaseline(), color = look.c(Swatch.TEXT), fontFamily = look.font(), fontSize = 17.sp)
    Number(look, value, Modifier.alignByBaseline())
}

/** Every figure in a card: bold, and lined up on the right. */
@Composable
private fun Number(look: Look, value: String?, modifier: Modifier) = Text(
    value ?: "--", modifier, color = look.c(Swatch.TEXT), textAlign = TextAlign.End,
    style = TextStyle(fontFamily = look.font(true), fontWeight = FontWeight.Bold, fontSize = 18.sp, fontFeatureSettings = "tnum"),
)

/** One line of the time in range table. */
@Composable
private fun RangeRow(look: Look, name: String, st: Stats?) = Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
    Text(name, Modifier.weight(1.3f).alignByBaseline(), color = look.c(Swatch.TEXT), fontFamily = look.font(), fontSize = 17.sp)
    Number(look, st?.let { "${it.inRange}%" }, Modifier.weight(1f).alignByBaseline())
    Number(look, st?.let { "${it.hypo}%" }, Modifier.weight(1f).alignByBaseline())
}
