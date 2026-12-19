package com.adriano.lumemusic

import com.adriano.lumemusic.link.LumeLinkTarget
import com.adriano.lumemusic.ui.QrMatrix
import com.adriano.lumemusic.ui.screens.ScreenQr
import com.google.zxing.*
import org.junit.Assert.*
import org.junit.Test

class PairQRTest {
    private val url = "lumelink://pair?host=192.168.1.30&port=49821&token=ABCDEF123456"
    private val key = "a".repeat(64)

    @Test fun compactAndPreviousCodes() {
        for (code in listOf("$url&key=$key", "$url&name=Windows%20Office&platform=windows&key=$key",
            "$url&platform=tv&key=d7cd13ec-d0b3-4588-b7f7-6ebc0e8bef2f1b42fec7-a03e-4e67-9a94-cf5ff24fb594&hosts=10.0.0.1,127.0.0.1")) {
            val parsed = requireNotNull(LumeLinkTarget.parse(code))
            assertTrue(parsed.canPair)
            assertFalse(parsed.localHosts.contains("127.0.0.1"))
            val bits = requireNotNull(QrMatrix.build(code))
            val w = (bits.size + 8) * 4
            val pixels = ByteArray(w * w) { -1 }
            for (y in pixels.indices) {
                val row = y / w / 4 - 4
                val col = y % w / 4 - 4
                if (bits.getOrNull(row)?.getOrNull(col) == true) pixels[y] = 0
            }
            val reader = MultiFormatReader()
            reader.setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true))
            assertEquals(code, ScreenQr.read(reader, pixels, w, w))
        }
    }

    @Test fun rejectIncompleteAndNonLocal() {
        for (invalid in listOf(url, "$url&key=short", "192.168.1.30:49821 ABCDEF123456",
            "$url&key=$key".replace("pair?", "other?"), "$url&key=$key".replace("192.168.1.30","127.0.0.1"))) {
            assertFalse(LumeLinkTarget.parse(invalid)?.canPair == true)
        }
    }
}
