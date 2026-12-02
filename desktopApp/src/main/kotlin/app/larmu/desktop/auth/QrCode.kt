package app.larmu.desktop.auth

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.awt.image.BufferedImage

/** The pairing link as a QR (plan §5.1 데스크톱): error correction M, a 4-module quiet zone, dark modules on a fixed light ground. */
object QrCode {
    const val DARK = 0xFF211D19.toInt()
    const val LIGHT = 0xFFFFFFFF.toInt()

    fun matrix(text: String): BitMatrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0,
        mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 4))

    /** [scale] pixels per module. */
    fun image(text: String, scale: Int = 8): BufferedImage {
        val m = matrix(text)
        val out = BufferedImage(m.width * scale, m.height * scale, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until out.height) for (x in 0 until out.width) out.setRGB(x, y, if (m.get(x / scale, y / scale)) DARK else LIGHT)
        return out
    }

    fun bitmap(text: String, scale: Int = 8): ImageBitmap = image(text, scale).toComposeImageBitmap()
}
