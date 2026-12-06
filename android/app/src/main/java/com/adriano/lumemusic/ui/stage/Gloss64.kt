package com.adriano.lumemusic.ui.stage

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.adriano.lumemusic.data.CassetteStyle
import com.adriano.lumemusic.data.TurntableFinish
import com.adriano.lumemusic.data.VinylEdition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// =============================================================================================
// Gloss64 — reflexos do vinil e do K7 pela inclinação (TurntableGloss.swift / CassetteGloss.swift, 6.4).
//
// Tudo é barato: faixas de brilho em degradê + imagens pré-desenhadas que só giram. A inclinação (DeviceTilt.tilt) é lida
// SEMPRE dentro do bloco de desenho, então com o celular parado (ou na TV, sem sensor) nada é redesenhado.
// =============================================================================================

private fun white(a: Float) = Color.White.copy(alpha = a.coerceIn(0f, 1f))

/** Faixa de brilho em diagonal que corre com a inclinação (TiltSheen.draw). Chame dentro de um clip da forma desejada. */
internal fun DrawScope.tiltSheen(rect: Rect, tilt: Tilt, intensity: Float, width: Float, angleDeg: Float) {
    val w = rect.width; val h = rect.height
    if (w <= 1f || h <= 1f || intensity <= 0.005f) return
    val rad = angleDeg * PI.toFloat() / 180f
    val dirX = cos(rad); val dirY = sin(rad)
    val span = hypot(w, h) * 0.85f
    val center = (0.5f + tilt.x * 0.42f - tilt.y * 0.18f).coerceIn(0.06f, 0.94f)
    val a = (intensity * (0.75f + 0.35f * tilt.magnitude)).coerceIn(0f, 1f)
    val half = width / 2f
    val cx = rect.center.x; val cy = rect.center.y
    val brush = Brush.linearGradient(
        colorStops = arrayOf(
            max(0f, center - half) to white(0f),
            max(0f, center - half * 0.35f) to white(a * 0.55f),
            center to white(a),
            min(1f, center + half * 0.35f) to white(a * 0.55f),
            min(1f, center + half) to white(0f),
        ),
        start = Offset(cx - dirX * span, cy - dirY * span),
        end = Offset(cx + dirX * span, cy + dirY * span),
    )
    drawRect(brush, rect.topLeft, rect.size)
}

// ---------------------------------------------------------------- texturas do vinil (uma vez só)

class GrooveGlossSet(val white: ImageBitmap, val rainbow: ImageBitmap)

object Gloss64 {
    @Volatile private var groove: GrooveGlossSet? = null

    fun cachedGroove(): GrooveGlossSet? = groove

    suspend fun grooveSet(): GrooveGlossSet {
        groove?.let { return it }
        val set = withContext(Dispatchers.Default) { renderGroove(256) }
        groove = set
        return set
    }

    private fun adiff(a: Double, b: Double): Double {
        var d = a - b
        while (d > PI) d -= 2 * PI
        while (d < -PI) d += 2 * PI
        return d
    }

    private fun hueRgb(h: Double): Triple<Double, Double, Double> {
        val k = h * 6
        val f = k - kotlin.math.floor(k)
        val q = 1 - f
        return when (kotlin.math.floor(k).toInt() % 6) {
            0 -> Triple(1.0, f, 0.0)
            1 -> Triple(q, 1.0, 0.0)
            2 -> Triple(0.0, 1.0, f)
            3 -> Triple(0.0, q, 1.0)
            4 -> Triple(f, 0.0, 1.0)
            else -> Triple(1.0, 0.0, q)
        }
    }

