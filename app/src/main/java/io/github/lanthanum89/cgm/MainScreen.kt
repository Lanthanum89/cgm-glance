package io.github.lanthanum89.cgm

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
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
    onFold: (CardId?, Boolean) -> Unit,
) {
    val c = s.current(now)
    Column(Modifier.fillMaxSize().background(look.c(Swatch.BG))) {
    // Stays put, so scrolled text never runs behind the clock.
    Spacer(Modifier.fillMaxWidth().background(Color(look.backdrop(c.tier))).windowInsetsTopHeight(WindowInsets.statusBars))
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Hero(look, c, now, onSettings)
        Column(Modifier.padding(horizontal = 20.dp).windowInsetsPadding(WindowInsets.navigationBars)) {
            s.error?.let { Notice(look, it, "Try again", onRefresh) }
            s.detailsError?.let { Notice(look, it, null) {} }
            if (!batteryOk) Notice(look, "Readings may stop updating while the phone sleeps.", "Allow updates", onBattery)
            if (!notifyOk) Notice(look, "Notifications are off, so the reading won't show there.", "Turn on", onNotify)
            Recheck(look, recheckLeft(settings.recheckAt, now), canStartRecheck(c), onRecheck)
            val shown = look.cards.filter { it.on }
            Row(Modifier.fillMaxWidth(), Arrangement.End) {
                TextButton({ onFold(null, true) }, enabled = shown.any { !it.open }) { Text("Show all", fontFamily = look.font()) }
                TextButton({ onFold(null, false) }, enabled = shown.any { it.open }) { Text("Hide all", fontFamily = look.font()) }
            }
            shown.forEach { Card(look, it, s, c, now) { onFold(it.id, !it.open) } }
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
    val sub = subLine(c, now)
    Column(
        Modifier.fillMaxWidth().background(Color(look.backdrop(c.tier)))
            .padding(start = 20.dp, end = 20.dp, bottom = 18.dp)
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(units.label, color = quiet, fontFamily = look.font(), fontSize = 15.sp)
            TextButton(onSettings) { Text("Settings", color = quiet, fontFamily = look.font(), fontSize = 15.sp) }
        }
        val spoken = if (c.stale) "${c.label}. $sub" else "${c.value} ${units.spoken}, ${c.trend.arrow?.words ?: "no trend yet"}. ${c.label}. $sub"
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
private fun Recheck(look: Look, left: Int?, offer: Boolean, onRecheck: (Boolean) -> Unit) {
    // A countdown that is already running always shows, so it can be finished or cancelled once back in range.
    if (left == null && !offer) return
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
    look: Look, slot: CardSlot, s: Snapshot, c: Current, now: Long,
    onToggle: () -> Unit,
) {
    val today = midnight(now)
    val usual = GraphView(look.hours * HOUR)
    var view by remember(usual) { mutableStateOf(usual) }
    val sensor = s.sensorStart
    val pod = s.podFeed
    val sensorLife = sensorLife(sensor, now)
    val podLife = podLife(pod, now)
    val insulin = s.insulin?.takeIf { now - it.at < STALE_MS && now - s.fetchedAt < STALE_MS }
    val iob = insulin?.iob?.let { "%.2f U".format(it) }
    val bolus = s.doses?.bolus?.let { "%.2f U at %s".format(it.amount, recentClock(it.t, now)) } // only for the folded card
    val (title, summary) = when (slot.id) {
        CardId.GRAPH -> (if (view == usual || !slot.open) "Last ${look.hours} hours" else "Graph") to null
        CardId.INSULIN -> "Insulin and carbs" to (iob ?: bolus ?: "--")
        CardId.RANGE -> "In range today" to (stats(s.readings, s.band, today)?.let { "${it.inRange}%" } ?: "--")
        CardId.SENSOR -> sensorLife.title to sensorLife.value
        CardId.POD -> podLife.title to podLife.value
        CardId.CHANGE -> "Delta" to (c.trend.delta?.takeIf { !c.stale }?.let { signed(it) } ?: "--")
        CardId.STATS -> "Statistics" to (stats(s.readings, s.band, now - DAY)?.let { "average ${show(it.meanMgdl)}" } ?: "--")
        CardId.DETAILS -> "Details" to null
    }
    Column(Modifier.fillMaxWidth()) {
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(look.c(Swatch.TRACK)))
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = if (slot.open) "fold" else "unfold", onClick = onToggle).heightIn(min = 48.dp)
                .semantics { heading(); stateDescription = if (slot.open) "Open" else "Folded" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title, Modifier.weight(1f), color = look.c(if (look.poster) Swatch.TEXT else Swatch.MUTED), fontFamily = look.font(look.poster),
                fontWeight = if (look.poster) FontWeight.Bold else FontWeight.Normal, fontSize = if (look.poster) 19.sp else 16.sp,
            )
            if (!slot.open && summary != null) Figure(look,summary, Modifier)
            // As wide for Hide as for Show, so the figures beside it line up from card to card.
            Text(if (slot.open) "Hide" else "Show", Modifier.widthIn(min = 52.dp), textAlign = TextAlign.End, color = look.c(Swatch.MUTED), fontFamily = look.font(), fontSize = 14.sp)
        }
        if (!slot.open && slot.id == CardId.RANGE) stats(s.readings, s.band, today)?.let { RangeBar(look, it, Modifier.padding(bottom = 14.dp)) }
        if (slot.open) Column(Modifier.fillMaxWidth().padding(bottom = 14.dp)) {
            when (slot.id) {
                CardId.GRAPH -> GraphCard(look, s, now, view, usual) { view = it }
                CardId.INSULIN -> {
                    // Each on board figure shows only when the feed sends it. A row with no figure said nothing useful.
                    if (iob != null) Fact(look, "Insulin on board", iob)
                    insulin?.cob?.let { Fact(look, "Carbs on board", "%.0f g".format(it)) }
                    // The time goes with the name and the amount stands alone, so the figures line up like every other card's.
                    val b = s.doses?.bolus
                    val carbs = s.doses?.carbs
                    Fact(look, b?.let { "Bolus at ${recentClock(it.t, now)}" } ?: "Last bolus", b?.let { "%.2f U".format(it.amount) })
                    Fact(look, carbs?.let { "Carbs at ${recentClock(it.t, now)}" } ?: "Last carbs", carbs?.let { "%.0f g".format(it.amount) })
                }
                CardId.RANGE -> RangeCard(look, s, now, today)
                CardId.SENSOR -> {
                    LifeBody(look, sensorLife, sensor, SENSOR_MS, now)
                }
                CardId.POD -> {
                    LifeBody(look, podLife, pod, POD_MS, now)
                }
                CardId.CHANGE -> {
                    Fact(look,"5 min", c.trend.delta?.takeIf { !c.stale }?.let { signed(it) })
                    Fact(look,"15 min", c.trend.delta15?.takeIf { !c.stale }?.let { signed(it) })
                }
                CardId.STATS -> StatsCard(look, s, now)
                CardId.DETAILS -> {
                    Fact(look,"Last reading", c.reading?.let { dayClock(it.t) })
                    Fact(look,"Feed last checked", s.fetchedAt.takeIf { it > 0 }?.let(::dayClock))
                    Fact(look,"Insulin worked out at", s.insulin?.let { dayClock(it.at) })
                    Fact(look,"Source", "Nocturne")
                }
            }
        }
    }
}

