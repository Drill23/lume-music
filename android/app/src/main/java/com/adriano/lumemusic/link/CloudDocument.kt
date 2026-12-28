package com.adriano.lumemusic.link

import com.adriano.lumemusic.data.*
import kotlinx.serialization.Serializable

/** Device clocks can differ by five minutes. Only advance a local edit, never a replay. */
internal fun editClock(vararg previous:Long,now:Long=System.currentTimeMillis()):Long {
    val limit=now+300_000L
    val old=previous.maxOrNull() ?: 0L
    return maxOf(now,minOf(old,limit-1)+1)
}

internal fun publicTracks(ids:List<String>,catalog:Map<String,Track>) =
    ids.asSequence().distinct().mapNotNull { catalog[it] }.filter { it.canSync() }.map { it.catalog(true) }.toList()

/** The clock from a newer device must travel with its own track, never with the paused local queue. */
internal fun accountPlayback(
    local: LumeLinkPlaybackTransfer?, remote: LumeLinkPlaybackTransfer?, listened: Long, cleared: Long
): LumeLinkPlaybackTransfer? = when {
    cleared > 0L && listened <= cleared -> null
    local?.isPlaying == true -> local
    else -> remote ?: local
}

/** Reorder only shared items. Unsent lists and the LAN download mirror keep their local slots. */
internal fun <T : Any> List<T>.inAccountOrder(ids: List<String>, key: (T) -> String): List<T> {
    if (size < 2 || ids.size < 2) return this
    val shared = ids.toCollection(linkedSetOf())
    val byId = associateBy(key)
    val ordered = shared.mapNotNull { byId[it] }
    if (ordered.size != count { key(it) in shared }) return this
    var index = 0
    return map { if (key(it) in shared) ordered[index++] else it }
}

@Serializable
data class CloudMark(val kind:String, val id:String, val at:Long, val removed:Boolean, val list:String?=null,val name:String?=null) {
    val key get() = Triple(kind, list, if (kind=="artist") id.lowercase() else id)
}

/** Keep explicit removals across retries, also when an older LAN peer sends its stale snapshot. */
class CloudEdits(local:List<CloudMark>, incoming:List<CloudMark>) {
    private val latest = LinkedHashMap<Triple<String,String?,String>,CloudMark>()
    init {
        for (m in local.asSequence()+incoming.asSequence()) {
            val old=latest[m.key]
            if (old==null || m.at>old.at || (m.at==old.at && (m.removed || m.kind=="rename"))) latest[m.key]=m
        }
    }
    val marks get()=latest.values.toList()
    private val tracks by lazy { latest.values.filter { it.kind=="track" }.groupBy { it.list } }
    fun removed(kind:String,id:String) = latest[CloudMark(kind,id,0,true).key]?.removed==true
    fun playlist(p:MusicPlaylist,catalog:Map<String,Track>):MusicPlaylist {
        val name=latest[Triple("rename",null,p.id)]?.name?.takeIf { it.isNotBlank() } ?: p.name
        val edits=tracks[p.id] ?: return if(name==p.name) p else p.copy(name=name)
        val ids=p.trackIds.toMutableSet()
        for (m in edits) {
            if (m.removed) ids.remove(m.id)
            else if (catalog.containsKey(m.id)) ids.add(m.id)
        }
        return p.copy(trackIds=ids.toList(),name=name)
    }
}

private val unsafe = Regex("""^(?:device_|files_|ipod_|radio:|podcast:|ipod-library:|content:|file:|https?:|/|[a-z]:\\|__proto__$|prototype$|constructor$)""",RegexOption.IGNORE_CASE)
private val artwork = Regex("""^https://(?:[a-z0-9-]+\.)*(?:ytimg\.com|googleusercontent\.com|ggpht\.com|dzcdn\.net|mzstatic\.com|scdn\.co|spotifycdn\.com|deezer\.com)/""",RegexOption.IGNORE_CASE)
private val youtube = Regex("[a-zA-Z0-9_-]{11}")
private val privateServices=setOf("aparelho","arquivos","radio","podcast","local")
private const val MIRROR="lume_link_downloads"
internal fun safeCatalogId(id:String)=id.isNotBlank() && id.length<=512 && !unsafe.containsMatchIn(id) && id.none { it.code<32 }
private fun coverURL(s:String)=if (artwork.containsMatchIn(s)) s.substringBefore('?').substringBefore('#') else ""
internal fun Track.canSync()=safeCatalogId(id) && title.isNotBlank() && sourceService.lowercase() !in privateServices &&
    videoId?.startsWith("radio:")!=true && videoId?.startsWith("podcast:")!=true && videoId?.startsWith("ipod-library:")!=true