    /** Duas cunhas opostas de luz nos sulcos + franja de arco-íris (difração). Eixo no ângulo 0; o desenho só gira. */
    private fun renderGroove(n: Int): GrooveGlossSet {
        val white = IntArray(n * n)
        val bow = IntArray(n * n)
        val half = n / 2.0
        for (y in 0 until n) for (x in 0 until n) {
            val dx = x + 0.5 - half; val dy = y + 0.5 - half
            val r = sqrt(dx * dx + dy * dy) / half
            if (r <= 0.34 || r >= 1.0) continue
            val th = atan2(dy, dx)
            val sigma = 0.15 + 0.24 * r
            val d1 = adiff(th, 0.0) / sigma
            val d2 = adiff(th, PI) / (sigma * 1.12)
            val l1 = exp(-d1 * d1); val l2 = 0.82 * exp(-d2 * d2)
            val q1 = adiff(th, PI / 2) / 0.30; val q2 = adiff(th, -PI / 2) / 0.30
            val minor = 0.10 * (exp(-q1 * q1) + exp(-q2 * q2))
            val s = min(1.0, (r - 0.34) / 0.16)
            val fadeIn = s * s * (3 - 2 * s)
            val fadeOut = min(1.0, (1.0 - r) / 0.035)
            val radial = fadeIn * fadeOut * (0.50 + 0.50 * r)
            val i = y * n + x

            val iw = min(1.0, (l1 + l2 + minor) * radial)
            if (iw > 0.002) {
                val a = (min(1.0, iw * 0.55) * 255).roundToInt()
                white[i] = (a shl 24) or 0x00FFFFFF
            }
            val useFirst = abs(d1) < abs(d2)
            val ad = if (useFirst) abs(d1) else abs(d2)
            val amp = if (useFirst) 1.0 else 0.82
            val bt = (ad - 1.55) / 0.55
            val band = exp(-bt * bt)
            if (band > 0.01) {
                val a = band * amp * radial * 0.45
                val t = max(0.0, min(1.0, (ad - 0.9) / 1.8)) * 0.78
                val (rr, gg, bb) = hueRgb(t)
                val ia = (min(1.0, a) * 255).roundToInt()
                val cr = (min(1.0, 0.35 + 0.65 * rr) * 255).roundToInt()
                val cg = (min(1.0, 0.35 + 0.65 * gg) * 255).roundToInt()
                val cb = (min(1.0, 0.35 + 0.65 * bb) * 255).roundToInt()
                bow[i] = (ia shl 24) or (cr shl 16) or (cg shl 8) or cb
            }
        }
        fun bmp(px: IntArray): ImageBitmap {
            val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
            b.setPixels(px, 0, n, 0, 0, n, n)
            return b.asImageBitmap()
        }
        return GrooveGlossSet(bmp(white), bmp(bow))
    }
}

private class VinylGlossProfile(val wedge: Float, val rainbow: Float, val tint: Color, val paper: Float)

private fun profileOf(e: VinylEdition) = when (e) {
    VinylEdition.CLASSIC_BLACK -> VinylGlossProfile(1.0f, 0.45f, Color.White, 1.0f)
    VinylEdition.PRISM_CRYSTAL -> VinylGlossProfile(0.62f, 1.0f, Color.White, 0.8f)
    VinylEdition.LIMITED_GOLD -> VinylGlossProfile(0.9f, 0.30f, Color(1f, 0.88f, 0.62f), 0.9f)
    VinylEdition.WHITE_MARBLE -> VinylGlossProfile(0.55f, 0.22f, Color.White, 0.7f)
}

private fun glossStrength(f: TurntableFinish) = when (f) {
    TurntableFinish.OBSIDIAN -> 0.32f
    TurntableFinish.GOLD -> 0.24f
    TurntableFinish.SILVER -> 0.17f
    TurntableFinish.WALNUT -> 0.09f
}

private fun bezelStrength(f: TurntableFinish) = when (f) {
    TurntableFinish.OBSIDIAN -> 0.55f
    TurntableFinish.GOLD -> 0.46f
    TurntableFinish.SILVER -> 0.40f
    TurntableFinish.WALNUT -> 0.26f
}

// ---------------------------------------------------------------- reflexos do disco

/**
 * "X de luz" dos sulcos (parado, preso à luz), sombra do disco no prato e brilho de papel no selo.
 * [h] = altura do deck em dp; o Canvas cobre o prato e fica centrado nele (o chamador posiciona).
 */
