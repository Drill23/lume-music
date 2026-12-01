package com.adriano.lumemusic.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.SoundProfile
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.data.newTrack
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.ui.AppModel
import org.json.JSONArray
import org.json.JSONObject

/**
 * 6.0 · Auto-EQ por dispositivo de áudio.
 * Monitora a saída conectada (Bluetooth do carro, fones, caixa de som, alto-falante) e
 * aplica automaticamente o Perfil de Som salvo para cada dispositivo.
 */
object AudioRouteManager {
    private const val PREFS = "lume_audio_route"
    private const val KEY_AUTO = "auto_eq_enabled"
    private const val KEY_MAP = "device_profiles"

    var currentDeviceName by mutableStateOf("Alto-falante"); private set
    var currentDeviceIcon by mutableStateOf("speaker.wave.3.fill"); private set
    var isExternalOutput by mutableStateOf(false); private set
    var isCarOutput by mutableStateOf(false); private set
    var autoEQEnabled by mutableStateOf(true); private set

    private var appCtx: Context? = null
    private var started = false
    private var lastDeviceKey = ""
    private val profilesByDevice = HashMap<String, String>()

    fun start(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        appCtx = app
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        autoEQEnabled = prefs.getBoolean(KEY_AUTO, true)
        val rawMap = prefs.getString(KEY_MAP, null)
        if (!rawMap.isNullOrEmpty()) {
            runCatching {
                val obj = JSONObject(rawMap)
                val it = obj.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    profilesByDevice[k] = obj.optString(k)
                }
            }
        }
        refreshRoute(applyProfile = false)
        val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        am.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                refreshRoute(applyProfile = true)
            }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                refreshRoute(applyProfile = true)
            }
        }, Handler(Looper.getMainLooper()))
    }

    fun setAutoEQ(enabled: Boolean) {
        autoEQEnabled = enabled
        appCtx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.putBoolean(KEY_AUTO, enabled)?.apply()
    }

    fun recordProfile(profile: SoundProfile) {
        val key = normalizedKey(currentDeviceName)
        if (key.isEmpty()) return
        profilesByDevice[key] = profile.raw
        val obj = JSONObject()
        for ((k, v) in profilesByDevice) obj.put(k, v)
        appCtx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.putString(KEY_MAP, obj.toString())?.apply()
    }

    fun refreshRoute(applyProfile: Boolean) {
        val app = appCtx ?: return
        val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val outputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull() ?: emptyArray()
        val picked = pickPrimaryOutput(outputs)
        val desc = describe(picked)
        val key = normalizedKey(desc.name)
        val changed = lastDeviceKey.isNotEmpty() && lastDeviceKey != key
        lastDeviceKey = key
        currentDeviceName = desc.name
        currentDeviceIcon = desc.icon
        isExternalOutput = desc.external
        isCarOutput = desc.car

        if (applyProfile && changed && autoEQEnabled) {
            val savedRaw = profilesByDevice[key]
            if (!savedRaw.isNullOrEmpty()) {
                val saved = SoundProfile.fromRaw(savedRaw)
                if (LibraryStore.soundProfile != saved) {
                    AudioPlayer.applySoundProfile(saved, fromAutoRoute = true)
                    AppModel.showToast(L("Som “{0}” aplicado em {1}", L(saved.raw), desc.name))
                }
            }
        }
    }

    private data class RouteDesc(val name: String, val icon: String, val external: Boolean, val car: Boolean)

    private fun pickPrimaryOutput(outputs: Array<AudioDeviceInfo>): AudioDeviceInfo? {
        fun priority(d: AudioDeviceInfo): Int = when (d.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER -> 100
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET -> 90
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_AUX_LINE -> 80
            AudioDeviceInfo.TYPE_HDMI -> 70
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> 60
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> 10
            else -> 0
        }
        return outputs.maxByOrNull { priority(it) }
    }

    private fun describe(d: AudioDeviceInfo?): RouteDesc {
        if (d == null) return RouteDesc(L("Alto-falante"), "speaker.wave.3.fill", false, false)
        val clean = d.productName?.toString()?.trim().orEmpty()
        val lower = clean.lowercase()
        return when (d.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER -> {
                val looksCar = lower.contains("car") || lower.contains("multim") || lower.contains("mylink")
                    || lower.contains("sync") || lower.contains("uconnect") || lower.contains("vw")
                    || lower.contains("honda") || lower.contains("toyota") || lower.contains("chevrolet")
                val icon = if (looksCar) "car.fill" else "headphones"
                RouteDesc(if (clean.isEmpty()) "Bluetooth" else clean, icon, true, looksCar)
            }
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET -> {
                RouteDesc(if (clean.isEmpty()) L("Fone de ouvido") else clean, "headphones", true, false)
            }
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_LINE_ANALOG,
            AudioDeviceInfo.TYPE_AUX_LINE -> {
                RouteDesc(if (clean.isEmpty()) L("Saída externa") else clean, "speaker.box", true, false)
            }
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> {
                RouteDesc(L("Alto-falante"), "speaker.wave.3.fill", false, false)
            }
            else -> RouteDesc(if (clean.isEmpty()) L("Alto-falante") else clean, "speaker.wave.3.fill", false, false)
        }
    }

    private fun normalizedKey(raw: String): String = raw.trim().lowercase()
}

