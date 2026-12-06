package com.adriano.lumemusic.ui.stage

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

// =============================================================================================
// Ondas 6.4 — estilos Pulso e Horizonte (WavesKit.swift). Desenhados no mesmo Canvas do WavesStage.
// Sem blur por quadro: brilhos são gradientes radiais e traços largos translúcidos.
// =============================================================================================

internal object WavesMath {
    fun smoothstep(a: Double, b: Double, x: Double): Double {
        val t = ((x - a) / (b - a)).coerceIn(0.0, 1.0)
        return t * t * (3 - 2 * t)
    }

    /** Valor contínuo das bandas na posição 0…1 (0 = graves). */
    fun band(b: FloatArray, u: Double): Double {
        if (b.size <= 1) return 0.0
        val x = u.coerceIn(0.0, 1.0) * (b.size - 1)
        val i0 = x.toInt(); val i1 = min(b.size - 1, i0 + 1)
        val fr = x - i0
        val s = fr * fr * (3 - 2 * fr)
        return b[i0] * (1 - s) + b[i1] * s
    }

    /** Ruído determinístico 0…1. */
    fun hash(a: Int, b: Int): Double {
        var x = ((a * 73_856_093) xor (b * 19_349_663)).toLong() and 0xFFFFFFFFL
        x = x xor (x ushr 13)
        x = (x * 0x5bd1e995L) and 0xFFFFFFFFL
        x = x xor (x ushr 15)
        return (x % 10_000L) / 10_000.0
    }
}

/** Ondas de choque: uma por batida (`beat` mudou), expandem e somem. */
internal class BeatShocks(val life: Double = 1.35, val limit: Int = 6) {
    class Shock(val t0: Double, val strength: Double)
    val shocks = ArrayList<Shock>()
    private var lastBeat = Int.MIN_VALUE

    fun update(beat: Int, kick: Double, idle: Double, t: Double) {
        if (beat != lastBeat) {
            if (lastBeat != Int.MIN_VALUE && idle < 0.5) {
                shocks.add(Shock(t, min(1.0, 0.35 + 0.75 * kick)))
                while (shocks.size > limit) shocks.removeAt(0)
            }
            lastBeat = beat
        }
        shocks.removeAll { t - it.t0 > life || t < it.t0 }
    }
}

/** Terreno que rola em direção a quem olha: cada linha nova nasce no horizonte com a forma das bandas daquele instante. */
internal class HorizonTerrain {
    var rows = ArrayList<DoubleArray>()   // índice 0 = mais perto
    var frac = 0.0
    var cols = 0
    private var lastT = 0.0
    private var serial = 0
    val pulses = BeatShocks(1.1, 4)

    companion object { const val SPAN = 3.0 }

    fun update(t: Double, f: SpectrumFrame, n: Int, m: Int, idle: Double) {
        if (rows.size != n || cols != m) {
            cols = m
            rows = ArrayList()
            for (k in 0 until n) rows.add(makeRow(f, rows.lastOrNull()))
            lastT = t
        }
        val dt = if (lastT == 0.0) 1.0 / 60.0 else (t - lastT).coerceIn(0.0, 0.1)
        lastT = t
        val speed = 0.9 + 1.7 * f.level + 1.1 * f.kick   // linhas por segundo
        frac += dt * speed
        var guard = 0
        while (frac >= 1 && guard < 4) {
            frac -= 1; guard++
            rows.removeAt(0)
            rows.add(makeRow(f, rows.lastOrNull()))
        }
        if (frac >= 1) frac %= 1.0
        pulses.update(f.beat, f.kick.toDouble(), idle, t)
    }

    private fun makeRow(f: SpectrumFrame, previous: DoubleArray?): DoubleArray {
        serial++
        val m = max(2, cols)
        return DoubleArray(m) { i ->
            val x = -SPAN + 2 * SPAN * i / (m - 1)
            val u = abs(x) / SPAN
            val side = WavesMath.smoothstep(0.14, 0.58, u)          // estrada plana no meio
            val v = WavesMath.band(f.bands, (1 - u) * 0.85)           // graves nas bordas = montanhas altas
            val noise = 0.62 + 0.38 * WavesMath.hash(i, serial)
            var hgt = side * (0.10 + 1.30 * v) * noise * (0.55 + 0.45 * u)
            if (previous != null && i < previous.size) hgt = 0.6 * hgt + 0.4 * previous[i]
            hgt
        }
    }
}

private fun mix(a: Color, b: Color, t: Float) = lerp(a, b, t)

