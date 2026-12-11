package com.adriano.lumemusic
import com.adriano.lumemusic.data.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.Before
import java.io.File

class Music720Test {
    private fun track(a:String,t:String="Canção")=Track(id=a+t,title=t,artist=a)
    @Before fun setup(){ MusicStyle.load(File("../../windows/style/genres.json").readText()) }
    @Test fun genreLock() {
        val seed = track("Jorge & Mateus")
        val one = track("Marcos e Belutti")
        assertEquals("sertanejo_univ", MusicStyle.genre(seed))
        val others = listOf(track("Tião Carreiro e Pardinho"),track("João Gomes"),track("Mari Fernandez"),track("MC Teste"),track("Nattan"),track("Sorriso Maroto"),track("Aline Barros"),track("Desconhecido"),track("Ana Castela","Forró"),track("Zé Felipe","Funk"),track("Jorge & Mateus feat. Thiaguinho"),track("Gusttavo Lima","Modão"))
        assertEquals(listOf(one),MusicStyle.follow(seed,others+one))
        assertTrue(others.none { MusicStyle.allows(it,"sertanejo",SertanejoSubgenre.UNIVERSITARIO) })
        assertTrue(MusicStyle.allows(others.first(),"sertanejo",SertanejoSubgenre.MODAO))
    }
    @Test fun energyAndBlock() {
        val calm = track("Marcos & Belutti","Acústico")
        val up = track("Ana Castela","Festa")
        val seed = track("Jorge e Mateus","Voz e violão")
        assertEquals(listOf(calm),MusicStyle.follow(seed,listOf(up,calm)))
        MusicStyle.toggle("Marcos e Belutti")
        try {
            assertTrue(MusicStyle.hidden(calm))
            assertFalse(MusicStyle.hidden(calm.copy(sourceService="Radio")))
            assertTrue(MusicStyle.follow(seed,listOf(calm)).isEmpty())
        } finally { MusicStyle.toggle("Marcos & Belutti") }
    }
}