/**
 * 6.0 · Fila Colaborativa / Jam Rápida via QR Code & Deep Link (`lumemusic://queue?d=...`).
 * Formato 100% compatível com o iOS — iPhone e Android leem os QR Codes um do outro.
 */
object QueueShareCodec {
    /**
     * Tamanho máximo do link para o QR Code. 15 faixas com capa davam ~5.000 caracteres, acima do limite do QR
     * (2.331 bytes no nível M): o zxing falhava e a tela mostrava "Fila vazia". Com até 1.400 o QR fica num
     * tamanho que a câmera lê fácil na tela de outro celular.
     */
    const val QR_MAX_CHARS = 1400

    fun shareUrl(tracks: List<Track>, name: String? = null): String? = shareLink(tracks, name)?.first

    /**
     * Link que sempre cabe no QR + quantas faixas foram nele. Tenta todas as faixas com capa; se não couber, tira as
     * capas (o app que recebe busca a capa sozinho) e, se ainda for grande, diminui o número de faixas.
     * Mesmo formato da 6.0.0: quem não atualizou continua lendo.
     */
    fun shareLink(tracks: List<Track>, name: String? = null): Pair<String, Int>? {
        val slice = tracks.take(15)
        if (slice.isEmpty()) return null
        build(slice, name, compact = false).takeIf { it.length <= QR_MAX_CHARS }?.let { return it to slice.size }
        for (count in slice.size downTo 1) {
            build(slice.take(count), name, compact = true).takeIf { it.length <= QR_MAX_CHARS }?.let { return it to count }
        }
        return build(slice.take(1), null, compact = true) to 1
    }

    private fun build(slice: List<Track>, name: String?, compact: Boolean): String {
        val rows = JSONArray()
        for (tr in slice) {
            val row = JSONArray()
            // id vazio = o app que recebe recria (pelo videoId ou pelo id estável de título + artista).
            val derivable = tr.id == tr.videoId || tr.id == Track.stableId(tr.title, tr.artist)
            row.put(if (compact && (derivable || tr.id.length > 24)) "" else tr.id)
            row.put(tr.videoId ?: "")
            row.put(tr.title.take(if (compact) 48 else 64))
            row.put(tr.artist.take(if (compact) 32 else 48))
            row.put(if (!compact && tr.artworkURL.length <= 140) tr.artworkURL else "")
            rows.put(row)
        }
        val payload = JSONObject()
        val cleanName = name?.trim().orEmpty()
        if (cleanName.isNotEmpty()) payload.put("n", cleanName.take(40))
        payload.put("t", rows)
        val b64 = Base64.encodeToString(
            payload.toString().toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )
        return "lumemusic://queue?d=$b64"
    }

    fun decode(uri: Uri?): Pair<String, List<Track>>? {
        if (uri == null) return null
        if (!uri.scheme.equals("lumemusic", ignoreCase = true)) return null
        if (!uri.host.equals("queue", ignoreCase = true)) return null
        val raw = uri.getQueryParameter("d")?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            val bytes = Base64.decode(raw, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val obj = JSONObject(String(bytes, Charsets.UTF_8))
            val name = obj.optString("n").ifBlank { L("Fila compartilhada") }
            val arr = obj.optJSONArray("t") ?: return null
            val out = mutableListOf<Track>()
            for (i in 0 until arr.length()) {
                val row = arr.optJSONArray(i) ?: continue
                if (row.length() < 4) continue
                val id = row.optString(0)
                val vid = row.optString(1).takeIf { it.isNotEmpty() }
                val title = row.optString(2)
                val artist = row.optString(3)
                val art = if (row.length() >= 5) row.optString(4) else ""
                if (title.isBlank()) continue
                out += newTrack(
                    id = id.ifBlank { null },
                    videoId = vid,
                    title = title,
                    artist = artist,
                    artworkURL = art,
                )
            }
            if (out.isEmpty()) null else name to out
        }.getOrNull()
    }
}
