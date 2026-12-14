package com.pajero.sound

import android.content.Context
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.pajero.sound.data.MsClient
import com.pajero.sound.ui.AmpScreen
import com.pajero.sound.ui.AmpStatus
import com.pajero.sound.ui.BrandLogo
import com.pajero.sound.ui.appVersion
import com.pajero.sound.ui.BrandEmblem
import com.pajero.sound.ui.SettingsScreen
import com.pajero.sound.data.HiworldClient
import com.pajero.sound.ui.DiagScreen
import com.pajero.sound.ui.DspScreen
import com.pajero.sound.ui.Fonts
import com.pajero.sound.ui.Glyph
import com.pajero.sound.ui.Haptic
import com.pajero.sound.ui.NavIcon
import com.pajero.sound.ui.Pal
import com.pajero.sound.ui.PajeroTheme
import com.pajero.sound.ui.SafeWatchdog
import com.pajero.sound.ui.TestScreen
import com.pajero.sound.ui.ToneScreen
import com.pajero.sound.ui.Type
import com.pajero.sound.ui.ampState
import com.pajero.sound.ui.card
import com.pajero.sound.ui.rememberHaptic
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashReporter.install(this)
        CrashReporter.pending(this)?.let { report ->
            // previous run crashed: show the report first; user picks normal or safe start
            setContent {
                PajeroTheme {
                    CrashScreen(report,
                        onContinue = { CrashReporter.clear(this); recreate() },
                        onSafe = { CrashReporter.clear(this); startApp(safe = true) })
                }
            }
            return
        }
        startApp(safe = false)
    }

    private var msUser = false
    private val rehide = Runnable { hideBars() }

    /** Status and navigation bars hidden; a swipe shows them for a moment (transient), then they hide again. */
    private fun hideBars() {
        @Suppress("DEPRECATION")
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onResume() {
        super.onResume()
        hideBars()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    override fun onDestroy() {
        com.pajero.sound.data.TrafficLog.note("APP", "MainActivity onDestroy (finishing=$isFinishing)")
        if (msUser) { msUser = false; MsClient.release("MainActivity") }
        super.onDestroy()
    }

    private fun startApp(safe: Boolean) {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // full-screen like a native head-unit app; bars come back with a swipe
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideBars()
        // FYT/Teyes SystemUI brings the bars back (volume overlay, notifications, returning from another app) and
        // they then stay over the app: hide them again shortly after they appear
        @Suppress("DEPRECATION")
        window.decorView.setOnSystemUiVisibilityChangeListener { vis ->
            if (vis and android.view.View.SYSTEM_UI_FLAG_FULLSCREEN == 0) {
                window.decorView.removeCallbacks(rehide)
                window.decorView.postDelayed(rehide, 2000)
            }
        }
        Fonts.init(this)
        com.pajero.sound.data.TrafficLog.note("APP", "MainActivity start${if (safe) " (safe mode)" else ""}")
        if (safe) MsClient.log("SAFE MODE: com.syu.ms connection skipped") else {
            MsClient.start(this)
            msUser = true
            HiworldClient.init(this)   // starts AmpService when the Hiworld box is selected
        }
        // allow `adb shell am start -n com.pajero.sound/.MainActivity --ei tab N [--ei nav 0|1|2]` (UI automation)
        val startTab = intent.getIntExtra("tab", 0)
        val nav = intent.getIntExtra("nav", -1)
        if (nav in 0..2) NavPrefs.set(this, nav)
        setContent { PajeroTheme { App(startTab) } }
    }
}

private val TABS = listOf(
    R.string.tab_amp to Glyph.Amp, R.string.tab_tone to Glyph.Tone,
    R.string.tab_test to Glyph.Test, R.string.tab_dsp to Glyph.Dsp, R.string.tab_diag to Glyph.Diag,
    R.string.tab_settings to Glyph.Settings,
)

/** Sidebar: 0 = expanded (icons + labels), 1 = collapsed (icons), 2 = hidden. Remembered across launches. */
object NavPrefs {
    fun get(ctx: Context) = ctx.getSharedPreferences("ui", 0).getInt("nav", 0)
    fun set(ctx: Context, v: Int) = ctx.getSharedPreferences("ui", 0).edit().putInt("nav", v).apply()
}

private fun navWidth(state: Int): Dp = when (state) { 0 -> 236.dp; 1 -> 96.dp; else -> 0.dp }

@Composable
private fun App(startTab: Int) {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(startTab.coerceIn(0, TABS.size - 1)) }
    var nav by remember { mutableIntStateOf(NavPrefs.get(ctx)) }
    fun setNav(v: Int) { nav = v.coerceIn(0, 2); NavPrefs.set(ctx, nav) }
    var splash by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { delay(1600); splash = false }
    val hap = rememberHaptic()
    SafeWatchdog()
    val w by animateDpAsState(navWidth(nav), spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow), label = "nav")

    run {
        Box(Modifier.fillMaxSize().background(Pal.Black)) {
            Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
                Box(Modifier.width(w).fillMaxHeight()) {
                    if (w > 8.dp) Sidebar(tab, compact = nav == 1 || w < 180.dp, onTab = { tab = it }, onSwipe = { dir -> setNav(nav + dir) })
                }
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth().height(84.dp).padding(start = 16.dp, end = 28.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SidebarToggle(nav) { hap(Haptic.KEY); setNav((nav + 1) % 3) }
                        Spacer(Modifier.width(14.dp))
                        Text(stringResource(TABS[tab].first), style = Type.LargeTitle, modifier = Modifier.weight(1f))
                        AmpStatus(ampState())
                        Spacer(Modifier.width(20.dp))
                        Text("v" + appVersion(), style = Type.Callout)
                    }
                    Crossfade(tab, label = "tab", modifier = Modifier.fillMaxSize()) { t ->
                        when (t) {
                            0 -> AmpScreen()
                            1 -> ToneScreen()
                            2 -> if (com.pajero.sound.data.Amp.hiworld) com.pajero.sound.ui.ChannelScreen() else TestScreen()
                            3 -> DspScreen()
                            4 -> DiagScreen()
                            else -> SettingsScreen()
                        }
                    }
                }
            }
            // left-edge swipe strip to bring the sidebar back when it is collapsed or hidden
            if (nav != 0) {
                Box(
                    Modifier.width(20.dp).fillMaxHeight().pointerInput(nav) {
                        var acc = 0f
                        detectHorizontalDragGestures(onDragStart = { acc = 0f }, onDragEnd = { if (acc > 60f) setNav(nav - 1) }) { _, dx -> acc += dx }
                    },
                )
            }
            AnimatedVisibility(splash, enter = fadeIn(), exit = fadeOut()) { Splash() }
        }
    }
}

