package com.autopilot.obd.newvehicle

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Writes date, time and VIN onto a copy of a photo. The original stays as it was taken. */
object PhotoStamp {
    /** Photos are named "item-milliseconds.jpg"; the number is the moment the picture was taken. */
    fun name(itemId: String, atMs: Long) = "$itemId-$atMs.jpg"
    fun takenAt(name: String): Long? = name.substringBeforeLast('.').substringAfterLast('-').toLongOrNull()

    fun lines(name: String, vin: String?, noVin: String): List<String> = listOf(
        takenAt(name)?.let { SimpleDateFormat("dd MMM yyyy, HH:mm:ss", Locale.US).format(Date(it)) } ?: "–",
        vin?.let { "VIN $it" } ?: noVin,
    )

    /** Null when the picture cannot be read. */
    fun stamp(photo: File, out: File, lines: List<String>): File? {
        val source = BitmapFactory.decodeFile(photo.path) ?: return null
        val b = source.copy(Bitmap.Config.ARGB_8888, true) ?: return null
        val c = Canvas(b)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; isFakeBoldText = true; textSize = b.width / 20f }
        // A long line must still fit in a narrow picture.
        val widest = lines.maxOf { text.measureText(it) }
        val room = b.width * 0.94f
        if (widest > room) text.textSize *= room / widest
        val step = text.textSize * 1.3f
        val band = step * lines.size + text.textSize * 0.5f
        c.drawRect(0f, b.height - band, b.width.toFloat(), b.height.toFloat(), Paint().apply { color = Color.argb(170, 0, 0, 0) })
        lines.forEachIndexed { i, s -> c.drawText(s, b.width * 0.03f, b.height - band + step * (i + 1) - text.textSize * 0.15f, text) }
        out.parentFile?.mkdirs()
        out.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        return out
    }
}
