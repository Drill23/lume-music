package com.adriano.lumemusic.link

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.adriano.lumemusic.BuildConfig
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.audio.PlaybackClock
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.MusicPlaylist
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.i18n.L
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

internal class CloudIdentity(val token:String, val device:String?=null, val peers:List<String>?=null)
@Serializable internal data class SharedPlaylist(val name:String,val tracks:List<Track>)
@Serializable private data class CloudResult(val ok:Boolean=false, val revision:Long=0, val library:CloudDocument?=null, val tick:CloudTick?=null,
    val key:String?=null, val playlist:SharedPlaylist?=null, val unchanged:Boolean=false, val disconnected:Boolean=false)
internal class LibraryIssue(val text:String):Exception(text)

internal object CloudLibrary {
    private const val ROOT="https://lume-music-painel.adriano-s-almeida.chatgpt.site/api/"
    private val http by lazy { OkHttpClient.Builder().callTimeout(22,TimeUnit.SECONDS).connectTimeout(6,TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build() }
    val json=Json { ignoreUnknownKeys=true; encodeDefaults=true; explicitNulls=false; coerceInputValues=true }
    private val edits=Channel<Unit>(Channel.CONFLATED)
    fun changed(){ edits.trySend(Unit) }
    private var lastOwner:String?=null
    private var revision=0L
    private var accepted:LibraryProjection?=null
    private var lastPosition:Pair<String?,Long>?=null
    var status by mutableStateOf("")
        private set
    private fun identity(context:Context):CloudIdentity {
        if(LibraryStore.offlineMode) throw LibraryIssue(L("Conecte o Lume Music à internet."))
        return LumeLink.libraryIdentity(context) ?: throw LibraryIssue(L("Abra o Lume Music atualizado no celular para validar a conta."))
    }
    private suspend fun send(path:String,who:CloudIdentity?,body:JsonObjectBuilder.()->Unit):CloudResult = withContext(Dispatchers.IO) {
        val raw=buildJsonObject {
            if(who?.device!=null){
                put("device",who.device);put("platform","android");put("app",BuildConfig.VERSION_NAME)
                who.peers?.let { put("peers",JsonArray(it.map { v->JsonPrimitive(v) })) }
            }
            body()
        }.toString()
        if (raw.toByteArray().size>8_100_000) throw LibraryIssue(L("A lista ultrapassa o limite. Os dados locais estão salvos."))
        val req=Request.Builder().url(ROOT+path).apply { if(who!=null) header("Authorization","Bearer "+who.token) }
            .post(raw.toRequestBody("application/json".toMediaType())).build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw LibraryIssue(when(r.code) {
                401,403 -> L("Abra o Lume Music atualizado no celular para validar a conta.")
                404 -> if(path=="playlists/read") L("Link expirado, cancelado ou inválido.") else L("Recurso indisponível nesta versão do servidor.")
                413 -> L("A lista ultrapassa o limite. Os dados locais estão salvos.")
                429 -> if(path=="library/sync") L("Muitas alterações. A sincronização será retomada em breve.") else L("Limite de links atingido. Tente novamente mais tarde.")
                else -> L("Não foi possível concluir. Tente novamente.")
            })
            json.decodeFromString<CloudResult>(r.body!!.string()).also { check(it.ok) }
        }
    }
    private fun capture():LibraryProjection = with(LibraryStore) {
        val playing=AudioPlayer.isPlaying
        val local=AudioPlayer.currentTrack?.let {
            LumeLinkPlaybackTransfer(currentTrack=it,currentTime=PlaybackClock.currentTime,isPlaying=playing)
        }
        val playback=accountPlayback(local,cloudResume(),linkListenedAt,historyClearedAt)
        LibraryProjection(tracksById,playlists,deletedPlaylists,favoriteIds,recentIds,followedArtists,savedAlbums,
            playCounts,totalListeningSeconds,if(playing) editClock(linkListenedAt,historyClearedAt) else linkListenedAt,playback,cloudMarks,historyClearedAt,cloudPrefs)
    }
    private fun position(v:LibraryProjection)=v.playback?.let { it.currentTrack?.id to (it.currentTime.toLong()/20) }
    private val exchangeLock=Mutex()
    private val appScope by lazy { CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate) }
    private var closing:Job?=null
    fun onBackground(context:Context) {
        if(LibraryStore.offlineMode || closing?.isActive==true)return
        val app=context.applicationContext
        val who=LumeLink.libraryIdentity(app) ?: return
        val view=capture()
        if (lastOwner==who.token && accepted==view.identity() && !AudioPlayer.isPlaying) return
        // A short pending debounce must not strand a new playlist when the user switches apps.
        closing=appScope.launch {
            try {
                withTimeoutOrNull(23_000L) {
                    if (LumeLink.libraryIdentity(app)?.token==who.token) exchange(app,flush=true)
                }
            } catch(e:CancellationException) {throw e}
              catch(_:Exception){status=L("Sincronização pendente. Vamos tentar de novo.")}
        }
    }
    private suspend fun exchange(context:Context,flush:Boolean=false) = exchangeLock.withLock {
        val who=identity(context)
        if(lastOwner!=who.token) {
            revision=0;accepted=null;lastPosition=null;lastOwner=who.token
        }
        val snapshot=capture()
        val pos=position(snapshot)
        val playing=AudioPlayer.isPlaying
        val upload=snapshot.identity()!=accepted || (playing && pos?.first!=lastPosition?.first)
        val tick=if(!upload && playing && (flush || pos!=lastPosition))
            snapshot.playback?.let { pb->pb.currentTrack?.takeIf { it.canSync() }?.let {
                CloudTick(it.id,snapshot.listenedAt,pb.currentTime.coerceIn(0.0,86400.0))
            } } else null
        val base=revision
        val reply=send("library/sync",who) {
            put("v",1);put("revision",base)
            if(upload) put("library",json.encodeToJsonElement(snapshot.document()))
            else if(tick!=null) put("tick",json.encodeToJsonElement(tick))
        }
        currentCoroutineContext().ensureActive()
        if(identity(context).token!=who.token) { changed();return@withLock }
        if(snapshot.identity()!=capture().identity()) { changed();return@withLock }
        reply.library?.let { doc->
            LibraryStore.importFromLumeLink(doc.favorites,doc.recentTracks,doc.playlists,doc.followedArtists,
                doc.savedAlbums,doc.playCounts,doc.totalListeningSeconds,doc.playlistTracks,doc.deletedPlaylists,
                doc.listenedAt,doc.playback,edits=doc.marks,canonical=true,clearedAt=doc.historyClearedAt,prefs=doc.prefs)
            val final=capture()
            accepted=final.identity()
            lastPosition=position(final)
        }
        if(reply.library==null) {
            if(upload && reply.unchanged) { accepted=snapshot.identity();lastPosition=pos }
            reply.tick?.let { LibraryStore.receiveTick(it) }
            if(tick!=null) lastPosition=pos
        }
        if(reply.revision==0L) accepted=null
        revision=reply.revision
        status=L("Biblioteca sincronizada com a conta.")
    }
    suspend fun monitor(context:Context) {
        // Retry the full durable snapshot on the first foreground exchange after a process restart.
        while(currentCoroutineContext().isActive) {
            try { exchange(context) }
            catch(e:CancellationException){throw e}
            catch(e:Exception) { status=(e as? LibraryIssue)?.text ?: L("Sincronização pendente. Vamos tentar de novo.") }
            if(withTimeoutOrNull(20_000L){edits.receive()}!=null) {
                delay(550)
                edits.tryReceive()
            }
        }
    }
    suspend fun disconnect(context:Context) = exchangeLock.withLock {
        val who=identity(context)
        LumeLink.disconnect(context) { hashes ->
            val result=send("library/disconnect",who) {
                put("peers",JsonArray(emptyList()))
                put("retired",JsonArray(hashes.map { JsonPrimitive(it) }))
            }
            result.disconnected && identity(context).token==who.token
        }
    }
    suspend fun publish(context:Context,p:MusicPlaylist):String {
        val who=identity(context)
        val catalog=LibraryStore.tracksById
        val response=send("playlists/share",who) {
            val tracks=publicTracks(p.trackIds,catalog)
            if(tracks.isEmpty())throw LibraryIssue(L("Só é possível compartilhar músicas do catálogo."))
            put("playlistId",p.id);put("name",p.name);put("tracks",json.encodeToJsonElement(tracks))
        }
        check(identity(context).token==who.token)
        val link=PlaylistLinks.url(checkNotNull(response.key))
        check(PlaylistLinks.keyOf(link)!=null)
        return link
    }
    suspend fun revoke(context:Context,id:String) {
        val who=identity(context)
        send("playlists/revoke",who) {put("playlistId",id)}
        check(identity(context).token==who.token)
    }
    suspend fun read(key:String):SharedPlaylist {
        if(LibraryStore.offlineMode)throw LibraryIssue(L("Conecte o Lume Music à internet."))
        val result=send("playlists/read",null) { put("key",key) }
        return checkNotNull(result.playlist).also { check(it.tracks.isNotEmpty() && it.tracks.all { t->t.canSync() }) }
    }
    fun importCopy(p:SharedPlaylist,alsoFavorite:Boolean):MusicPlaylist {
        val ids=p.tracks.map { it.id }.distinct()
        val match=LibraryStore.playlists.firstOrNull { it.name==p.name && it.trackIds==ids }
        val result=match ?: LibraryStore.createPlaylist(p.name,sourceBadge="Lume Music",tracks=p.tracks)
        if(alsoFavorite) LibraryStore.addFavorites(p.tracks)
        changed()
        return result
    }
}
