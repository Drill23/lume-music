package com.adriano.lumemusic.access

import android.content.Context
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.adriano.lumemusic.engine.DiscNet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Arquivo privado criptografado com AES-GCM (chave no Android Keystore). Cai para texto simples se o Keystore falhar. */
class KeystoreSecureStore(context: Context) : SecureStore {
    private val file = File(File(context.filesDir, "LumeMusic").also { it.mkdirs() }, "access.sec")
    private val map = LinkedHashMap<String, String>()
    private val alias = "lume_access_key"

    init { load() }

    private fun key(): SecretKey? = try {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    } catch (_: Exception) { null }

    private fun load() {
        try {
            if (!file.exists()) return
            val raw = file.readText()
            val plain = if (raw.startsWith("E:")) {
                val k = key() ?: return
                val bytes = Base64.decode(raw.substring(2), Base64.NO_WRAP)
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
                String(c.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
            } else raw.removePrefix("P:")
            for (line in plain.lines()) {
                val i = line.indexOf('\t'); if (i <= 0) continue
                map[line.substring(0, i)] = line.substring(i + 1).replace("\\n", "\n")
            }
        } catch (_: Exception) {}
    }

    @Synchronized private fun persist() {
        val plain = map.entries.joinToString("\n") { it.key + "\t" + it.value.replace("\n", "\\n") }
        val out = try {
            val k = key()
            if (k == null) "P:$plain" else {
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.ENCRYPT_MODE, k)
                "E:" + Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
            }
        } catch (_: Exception) { "P:$plain" }
        try { file.writeText(out) } catch (_: Exception) {}
    }

    @Synchronized override fun get(key: String): String? = map[key]
    @Synchronized override fun put(key: String, value: String?) {
        if (value == null) map.remove(key) else map[key] = value
        persist()
    }
}

/** SharedPreferences como SecureStore (sem criptografia): usado só para o código vitalício/nº do pedido (entra no Auto Backup) e flags do upgrade. */
class PrefsStore(context: Context, name: String) : SecureStore {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    override fun get(key: String): String? = prefs.getString(key, null)
    override fun put(key: String, value: String?) { prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply() }
}

class OkHttpAccessHttp : AccessHttp {
    private fun client(ms: Long) = DiscNet.client.newBuilder().callTimeout(ms, TimeUnit.MILLISECONDS).readTimeout(ms, TimeUnit.MILLISECONDS).build()

    override suspend fun get(url: String, timeoutMs: Long): HttpResult = withContext(Dispatchers.IO) {
        try {
            client(timeoutMs).newCall(Request.Builder().url(url).header("Cache-Control", "no-cache").build()).execute().use { HttpResult(it.code, it.body?.string()) }
        } catch (e: Exception) { throw IOException(e) }
    }

    override suspend fun post(url: String, json: String, bearer: String?, timeoutMs: Long): HttpResult = withContext(Dispatchers.IO) {
        try {
            val b = Request.Builder().url(url).post(json.toRequestBody("application/json".toMediaType()))
            if (bearer != null) b.header("Authorization", "Bearer $bearer")
            client(timeoutMs).newCall(b.build()).execute().use { HttpResult(it.code, it.body?.string()) }
        } catch (e: Exception) { throw IOException(e) }
    }
}

object Access {
    lateinit var service: AccessService; private set