@Composable
fun VinylGlossLayer(h: Float, edition: VinylEdition, modifier: Modifier = Modifier) {
    val set by produceState<GrooveGlossSet?>(Gloss64.cachedGroove()) { if (value == null) value = Gloss64.grooveSet() }
    val prof = remember(edition) { profileOf(edition) }
    val ring = remember { Path() }
    Canvas(modifier) {
        if (size.width <= 1f || size.height <= 1f) return@Canvas
        val tilt = DeviceTilt.tilt
        val c = center
        val S = size.minDimension
        val R = DeckGeo.recordD * h * density
        val labelD = DeckGeo.labelD * h * density
        val strength = min(1f, 0.50f + 0.9f * tilt.magnitude)

        // sombra macia do disco no prato (só o crescente que aparece fora da borda do disco — Path reutilizado sem alocação por quadro)
        run {
            val rR = R / 2f
            ring.reset()
            ring.fillType = PathFillType.EvenOdd
            ring.addOval(Rect(c.x - S / 2, c.y - S / 2, c.x + S / 2, c.y + S / 2))
            ring.addOval(Rect(c.x - rR, c.y - rR, c.x + rR, c.y + rR))
            clipPath(ring) {
                val k = h * 0.022f * density
                val o = Offset(c.x - tilt.x * k, c.y - tilt.y * k + h * 0.004f * density)
                val reach = rR + h * 0.062f * density
                val core = (rR + h * 0.004f * density) / reach
                drawCircle(
                    Brush.radialGradient(
                        colorStops = arrayOf(0f to Color.Transparent, core to Color.Black.copy(0.52f), core + (1 - core) * 0.4f to Color.Black.copy(0.20f), 1f to Color.Transparent),
                        center = o, radius = reach,
                    ),
                    reach, o,
                )
                val contact = rR + h * 0.012f * density
                drawCircle(
                    Brush.radialGradient(
                        colorStops = arrayOf(0f to Color.Transparent, (rR / contact) to Color.Black.copy(0.34f), 1f to Color.Transparent),
                        center = c, radius = contact,
                    ),
                    contact, c,
                )
            }
        }

        // cunhas de luz nos sulcos (giram só com a luz, não com o disco)
        set?.let { g ->
            val deg = (tilt.angle + PI.toFloat() / 2f) * 180f / PI.toFloat()
            val dst = IntSize(R.roundToInt().coerceAtLeast(2), R.roundToInt().coerceAtLeast(2))
            val off = IntOffset((c.x - dst.width / 2f).roundToInt(), (c.y - dst.height / 2f).roundToInt())
            rotate(deg, c) {
                drawImage(g.white, dstOffset = off, dstSize = dst, alpha = (prof.wedge * strength).coerceIn(0f, 1f),
                    colorFilter = if (prof.tint == Color.White) null else ColorFilter.tint(prof.tint, BlendMode.Modulate), filterQuality = FilterQuality.Medium)
                drawImage(g.rainbow, dstOffset = off, dstSize = dst, alpha = (prof.rainbow * (0.45f + 0.55f * strength)).coerceIn(0f, 1f), filterQuality = FilterQuality.Medium)
            }
        }

        // brilho suave de papel no selo
        run {
            val dirX = cos(tilt.angle); val dirY = sin(tilt.angle)
            val cx = 0.5f + 0.26f * tilt.x; val cy = 0.5f + 0.26f * tilt.y
            val a = (0.13f + 0.12f * tilt.magnitude) * prof.paper
            val r = labelD / 2f
            val tl = Offset(c.x - r, c.y - r)
            drawCircle(
                Brush.linearGradient(
                    colorStops = arrayOf(0f to white(0f), 0.5f to white(a), 1f to white(0f)),
                    start = Offset(tl.x + (cx - dirX * 0.36f) * labelD, tl.y + (cy - dirY * 0.36f) * labelD),
                    end = Offset(tl.x + (cx + dirX * 0.36f) * labelD, tl.y + (cy + dirY * 0.36f) * labelD),
                ),
                r, c,
            )
        }
    }
}

/** Reflexo no tampo do toca-discos (intensidade pelo acabamento) + luz de borda no lado que inclina para a luz. */
@Composable
fun DeckTopSheen(w: Float, h: Float, finish: TurntableFinish, modifier: Modifier = Modifier) {
    val rr = remember { Path() }
    Canvas(modifier) {
        if (size.width <= 1f || size.height <= 1f) return@Canvas
        val tilt = DeviceTilt.tilt
        val corner = h * 0.06f * density
        rr.reset()
        rr.addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, size.height, CornerRadius(corner)))
        clipPath(rr) {
            tiltSheen(Rect(Offset.Zero, size), tilt, glossStrength(finish), 0.22f, -28f)
            val m = tilt.magnitude
            val ux = if (m > 0.001f) tilt.x / m else 0.7f
            val uy = if (m > 0.001f) tilt.y / m else -0.7f
            val a = min(0.9f, bezelStrength(finish) * (0.45f + 0.9f * m))
            val lw = max(1f, h * 0.010f) * density
            drawRoundRect(
                Brush.linearGradient(
                    colorStops = arrayOf(0f to white(a), 0.28f to white(a * 0.85f), 0.55f to white(a * 0.08f), 1f to white(0f)),
                    start = Offset(size.width * (0.5f + 0.6f * ux), size.height * (0.5f + 0.6f * uy)),
                    end = Offset(size.width * (0.5f - 0.6f * ux), size.height * (0.5f - 0.6f * uy)),
                ),
                topLeft = Offset(lw / 2, lw / 2), size = Size(size.width - lw, size.height - lw), cornerRadius = CornerRadius(max(0f, corner - lw / 2)), style = Stroke(lw),
            )
        }
    }
}

