package app.lateral.data

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/** [glyph]: silueta para teñir, ajustada a su contorno. [full]: icono normal, si no hay silueta o se ha pedido el [original]. */
class AppIcon(val glyph: ImageBitmap?, val full: ImageBitmap?, val original: Boolean)

fun renderIcon(d: Drawable, fullPx: Int, glyphPx: Int, original: Boolean): AppIcon {
    if (original) return AppIcon(null, shortcutIcon(d, fullPx), true)
    if (Build.VERSION.SDK_INT >= 33 && d is AdaptiveIconDrawable) {
        d.monochrome?.let { m -> glyph(m, glyphPx)?.let { return AppIcon(it.asImageBitmap(), null, false) } }
    }
    return AppIcon(null, circle(d, fullPx).asImageBitmap(), false)
}

/** El de un atajo. */
fun shortcutIcon(d: Drawable, px: Int): ImageBitmap = (if (d is AdaptiveIconDrawable) circle(d, px) else plain(d, px)).asImageBitmap()

/** Los iconos antiguos ya traen su forma. */
private fun plain(d: Drawable, px: Int): Bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also {
    d.setBounds(0, 0, px, px)
    d.draw(Canvas(it))
}

/** Recorta la silueta a su contorno para que todas se vean del mismo tamaño. */
private fun glyph(d: Drawable, px: Int): Bitmap? {
    val s = px * 2
    val src = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    d.setBounds(0, 0, s, s)
    d.draw(Canvas(src))
    val pixels = IntArray(s * s)
    src.getPixels(pixels, 0, s, 0, 0, s, s)
    var l = s
    var t = s
    var r = -1
    var b = -1
    for (y in 0 until s) for (x in 0 until s) if (pixels[y * s + x] ushr 24 > 24) {
        if (x < l) l = x
        if (x > r) r = x
        if (y < t) t = y
        if (y > b) b = y
    }
    // Vacía, o un cuadro macizo: no sirve como silueta.
    if (r < 0 || (r - l > s * .95f && b - t > s * .95f)) return null
    val w = r - l + 1
    val h = b - t + 1
    val scale = px.toFloat() / maxOf(w, h)
    val left = (px - w * scale) / 2
    val top = (px - h * scale) / 2
    val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    Canvas(out).drawBitmap(src, Rect(l, t, r + 1, b + 1), RectF(left, top, left + w * scale, top + h * scale), Paint(Paint.FILTER_BITMAP_FLAG))
    return out
}

private fun circle(d: Drawable, px: Int): Bitmap {
    val src = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = Canvas(src)
    if (d is AdaptiveIconDrawable) {
        // Las capas miden 108 y solo se ven las 72 centrales.
        val m = px / 4
        for (layer in listOfNotNull(d.background, d.foreground)) {
            layer.setBounds(-m, -m, px + m, px + m)
            layer.draw(c)
        }
    } else {
        c.drawColor(0xFFF3EAD9.toInt())
        val m = (px * .17f).toInt()
        d.setBounds(m, m, px - m, px - m)
        d.draw(c)
    }
    val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
    Canvas(out).drawCircle(px / 2f, px / 2f, px / 2f, paint)
    return out
}
