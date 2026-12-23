package fr.lulu.unison.ui.screens

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/** Lit les QR codes vus par la caméra, avec ZXing. */
internal class QrReader(private val onText: (String) -> Unit) : ImageAnalysis.Analyzer, AutoCloseable {
    private val reader = QRCodeReader()

    override fun analyze(proxy: ImageProxy) = proxy.use {
        // Le premier plan de l'image est la luminosité, tout ce qu'il faut ; un QR code se lit dans tous les sens.
        val plane = it.planes[0]
        val data = ByteArray(plane.buffer.remaining()).also(plane.buffer::get)
        val source = PlanarYUVLuminanceSource(data, plane.rowStride, it.height, 0, 0, it.width, it.height, false)
        try {
            onText(reader.decode(BinaryBitmap(HybridBinarizer(source))).text)
        } catch (_: ReaderException) {
            // Pas de code lisible sur cette image.
        } finally {
            reader.reset()
        }
    }

    override fun close() = Unit
}
