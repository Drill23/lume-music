package com.adriano.lumemusic.ui.stage

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.adriano.lumemusic.ui.theme.reduceMotion
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Inclinação do aparelho (DeviceTilt.swift): x = direita (+), y = topo indo para trás (+), faixa -1…1. */
class Tilt(val x: Float, val y: Float) {
    /** Ângulo de luz em radianos (para girar um reflexo cônico). */
    val angle: Float get() = atan2(y, x)
    val magnitude: Float get() = min(1f, sqrt(x * x + y * y))

    companion object {
        /** Posição de repouso (a mesma do iPhone). É também o que a TV / aparelhos sem sensor sempre devolvem. */
        val Rest = Tilt(0.18f, -0.12f)
    }
}

/**
 * Leitor de inclinação com "Smart Gyro Sleep" (6.4/6.5 do iPhone), versão Android:
 *  • só liga o sensor enquanto algum palco que desenha reflexo está na tela (contagem de usuários) e a tela está ativa;
 *  • sem acelerômetro (Fire Stick / TV) ou com Reduzir Movimento / Economia de bateria: devolve sempre [Tilt.Rest], sem crash;
 *  • o estado só muda quando o aparelho realmente se mexe: parado = nenhum quadro redesenhado (0% de custo).
 * Leia [tilt] DENTRO de blocos de desenho (Canvas / drawBehind / graphicsLayer): assim só o desenho é invalidado, nunca a composição.
 */
object DeviceTilt : SensorEventListener {
    /** Inclinação suavizada atual. É um estado do Compose: ler no desenho invalida só o desenho. */
    var tilt: Tilt by mutableStateOf(Tilt.Rest)
        private set

    private var users = 0
    private var manager: SensorManager? = null
    private var sensor: Sensor? = null
    private var live = false
    private var baseX = 0f
    private var baseZ = 0f
    private var hasBase = false
    private var sx = Tilt.Rest.x
    private var sy = Tilt.Rest.y

    val isLive: Boolean get() = live

    /** Chamado pelos palcos (via [rememberDeviceTilt]). [allowed] = false com Reduzir Movimento / economia de bateria. */
    fun start(ctx: Context, allowed: Boolean) {
        users++
        if (users == 1) register(ctx.applicationContext, allowed)
    }

    fun stop() {
        users = max(0, users - 1)
        if (users == 0) unregister()
    }

    private fun register(app: Context, allowed: Boolean) {
        if (live || !allowed) return
        try {
            val sm = app.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
            val s = sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
            manager = sm; sensor = s
            hasBase = false
            // ~30 Hz: o suficiente para um reflexo suave sem acordar a CPU à toa
            live = sm.registerListener(this, s, 33_000)
        } catch (_: Throwable) {
            live = false
        }
    }

    private fun unregister() {
        try { manager?.unregisterListener(this) } catch (_: Throwable) {}
        live = false
        manager = null; sensor = null
        hasBase = false
        sx = Tilt.Rest.x; sy = Tilt.Rest.y
        tilt = Tilt.Rest
    }

    override fun onSensorChanged(e: SensorEvent) {
        if (e.values.size < 3) return
        // Android mede a reação à gravidade (sinal oposto ao do CoreMotion): x e z invertidos para igualar ao iPhone.
        val x = -e.values[0] / SensorManager.GRAVITY_EARTH
        val z = -e.values[2] / SensorManager.GRAVITY_EARTH
        if (!hasBase) { baseX = x; baseZ = z; hasBase = true }
        // linha de base lenta: a posição em que a pessoa segura o aparelho vira o "centro"
        baseX += (x - baseX) * 0.016f
        baseZ += (z - baseZ) * 0.016f
        val nx = ((x - baseX) * 2.6f).coerceIn(-1f, 1f)
        val ny = ((z - baseZ) * 2.6f).coerceIn(-1f, 1f)
        val targetX = Tilt.Rest.x + nx * 0.85f
        val targetY = Tilt.Rest.y + ny * 0.85f
        sx += (targetX - sx) * 0.30f
        sy += (targetY - sy) * 0.30f
        val cur = tilt
        // só publica quando mudou de verdade (parado = zero invalidações)
        if (abs(sx - cur.x) + abs(sy - cur.y) > 0.004f) tilt = Tilt(sx, sy)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}

/**
 * Liga o leitor de inclinação enquanto o palco estiver visível (e o app em primeiro plano).
 * Devolve o objeto [DeviceTilt]; leia `DeviceTilt.tilt` no desenho.
 */
@Composable
fun rememberDeviceTilt(): DeviceTilt {
    val ctx = LocalContext.current
    val isTv = remember { com.adriano.lumemusic.link.LumeLink.isTvDevice(ctx) }
    val reduce = reduceMotion()
    val saver = remember { (ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, isTv, reduce, saver) {
        if (isTv) return@DisposableEffect onDispose {}
        var on = false
        fun begin() { if (!on) { on = true; DeviceTilt.start(ctx, allowed = !reduce && !saver) } }
        fun end() { if (on) { on = false; DeviceTilt.stop() } }
        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) begin()
        val obs = LifecycleEventObserver { _, ev ->
            when (ev) { Lifecycle.Event.ON_START -> begin(); Lifecycle.Event.ON_STOP -> end(); else -> {} }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs); end() }
    }
    return DeviceTilt
}
