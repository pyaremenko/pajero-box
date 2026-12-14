package com.pajero.sound.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.pajero.sound.R

/**
 * v3 tokens — Apple dark-mode system values.
 * True black canvas, elevated grey surfaces, one accent (#0A84FF, close to the Mitsubishi/MMCS blue).
 */
object Pal {
    val Black = Color(0xFF000000)     // canvas
    val Card = Color(0xFF1C1C1E)      // systemGray6 (dark) — grouped background / cards
    val Raised = Color(0xFF2C2C2E)    // systemGray5 (dark) — controls on cards, slider tracks
    val Raised2 = Color(0xFF3A3A3C)   // systemGray4 (dark) — pressed / selected neutral
    val Separator = Color(0xFF38383A) // opaque separator (dark)
    val Accent = Color(0xFF0A84FF)    // systemBlue (dark)
    val AccentDim = Color(0xFF0A84FF).copy(alpha = 0.18f)
    val Label = Color(0xFFFFFFFF)
    val Secondary = Color(0xFF8E8E93) // systemGray
    val Tertiary = Color(0xFF636366)  // systemGray2 (dark)
    val Green = Color(0xFF30D158)
    val Orange = Color(0xFFFF9F0A)

    // v2 names kept as aliases so older call-sites keep compiling
    val Night = Card
    val Deep = Raised
    val Rule = Separator
    val Signal = Accent
    val Ice = Label
    val Text = Label
    val Slate = Secondary
    val Amber = Orange
}

/** Inter (SIL OFL 1.1, bundled in res/font) — a close, licensable stand-in for SF Pro. */
val Inter = FontFamily(
    Font(R.font.inter_light, FontWeight.Light),
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

/**
 * Optional user-supplied SF Pro: if branding/fonts/SF-Pro-Text-*.otf / SF-Pro-Display-*.otf were present at build
 * time, Gradle copied them to res/font as sf_pro_text_<weight> / sf_pro_display_<weight>. We pick them up at
 * runtime; otherwise Inter. (SF Pro is licensed for Apple platforms only — we never download or bundle it.)
 */
object Fonts {
    var text: FontFamily = Inter; private set
    var display: FontFamily = Inter; private set
    var usingSf = false; private set

    fun init(ctx: android.content.Context) {
        fun family(prefix: String): FontFamily? {
            val weights = listOf("light" to FontWeight.Light, "regular" to FontWeight.Normal, "medium" to FontWeight.Medium,
                "semibold" to FontWeight.SemiBold, "bold" to FontWeight.Bold)
            val fonts = weights.mapNotNull { (n, w) ->
                val id = ctx.resources.getIdentifier("${prefix}_$n", "font", ctx.packageName)
                if (id != 0) Font(id, w) else null
            }
            return if (fonts.isEmpty()) null else FontFamily(fonts)
        }
        val t = family("sf_pro_text"); val d = family("sf_pro_display")
        text = t ?: d ?: Inter
        display = d ?: t ?: Inter
        usingSf = t != null || d != null
    }
}

private const val TNUM = "tnum"

object Type {
    val LargeTitle get() = TextStyle(fontFamily = Fonts.display, fontWeight = FontWeight.Bold, fontSize = 30.sp, letterSpacing = (-0.4).sp, color = Pal.Label)
    val Title get() = TextStyle(fontFamily = Fonts.display, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, letterSpacing = (-0.2).sp, color = Pal.Label)
    val Headline get() = TextStyle(fontFamily = Fonts.text, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = Pal.Label)
    val Body get() = TextStyle(fontFamily = Fonts.text, fontWeight = FontWeight.Normal, fontSize = 17.sp, color = Pal.Label)
    val Callout get() = TextStyle(fontFamily = Fonts.text, fontWeight = FontWeight.Normal, fontSize = 15.sp, color = Pal.Secondary)
    /** iOS grouped-list section header: small caps-like, secondary. */
    val Section get() = TextStyle(fontFamily = Fonts.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, letterSpacing = 0.6.sp, color = Pal.Secondary)
    val Label get() = TextStyle(fontFamily = Fonts.text, fontWeight = FontWeight.Medium, fontSize = 15.sp, color = Pal.Secondary)
    val Value get() = TextStyle(fontFamily = Fonts.display, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, color = Pal.Label, fontFeatureSettings = TNUM)
    val Big get() = TextStyle(fontFamily = Fonts.display, fontWeight = FontWeight.Light, fontSize = 64.sp, letterSpacing = (-1.5).sp, color = Pal.Label, fontFeatureSettings = TNUM)
    val Small get() = TextStyle(fontFamily = Fonts.text, fontWeight = FontWeight.Medium, fontSize = 12.sp, color = Pal.Secondary, fontFeatureSettings = TNUM)
    val Log get() = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Pal.Secondary)
}

@Composable
fun PajeroTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Pal.Accent, onPrimary = Pal.Label, background = Pal.Black, surface = Pal.Card,
            onSurface = Pal.Label, secondary = Pal.Accent,
        ),
        content = content,
    )
}
