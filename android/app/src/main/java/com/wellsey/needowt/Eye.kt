package com.wellsey.needowt

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer

/** Finds a barcode, or a join square when [square], in what the camera sees. */
class Eye(square: Boolean) {
    private val reader = MultiFormatReader().apply {
        setHints(mapOf(
            DecodeHintType.POSSIBLE_FORMATS to if (square) listOf(BarcodeFormat.QR_CODE) else listOf(BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.UPC_A, BarcodeFormat.UPC_E),
            DecodeHintType.TRY_HARDER to true,
        ))
    }
    private var turned = ByteArray(0)

    /**
     * [y] is the brightness of a frame [w] by [h], with [stride] bytes to a row. The camera is mounted sideways, so
     * with the phone upright the frame is too. This takes the square in the middle and stands it up.
     */
    fun read(y: ByteArray, stride: Int, w: Int, h: Int): String? {
        val n = minOf(w, h)
        if (turned.size != n * n) turned = ByteArray(n * n)
        val x0 = (w - n) / 2
        val y0 = (h - n) / 2
        for (row in 0 until n) {
            var from = (y0 + n - 1) * stride + x0 + row
            for (col in 0 until n) { turned[row * n + col] = y[from]; from -= stride }
        }
        return try {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(PlanarYUVLuminanceSource(turned, n, n, 0, 0, n, n, false)))).text
        } catch (e: ReaderException) { null } finally { reader.reset() }
    }
}