    fun init(context: Context) {
        if (::service.isInitialized) return
        val app = context.applicationContext
        val seed = try {
            val id = Settings.Secure.getString(app.contentResolver, Settings.Secure.ANDROID_ID)?.takeIf { it.matches(Regex("[0-9a-fA-F]{1,16}")) && it.any { c -> c != '0' } && !it.equals("9774d56d682e549c",true) } ?: error("no scoped id")
            MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
        } catch (_: Exception) { "" }
        // NUNCA mudar estes nomes: "lume_lifetime" (entra no Auto Backup) e "access.sec" (Keystore, fora do backup).
        val http = OkHttpAccessHttp()
        val hw = try {
            val id = Settings.Secure.getString(app.contentResolver, Settings.Secure.ANDROID_ID)?.takeIf { it.matches(Regex("[0-9a-fA-F]{1,16}")) && it.any { c -> c != '0' } && !it.equals("9774d56d682e549c",true) } ?: error("no scoped id")
            MessageDigest.getInstance("SHA-256").digest((id + app.packageName).toByteArray()).joinToString("") { "%02x".format(it) }
        } catch (_: Exception) { "" }
        service = AccessService(KeystoreSecureStore(app), http, deviceSeed = { seed }, lifetimeStore = PrefsStore(app, "lume_lifetime"), hw = { hw })
        service.deviceId() // Seal any previous UUID before a future reinstall.
        service.loadInitialState()
        // Vitalício ativado/transferido/restaurado: junta a biblioteca guardada no painel com a local (nunca apaga nada).
        service.onLifetimeAdopted = { com.adriano.lumemusic.data.LibraryBackup.onLifetimeActivated() }
        Purchase.init(app, http)
    }
}

// Short-lived, main-thread state. An arbitrary URL, or elapsed time alone,
// cannot authorize a purchase. The server has to confirm the browser POST too.
internal class CheckoutReturn(private val challenge: String, private val start: Long) {
    private var left = false
    private var callback = false
    fun paused() { left = true }
    fun received(tag: String?) { if (tag == challenge) callback = true }
    fun eligible(active: Boolean, now: Long): Boolean {
        if (now - start !in 0L until 120_000L) throw IOException("Checkout expired")
        return active && (left || callback)
    }
    suspend fun awaitReceipt(active: () -> Boolean, clock: () -> Long, check: suspend () -> Boolean,
                             wait: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) }) {
        var backoff = 250L
        while (true) {
            if (eligible(active(), clock())) {
                val ready = check()
                if (ready && eligible(active(), clock())) return
                wait(backoff)
                backoff = minOf(4000L, backoff * 2)
            } else wait(120L)
        }
    }
}

object Purchase {
    lateinit var service: PurchaseService; private set
    lateinit var prefs: SecureStore; private set

    private var activity = java.lang.ref.WeakReference<android.app.Activity>(null)
    fun foreground(owner: android.app.Activity) { activity = java.lang.ref.WeakReference(owner) }
    private var waiting: CheckoutReturn? = null
    fun checkoutReturned(tag: String?) { waiting?.received(tag) }
    fun background(owner: android.app.Activity) {
        if (activity.get() === owner) {
            waiting?.paused()
            activity.clear()
        }
    }

    private suspend fun fromBrowser(device: String): String? = withContext(Dispatchers.Main.immediate) {
        val owner = activity.get() ?: throw IOException("Checkout not in foreground")
        if (com.adriano.lumemusic.link.LumeLink.isTvDevice(owner)) return@withContext null
        fun hex(data: ByteArray) = data.joinToString("") { "%02x".format(it) }
        val secret = hex(ByteArray(32).also { java.security.SecureRandom().nextBytes(it) })
        val challenge = hex(MessageDigest.getInstance("SHA-256")
            .digest("lume.music.pix.v1:$secret:$device".toByteArray(Charsets.UTF_8)))
        val uri = android.net.Uri.parse("https://lume-music-enq.pages.dev/continuar#$challenge")
        if (waiting != null) throw IOException("Checkout already running")
        val gate = CheckoutReturn(challenge, android.os.SystemClock.elapsedRealtime())
        waiting = gate
        try {
            owner.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
                .addCategory(android.content.Intent.CATEGORY_BROWSABLE))
            gate.awaitReceipt({ activity.get() != null }, { android.os.SystemClock.elapsedRealtime() },
                { service.browserReady(device, secret) })
            secret
        } catch (e: android.content.ActivityNotFoundException) { throw IOException("Browser unavailable",e) }
          catch (e: SecurityException) { throw IOException("Browser unavailable",e) }
        finally { if (waiting === gate) waiting = null }
    }

    fun init(app: Context, http: AccessHttp) {
        if (::service.isInitialized) return
        prefs = PrefsStore(app, "lume_purchase")
        service = PurchaseService(http, prefs, Access.service).also { it.browserOrigin = ::fromBrowser }
    }
}
