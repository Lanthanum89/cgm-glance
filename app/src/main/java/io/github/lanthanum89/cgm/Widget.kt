package io.github.lanthanum89.cgm

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews

class WidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        updateWidgets(context)
        // Android calls this every 30 minutes whatever else it has stopped, so it doubles as a safety net:
        // if the fetch alarm was lost, this books it again. Through the alarm, because a widget may not start the service itself.
        if (Store.settings.value.link != null) Alarms.tick(context, System.currentTimeMillis())
    }
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = updateWidgets(context)
}

fun updateWidgets(context: Context) {
    val m = AppWidgetManager.getInstance(context)
    for (id in m.getAppWidgetIds(ComponentName(context, WidgetProvider::class.java))) {
        val o = m.getAppWidgetOptions(id)
        m.updateAppWidget(
            id,
            widget(
                context, Store.settings.value.look(System.currentTimeMillis()),
                o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 300), o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 110),
            )
        )
    }
}

fun widget(context: Context, look: Look, widthDp: Int, heightDp: Int): RemoteViews {
    val s = Store.snapshot.value
    val now = System.currentTimeMillis()
    val c = s.current(now)
    val tier = look.tier(c.tier)
    val ink = if (look.poster) inkOn(tier) else tier
    val quiet = if (look.poster) ink else look.color(Swatch.MUTED)
    val v = RemoteViews(context.packageName, R.layout.widget)

    v.setInt(android.R.id.background, "setBackgroundColor", if (look.poster) tier else look.color(Swatch.BG))
    v.setOnClickPendingIntent(android.R.id.background, Alerts.open(context))
    v.setImageViewBitmap(R.id.icon, bitmap(48, 48) { drawIcon(it, 48f, c.tier == Tier.OK, ink) })
    val face = Faces.of(look.font, true)
    fun px(size: Float, unit: Int) = TypedValue.applyDimension(unit, size, context.resources.displayMetrics)
    v.setImageViewBitmap(R.id.label, textBitmap(context, c.label, px(14f, TypedValue.COMPLEX_UNIT_SP), face, ink))
    v.setImageViewBitmap(R.id.value, textBitmap(context, c.value, px(if (heightDp < 100) 26f else 44f, TypedValue.COMPLEX_UNIT_DIP), face, ink))

    val arrow = c.trend.arrow.takeIf { !c.stale }
    v.setViewVisibility(R.id.arrow, if (arrow == null) View.GONE else View.VISIBLE)
    if (arrow != null) v.setImageViewBitmap(R.id.arrow, bitmap(78, 78) { drawArrow(it, 78f, arrow, ink) })

    // Counts up on the home screen by itself, so the reading's age is right even if this app is stopped.
    v.setTextColor(R.id.age, quiet)
    if (c.reading == null) v.setViewVisibility(R.id.age, View.GONE)
    else {
        v.setViewVisibility(R.id.age, View.VISIBLE)
        v.setChronometer(R.id.age, SystemClock.elapsedRealtime() - (now - c.reading.t), if (c.stale) "last ${mmol(c.reading.mgdl)}, %s ago" else "%s ago", true)
    }

    val wide = widthDp >= 220
    v.setViewVisibility(R.id.graph, if (wide) View.VISIBLE else View.GONE)
    if (wide) v.setImageViewBitmap(R.id.graph, bitmap(480, 240) {
        drawGraph(it, 480f, 240f, 3f, look, s.readings, s.band, now, 3, if (look.poster) ink else look.color(Swatch.TEXT))
    })
    v.setContentDescription(
        android.R.id.background,
        if (c.stale) c.label else "${c.value} mmol/L, ${c.trend.arrow?.words.orEmpty()}, ${c.label}, at ${clock(c.reading!!.t)}"
    )
    return v
}
