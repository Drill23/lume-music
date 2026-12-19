package com.adriano.lumemusic.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import android.webkit.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.luminance
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.adriano.lumemusic.R
import com.adriano.lumemusic.audio.*
import com.adriano.lumemusic.data.*
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

@Composable
fun StudioIntro() {
    var visible by remember { mutableStateOf(LibraryStore.introEnabled) }
    if (!visible || !android.animation.ValueAnimator.areAnimatorsEnabled()) return
    val progress = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, androidx.compose.animation.core.tween(1100, easing = androidx.compose.animation.core.LinearEasing))
        visible = false
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = ((1-progress.value)*6.36f).coerceIn(0f,1f) }
        .background(Color.White).clickable { visible = false }, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(138.dp), contentAlignment=Alignment.Center) {
                androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                    repeat(3) { i ->
                        val q = ((progress.value*1.4f-.16f-i*.08f)/.8f).coerceIn(0f,1f)
                        val r = size.width*(.1f+.83f*(1-(1-q)*(1-q)))
                        drawCircle(Color.Black.copy(.3f*(1-q)),r,style=androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                    }
                }
                Image(painterResource(R.drawable.lume_note),null,Modifier.fillMaxSize().graphicsLayer {
                    val t=(progress.value*1.4f/.74f).coerceIn(0f,1f)
                    val lift=sin(t*PI).toFloat()
                    rotationZ=-17f*(1-t)+12f*lift
                    scaleX=.8f+.2f*t+.14f*lift;scaleY=scaleX
                    translationY=(16f*(1-t)-12f*lift).dp.toPx()
                }.drawWithContent {
                    val top=size.height*(1f-(progress.value*3.6f).coerceIn(0f,1f))
                    clipRect(top=top) { this@drawWithContent.drawContent() }
                })
            }
            Spacer(Modifier.height(14.dp))
            Text("Lume Music",color=Color.Black,fontSize=32.sp,letterSpacing=(-1).sp,fontWeight=FontWeight.Bold,
                modifier=Modifier.graphicsLayer {
                    val t=((progress.value*1.4f-.42f)/.42f).coerceIn(0f,1f)
                    alpha=1f-(1-t)*(1-t); translationY=(14f*(1-alpha)).dp.toPx()
                })
        }
    }
}

/** Status and navigation bar icons that stay readable over the player; restored when it closes. */
@Composable
fun PlayerSystemBars(lightIcons: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(view, lightIcons) {
        var ctx = view.context
        while (ctx is android.content.ContextWrapper && ctx !is android.app.Activity) ctx = ctx.baseContext
        val window = (ctx as? android.app.Activity)?.window
        val bars = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        val oldStatus = bars?.isAppearanceLightStatusBars
        val oldNavigation = bars?.isAppearanceLightNavigationBars
        bars?.isAppearanceLightStatusBars = lightIcons
        bars?.isAppearanceLightNavigationBars = lightIcons
        onDispose {
            if (oldStatus != null) bars.isAppearanceLightStatusBars = oldStatus
            if (oldNavigation != null) bars.isAppearanceLightNavigationBars = oldNavigation
        }
    }
}

