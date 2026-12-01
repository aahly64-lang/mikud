package com.avi.mikud.engine

import com.avi.mikud.domain.security.TrustLinks
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Test

/** The pairing QR (with a Hebrew name) must read back exactly, as on screen (black on white, scaled up). */
class QrRoundTripTest {
    @Test fun pairingSurvivesQr() {
        val text = TrustLinks.pairText("ABCDEFGHJKLMNPQR", "אבי")
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8", EncodeHintType.MARGIN to 4))
        val scale = 6
        val w = m.width * scale; val h = m.height * scale
        val px = IntArray(w * h) { i -> if (m.get((i % w) / scale, (i / w) / scale)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val read = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, h, px))), mapOf(DecodeHintType.CHARACTER_SET to "UTF-8")).text
        assertEquals(text, read)
        assertEquals("אבי", TrustLinks.parsePair(read)!!.name)
    }
}