/** Cor neon derivada da paleta: mantém o matiz (com deslocamento) e força vivacidade. */
private fun neon(c: Color, hueShift: Float = 0f): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(c.toArgb(), hsv)
    var hue = hsv[0] / 360f + hueShift
    hue -= kotlin.math.floor(hue)
    return Color.hsv(hue * 360f, max(0.72f, hsv[1]), max(0.92f, hsv[2]))
}

/** Raio-base do anel do Pulso (usado também pelo disco da capa). */
internal fun pulseBaseRadius(w: Float, h: Float) = min(w, h) * 0.21f

// ---------------------------------------------------------------- Pulso

internal fun DrawScope.drawPulse(
    w: Float, h: Float, f: SpectrumFrame, t: Double, glow: Float, par: Offset,
    shocks: BeatShocks, hold: PeakHold, vibrant: Color, vibrant2: Color, dark: Boolean, rich: Boolean,
) {
    val d = density
    val bass = f.bass
    val R = pulseBaseRadius(w, h) * (1f + 0.055f * bass + 0.025f * glow)
    fun center(depth: Float) = Offset(w / 2 + par.x * depth, h / 2 + par.y * depth)
    val soft = mix(vibrant, Color.White, 0.35f)

    // Bloom atrás de tudo (pulsa com a batida)
    run {
        val c = center(0.45f)
        val a = (if (dark) 0.34f else 0.22f) * (0.35f + 0.65f * glow)
        val er = R * 2.5f
        drawCircle(
            Brush.radialGradient(colorStops = arrayOf(0f to vibrant.copy(a), 0.30f to vibrant.copy(a), 0.55f to vibrant2.copy(a * 0.45f), 1f to Color.Transparent), center = c, radius = er),
            er, c,
        )
    }

    // Ondas de choque (camada de trás)
    val maxR = min(w, h) * 0.49f
    val cs = center(0.3f)
    for (s in shocks.shocks) {
        val age = ((t - s.t0) / shocks.life).toFloat()
        if (age < 0f || age >= 1f) continue
        val e = 1f - (1f - age).pow(2.4f)
        val rr = R * 1.06f + (maxR - R) * e
        val fade = (s.strength * (1f - age).pow(1.6f)).toFloat()
        if (rich) drawCircle(vibrant.copy(0.16f * fade), rr, cs, style = Stroke((12f * (1f - age) + 2f) * d))
        drawCircle(soft.copy(0.75f * fade), rr, cs, style = Stroke((0.8f + 2.6f * (1f - age)) * d))
    }

    // Espectro circular espelhado, saindo da capa
    val n = if (rich) 64 else 48
    val half = n / 2
    val vals = DoubleArray(half + 1) { i -> WavesMath.band(f.bands, i.toDouble() / half) }
    val pk = hold.update(vals, t)
    val cb = center(0.8f)
    val barW = max(1.5f * d, (2f * PI.toFloat() * R / n * 0.52f))
    val bars = Path(); val echo = Path(); val caps = Path()
    val r0 = R + 5f * d
    for (i in 0 until n) {
        val k = if (i <= half) i else n - i
        val v = vals[k].toFloat()
        val a = -PI / 2 + i.toDouble() / n * 2 * PI
        val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
        val len = R * (0.05f + 0.85f * v)
        bars.moveTo(cb.x + r0 * ca, cb.y + r0 * sa)
        bars.lineTo(cb.x + (r0 + len) * ca, cb.y + (r0 + len) * sa)
        if (rich) {
            val ce = center(0.45f)
            val l2 = len * 1.3f + 6f * d
            echo.moveTo(ce.x + r0 * ca, ce.y + r0 * sa)
            echo.lineTo(ce.x + (r0 + l2) * ca, ce.y + (r0 + l2) * sa)
        }
        val pr = r0 + R * (0.05f + 0.85f * pk[k].toFloat())
        val cx = cb.x + pr * ca; val cy = cb.y + pr * sa
        caps.addOval(Rect(cx - barW * 0.4f, cy - barW * 0.4f, cx + barW * 0.4f, cy + barW * 0.4f))
    }
    // gradiente cônico (vibrante → vibrante2 → suave → vibrante2 → vibrante), começando em -90° como no iPhone
    val shade = Brush.sweepGradient(colorStops = arrayOf(0f to vibrant2, 0.25f to soft, 0.5f to vibrant2, 0.75f to vibrant, 1f to vibrant2), center = cb)
    if (rich) {
        drawPath(echo, shade, alpha = 0.16f, style = Stroke(barW * 0.7f, cap = StrokeCap.Round))
        drawPath(bars, shade, alpha = 0.14f + 0.30f * glow, style = Stroke(barW * 2.6f, cap = StrokeCap.Round))
    }
    drawPath(bars, shade, style = Stroke(barW, cap = StrokeCap.Round))
    drawPath(caps, Color.White.copy(if (dark) 0.75f else 0.85f))

    // Aro da capa que respira
    drawCircle(soft.copy(0.35f + 0.35f * glow), R + 2f * d, cb, style = Stroke(1.2f * d))
}