internal fun Track.catalog(public:Boolean=false) = Track(
    id=id,videoId=videoId?.takeIf { youtube.matches(it) },title=title,artist=artist,album=album,
    duration=duration.takeIf { it.isFinite() && it>=0 } ?: 0.0,artworkURL=if(public) "" else coverURL(artworkURL),
    sourceService=sourceService,isExplicit=isExplicit,
)
internal fun preservePrivate(next:MusicPlaylist, old:MusicPlaylist?, catalog:Map<String,Track>):MusicPlaylist {
    if (old==null) return next
    if (next.partial || old.partial) {
        val primary=if(next.partial && !old.partial) old else next
        val other=if(primary===next) old else next
        return primary.copy(trackIds=(primary.trackIds+other.trackIds).distinct(),updatedAt=maxOf(old.lastChange,next.lastChange))
    }
    val ids=next.trackIds.toMutableList()
    val known=ids.toHashSet()
    old.trackIds.forEachIndexed { i,id ->
        if (catalog[id]?.canSync()!=true && known.add(id)) ids.add(minOf(i,ids.size),id)
    }
    return next.copy(trackIds=ids,artworkURL=next.artworkURL.ifBlank {old.artworkURL})
}

@Serializable data class CloudTick(val id:String,val at:Long,val seconds:Double)

/** Each preference has its own edit clock. Defaults from an empty installation have no priority. */
@Serializable data class CloudPrefs(val name:Name?=null,val fade:Fade?=null,val sound:Sound?=null) {
    @Serializable data class Name(val value:String,val at:Long)
    @Serializable data class Fade(val value:Double,val at:Long)
    @Serializable data class Sound(val value:String,val gains:List<Float>,val at:Long)
    fun capture(raw:String,seconds:Double,profile:String,eq:List<Float>,now:Long=System.currentTimeMillis()):CloudPrefs {
        fun stamp(at:Long?,custom:Boolean)=if(at!=null) editClock(at,now=now) else if(custom) 1L else 0L
        val text=raw.trim().take(128)
        val mix=seconds.takeIf { it.isFinite() }?.coerceIn(-1.0,12.0) ?: 0.0
        val gains=List(5) { eq.getOrNull(it)?.takeIf { g->g.isFinite() }?.coerceIn(-12f,12f) ?: 0f }
        return CloudPrefs(
            if(name?.value==text) name else Name(text,stamp(name?.at,text.isNotEmpty())),
            if(fade?.value==mix) fade else Fade(mix,stamp(fade?.at,mix!=0.0)),
            if(sound?.value==profile && sound.gains==gains) sound else Sound(profile,gains,stamp(sound?.at,profile!="Natural"))
        )
    }
    fun merging(other:CloudPrefs) = CloudPrefs(
        other.name?.takeIf { it.at >= (name?.at ?: 0L) } ?: name,
        other.fade?.takeIf { it.at >= (fade?.at ?: 0L) } ?: fade,
        other.sound?.takeIf { it.at >= (sound?.at ?: 0L) && it.gains.size==5 } ?: sound,
    )
}

@Serializable
data class CloudDocument(
    val playlists:List<MusicPlaylist>,
    val deletedPlaylists:List<DeletedPlaylist> = emptyList(),
    val playlistTracks:List<Track> = emptyList(),
    val favorites:List<Track> = emptyList(),
    val followedArtists:List<String> = emptyList(),
    val savedAlbums:List<AlbumShowcase> = emptyList(),
    val recentTracks:List<Track> = emptyList(),
    val playCounts:Map<String,Int> = emptyMap(),
    val totalListeningSeconds:Double = 0.0,
    val listenedAt:Long = 0L,
    val playback:LumeLinkPlaybackTransfer? = null,
    val marks:List<CloudMark> = emptyList(),
    val historyClearedAt:Long = 0,
    val prefs:CloudPrefs = CloudPrefs(),
)