/** The graph. Pinch to zoom, drag sideways to go back, tap for one reading. Dragging up or down still scrolls the screen. */
@Composable
private fun GraphCard(look: Look, s: Snapshot, now: Long, view: GraphView, usual: GraphView, onView: (GraphView) -> Unit) {
    var picked by remember { mutableStateOf<Reading?>(null) }
    // The gestures below outlive a redraw, so they read the latest of these rather than what was there when they started.
    val latest by rememberUpdatedState(Triple(look, s, now))
    val latestView by rememberUpdatedState(view)
    val change by rememberUpdatedState(onView)
    fun sides(w: Int, density: Float) = graphSides(latest.first, latest.second.band, w.toFloat(), density)

    val words = if (view == usual) "Graph of the last ${look.hours} hours" else "Graph from ${dayClock(view.start(now))} to ${dayClock(view.end(now))}"
    Canvas(
        Modifier.fillMaxWidth().height(190.dp).semantics { contentDescription = words }
            .pointerInput(Unit) {
                detectTapGestures { at ->
                    val (left, right) = sides(size.width, density)
                    val t = latestView.start(latest.third) + ((at.x - left) / (right - left) * latestView.ms).toLong()
                    // Tapping the marked reading again clears it.
                    picked = latestView.nearest(latest.second.readings, t, latest.third).takeIf { it != picked }
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { touch, dx ->
                    touch.consume()
                    val (left, right) = sides(size.width, density)
                    change(latestView.moved((-dx / (right - left) * latestView.ms).toLong(), latest.third))
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        // Sees two fingers before the screen's own scrolling does. One finger is left alone.
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (e.changes.count { it.pressed } > 1) {
                            val (left, right) = sides(size.width, density)
                            val across = ((e.calculateCentroid().x - left) / (right - left)).coerceIn(0f, 1f)
                            val by = (-e.calculatePan().x / (right - left) * latestView.ms).toLong()
                            change(latestView.zoomed(e.calculateZoom(), across, latest.third).moved(by, latest.third))
                            e.changes.forEach { it.consume() }
                        }
                    } while (e.changes.any { it.pressed })
                }
            },
    ) {
        drawIntoCanvas { drawGraph(it.nativeCanvas, size.width, size.height, density, look, s.readings, s.band, now, view, picked = picked) }
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        val on = picked?.takeIf { it.t in view.start(now)..view.end(now) }
        Text(
            on?.let { "${show(it.mgdl)} ${units.label} at ${recentClock(it.t, now)}" } ?: "Tap for a reading, pinch to zoom",
            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            color = look.c(if (on != null) Swatch.TEXT else Swatch.MUTED), fontFamily = look.font(on != null), fontSize = if (on != null) 17.sp else 15.sp,
        )
        if (view != usual) TextButton({ onView(usual) }) { Text("Reset", fontFamily = look.font()) }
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
        Fact(look,"Below ${show(s.band.low)}", "${day.below}%")
        Fact(look,"Above ${show(s.band.high)}", "${day.above}%")
        val coverage = coverage(day.count, midnight, now)
        if (coverage < COVERAGE_WARN_PCT) Small(look, "Only $coverage% of today has readings")
    }
    Row(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Spacer(Modifier.weight(1.3f))
        listOf("In range", "Under ${show(HYPO_MGDL)}").forEach {
            Text(it, Modifier.weight(1f), color = look.c(Swatch.MUTED), fontFamily = look.font(), fontSize = 14.sp, textAlign = TextAlign.End)
        }
    }
    RangeRow(look, "Today", day)
    // Time in range is a share of the readings found, so a row with a lot missing says how much it is from.
    fun thin(st: Stats?, from: Long, to: Long) =
        st?.let { coverage(it.count, from, to) }?.takeIf { it < COVERAGE_WARN_PCT }?.let { "Only $it% has readings" }
    val nightFrom = atHour(midnight, 22, -1)
    val nightTo = minOf(atHour(midnight, 7), now)
    val night = stats(s.readings, s.band, nightFrom, nightTo)
    RangeRow(look, "Last night", night, listOfNotNull("22:00 to 07:00", thin(night, nightFrom, nightTo)).joinToString("\n"))
    val week = stats(s.readings, s.band, now - 7 * DAY)
    RangeRow(look, "Last 7 days", week, thin(week, now - 7 * DAY, now))
    Small(look, "Aim for less than $HYPO_TARGET_PCT% of readings under ${show(HYPO_MGDL)}")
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
    st?.let { coverage(it.count, now - days * DAY, now) }?.takeIf { it < COVERAGE_WARN_PCT }?.let {
        Small(look, "Only $it% of the last ${if (days == 1) "24 hours" else "$days days"} has readings")
    }
    // The other unit sits alongside here and on the zones below, to give a feel for both.
    Fact(look, "Average", st?.let { "${show(it.meanMgdl)} ${units.label} (${show(it.meanMgdl, units.other)} ${units.other.label})" })
    val ready = st != null && estimateReady(st.count, days)
    Fact(look,"GMI", st?.takeIf { ready }?.let { "%.1f%% (%d mmol/mol)".format(it.gmi, it.gmiMmol) })
    Fact(look,"HbA1c, estimated", st?.takeIf { ready }?.let { "%.1f%% (%d mmol/mol)".format(it.hba1c, it.hba1cMmol) })
    Small(
        look,
        when {
            ready -> "From 7 days, so a rough guide. GMI is meant for 14 days or more."
            days < ESTIMATE_DAYS -> "GMI and HbA1c are only worked out on the 7 days view."
            else -> "GMI and HbA1c need 7 days with most of the readings there."
        },
    )
    BarRow(look, "Variation (CV)", st?.cv, if ((st?.cv ?: 0.0) > CV_TARGET) Swatch.G_HIGH else Swatch.G_OK)
    zoneNames().forEachIndexed { i, name -> BarRow(look, name, st?.zones?.get(i), when (i) { 2 -> Swatch.G_OK; 0, 1 -> Swatch.G_HIGH; else -> Swatch.G_LOW }) }
}

