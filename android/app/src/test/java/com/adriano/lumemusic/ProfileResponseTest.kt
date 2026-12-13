package com.adriano.lumemusic

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.adriano.lumemusic.audio.LumeAudioProcessor
import com.adriano.lumemusic.data.SoundProfile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
import org.junit.Test
import org.junit.Assert.assertTrue

class ProfileResponseTest {
    private fun measure(db: List<Float>, hz: Int, pcm16: Boolean): Double {
        val processor = LumeAudioProcessor()
        val sampleRate = 48000
        processor.configure(AudioProcessor.AudioFormat(sampleRate,2, if (pcm16) C.ENCODING_PCM_16BIT else C.ENCODING_PCM_FLOAT))
        processor.flush()
        processor.setEQGains(db)
        var power = 0.0
        repeat(50) { chunk ->
            val input=ByteBuffer.allocateDirect(480 * (if(pcm16)4 else 8)).order(ByteOrder.nativeOrder())
            repeat(480) { frame ->
                val v=.08*sin(2*PI*hz*(chunk*480+frame)/sampleRate)
                repeat(2) { if (pcm16) input.putShort((v*32768).roundToInt().toShort()) else input.putFloat(v.toFloat()) }
            }
            input.flip()
            processor.queueInput(input)
            val output=processor.output.order(ByteOrder.nativeOrder())
            if(chunk>=25) while(output.hasRemaining()){
                val y=if(pcm16)output.short/32768.0 else output.float.toDouble()
                power+=y*y
            }
        }
        return 10*log10(power/(24000*.08*.08/2))
    }

    @Test fun measureAllProfiles(){
        for (pcm16 in listOf(false,true)){
            for (profile in SoundProfile.entries.filterNot {it == SoundProfile.CUSTOM}){
                val db = listOf(60,230,910,3600,14000).map { measure(profile.defaultGains,it,pcm16) }
                println("EQ $profile PCM16=$pcm16 dB="+db.map { (it*100).roundToInt()/100.0 })
                assertTrue(db.all { it.isFinite() })
                when(profile){
                    SoundProfile.NATURAL -> assertTrue(db.all { abs(it) < .1 })
                    SoundProfile.BASS -> assertTrue(db[0]>3.0 && db[0]>db[2])
                    SoundProfile.VOCAL -> assertTrue(db[2]>3.0 && db[3]>3.0)
                    SoundProfile.NIGHT -> assertTrue(db[0]<0 && db[4]<0)
                    SoundProfile.CINEMA -> assertTrue(db[0]>1 && db[4]>1)
                    else -> error("profile")
                }
            }
        }
    }
}