// ---------------------------------------------------------------- K7

private class CassetteLook(val plastic: Float, val narrow: Float, val window: Float, val shadeLit: Float, val shadeDark: Float, val rimLit: Float, val rimDark: Float)

private fun lookOf(s: CassetteStyle) = when (s) {
    CassetteStyle.SMOKED_STUDIO -> CassetteLook(0.16f, 0.30f, 0.52f, 0.07f, 0.20f, 0.55f, 0.50f)
    CassetteStyle.CRYSTAL_CLEAR -> CassetteLook(0.30f, 0.38f, 0.46f, 0.10f, 0.12f, 0.80f, 0.30f)
    CassetteStyle.METALLIC_CHROME -> CassetteLook(0.40f, 0.52f, 0.50f, 0.14f, 0.22f, 0.90f, 0.40f)
    CassetteStyle.VINTAGE_CREAM -> CassetteLook(0.22f, 0.30f, 0.48f, 0.10f, 0.12f, 0.80f, 0.28f)
}

/** Direção (unitária) de onde vem a luz: parte de cima à esquerda e se desloca com a inclinação. */
internal fun lightDir(t: Tilt): Offset {
    val lx = (-0.55f + t.x * 1.15f).coerceIn(-1f, 1f)
    val ly = (-0.62f - t.y * 0.85f).coerceIn(-1f, 1f)
    val n = max(0.001f, sqrt(lx * lx + ly * ly))
    return Offset(lx / n, ly / n)
}

private fun rectOf(r: FloatArray, w: Float) = Rect(r[0] * w, r[1] * w, (r[0] + r[2]) * w, (r[1] + r[3]) * w)

/** Janelinha "vista por dentro": escurece o que está atrás do plástico e projeta a sombra do lábio de cima (estática). */
@Composable
fun CassetteWindowDepth(w: Float, style: CassetteStyle, modifier: Modifier = Modifier) {
    val tint = when (style) {
        CassetteStyle.SMOKED_STUDIO -> 0.22f; CassetteStyle.CRYSTAL_CLEAR -> 0.09f
        CassetteStyle.METALLIC_CHROME -> 0.18f; CassetteStyle.VINTAGE_CREAM -> 0.15f
    }
    val path = remember { Path() }
    Canvas(modifier) {
        if (size.width <= 1f || size.height <= 1f) return@Canvas
        val W = w * density
        val win = rectOf(TapeGeo.windowRect, W)
        path.reset()
        path.addRoundRect(androidx.compose.ui.geometry.RoundRect(win, CornerRadius(0.06f * W)))
        clipPath(path) {
            drawRect(
                Brush.verticalGradient(colorStops = arrayOf(0f to Color.Black.copy(tint * 1.5f), 0.5f to Color.Black.copy(tint * 0.55f), 1f to Color.Black.copy(tint * 0.9f)), startY = win.top, endY = win.bottom),
                win.topLeft, win.size,
            )
            drawRect(
                Brush.horizontalGradient(colorStops = arrayOf(0f to Color.Black.copy(0.30f), 0.13f to Color.Transparent, 0.87f to Color.Transparent, 1f to Color.Black.copy(0.30f)), startX = win.left, endX = win.right),
                win.topLeft, win.size,
            )
            // sombra do lábio de cima, para dentro da janela
            drawRect(
                Brush.verticalGradient(colorStops = arrayOf(0f to Color.Black.copy(0.62f), 1f to Color.Transparent), startY = win.top, endY = win.top + win.height * 0.34f),
                win.topLeft, win.size,
            )
            // luz que volta do lábio de baixo
            drawRect(
                Brush.verticalGradient(colorStops = arrayOf(0f to Color.Transparent, 1f to Color.White.copy(if (style == CassetteStyle.SMOKED_STUDIO) 0.10f else 0.16f)), startY = win.top + win.height * 0.84f, endY = win.bottom),
                win.topLeft, win.size,
            )
        }
    }
}