/** Immutable references captured together on Main. All projection and serialization runs off the UI thread. */
internal data class LibraryProjection(
    val catalog:Map<String,Track>,
    val playlists:List<MusicPlaylist>,
    val deleted:List<DeletedPlaylist> = emptyList(),
    val favoriteIds:List<String> = emptyList(),
    val recentIds:List<String> = emptyList(),
    val artists:List<String> = emptyList(),
    val albums:List<AlbumShowcase> = emptyList(),
    val playCounts:Map<String,Int> = emptyMap(),
    val total:Double = 0.0,
    val listenedAt:Long = 0L,
    val playback:LumeLinkPlaybackTransfer? = null,
    val marks:List<CloudMark> = emptyList(),
    val historyClearedAt:Long = 0,
    val prefs:CloudPrefs = CloudPrefs(),
) {
    fun identity() = copy(catalog=emptyMap(),playback=null,listenedAt=0L)
    fun document():CloudDocument {
        fun selected(ids:List<String>)=ids.mapNotNull { catalog[it]?.takeIf { t->t.canSync() }?.catalog() }
        val tracks=linkedMapOf<String,Track>()
        val limit=System.currentTimeMillis()+300_000L
        val lists=playlists.filter { it.id!=MIRROR }.map { p ->
            var partial=p.partial
            val ids=p.trackIds.filter { id->
                if (!safeCatalogId(id)) return@filter false
                val t=catalog[id]
                if(t==null) { partial=true; return@filter false }
                if (!t.canSync()) return@filter false
                tracks[id]=t.catalog()
                true
            }.distinct()
            p.copy(trackIds=ids,artworkURL=coverURL(p.artworkURL),
                createdAt=p.createdAt.coerceIn(1,limit),updatedAt=p.lastChange.coerceIn(1,limit),partial=partial)
        }
        val counts=playCounts.filter { (id,n) ->
            val t=catalog[id]
            if (t==null || !t.canSync() || n<=0) return@filter false
            tracks[id]=t.catalog()
            true
        }
        val resume=playback?.currentTrack?.takeIf { it.canSync() }?.let {
            tracks[it.id]=it.catalog()
            LumeLinkPlaybackTransfer(currentTrack=it.catalog(), currentTime=playback.currentTime.coerceAtLeast(0.0))
        }
        val saved=albums.filter { safeCatalogId(it.id) }.map { a ->
            AlbumShowcase(id=a.id,title=a.title,artist=a.artist,artworkURL=coverURL(a.artworkURL),year=a.year,
                genre=a.genre,releaseDate=a.releaseDate,tracks=a.tracks.filter {it.canSync()}.map {it.catalog()})
        }
        return CloudDocument(
            lists,deleted.filterNot {it.id==MIRROR}.map { it.copy(at=it.at.coerceIn(0,limit)) },tracks.values.toList(),selected(favoriteIds),artists,saved,
            selected(recentIds).take(120),counts,total,listenedAt.coerceIn(0,limit),resume,
            marks.filter { it.list!=MIRROR && (it.kind=="artist" || safeCatalogId(it.id)) }.map { it.copy(at=it.at.coerceIn(0,limit)) },historyClearedAt.coerceIn(0,limit),prefs,
        )
    }
}

object PlaylistLinks {
    private val pattern=Regex("""(?:https://lume-music-painel\.adriano-s-almeida\.chatgpt\.site/p/?#|lumemusic://playlist/)([A-Za-z0-9_-]{43})""")
    fun keyOf(raw:String)=pattern.matchEntire(raw.trim())?.groupValues?.get(1)
    fun url(key:String)="https://lume-music-painel.adriano-s-almeida.chatgpt.site/p/#"+key
}