// ---------------------------------------------------------------- Horizonte

internal fun DrawScope.drawHorizon(
    w: Float, h: Float, f: SpectrumFrame, t: Double, glow: Float, tilt: Tilt, par: Offset,
    terrain: HorizonTerrain, vibrant: Color, dark: Boolean, rich: Boolean,
) {
    val d = density
    val rows = terrain.rows
    val n = rows.size; val m = terrain.cols
    if (n <= 2 || m <= 1) return
    val rest = Tilt.Rest
    // a inclinação mexe a câmera: o ponto de fuga corre de lado e o horizonte sobe/desce um pouco
    val horizon = h * 0.50f + (tilt.y - rest.y) * h * 0.05f
    val vpX = w / 2 - (tilt.x - rest.x) * w * 0.08f
    val ground = max(1f, h - horizon)
    val xk = w / ground * 0.5f

    val main = neon(vibrant)
    val second = neon(vibrant, 0.14f)
    val hot = mix(main, Color.White, 0.35f)

    // Céu: cor 2 bem escura no topo → transparente no horizonte
    drawRect(
        Brush.verticalGradient(
            colorStops = arrayOf(
                0f to mix(second, Color.Black, 0.72f).copy(if (dark) 0.55f else 0.30f),
                0.6f to mix(second, Color.Black, 0.5f).copy(if (dark) 0.22f else 0.12f),
                1f to second.copy(0f),
            ),
            startY = 0f, endY = max(1f, horizon),
        ),
        Offset.Zero, Size(w, max(0f, horizon)),
    )

    // Estrelas (longe: quase não andam com a inclinação)
    if (dark || rich) {
        val sp = Offset(par.x * 0.15f, par.y * 0.15f)
        val cnt = if (rich) 22 else 12
        val starCol = (if (dark) Color.White else second).copy(if (dark) 0.55f else 0.35f)
        for (s in 0 until cnt) {
            val sx = w * WavesMath.hash(s, 11).toFloat() + sp.x
            val sy = horizon * (0.06f + 0.72f * WavesMath.hash(s, 29).toFloat()) + sp.y
            val tw = 0.5 + 0.5 * sin(t * 1.1 + s * 2.3)
            drawCircle(starCol, (0.6f + 0.9f * tw.toFloat()) * d, Offset(sx, sy))
        }
    }

    // Sol retrô com halo (pulsa com a batida)
    val sunR = min(w, h) * 0.18f * (1f + 0.05f * glow)
    val sunC = Offset(vpX + par.x * 0.25f, horizon - sunR * 0.55f)
    run {
        val hr = sunR * (2.3f + 0.6f * glow)
        val a = (if (dark) 0.42f else 0.30f) * (0.45f + 0.55f * glow)
        drawCircle(
            Brush.radialGradient(colorStops = arrayOf(0f to second.copy(a), 0.30f to second.copy(a), 0.62f to main.copy(a * 0.35f), 1f to Color.Transparent), center = sunC, radius = hr),
            hr, sunC,
        )
        // 6 cortes transparentes na metade de baixo, mais grossos para baixo
        val cuts = Path().apply { fillType = PathFillType.EvenOdd; addRect(Rect(0f, 0f, w, h)) }
        val lowerTop = sunC.y + sunR * 0.08f
        val lowerH = min(horizon, sunC.y + sunR) - lowerTop
        if (lowerH > 4f) {
            val cnt = 6
            for (k in 0 until cnt) {
                val u = k.toFloat() / cnt
                val thick = sunR * (0.025f + 0.045f * u)
                val y = lowerTop + lowerH * u
                cuts.addRect(Rect(sunC.x - sunR - 2f, y, sunC.x + sunR + 2f, y + thick))
            }
        }
        clipRect(0f, 0f, w, max(0f, horizon)) {
            clipPath(cuts) {
                drawCircle(
                    Brush.verticalGradient(listOf(second, mix(main, second, 0.35f), main), startY = sunC.y - sunR, endY = max(sunC.y - sunR + 1f, min(horizon, sunC.y + sunR))),
                    sunR, sunC,
                )
            }
        }
    }

    // Terreno em perspectiva
    val zNear = 1.0
    val zFar = zNear + (n - 1)
    val span = HorizonTerrain.SPAN
    fun z(j: Int) = zNear + j - terrain.frac
    fun project(x: Double, zz: Double, hh: Double): Offset {
        val p = (ground / zz).toFloat()
        return Offset(vpX + x.toFloat() * p * xk, horizon + p * (1f - hh.toFloat()))
    }
    fun colX(i: Int) = -span + 2 * span * i / (m - 1)
    fun rowPoints(j: Int, flat: Boolean = false): Array<Offset> {
        val zz = z(j)
        return Array(m) { i -> project(colX(i), zz, if (flat) 0.0 else rows[j][i]) }
    }
    fun pulse(zz: Double): Double {
        var s = 0.0
        for (p in terrain.pulses.shocks) {
            val age = (t - p.t0) / terrain.pulses.life
            if (age < 0 || age >= 1) continue
            val zp = zFar - (zFar - zNear) * age.pow(0.75)
            val dd = (zz - zp) / 1.3
            s += p.strength * (1 - age) * exp(-dd * dd)
        }
        return min(1.0, s)
    }

    val visible = (0 until n).filter { z(it) > 0.42 }
    val pts = HashMap<Int, Array<Offset>>()
    for (j in visible) pts[j] = rowPoints(j)
    val far2near = visible.sortedDescending()

    // Linhas verticais (convergem ao ponto de fuga)
    run {
        val cols = Path()
        for (i in 0 until m) {
            val p0 = project(colX(i), zFar + 6, 0.0)
            cols.moveTo(p0.x, p0.y)
            for (j in far2near) pts[j]?.let { cols.lineTo(it[i].x, it[i].y) }
        }
        val colShade = Brush.verticalGradient(
            colorStops = arrayOf(0f to main.copy(0f), 0.35f to main.copy(0.55f), 1f to main.copy(0.95f)),
            startY = horizon, endY = max(horizon + 1f, h),
        )
        if (rich) drawPath(cols, colShade, alpha = 0.18f + 0.12f * glow, style = Stroke(4f * d, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(cols, colShade, style = Stroke(1.2f * d, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }

    // Fileiras de trás para a frente: sombra translúcida abaixo da crista + crista neon com brilho
    val shadeCol = if (dark) Color.Black else mix(second, Color.Black, 0.6f)
    for (j in far2near) {
        val p = pts[j] ?: continue
        val zz = z(j)
        val depth = ((zz - zNear) / (zFar - zNear)).toFloat()             // 0 perto … 1 longe
        val fadeIn = WavesMath.smoothstep(0.0, 2.2, zFar - zz).toFloat()   // linha nova surge suave no horizonte
        val pl = pulse(zz).toFloat()
        val near = (1f - depth).pow(1.2f)
        val a = fadeIn * (0.12f + 0.88f * near) * (0.9f + 0.15f * glow)
        val col = mix(main, second, depth * 0.45f)

        val base = rowPoints(j, flat = true)
        val drop = 26f * d
        val thick = FloatArray(m) { i -> min(drop, max(0f, base[i].y - p[i].y)) }
        if ((thick.maxOrNull() ?: 0f) > 1.5f * d) {
            val steps = if (rich) 4 else 2
            val sa = fadeIn * (if (dark) 0.34f else 0.20f) / steps
            for (k in 1..steps) {
                val fr = k.toFloat() / steps
                val body = Path()
                body.moveTo(p[0].x, p[0].y)
                for (i in 1 until m) body.lineTo(p[i].x, p[i].y)
                for (i in m - 1 downTo 0) body.lineTo(p[i].x, p[i].y + thick[i] * fr)
                body.close()
                drawPath(body, shadeCol.copy(sa))
            }
        }

        val ridge = Path()
        ridge.moveTo(p[0].x, p[0].y)
        for (i in 1 until m) ridge.lineTo(p[i].x, p[i].y)
        val lineCol = if (pl > 0.02f) mix(col, Color.White, 0.4f * pl) else col
        if (rich) {
            drawPath(ridge, col.copy(min(1f, (0.18f + 0.10f * glow) * fadeIn * (0.4f + 0.6f * near) + 0.25f * pl)), style = Stroke((4f + 3f * pl) * d, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        drawPath(ridge, lineCol.copy(min(1f, a + 0.4f * pl * fadeIn)), style = Stroke((1.2f + 0.3f * near + 0.8f * pl) * d, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }

    // Linha do horizonte com brilho forte
    fun hShade(c: Color, a: Float) = Brush.horizontalGradient(listOf(c.copy(0f), c.copy(a), c.copy(0f)), 0f, w)
    val hl = Path().apply { moveTo(0f, horizon); lineTo(w, horizon) }
    if (rich) drawPath(hl, hShade(second, 0.22f + 0.18f * glow), style = Stroke(10f * d))
    drawPath(hl, hShade(main, 0.45f + 0.25f * glow), style = Stroke(3.5f * d))
    drawPath(hl, hShade(hot, 0.95f), style = Stroke(1.2f * d))
}
