package com.apikun.obamify.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.apikun.obamify.core.RawImage

/** Bitmap <-> RawImage conversion helpers and image loading utilities. */
object ImageUtils {

    /** Port of ensure_reasonable_size(): cap the longest side at 512px. */
    fun ensureReasonableSize(bitmap: Bitmap): Bitmap {
        val maxSide = 512
        val w = bitmap.width
        val h = bitmap.height
        if (w <= maxSide && h <= maxSide) return bitmap
        val scale = minOf(maxSide.toFloat() / w, maxSide.toFloat() / h)
        val newW = (w * scale).toInt()
        val newH = (h * scale).toInt()
        return Bitmap.createScaledBitmap(bitmap, newW, newH, true)
    }

    /** Decodes an image Uri honoring EXIF rotation, then applies reasonable size. */
    fun loadBitmapFromUri(context: Context, uri: Uri): Bitmap? {
        return runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            // downsample large images before full decode
            val sample = computeInSampleSize(bounds, 2048)
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null

            val rotation = readExifRotation(context, uri)
            if (rotation != 0) {
                val m = Matrix().apply { postRotate(rotation.toFloat()) }
                val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                if (rotated != bmp) bmp.recycle()
                bmp = rotated
            }
            ensureReasonableSize(bmp)
        }.getOrNull()
    }

    private fun readExifRotation(context: Context, uri: Uri): Int {
        return runCatching {
            val stream = context.contentResolver.openInputStream(uri) ?: return 0
            stream.use {
                when (ExifInterface(it).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                )) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            }
        }.getOrDefault(0)
    }

    private fun computeInSampleSize(bounds: BitmapFactory.Options, target: Int): Int {
        var sample = 1
        var w = bounds.outWidth
        var h = bounds.outHeight
        val maxSide = maxOf(w, h)
        while (maxSide / (sample * 2) >= target) sample *= 2
        return sample
    }

    fun bitmapToRawImage(bitmap: Bitmap): RawImage {
        val w = bitmap.width
        val h = bitmap.height
        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)
        return RawImage(w, h, px)
    }

    fun rawImageToBitmap(img: RawImage, config: Bitmap.Config = Bitmap.Config.ARGB_8888): Bitmap {
        val bmp = Bitmap.createBitmap(img.width, img.height, config)
        bmp.setPixels(img.pixels, 0, img.width, 0, 0, img.width, img.height)
        return bmp
    }

    fun argbFromBitmap(bitmap: Bitmap): IntArray {
        val out = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(out, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return out
    }

    /** Decodes a bundled asset image as ARGB RawImage. */
    fun loadAsset(context: Context, path: String): RawImage {
        val bytes = context.assets.open(path).use { it.readBytes() }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        val img = bitmapToRawImage(bmp)
        bmp.recycle()
        return img
    }
}
