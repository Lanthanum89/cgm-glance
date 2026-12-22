package io.github.lanthanum89.cgm

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.core.app.NotificationManagerCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private val resumes = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { Root(resumes.intValue) }
    }

    override fun onResume() {
        super.onResume()
        resumes.intValue++
        GlucoseService.start(this) // refetch whenever the app is opened
    }

    @SuppressLint("BatteryLife") // sideloaded, and it only works if the phone lets it wake
    fun askForBattery() =
        startActivity(Intent(ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))

    @Composable
    private fun Root(resumed: Int) {
        val settings by Store.settings.collectAsState()
        val snapshot by Store.snapshot.collectAsState()
        var inSettings by rememberSaveable { mutableStateOf(false) }
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        val look = settings.look(now)
        // Only while the screen is showing. The service keeps the app alive for good, so a plain loop would tick all day unseen.
        LaunchedEffect(Unit) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    now = System.currentTimeMillis()
                    delay(5_000)
                }
            }
        }
        val batteryOk = remember(resumed) { getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName) }
        var notifyOk by remember(resumed) { mutableStateOf(NotificationManagerCompat.from(this).areNotificationsEnabled()) }
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            notifyOk = ok
            GlucoseService.start(this)
        }

        val onMain = settings.link != null && !inSettings
        val top = if (onMain && look.poster) look.tier(snapshot.current(now).tier) else look.color(Swatch.BG)
        LaunchedEffect(top) {
            WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = inkOn(top) != -1
        }

        val text = Color(look.color(Swatch.TEXT))
        val bg = Color(look.color(Swatch.BG))
        val base = if (look.poster) lightColorScheme() else darkColorScheme()
        MaterialTheme(
            base.copy(
                primary = text, onPrimary = bg, background = bg, onBackground = text, surface = bg, onSurface = text,
                onSurfaceVariant = Color(look.color(Swatch.MUTED)), outline = Color(look.color(Swatch.MUTED)),
                surfaceContainerHigh = bg, secondaryContainer = Color(look.color(Swatch.TRACK)),
            )
        ) {
            when {
                settings.link == null -> LinkScreen(look, null) { link ->
                    Store.change { it.copy(link = link) }
                    if (Build.VERSION.SDK_INT >= 33 && !notifyOk) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else GlucoseService.start(this)
                }
                inSettings -> {
                    BackHandler { inSettings = false }
                    SettingsScreen(settings, onBack = { inSettings = false }, onLink = {
                        Store.change { s -> s.copy(link = it) }
                        GlucoseService.start(this)
                    })
                }
                else -> MainScreen(
                    look, snapshot, settings, now,
                    batteryOk = batteryOk, notifyOk = notifyOk,
                    onBattery = ::askForBattery,
                    onNotify = {
                        startActivity(
                            Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
                        )
                    },
                    onRefresh = { GlucoseService.start(this) },
                    onSettings = { inSettings = true },
                    onRecheck = { on ->
                        Store.change { it.copy(recheckAt = if (on) System.currentTimeMillis() else null) }
                        now = System.currentTimeMillis()
                        Alarms.recheck(this)
                    },
                    onFold = { id, open ->
                        fun Look.fold() = copy(cards = cards.map { if (id == null || it.id == id) it.copy(open = open) else it })
                        Store.change { if (look.poster) it.copy(poster = it.poster.fold()) else it.copy(night = it.night.fold()) }
                    },
                    onChange = Store::change,
                )
            }
        }
    }
}