@Composable
@SuppressLint("SetJavaScriptEnabled")
fun StudioPlayer(tv: Boolean, close: () -> Unit, classic: () -> Unit, carStage: Int? = null, openScenes: Boolean = false) {
    val exit by rememberUpdatedState(close)
    val fallback by rememberUpdatedState(classic)
    var bridge by remember { mutableStateOf<StudioBridge?>(null) }
    var createPlayer by remember { mutableStateOf(!tv) }
    var hasFrame by remember { mutableStateOf(!tv) }
    BackHandler(enabled = carStage == null) {
        if (!hasFrame) exit()
        else bridge?.web?.evaluateJavascript("window.lumeBack && lumeBack()",null) ?: exit()
    }
    // Paint the current track before the first cold start of the system WebView.
    LaunchedEffect(tv) {
        if (tv) {
            withFrameNanos { }
            withFrameNanos { }
            createPlayer = true
        }
    }
    // Phone: the page reaches every edge and receives the camera, status bar and gesture
    // areas in CSS pixels, so the art and controls stay clear of them without black bands.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
    val safe = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val insets = if (tv) "" else {
        fun css(px: Int) = (px / density.density).roundToInt()
        "--st:${css(safe.getTop(density))}px;--sr:${css(safe.getRight(density, direction))}px;" +
            "--sb:${css(safe.getBottom(density))}px;--sl:${css(safe.getLeft(density, direction))}px"
    }
    LaunchedEffect(insets, bridge) { bridge?.setInsets(insets) }
    val lightPage = !com.adriano.lumemusic.ui.theme.LocalDark.current
    SideEffect { bridge?.lightPage = lightPage }
    if (!tv && carStage == null) PlayerSystemBars(lightPage)
    val studioBgColor = if (lightPage) Color(0xFFEEF5F7) else Color(0xFF0B0F1A)
    Box(Modifier.fillMaxSize().background(studioBgColor)) {
    if (createPlayer) {

    AndroidView(modifier = Modifier.fillMaxSize().background(studioBgColor),
        factory = { context ->
            val web = WebView(context)
            web.layoutParams = android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
            val b = StudioBridge(web,tv,{ exit() },{ fallback() },{ hasFrame=true },openScenes)
            b.carStage = carStage
            if (carStage != null) {
                web.isFocusable = false
                web.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
            b.lightPage = lightPage
            bridge = b
            web.setBackgroundColor(if (lightPage) 0xFFEEF5F7.toInt() else 0xFF0B0F1A.toInt())
            val renderer = context.getSharedPreferences("studio8", Context.MODE_PRIVATE)
            val build = com.adriano.lumemusic.BuildConfig.VERSION_CODE
            if (renderer.getInt("rendererBuild",0) != build) {
                runCatching { web.clearCache(true) }.onSuccess {
                    renderer.edit().putInt("rendererBuild",build).apply()
                }
            }
            web.settings.apply {
                allowFileAccess = false
                allowContentAccess = false
                javaScriptEnabled = true
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            }
            web.webViewClient = object : WebViewClient() {
                // Same-origin local materials for Canvas and WebGL. File access remains disabled.
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): android.webkit.WebResourceResponse? {
                    val url = request.url
                    if (url.host != "studio.lume.invalid" || url.scheme != "https") return null
                    val file = when (val path = url.path) {
                        "/palcos/prisma.jpg", "/palcos/koi.jpg", "/palcos/medusa.png",
                        "/palcos/betta.jpg", "/palcos/iris.jpg" -> path.removePrefix("/")
                        else -> return null
                    }
                    val mime = if (file.endsWith(".png")) "image/png" else "image/jpeg"
                    return runCatching {
                        android.webkit.WebResourceResponse(mime, null, context.assets.open("i18n/$file"))
                    }.getOrNull()
                }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                override fun onPageFinished(view: WebView, url: String) { if (tv) {
                    view.requestFocus()
                    view.postDelayed({ if (view.isAttachedToWindow) view.evaluateJavascript(
                        "if(!sheet) document.getElementById('play').focus({preventScroll:true})", null) }, 230)
                } }
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    b.stop()
                    fallback()
                    return true
                }
            }
            web.addJavascriptInterface(b,"LumeNative")
            if (tv) web.setOnKeyListener { _,code,e ->
                val key = when(code) {
                    KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER -> "Enter"
                    KeyEvent.KEYCODE_DPAD_UP -> "ArrowUp"
                    KeyEvent.KEYCODE_DPAD_DOWN -> "ArrowDown"
                    KeyEvent.KEYCODE_DPAD_LEFT -> "ArrowLeft"
                    KeyEvent.KEYCODE_DPAD_RIGHT -> "ArrowRight"
                    else -> return@setOnKeyListener false
                }
                if (e.action == KeyEvent.ACTION_DOWN && (e.repeatCount==0 || key!="Enter"))
                    web.evaluateJavascript("window.lumeKey && lumeKey('$key')",null)
                true
            }
            val html = runCatching { context.assets.open("i18n/studio.html").bufferedReader().use { it.readText() } }.getOrNull()
            // WebView on Fire OS may report zero CSS viewport height during the Compose transition.
            // Resolve viewport lengths from the laid-out fixed shell, including when the screen rotates.
            val template = if (!tv) html else html
                ?.replace("<body>", """<body class="awaiting">
                  <style>
                  /* D-pad focus uses contrast instead of moving the control. */
                  .tv button:focus,.tv input:focus,.tv button:active{transform:none}
                  .tv.panorama #frame{transform:none!important}
                  .tv.panorama.album #frame{transform:translateX(-15%) scale(.9)!important}
                  .tv.panorama #verse{height:2.64em}
                  .tv.panorama #verse[hidden]{display:block!important;visibility:hidden}
                  .tv.panorama.cinema #verse{height:4em}
                  .awaiting #shell{opacity:0;pointer-events:none}
                  .awaiting:before{content:"Lume Music";position:fixed;inset:0;display:grid;place-items:center;
                    font:600 18px sans-serif;background:${if (lightPage) "linear-gradient(115deg,#F7F8FF,#D4E6F6)" else "linear-gradient(115deg,#0B0F1A,#152038)"};color:${if (lightPage) "#172E4D" else "#F4F7FC"}}
                  </style>""")
                ?.replace("renderState(s);if(initialFocus", "renderState(s);if(s.title!=null)body.classList.remove('awaiting');if(initialFocus")
            val page = template?.replace("</body>", """
                <script>
                (() => {
                  if(document.body.classList.contains('awaiting')){
                    setTimeout(()=>{if(document.body.classList.contains('awaiting'))cmd('classic')},6000)
                  }
                  const source = document.querySelector('style').textContent;
                  const node = document.createElement('style');
                  document.head.appendChild(node);
                  const shell = document.getElementById('shell');
                  let size='';
                  function measure() {
                    let w=shell.clientWidth,h=shell.clientHeight;
                    if(!w||!h||size===w+'x'+h)return;
                    size=w+'x'+h;
                    // Treat CSS URLs as atomic. Base64 in the bundled font and artwork may contain
                    // digit + vh/vw sequences that are not lengths. Never rewrite them on resize.
                    node.textContent=source.replace(/url\(\s*(?:"[^"]*"|'[^']*'|[^)]*)\s*\)|(-?[0-9]*[.]?[0-9]+)(vh|vmin|vw)\b/g,
                      (token,n,u)=>u?Number(n)*(u==='vh'?h:u==='vw'?w:Math.min(w,h))/100+'px':token);
                    requestAnimationFrame(()=>{landscape();resize();draw()})
                  }
                  if(window.ResizeObserver)new ResizeObserver(measure).observe(shell);
                  window.addEventListener('resize',measure);
                  requestAnimationFrame(measure);
                  setTimeout(measure,500)
                })()
                </script></body>""")
            if (page != null) web.loadDataWithBaseURL("https://studio.lume.invalid/", page, "text/html", "UTF-8", null)
            runCatching {
                web.onResume()
                web.resumeTimers()
            }
            web
        })
    LaunchedEffect(bridge) { delay(6000); if (bridge?.ready != true || !hasFrame) fallback() }
    }
    if (!hasFrame) {
        val tr = AudioPlayer.currentTrack
        val splashBg = if (lightPage) Brush.horizontalGradient(listOf(Color(0xFFF7F8FF), Color(0xFFE1F0FA), Color(0xFFCCDFF1)))
        else Brush.horizontalGradient(listOf(Color(0xFF0B0F1A), Color(0xFF131C30), Color(0xFF090D16)))
        val splashAccent = if (lightPage) Color(0xFFB22E63) else Color(0xFFFF6BA0)
        val splashInk = if (lightPage) Color(0xFF172E4D) else Color(0xFFF4F7FC)
        val splashMuted = if (lightPage) Color(0xFF455C71) else Color(0xFF9FB2C8)
        Row(Modifier.fillMaxSize().background(splashBg)
            .padding(horizontal=58.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(34.dp)) {
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                TvText("L U M E   M U S I C",15f,FontWeight.Bold,splashAccent)
                TvText(tr?.title.orEmpty(),40f,FontWeight.ExtraBold,splashInk,Modifier.fillMaxWidth(),maxLines=2)
                TvText(tr?.artist.orEmpty(),24f,FontWeight.Medium,splashMuted,Modifier.fillMaxWidth())
            }
            if (tr!=null) com.adriano.lumemusic.ui.ArtworkImage(
                AudioPlayer.currentArtwork.ifEmpty { tr.artworkURL },Modifier.size(258.dp),18.dp,sizePx=520)
        }
    }
    }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                bridge?.takeIf { !it.closed }?.let { b ->
                    runCatching {
                        b.web.onResume()
                        b.web.resumeTimers()
                        b.web.evaluateJavascript("window.lumeWake&&lumeWake()", null)
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(Unit) {
        AudioSpectrum.acquire()
        onDispose {
            AudioSpectrum.release()
            bridge?.apply { stop(); web.removeJavascriptInterface("LumeNative"); web.destroy() }
        }
    }
}

private class StudioBridge(val web: WebView,val tv: Boolean,val close: () -> Unit,val classic: () -> Unit,val firstFrame: () -> Unit,var openScenes: Boolean = false) : Runnable {
    val p = AudioPlayer
    val store = LibraryStore
    val prefs = web.context.getSharedPreferences("studio8", Context.MODE_PRIVATE)
    private val power = web.context.getSystemService(android.os.PowerManager::class.java)
    private val small = web.context.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true
    private var solid = false
    private var eco = false
    private var sampled = -10000L
    var ready = false
    var carStage: Int? = null
    var closed = false
    var key = ""
    var oldQueue = ""
    var queueRev = 0
    private var coverRevision = -1L
    private var lastLyrics: com.adriano.lumemusic.data.LyricsBundle? = null
    private var lastOffset = Double.NaN
    private var lastQueue: List<com.adriano.lumemusic.data.Track>? = null
    private var lastIndex = -1
    var ticks = 0
    var pending = false
    private var requestedFrame = false
    var lightPage = false
    private var insets = ""
    fun stop() { closed = true; web.removeCallbacks(this) }
    fun setInsets(css: String) { insets = css; if (ready) applyInsets() }
    private fun applyInsets() {
        if (insets.isNotEmpty() && !closed) web.evaluateJavascript(
            "document.documentElement.style.cssText='$insets';window.dispatchEvent(new Event('resize'))", null)
    }

    @JavascriptInterface fun send(raw: String) {
        if (raw.length > 2048) return
        web.post {
            if (closed) return@post
            val msg = runCatching { JSONObject(raw) }.getOrNull() ?: return@post
            val a = msg.optString("arg")
            val i = a.toIntOrNull() ?: -2
            ticks = 0
            if (!tv && msg.optString("name") in listOf("love","prefs","play","next","prev"))
                web.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            when (msg.optString("name")) {
                "ready" -> if (!ready) { ready=true; PlayerHolder.travel = prefs.getBoolean("travel",false); applyInsets(); run() }
                "close" -> close()
                "classic" -> classic()
                "prefs" -> { prefs.edit().putString("view",a).apply() }
                "prev" -> p.previousTrack()
                "next" -> p.nextTrack()
                "play" -> p.togglePlayPause()
                "random" -> p.shuffleEnabled = !p.shuffleEnabled
                "repeat" -> p.repeatMode = p.repeatMode.next
                "love" -> p.currentTrack?.let { store.toggleFavorite(it) }
                "seek" -> a.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { p.seek(it.coerceIn(0.0,max(0.0,PlaybackClock.duration))) }
                "jump" -> {
                    if (lastQueue === p.queue && lastIndex == p.currentIndex && i > lastIndex && i <= lastIndex + 40)
                        p.jumpToQueueIndex(i)
                    else oldQueue = ""
                }
                "remove", "move", "queueNext", "queueList" -> {
                    val args = a.split(",")
                    if (args.size != 3) return@post
                    val from = args[0].toIntOrNull() ?: return@post
                    val to = args[1].toIntOrNull() ?: return@post
                    val range = (p.currentIndex+1).coerceAtLeast(0) until min(p.currentIndex+41,p.queue.size)
                    val signature = p.currentIndex.toString()+range.joinToString("|") { p.queue[it].id }
                    val valid = args[2].toIntOrNull() == queueRev && signature == oldQueue
                    oldQueue = ""
                    if (valid && from in range && to in range) {
                        if (msg.optString("name") == "queueNext") p.playNextInQueue(p.queue[from])
                        else if (msg.optString("name") == "queueList" && p.queue[from].sourceService!="Radio") com.adriano.lumemusic.ui.AppModel.playlistPickerTrack=p.queue[from]
                        else if (msg.optString("name") == "remove") p.removeFromQueue(from)
                        else if (from != to) p.moveQueue(from, to)
                        if (!tv) web.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    }
                }
                "eq" -> a.split(",").mapNotNull { it.toFloatOrNull() }.filter { abs(it)<=12 }.takeIf { it.size==5 }?.let { p.applyCustomEQ(it) }
                "fade" -> if (i in listOf(-1,0,3,6,9)) { store.crossfadeSeconds = i.toDouble(); p.refreshAudioPrefs() }
                "timer" -> SleepTimerOption.entries.firstOrNull { it.minutes == i }?.let { p.setSleepTimer(it) }
                "travel" -> { PlayerHolder.travel=i==1; prefs.edit().putBoolean("travel",i==1).apply() }
                "share" -> p.currentTrack?.let { track ->
                    val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,track.title+" • "+track.artist+" — Lume Music")
                    runCatching { web.context.startActivity(Intent.createChooser(share,null)) }
                }
            }
        }
    }
    override fun run() {
        if (closed) return
        val active = web.isShown && web.hasWindowFocus()
        web.postDelayed(this,if (!active || !p.isPlaying) 400L else if (tv || PlayerHolder.travel) 180L else 110L)
        if (!active || pending) return
        val t = p.currentTrack ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - sampled >= 3000) {
            sampled = now
            solid = com.adriano.lumemusic.ui.theme.opaqueGlass(web.context)
            eco = small || power?.isPowerSaveMode == true ||
                (android.os.Build.VERSION.SDK_INT >= 29 && (power?.currentThermalStatus ?: 0) >= 2)
        }
        val data = JSONObject().put("lang",com.adriano.lumemusic.i18n.Lang.resolved)
            .put("appearance", if (lightPage) "light" else "dark")
            .put("opaque",solid).put("reduced",!android.animation.ValueAnimator.areAnimatorsEnabled())
            .put("lowPower",eco).put("time",PlaybackClock.currentTime.takeIf { it.isFinite() } ?: 0.0)
            .put("duration",PlaybackClock.duration.takeIf { it.isFinite() && it>0 } ?: 0.0)
            .put("buffer",PlayerHolder.player.bufferedPosition.coerceAtLeast(0)/1000.0)
            .put("queueLoading",p.radioLoading)
            .put("playing",p.isPlaying).put("loading",p.isLoading).put("liked",t.id in store.favoriteIds)
            .put("shuffle",p.shuffleEnabled).put("repeat",p.repeatMode != RepeatMode.OFF)
            .put("eq",JSONArray(store.effectiveEQGains)).put("xf",store.crossfadeSeconds)
            .put("sleep",p.sleepTimerOption.minutes).put("quality",p.currentBitrateLabel)
        if (p.isPlaying && AudioSpectrum.isLive) data.put("bands",JSONArray(AudioSpectrum.bands.toList())).put("level",AudioSpectrum.level)
        val next = t.id+"|"+p.currentArtwork
        if (key != next) {
            if (key.isEmpty()) {
                data.put("prefs",prefs.getString("view",""))
                if (openScenes) { data.put("openScenes", true); openScenes = false }
            }
            key=next; ticks=0; lastOffset=Double.NaN
            data.put("tv",tv).put("id",t.id).put("title",t.title).put("artist",t.artist).put("album",t.album)
                .put("source",t.sourceService).put("art",OfflineReserve.cover(t)?.web ?: p.currentArtwork.ifEmpty { t.artworkURL })
                .put("local",t.deviceAudio || store.isDownloaded(t)).put("live",t.sourceService=="Radio")
        }
        if (ticks++ % 5 == 0) {
            if (lastQueue !== p.queue || lastIndex != p.currentIndex || oldQueue.isEmpty() || coverRevision != OfflineReserve.coverRevision) {
                lastQueue = p.queue
                lastIndex = p.currentIndex
                val q = (p.currentIndex+1).coerceAtLeast(0) until min(p.currentIndex+41,p.queue.size)
                val signature = p.currentIndex.toString()+q.joinToString("|") { p.queue[it].id }
                coverRevision = OfflineReserve.coverRevision
                oldQueue = signature
                data.put("queueRev", ++queueRev)
                data.put("queue", JSONArray(q.map { i -> p.queue[i].let { JSONArray(listOf(i,it.title,it.artist,OfflineReserve.cover(it)?.thumbnail ?: it.artworkURL)) } }))
            }
            val l = p.lyrics
            val delta = store.lyricsOffset(t.id)
            if (lastLyrics !== l || delta != lastOffset) {
                lastLyrics = l
                lastOffset = delta
                data.put("lines",JSONArray(l?.lines.orEmpty().map { JSONArray(listOf(it.time-delta,it.text,it.translated.orEmpty())) })).put("synced",l?.synced==true)
            }
        }
        pending = true
        carStage?.let { data.put("carStage", it) } ?: store.stage?.let {
            data.put("stage",JSONObject().put("mode",it.mode).put("at",it.at))
        }
        web.evaluateJavascript("window.lume("+data.toString()+")") {
            pending=false
            if (tv && !closed && !requestedFrame) {
                requestedFrame=true
                web.postVisualStateCallback(1L,object : WebView.VisualStateCallback() {
                    override fun onComplete(requestId: Long) { if (!closed) firstFrame() }
                })
            }
        }
    }
}
