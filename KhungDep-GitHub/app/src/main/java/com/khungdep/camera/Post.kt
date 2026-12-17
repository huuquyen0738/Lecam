package com.khungdep.camera

import android.content.Context
import android.graphics.*
import android.media.ExifInterface
import android.net.Uri
import java.text.SimpleDateFormat
import java.util.*

/** Xử lý ảnh sau khi chụp: màu film + khung. Bộ lọc thật của bạn sẽ thay vào FILMS. */
object Post {
    private fun cm(sat: Float, r: Float, g: Float, b: Float, c: Float = 1f, lift: Float = 0f): ColorMatrix {
        val m = ColorMatrix().apply { setSaturation(sat) }
        m.postConcat(ColorMatrix().apply { setScale(r, g, b, 1f) })
        val t = 128f * (1 - c) + lift
        m.postConcat(ColorMatrix(floatArrayOf(c, 0f, 0f, 0f, t, 0f, c, 0f, 0f, t, 0f, 0f, c, 0f, t, 0f, 0f, 0f, 1f, 0f)))
        return m
    }

    val FILMS: List<Pair<String, ColorMatrix?>> = listOf(
        "Gốc" to null,
        "Vàng ấm" to cm(1.15f, 1.08f, 1.0f, .86f, 1.1f, 6f),
        "Mềm dịu" to cm(.92f, 1.04f, 1.0f, .96f, .92f, 14f),
        "Xanh lá" to cm(1.1f, .96f, 1.05f, 1.0f, 1.12f, 0f),
        "Đêm phố" to cm(1.1f, .92f, .98f, 1.14f, 1.15f, -4f),
        "Đen trắng" to cm(0f, 1f, 1f, 1f, 1.25f, -10f)
    )
    val FRAMES = listOf("Không", "Polaroid", "Dải phim", "Viền mỏng")

    fun process(ctx: Context, uri: Uri, film: Int, frame: Int) {
        if (film == 0 && frame == 0) return
        val cr = ctx.contentResolver
        val deg = cr.openInputStream(uri)!!.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f
            }
        }
        var bmp = cr.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) } ?: return
        if (deg != 0f) bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(deg) }, true)
        val w = bmp.width
        val h = bmp.height
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        FILMS[film].second?.let { p.colorFilter = ColorMatrixColorFilter(it) }
        val pad = (w * .05f).toInt()
        val (l, t, r, b) = when (frame) {
            1 -> listOf(pad, pad, pad, pad * 4)
            2 -> listOf(pad, pad, pad, pad * 2)
            3 -> listOf(pad / 2, pad / 2, pad / 2, pad / 2)
            else -> listOf(0, 0, 0, 0)
        }
        val out = Bitmap.createBitmap(w + l + r, h + t + b, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        cv.drawColor(if (frame == 2) Color.rgb(18, 18, 18) else Color.WHITE)
        cv.drawBitmap(bmp, l.toFloat(), t.toFloat(), p)
        if (frame == 2) {
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(255, 150, 40); textSize = pad * .9f; typeface = Typeface.MONOSPACE
            }
            cv.drawText(SimpleDateFormat("dd MM yyyy", Locale.US).format(Date()), pad.toFloat(), h + t + pad * 1.4f, tp)
        }
        cr.openOutputStream(uri, "wt")!!.use { out.compress(Bitmap.CompressFormat.JPEG, 95, it) }
    }
}
