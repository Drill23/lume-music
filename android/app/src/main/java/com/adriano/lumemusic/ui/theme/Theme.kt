package com.adriano.lumemusic.ui.theme

import com.adriano.lumemusic.i18n.L
import android.provider.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.Font
import com.adriano.lumemusic.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

val LocalDark = staticCompositionLocalOf { false }
val LocalHaze = staticCompositionLocalOf<HazeState?> { null }
/** Vidro leve (sem degradês nem sombra): telas com dezenas de superfícies, como os Ajustes, rolam lisas. */
val LocalFlatGlass = staticCompositionLocalOf { false }

fun hex(v: Long, alpha: Float = 1f): Color = Color(
    red = ((v shr 16) and 0xFF) / 255f,
    green = ((v shr 8) and 0xFF) / 255f,
    blue = (v and 0xFF) / 255f,
    alpha = alpha,
)

/** Design system "Prisma" (espelha Theme.swift): canvas neutro + acento iridescente pêssego → rosa → lavanda → céu. */
object Theme {
    val credit: String get() = L("Desenvolvido por A.A · Demerzel Studio")

    @Composable @ReadOnlyComposable
    fun dyn(light: Long, dark: Long, la: Float = 1f, da: Float = 1f): Color =
        if (LocalDark.current) hex(dark, da) else hex(light, la)

    val canvas: Color @Composable @ReadOnlyComposable get() = dyn(0xEEF6F8, 0x060E18)
    val canvasRaised: Color @Composable @ReadOnlyComposable get() = dyn(0xFFFFFF, 0x112132)
    val text: Color @Composable @ReadOnlyComposable get() = dyn(0x0B1D2F, 0xF4FCFF)
    val secondary: Color @Composable @ReadOnlyComposable get() = dyn(0x0B1D2F, 0xF4FCFF, 0.74f, 0.82f)
    val tertiary: Color @Composable @ReadOnlyComposable get() = dyn(0x0B1D2F, 0xF4FCFF, 0.65f, 0.70f)
    val hairline: Color @Composable @ReadOnlyComposable get() = dyn(0x000000, 0xFFFFFF, 0.08f, 0.10f)
    val fill: Color @Composable @ReadOnlyComposable get() = dyn(0x000000, 0xFFFFFF, 0.05f, 0.075f)
    val fillStrong: Color @Composable @ReadOnlyComposable get() = dyn(0x000000, 0xFFFFFF, 0.09f, 0.13f)
    val shadow: Color @Composable @ReadOnlyComposable get() = dyn(0x2A2440, 0x000000, 0.16f, 0.55f)
    val accent: Color @Composable @ReadOnlyComposable get() = dyn(0x00665D, 0x77F3D9)

    val peach = hex(0xC6FFF2)
    val rose = hex(0x77F3D9)
    val lavender = hex(0x8FAAFF)
    val sky = hex(0x88E7FF)
    val mint = hex(0x4ADAC3)
    val ok = hex(0x30D158)
    val danger = hex(0xFF453A)
    val onPrism = Color(0.07f, 0.06f, 0.09f)

    val prismColors = listOf(peach, rose, lavender, sky)
    val prismHorizontal: Brush get() = Brush.horizontalGradient(prismColors)
    val prismDiagonal: Brush get() = Brush.linearGradient(prismColors)
    val prismVertical: Brush get() = Brush.verticalGradient(prismColors)
    val prismSweep: Brush get() = Brush.sweepGradient(prismColors + peach)