@Composable
private fun Splash() {
    Box(Modifier.fillMaxSize().background(Pal.Black), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp)) {
            BrandLogo(60.dp)
            Text(stringResource(R.string.app_name), style = Type.Headline.copy(color = Pal.Secondary))
        }
    }
}

/** Top-bar button: shows the sidebar state, tap cycles expanded → collapsed → hidden. */
@Composable
private fun SidebarToggle(nav: Int, onClick: () -> Unit) {
    Box(
        Modifier.size(56.dp).card(RoundedCornerShape(18.dp)).clickable(remember { MutableInteractionSource() }, null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(26.dp)) {
            val s = Stroke(2.2.dp.toPx())
            drawRoundRect(Pal.Label, Offset(1f, 3f), Size(size.width - 2f, size.height - 6f), CornerRadius(5.dp.toPx()), style = s)
            val colW = when (nav) { 0 -> size.width * 0.42f; 1 -> size.width * 0.24f; else -> 0f }
            if (colW > 0f) drawRoundRect(Pal.Accent, Offset(4f, 6f), Size(colW, size.height - 12f), CornerRadius(3.dp.toPx()))
        }
    }
}

/** Sidebar: logo + icon/label rows; compact = icons only. Swipe left to collapse/hide. */
@Composable
private fun Sidebar(tab: Int, compact: Boolean, onTab: (Int) -> Unit, onSwipe: (Int) -> Unit) {
    val hap = rememberHaptic()
    Column(
        Modifier.fillMaxSize().padding(start = 12.dp, top = 12.dp, bottom = 12.dp)
            .card(RoundedCornerShape(28.dp))
            .pointerInput(Unit) {
                var acc = 0f
                detectHorizontalDragGestures(onDragStart = { acc = 0f }, onDragEnd = { if (acc < -60f) onSwipe(1) else if (acc > 60f) onSwipe(-1) }) { _, dx -> acc += dx }
            }
            .padding(horizontal = 10.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(72.dp), contentAlignment = if (compact) Alignment.Center else Alignment.CenterStart) {
            if (compact) BrandEmblem(44.dp)
            else Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                BrandEmblem(40.dp)
                Spacer(Modifier.width(10.dp))
                BrandLogo(18.dp)
            }
        }
        TABS.forEachIndexed { i, (label, glyph) ->
            val on = tab == i
            val bg by animateColorAsState(if (on) Pal.Raised else Color.Transparent, label = "nav")
            Row(
                Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(18.dp)).background(bg)
                    .clickable(remember { MutableInteractionSource() }, null) { if (!on) { hap(Haptic.KEY); onTab(i) } }
                    .padding(horizontal = if (compact) 0.dp else 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (compact) Arrangement.Center else Arrangement.Start,
            ) {
                NavIcon(glyph, if (on) Pal.Accent else Pal.Label.copy(alpha = 0.7f), 26.dp)
                if (!compact) {
                    Spacer(Modifier.width(16.dp))
                    Text(stringResource(label), style = Type.Headline.copy(color = if (on) Pal.Label else Pal.Label.copy(alpha = 0.7f)), maxLines = 1)
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun CrashScreen(report: String, onContinue: () -> Unit, onSafe: () -> Unit) {
    androidx.compose.foundation.layout.Column(
        Modifier.fillMaxSize().background(Color.Black).padding(24.dp)
    ) {
        Text("Pajero Sound crashed last time", color = Color.White, style = androidx.compose.material3.MaterialTheme.typography.headlineSmall)
        Text("A copy was saved to Download/PajeroSound-crash-*.txt — send it to the developer.",
            color = Color(0xFF8E8E93), modifier = Modifier.padding(vertical = 8.dp))
        androidx.compose.foundation.layout.Row(Modifier.padding(bottom = 12.dp)) {
            androidx.compose.material3.Button(onClick = onContinue, modifier = Modifier.padding(end = 12.dp)) { Text("Start normally") }
            androidx.compose.material3.Button(onClick = onSafe) { Text("Safe mode (no Teyes connection)") }
        }
        Text(report, color = Color(0xFFE5E5EA), fontSize = androidx.compose.ui.unit.TextUnit(12f, androidx.compose.ui.unit.TextUnitType.Sp),
            modifier = Modifier.weight(1f).verticalScroll(androidx.compose.foundation.rememberScrollState()))
    }
}
