package com.autopilot.obd.inspection

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.File
import kotlin.math.max

/** Handling of the photos taken during an inspection. */
internal object PhotoFiles {
    private const val PHOTO_PX = 1_400

    /** Shrinks the picture and saves it again, which also drops the location the camera may have added. */
    fun shrink(file: File): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val longest = max(bounds.outWidth, bounds.outHeight)
        if (longest <= 0) return false
        val raw = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = max(1, Integer.highestOneBit(longest / PHOTO_PX).coerceAtLeast(1)) }) ?: return false
        val turn = when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f }
        val scale = (PHOTO_PX.toFloat() / max(raw.width, raw.height)).coerceAtMost(1f)
        val out = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postScale(scale, scale); postRotate(turn) }, true)
        file.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        return true
    }
}