    val glassStrokeColors = listOf(Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.22f))

    // 8.0.1 · Lume Glass (espelha Theme.swift): aro neutro aceso no alto-esquerda, lente sem cor, play "tinted glass".
    val glassRim: Brush get() = Brush.linearGradient(0f to Color.White.copy(0.42f), 0.34f to Color.White.copy(0.10f), 0.66f to Color.White.copy(0.035f), 1f to Color.White.copy(0.14f))
    val glassLens: Color @Composable @ReadOnlyComposable get() = dyn(0x0B1D2F, 0xFFFFFF, 0.07f, 0.15f)
    val primaryFace: Color @Composable @ReadOnlyComposable get() = dyn(0x0B1D2F, 0xF7F8FA)
    val onPrimaryFace: Color @Composable @ReadOnlyComposable get() = dyn(0xFFFFFF, 0x0B0C10)

    // Static optical size 18 keeps the same metrics on older Fire OS and recent Android.
    private val interfaceFont = FontFamily(
        Font(R.font.lume_text, FontWeight.Normal),
        Font(R.font.lume_text, FontWeight.Medium),
        Font(R.font.lume_semibold, FontWeight.SemiBold),
        Font(R.font.lume_semibold, FontWeight.Bold)
    )

    fun font(size: Float, weight: FontWeight = FontWeight.Normal, color: Color = Color.Unspecified, letterSpacing: TextUnit = TextUnit.Unspecified): TextStyle =
        TextStyle(fontFamily = interfaceFont, fontSize = size.sp, fontWeight = if (weight.weight > 700) FontWeight.Bold else weight,
            color = color, letterSpacing = if (letterSpacing != TextUnit.Unspecified) letterSpacing
                else (-size * (if (size >= 24f) .026f else .009f)).sp, lineHeight = (size * 1.24f).sp)

    fun rounded(size: Float, weight: FontWeight = FontWeight.SemiBold, color: Color = Color.Unspecified): TextStyle =
        TextStyle(fontFamily = FontFamily.SansSerif, fontSize = size.sp, fontWeight = weight, color = color)

    fun formatTime(sec: Double): String {
        if (!sec.isFinite() || sec < 0) return "0:00"
        val s = sec.toInt()
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    fun shortDate(iso: String?): String {
        if (iso == null || iso.length < 10) return ""
        val f = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val d = try { f.parse(iso.take(10)) } catch (_: Exception) { null } ?: return ""
        val days = ((System.currentTimeMillis() - d.time) / 86_400_000L).toInt()
        if (days <= 0) return L("Hoje")
        if (days == 1) return L("Ontem")
        if (days < 7) return L("Há {0} dias", days)
        return SimpleDateFormat("d MMM", com.adriano.lumemusic.i18n.Lang.locale()).format(Date(d.time)).replace(".", "")
    }
}

@Composable
fun reduceMotion(): Boolean {
    val ctx = LocalContext.current
    return try {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    } catch (_: Exception) { false }
}

val LocalSolid = staticCompositionLocalOf { false }
val LocalEconomy = staticCompositionLocalOf { false }
fun opaqueGlass(context: android.content.Context): Boolean = runCatching {
    val cr = context.contentResolver
    Settings.Secure.getInt(cr, "high_text_contrast_enabled", 0) == 1 ||
        Settings.System.getInt(cr, "accessibility_reduce_transparency", 0) == 1 ||
        Settings.Global.getInt(cr, "disable_window_blurs", 0) == 1 ||
        Settings.Secure.getInt(cr, "reduce_transparency", 0) == 1
}.getOrDefault(true)

@Composable
fun LumeTheme(content: @Composable () -> Unit) {
    val dark = when (com.adriano.lumemusic.ui.AppModel.appearance) { "light" -> false; "dark" -> true; else -> isSystemInDarkTheme() }
    val scheme = if (dark) darkColorScheme(
        primary = Theme.rose, onPrimary = Theme.onPrism, background = hex(0x060E18), surface = hex(0x112132),
        onBackground = hex(0xF4FCFF), onSurface = hex(0xF4FCFF),
    ) else lightColorScheme(
        primary = hex(0x00665D), onPrimary = Color.White, background = hex(0xEEF6F8), surface = Color.White,
        onBackground = hex(0x0B1D2F), onSurface = hex(0x0B1D2F),
    )
    val context = LocalContext.current
    val solid = androidx.compose.runtime.remember(context) { androidx.compose.runtime.mutableStateOf(opaqueGlass(context)) }
    val light = androidx.compose.runtime.remember(context) {
        context.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true ||
            context.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true
    }
    androidx.compose.runtime.DisposableEffect(context) {
        val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { solid.value = opaqueGlass(context) }
        }
        val cr = context.contentResolver
        listOf(Settings.Secure.getUriFor("high_text_contrast_enabled"), Settings.System.getUriFor("accessibility_reduce_transparency"),
            Settings.Global.getUriFor("disable_window_blurs"), Settings.Secure.getUriFor("reduce_transparency")).forEach {
            runCatching { cr.registerContentObserver(it, false, observer) }
        }
        onDispose { cr.unregisterContentObserver(observer) }
    }
    CompositionLocalProvider(LocalDark provides dark, LocalSolid provides solid.value, LocalEconomy provides light) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

/** Contador de dias simples usado por telas de lançamentos. */
fun daysSince(iso: String?): Int {
    if (iso == null || iso.length < 10) return 999
    val f = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val d = try { f.parse(iso.take(10)) } catch (_: Exception) { null } ?: return 999
    val cal = Calendar.getInstance()
    return ((cal.timeInMillis - d.time) / 86_400_000L).toInt()
}
