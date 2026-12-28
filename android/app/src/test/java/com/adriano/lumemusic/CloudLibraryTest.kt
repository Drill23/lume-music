package com.adriano.lumemusic

import com.adriano.lumemusic.data.*
import com.adriano.lumemusic.link.*
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class CloudLibraryTest {
    private val first = Track("a", title="Faixa A", artist="Teste", artworkURL="file:///private/sensitive")
    private val second = Track("b", title="Faixa B", artist="Teste", animatedArtworkURL="sensitive")
    private val local = first.copy(id="device_1", sourceService="Aparelho")
    private val list = MusicPlaylist(id="pl",name="Teste",createdAt=10,updatedAt=20,trackIds=listOf("b","device_1","a"))
    private val catalog = listOf(first,second,local).associateBy { it.id }

    @Test fun playbackReportsMatchTheClockAndRespectHistoryClear() {
        val local = LumeLinkPlaybackTransfer(currentTrack=first, currentTime=18.0)
        val newer = LumeLinkPlaybackTransfer(currentTrack=second, currentTime=39.0)
        assertEquals(newer, accountPlayback(local,newer,150,90))
        assertEquals(local, accountPlayback(local,null,150,90))
        assertEquals(first, accountPlayback(local.copy(isPlaying=true),newer,150,90)?.currentTrack)
        assertNull(accountPlayback(local,newer,90,90))
        assertNull(accountPlayback(local,null,0,90))
    }

    @Test fun accountOrderKeepsPrivateEntriesInPlace() {
        val values = listOf("old", "private", "new", "unsent")
        val remote = listOf("new", "deleted", "new", "old")
        val ordered = values.inAccountOrder(remote) { it }
        assertEquals(listOf("new", "private", "old", "unsent"), ordered)
        assertEquals(ordered, ordered.inAccountOrder(remote) { it })
    }

    @Test fun sharedPrefsAndHistoryClock() {
        val gains=listOf(0f,0f,0f,0f,0f)
        val initial=CloudPrefs().capture("Ana",0.0,"Natural",gains,15)
        assertEquals(1L,initial.name?.at)
        assertEquals(0L,initial.fade?.at)
        val changed=initial.capture("Ana",6.0,"Natural",gains,85)
        assertEquals(85L,changed.fade?.at)
        assertEquals(1L,changed.name?.at)
        val remote=initial.capture("Ana",0.0,"Personalizado",listOf(1f,0f,0f,-1f,1f),90)
        val merged=changed.merging(remote)
        assertEquals(6.0,merged.fade?.value)
        assertEquals(90L,merged.sound?.at)
        val doc=LibraryProjection(catalog,listOf(list),historyClearedAt=77,prefs=merged).document()
        val copy=CloudLibrary.json.decodeFromString<CloudDocument>(CloudLibrary.json.encodeToString(doc))
        assertEquals(77L,copy.historyClearedAt)
        assertEquals(merged,copy.prefs)
    }
    @Test fun upgradeTvOnlyAcceptsTheOriginalDeviceAndPreservesItsFile() {
        val d1=profileDigest("D1")
        val old=LumeLinkAccessTransfer(deviceId="D1",hasAccess=true)
        val paid=old.copy(isLifetime=true,lifetimeCode="CODE1")
        val initial=tvOwner(old,null,null,null)!!
        assertEquals(d1,initial.id)
        assertNull(tvOwner(paid.copy(deviceId="D2"),d1,null,null))
        assertNull(tvOwner(paid,d1,profileDigest("D2"),null))
        assertNull(tvOwner(paid,d1,d1,"OTHER"))
        for(stored in listOf(null,d1)) {
            val next=tvOwner(paid,d1,stored,null)!!
            assertEquals(profileDigest("CODE1"),next.id)
            assertEquals(d1,next.promote)
            assertEquals("library_v1.json",profileFile(next.id,d1,next.promote){ null })
        }
    }
    @Test fun persistedMobileOwnerIsolatedAndStableAcrossTokenRenewal() {
        val trial=mobileOwner("D1","TRIAL1",false,true)
        val life=mobileOwner("D1","LIFE01",true,false)
        val other=mobileOwner("D1","LIFE02",true,false)
        val temp=mobileOwner("D1","TEMP01",false,false)
        assertEquals(trial.id,life.promote)
        assertNotEquals(trial.id,mobileOwner("D2","LIFE01",true,false).promote)
        assertNotEquals(temp.id,life.promote)
        assertEquals(life.id,mobileOwner("D1","LIFE01",true,false).id)
        assertEquals("library_v1.json",profileFile(life.id,trial.id,life.promote){ null })
        assertNotEquals("library_v1.json",profileFile(other.id,life.id,null){ null })
        assertNotEquals(life.id,other.id)
        assertFalse(life.id.contains("LIFE01"))
    }
    @Test fun retiringAPeerUsesTheThreeRegisteredDigests() {
        val secret="f".repeat(64)
        val raw="""[{"host":"127.0.0.1","port":18999,"secret":"$secret"}]"""
        val hashes=LumeLink.retiredPeers(raw)
        assertEquals(listOf("library","stage","actions").map { profileDigest(it+"."+profileDigest(it+":v1:"+secret)) },hashes)
        assertEquals(hashes.take(1),LumeLink.mobileIdentity("fixture","D1",raw).peers)
        assertFalse(secret in hashes)
    }
    @Test fun libraryIdentityToleratesCorruptPreferencesWithoutRevoking() {
        for(raw in listOf("{", "not-json","[{}]", "{\"old\":1}")) {
            val identity=LumeLink.mobileIdentity("fixture","D1",raw)
            assertNotNull(identity);assertNull(identity.peers)
        }
        assertEquals(emptyList<String>(),LumeLink.mobileIdentity("fixture","D1","[]").peers)
    }
    @Test fun acceptsOnlySpecificUrls() {
        val key = "x".repeat(43)
        assertEquals(key, PlaylistLinks.keyOf(PlaylistLinks.url(key)))
        assertEquals(key, PlaylistLinks.keyOf("lumemusic://playlist/"+key))
        assertNull(PlaylistLinks.keyOf("lumemusic://playlist/"+key+"?order=1"))
        assertNull(PlaylistLinks.keyOf("https://example.com/p/#"+key))
        assertNull(PlaylistLinks.keyOf("file://playlist/"+key))
    }
    @Test fun projectionPreservesOrderAndExcludesPrivateData() {
        val data = LibraryProjection(catalog,listOf(list,list.copy(id="empty",trackIds=emptyList())),
            favoriteIds=listOf("device_1","b"), playCounts=mapOf("a" to 3, "device_1" to 1)).document()
        assertEquals(listOf("b","a"),data.playlists.first().trackIds)
        assertEquals(listOf<String>(),data.playlists.last().trackIds)
        assertEquals(listOf("b"),data.favorites.map{it.id})
        val raw = CloudLibrary.json.encodeToString(data)
        for (privateValue in listOf("device_","file:","sensitive","token","syncKey","access","downloadedTracks")) assertFalse(raw.contains(privateValue))
        assertEquals(data,CloudLibrary.json.decodeFromString<CloudDocument>(raw))
    }
    @Test fun orphanDoesNotBlockProjectionValidTracksOrOtherPlaylists() {
        val mixed=list.copy(trackIds=listOf("a","missing","b"))
        val doc=LibraryProjection(catalog,listOf(mixed,list.copy(id="second"))).document()
        assertEquals(listOf("a","b"),doc.playlists.first().trackIds)
        assertTrue(doc.playlists.first().partial)
        assertEquals(listOf("a","b"),publicTracks(mixed.trackIds,catalog).map { it.id })
        assertEquals(listOf("b","a"),doc.playlists.last().trackIds)
        val restored=preservePrivate(doc.playlists.first(),mixed,catalog)
        assertEquals(mixed.trackIds,restored.trackIds)
        assertTrue(LibraryProjection(emptyMap(),listOf(list)).document().playlists.single().trackIds.isEmpty())
    }
    @Test fun timestampAfterFastPhoneSurvivesReplayOfOldDocument() {
        val at=System.currentTimeMillis()+10000
        val p=list.copy(id="ahead",createdAt=at,updatedAt=at)
        val marks=listOf(CloudMark("favorite","a",at,false),CloudMark("track","b",at,false,p.id),
            CloudMark("rename",p.id,at,false,name=p.name))
        fun stale() = LibraryStore.importFromLumeLink(listOf(first),emptyList(),listOf(p),emptyList(),emptyList(),emptyMap(),0.0,
            listOf(second),edits=marks,canonical=true)
        stale()
        assertEquals(at,LibraryProjection(catalog,listOf(p)).document().playlists.single().updatedAt)
        LibraryStore.toggleFavorite(first)
        LibraryStore.removeTrack("b",p.id)
        LibraryStore.renamePlaylist(p.id,"Novo")
        LibraryStore.linkListenedAt=at
        LibraryStore.clearListeningHistory()
        stale()
        val updated=LibraryStore.playlists.first {it.id==p.id}
        assertEquals(at+2,updated.updatedAt)
        assertEquals("Novo",updated.name)
        assertFalse("b" in updated.trackIds)
        assertFalse("a" in LibraryStore.favoriteIds)
        assertEquals(at+1,LibraryStore.historyClearedAt)
        LibraryStore.addTrack(second,p.id)
        LibraryStore.reorderPlaylist(p.id,0,1)
        assertEquals(at+4,LibraryStore.playlists.first{it.id==p.id}.updatedAt)
        LibraryStore.deletePlaylist(p.id)
        stale()
        assertFalse(LibraryStore.playlists.any {it.id==p.id})
        assertEquals(at+5,LibraryStore.deletedPlaylists.first{it.id==p.id}.at)
    }
    @Test fun receiveAdditionSurvivesFullSyncBeforeSenderAndDoesNotUndoRemove() {
        val id="event-only"
        val p=list.copy(id=id,trackIds=listOf("a"))
        LibraryStore.receiveAddition(second,id,"Parcial",200)
        LibraryStore.receiveAddition(second,id,"Parcial",200)
        assertEquals(200L,LibraryStore.playlists.single {it.id==id}.updatedAt)
        assertEquals(CloudMark("track","b",200,false,id),LibraryStore.cloudMarks.single {it.list==id})
        LibraryStore.importFromLumeLink(emptyList(),emptyList(),listOf(p),emptyList(),emptyList(),emptyMap(),0.0,
            listOf(first),canonical=true)
        val merged=LibraryStore.playlists.single {it.id==id}
        assertEquals("Teste",merged.name); assertEquals(listOf("a","b"),merged.trackIds)
        LibraryStore.removeTrack(second.id,id)
        LibraryStore.receiveAddition(second,id,"Parcial",200)
        assertEquals(listOf("a"),LibraryStore.playlists.single{it.id==id}.trackIds)
    }
    @Test fun actionsFromOfflineSurviveDelayedLanAndPreserveLocalTracks() {
        val actions = listOf(CloudMark("track","b",25,true,"pl"),CloudMark("track","a",25,false,"pl"))
        val edits = CloudEdits(actions,listOf(CloudMark("track","b",24,false,"pl")))
        val renamed = list.copy(name="Outro nome",updatedAt=21,trackIds=listOf("b"))
        val fresh = edits.playlist(preservePrivate(renamed,list,catalog),catalog)
        assertEquals("Outro nome",fresh.name)
        val title=CloudEdits(listOf(CloudMark("rename","pl",12,false,name="Renomeada")),emptyList())
        assertEquals("Renomeada",title.playlist(list,catalog).name)
        assertEquals(listOf("device_1","a"),fresh.trackIds)
        assertTrue(CloudEdits(listOf(CloudMark("artist","Grupo",30,true)),emptyList()).removed("artist","GRUPO"))
        assertFalse(CloudEdits(listOf(CloudMark("favorite","a",30,true)),listOf(CloudMark("favorite","a",31,false))).removed("favorite","a"))
    }
    @Test fun readsWindowsPlaylistAndMissingOptionalFields() {
        val doc = CloudLibrary.json.decodeFromString<CloudDocument>(
            """{"playlists":[{"id":"fromPC","name":"Do PC","trackIds":[],"createdAt":1890000000000,"updatedAt":1890000000011}],"more":true}""")
        assertEquals(1890000000011L,doc.playlists.first().lastChange)
        assertTrue(doc.marks.isEmpty())
    }
}
