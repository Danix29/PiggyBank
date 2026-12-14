package io.github.danix29.piggybank.receipts

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import kotlin.math.max

/** Photos are cut to a size that reads a receipt and no more. Re-encoding also drops the position and the other data of the camera. */
object ReceiptImages {
    private const val SAVED_SIDE = 1_600
    private const val SHOWN_SIDE = 900

    fun compress(bytes: ByteArray): ByteArray? {
        val bitmap = decode(bytes, SAVED_SIDE) ?: return null
        return try {
            ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    fun decode(bytes: ByteArray, maxSide: Int = SHOWN_SIDE): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxSide) return bitmap
        val scale = maxSide.toFloat() / longest
        return Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true).also { bitmap.recycle() }
    }
}
