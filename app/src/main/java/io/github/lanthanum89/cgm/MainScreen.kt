package io.github.lanthanum89.cgm

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val PosterFont = FontFamily(CONDENSED)

fun Look.font() = if (poster) PosterFont else FontFamily.Monospace
fun Look.c(s: Swatch) = Color(color(s))

@Composable
fun MainScreen(
    look: Look, s: Snapshot, now: Long, recheckAt: Long?, batteryOk: Boolean, notifyOk: Boolean,
    onBattery: () -> Unit, onNotify: () -> Unit, onRefresh: () -> Unit, onSettings: () -> Unit, onRecheck: (Boolean) -> Unit,
) {
    val c = s.current(now)
    Column(Modifier.fillMaxSize().background(look.c(Swatch.BG)).verticalScroll(rememberScrollState())) {
        Hero(look, c, now, onSettings)
        Column(Modifier.padding(horizontal = 20.dp).windowInsetsPadding(WindowInsets.navigationBars)) {
            s.error?.let { Notice(look, it, "Try again", onRefresh) }
            s.detailsError?.let { Notice(look, it, null) {} }
            if (!batteryOk) Notice(look, "Readings may stop updating while the phone sleeps.", "Allow updates", onBattery)
            if (!notifyOk) Notice(look, "Notifications are off, so the reading won't show there.", "Turn on", onNotify)
            Recheck(look, recheckLeft(recheckAt, now), onRecheck)
            look.cards.filter { it.on }.forEach { Card(look, it.id, s, c, now) }
            Spacer(Modifier.height(24.dp))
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
            .windowInsetsPadding(WindowInsets.statusBars).padding(start = 20.dp, end = 20.dp, bottom = 18.dp)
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
                Text(c.label, color = ink, fontFamily = look.font(), fontWeight = FontWeight.Bold, fontSize = labelSize.sp, lineHeight = (labelSize + 4).sp)
            }
            Row(Modifier.fillMaxWidth().height((look.size * 1.12f).dp), if (look.poster) Arrangement.spacedBy(14.dp) else Arrangement.SpaceBetween, Alignment.CenterVertically) {
                val max = with(LocalDensity.current) { look.size.dp.toSp() }
                BasicText(
                    c.value, Modifier.weight(1f, fill = false),
                    style = TextStyle(color = if (look.poster || c.tier != Tier.OK) ink else look.c(Swatch.TEXT), fontFamily = look.font(), fontWeight = if (look.poster) FontWeight.Bold else FontWeight.Normal),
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
                    color = look.c(Swatch.TEXT), fontFamily = look.font(), fontWeight = FontWeight.Bold, fontSize = 20.sp,
                )
                OutlinedButton({ onRecheck(false) }) { Text(if (left == 0) "Done" else "Cancel", fontFamily = look.font()) }
            }
        }
    }
}

@Composable
private fun Card(look: Look, id: CardId, s: Snapshot, c: Current, now: Long) {
    Column(Modifier.fillMaxWidth()) {
        Spacer(Modifier.fillMaxWidth().height(if (look.poster) 3.dp else 1.dp).background(look.c(if (look.poster) Swatch.TEXT else Swatch.TRACK)))
        Column(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
            when (id) {
                CardId.GRAPH -> {
                    val words = "Graph of the last ${look.hours} hours"
                    Canvas(Modifier.fillMaxWidth().height(190.dp).semantics { contentDescription = words }) {
                        drawIntoCanvas { drawGraph(it.nativeCanvas, size.width, size.height, density, look, s.readings, s.band, now, look.hours) }
                    }
                }
                CardId.RANGE -> {
                    Title(look, "In range, last 24 hours")
                    val st = stats(s.readings, s.band, now - DAY)
                    Big(look, st?.let { "${it.inRange}%" } ?: "--")
                    if (st != null) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(12.dp).background(look.c(Swatch.TRACK))) {
                            listOf(st.below to Swatch.LOW, st.inRange to Swatch.OK, st.above to Swatch.WARN).forEach { (pct, sw) ->
                                if (pct > 0) Spacer(Modifier.weight(pct.toFloat()).fillMaxHeight().background(look.c(sw)))
                            }
                        }
                        Small(look, "${st.below}% below ${mmol(s.band.low)}, ${st.above}% above ${mmol(s.band.high)}")
                        val coverage = (st.count * 100 / 288).coerceAtMost(100)
                        if (coverage < 80) Small(look, "Only $coverage% of the day has readings")
                    }
                }
                CardId.SENSOR -> LifeCard(look, sensorLife(s.sensorStart, now), s.sensorStart?.let { it + SENSOR_MS }, now)
                CardId.POD -> LifeCard(look, podLife(s.podStart, now), s.podStart?.let { it + POD_MS }, now)
                CardId.CHANGE -> {
                    Title(look, "Change")
                    Pair(look, "5 min", c.trend.delta?.takeIf { !c.stale }?.let(::signedMmol))
                    Pair(look, "15 min", c.trend.delta15?.takeIf { !c.stale }?.let(::signedMmol))
                }
                CardId.STATS -> {
                    Title(look, "Last 24 hours")
                    val st = stats(s.readings, s.band, now - DAY)
                    Pair(look, "Average", st?.let { mmol(it.meanMgdl) })
                    Pair(look, "GMI", st?.let { "%.1f%%".format(it.gmi) })
                }
            }
        }
    }
}

@Composable
private fun LifeCard(look: Look, life: Life, end: Long?, now: Long) {
    Title(look, life.title)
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
    Small(look, if (end == null) "No change found in the feed" else (if (end > now) "ends " else "ended ") + dayClock(end))
}

@Composable
private fun Title(look: Look, text: String) = Text(
    text, Modifier.semantics { heading() }, color = look.c(if (look.poster) Swatch.TEXT else Swatch.MUTED), fontFamily = look.font(),
    fontWeight = if (look.poster) FontWeight.Bold else FontWeight.Normal, fontSize = if (look.poster) 19.sp else 15.sp,
)

@Composable
private fun Big(look: Look, text: String) =
    Text(text, color = look.c(Swatch.TEXT), fontFamily = look.font(), fontSize = 26.sp, fontWeight = FontWeight.Bold)

@Composable
private fun Small(look: Look, text: String) = Text(text, color = look.c(Swatch.MUTED), fontFamily = look.font(), fontSize = 15.sp)

@Composable
private fun Pair(look: Look, name: String, value: String?) = Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) {
    Text(name, color = look.c(Swatch.MUTED), fontFamily = look.font(), fontSize = 17.sp)
    Text(value ?: "--", color = look.c(Swatch.TEXT), fontFamily = look.font(), fontSize = 17.sp, textAlign = TextAlign.End)
}