@Composable
private fun BarRow(look: Look, name: String, pct: Double?, sw: Swatch) = Column(Modifier.fillMaxWidth()) {
    Fact(look,name, pct?.let { "%.1f%%".format(it) })
    Row(Modifier.fillMaxWidth().padding(top = 3.dp).height(8.dp).background(look.c(Swatch.TRACK))) {
        Spacer(Modifier.fillMaxWidth(((pct ?: 0.0) / 100).toFloat().coerceIn(0f, 1f)).fillMaxHeight().background(look.c(sw)))
    }
}

@Composable
private fun LifeBody(look: Look, life: Life, start: Long?, session: Long, now: Long) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (life.tier != Tier.OK) {
            // Drawn in the text colour: on the Light look's pale background the amber is too faint for a thin icon.
            Icon(22.dp) { drawIcon(it, size.width, false, look.color(Swatch.TEXT)) }
            Spacer(Modifier.size(8.dp))
        }
        Big(look, life.value)
    }
    if (life.used != null) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(12.dp).background(look.c(Swatch.TRACK))) {
        Spacer(Modifier.fillMaxWidth(life.used).fillMaxHeight().background(Color(look.tier(life.tier))))
    }
    val end = start?.let { it + session }
    if (end == null) Small(look, "No change found in the feed. Check what the share link shares in Nocturne.")
    else Fact(look, if (end > now) "Ends" else "Ended", dayClock(end))
}

