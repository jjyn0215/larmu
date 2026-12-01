package app.larmu.ui

import app.larmu.shared.protocol.PairingLink
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.random.Random

/**
 * M10 Q2 scanner (U15): a PC's QR as the camera hands it over — the Y plane of a frame, rows padded to a stride, the code
 * somewhere in it, maybe mirrored by a front camera — reads back as the pairing link; a frame without one reads as nothing.
 * The PC renders it the same way (zxing, error correction M, 4-module margin, docs/m10-linux-plan.md 5.1).
 */
class QrDecoderTest {
    private val token = "AbCd_-0123456789abcdefghijklmnopqrstuvwxyzA"

    /** A camera-like frame: grey background, the QR at ([x], [y]) scaled by [scale], each row [stride] bytes. */
    private fun frame(text: String, width: Int = 640, height: Int = 480, stride: Int = 704, x: Int = 150, y: Int = 90, scale: Int = 6, mirror: Boolean = false): ByteArray {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 4))
        val luma = ByteArray(stride * height) { 0x80.toByte() }
        for (my in 0 until matrix.height) for (mx in 0 until matrix.width) {
            val v = if (matrix[if (mirror) matrix.width - 1 - mx else mx, my]) 20 else 235
            for (dy in 0 until scale) for (dx in 0 until scale) luma[(y + my * scale + dy) * stride + x + mx * scale + dx] = v.toByte()
        }
        return luma
    }

    @Test fun readsAPairingLinkFromAFrame() {
        val decoder = QrDecoder()
        val text = decoder.decode(frame(PairingLink.url(token)), 704, 640, 480)
        assertEquals(PairingLink.url(token), text)
        assertEquals(token, PairingLink.tokenOf(text!!))
        // The same decoder keeps working frame after frame, also on a mirrored image (a front camera).
        assertEquals(PairingLink.url(token), decoder.decode(frame(PairingLink.url(token), x = 300, y = 40, scale = 5, mirror = true), 704, 640, 480))
    }

    /** Q2 review 4: the frame bytes are reused from frame to frame; only a larger frame allocates. */
    @Test fun framesReuseOneBuffer() {
        val decoder = QrDecoder()
        val luma = frame(PairingLink.url(token))
        // As the camera hands the Y plane over: the last row without its padding.
        fun plane(bytes: ByteArray, stride: Int, width: Int, height: Int) = java.nio.ByteBuffer.wrap(bytes, 0, stride * (height - 1) + width).slice()
        assertEquals(PairingLink.url(token), decoder.decode(plane(luma, 704, 640, 480), 704, 640, 480))
        assertEquals(PairingLink.url(token), decoder.decode(plane(luma, 704, 640, 480), 704, 640, 480))
        assertEquals(1, decoder.allocations)
        val bigger = frame(PairingLink.url(token), width = 800, height = 600, stride = 832)
        assertEquals(PairingLink.url(token), decoder.decode(plane(bigger, 832, 800, 600), 832, 800, 600))
        assertEquals(2, decoder.allocations)
        decoder.decode(plane(luma, 704, 640, 480), 704, 640, 480)
        assertEquals(2, decoder.allocations, "a smaller frame fits the buffer it has")
    }

    @Test fun aFrameWithoutACodeIsNothing() {
        val decoder = QrDecoder()
        val noise = Random(7).let { r -> ByteArray(704 * 480) { r.nextInt(256).toByte() } }
        assertNull(decoder.decode(noise, 704, 640, 480))
        assertNull(decoder.decode(ByteArray(704 * 480) { 0x80.toByte() }, 704, 640, 480))
        // A bad crop is no crash either.
        assertNull(decoder.decode(ByteArray(10), 704, 640, 480))
    }
}