/** Camada de reflexos e relevo por cima da fita pronta (CassetteGloss.swift). */
@Composable
fun CassetteGlossLayer(w: Float, style: CassetteStyle, modifier: Modifier = Modifier) {
    val k = remember(style) { lookOf(style) }
    Canvas(modifier) {
        if (size.width <= 1f || size.height <= 1f) return@Canvas
        val tilt = DeviceTilt.tilt
        val W = size.width
        val d = lightDir(tilt)
        val full = Rect(Offset.Zero, size)
        val mag = tilt.magnitude
        val pStart = Offset(size.width * (0.5f + d.x * 0.5f), size.height * (0.5f + d.y * 0.5f))
        val pEnd = Offset(size.width * (0.5f - d.x * 0.5f), size.height * (0.5f - d.y * 0.5f))
        val narrowTilt = Tilt(tilt.x + 0.55f, tilt.y)
        val winNarrowTilt = Tilt(tilt.x - 0.50f, tilt.y)

        // 1) plástico (corpo sem o recorte da etiqueta)
        val label = rectOf(TapeGeo.labelRect, W)
        val plastic = Path().apply {
            fillType = PathFillType.EvenOdd
            addRoundRect(androidx.compose.ui.geometry.RoundRect(full.deflate(0.5f), CornerRadius(0.034f * W)))
            addRoundRect(androidx.compose.ui.geometry.RoundRect(label, CornerRadius(0.014f * W)))
        }
        clipPath(plastic) {
            drawRect(Brush.linearGradient(colorStops = arrayOf(0f to white(k.shadeLit), 0.42f to Color.Transparent, 1f to Color.Black.copy(k.shadeDark)), start = pStart, end = pEnd))
            tiltSheen(full, tilt, k.plastic, 0.34f, -28f)
            tiltSheen(full, narrowTilt, k.narrow, 0.055f, -28f)
        }

        // 2) janelinha de vidro
        val win = rectOf(TapeGeo.windowRect, W)
        val winPath = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(win, CornerRadius(0.06f * W))) }
        clipPath(winPath) {
            tiltSheen(win, tilt, k.window, 0.40f, -22f)
            tiltSheen(win, winNarrowTilt, k.window * 0.8f, 0.07f, -22f)
        }

        // 3) biséis
        val outerStroke = max(1f, 0.0075f * W)
        drawRoundRect(
            Brush.linearGradient(
                colorStops = arrayOf(0f to white(min(1f, k.rimLit * (0.55f + 0.45f * mag))), 0.42f to white(0.05f), 0.58f to Color.Transparent, 1f to Color.Black.copy(min(1f, k.rimDark))),
                start = pStart, end = pEnd,
            ),
            topLeft = Offset(outerStroke / 2, outerStroke / 2), size = Size(size.width - outerStroke, size.height - outerStroke),
            cornerRadius = CornerRadius(0.034f * W), style = Stroke(outerStroke),
        )
        val inset = 0.0095f * W
        drawRoundRect(
            Brush.linearGradient(
                colorStops = arrayOf(0f to white(min(1f, k.rimLit * 0.30f)), 0.42f to white(0.03f), 0.58f to Color.Transparent, 1f to Color.Black.copy(min(1f, k.rimDark * 0.45f))),
                start = pEnd, end = pStart,
            ),
            topLeft = Offset(inset, inset), size = Size(size.width - 2 * inset, size.height - 2 * inset),
            cornerRadius = CornerRadius(0.028f * W), style = Stroke(max(0.8f, 0.0026f * W)),
        )
        drawPath(
            winPath,
            Brush.linearGradient(
                colorStops = arrayOf(0f to white(min(1f, k.rimLit * 0.50f)), 0.42f to white(0.04f), 1f to Color.Black.copy(0.35f)),
                start = pStart, end = pEnd,
            ),
            style = Stroke(max(0.8f, 0.0035f * W)),
        )
    }
}