@Composable
private fun Big(look: Look, text: String) =
    Text(text, color = look.c(Swatch.TEXT), fontFamily = look.font(true), fontSize = 26.sp, fontWeight = FontWeight.Bold)

@Composable
private fun Small(look: Look, text: String) = Text(text, color = look.c(Swatch.MUTED), fontFamily = look.font(), fontSize = 15.sp)

@Composable
private fun Fact(look: Look, name: String, value: String?) = Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), Arrangement.spacedBy(12.dp)) {
    Text(name, Modifier.weight(1f).alignByBaseline(), color = look.c(Swatch.TEXT), fontFamily = look.font(), fontSize = 17.sp)
    Figure(look,value, Modifier.alignByBaseline())
}

/** Every figure in a card: bold, and lined up on the right. */
@Composable
private fun Figure(look: Look, value: String?, modifier: Modifier, sw: Swatch = Swatch.TEXT) = Text(
    value ?: "--", modifier, color = look.c(sw), textAlign = TextAlign.End,
    style = TextStyle(fontFamily = look.font(true), fontWeight = FontWeight.Bold, fontSize = 18.sp, fontFeatureSettings = "tnum"),
)

/** One line of the time in range table, with the hours it covers under the name if they need spelling out. */
@Composable
private fun RangeRow(look: Look, name: String, st: Stats?, hours: String? = null) = Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
    Column(Modifier.weight(1.3f).alignByBaseline()) {
        Text(name, color = look.c(Swatch.TEXT), fontFamily = look.font(), fontSize = 17.sp)
        if (hours != null) Small(look, hours)
    }
    Figure(look,st?.let { "${it.inRange}%" }, Modifier.weight(1f).alignByBaseline())
    // Red when it misses the target given under the table.
    Figure(look,st?.let { "${it.hypo}%" }, Modifier.weight(1f).alignByBaseline(), if ((st?.hypo ?: 0) >= HYPO_TARGET_PCT) Swatch.G_LOW else Swatch.TEXT)
}
