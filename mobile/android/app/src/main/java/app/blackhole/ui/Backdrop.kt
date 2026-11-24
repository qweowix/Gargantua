package app.blackhole.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.Color
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/** Слои фона экрана текста — те же, что делает covers::big на ПК */
class Backdrop(val bg: ImageBitmap, val blob: ImageBitmap)

/** Пиксели как float RGBA 0..255 — чтобы размытие и подъём яркости не теряли точность */
private class Px(val w: Int, val h: Int, val p: FloatArray)

private fun Bitmap.px(): Px {
    val a = IntArray(width * height)
    getPixels(a, 0, width, 0, 0, width, height)
    val p = FloatArray(a.size * 4)
    for (i in a.indices) {
        val c = a[i]
        p[i * 4] = (c shr 16 and 0xFF).toFloat()
        p[i * 4 + 1] = (c shr 8 and 0xFF).toFloat()
        p[i * 4 + 2] = (c and 0xFF).toFloat()
        p[i * 4 + 3] = (c ushr 24).toFloat()
    }
    return Px(width, height, p)
}

private fun Px.bitmap(): ImageBitmap {
    val a = IntArray(w * h) { i ->
        val c = { k: Int -> p[i * 4 + k].toInt().coerceIn(0, 255) }
        (c(3) shl 24) or (c(0) shl 16) or (c(1) shl 8) or c(2)
    }
    return Bitmap.createBitmap(a, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** Гауссово размытие с краями «как есть» (как imageops::blur) */
private fun Px.blur(sigma: Float): Px {
    val r = ceil(sigma * 3).toInt()
    val k = FloatArray(r * 2 + 1) { exp(-((it - r) * (it - r)) / (2 * sigma * sigma)) }
    val sum = k.sum()
    for (i in k.indices) k[i] /= sum
    fun pass(src: FloatArray, horiz: Boolean): FloatArray {
        val out = FloatArray(src.size)
        for (y in 0 until h) for (x in 0 until w) for (c in 0..3) {
            var acc = 0f
            for (j in -r..r) {
                val sx = if (horiz) (x + j).coerceIn(0, w - 1) else x
                val sy = if (horiz) y else (y + j).coerceIn(0, h - 1)
                acc += src[(sy * w + sx) * 4 + c] * k[j + r]
            }
            out[(y * w + x) * 4 + c] = acc
        }
        return out
    }
    return Px(w, h, pass(pass(p, true), false))
}

/** Во сколько раз поднять яркость: светлые 10% пикселей должны дотягивать до ~60% */
private fun Px.gain(): Float {
    val v = (0 until w * h).map { maxOf(p[it * 4], p[it * 4 + 1], p[it * 4 + 2]) }.sorted()
    return (0.6f / max(v[v.size * 9 / 10] / 255f, 0.02f)).coerceIn(1f, 6f)
}

/** Тёмная обложка после размытия становилась почти чёрной: ярче в gain раз и насыщеннее, оттенок тот же */
private fun Px.lift(gain: Float): Px {
    if (gain <= 1f) return this
    val sat = 1 + 0.3f * minOf(gain - 1, 1f)
    for (i in 0 until w * h) {
        val r = p[i * 4] * gain
        val g = p[i * 4 + 1] * gain
        val b = p[i * 4 + 2] * gain
        val m = (r + g + b) / 3
        p[i * 4] = (m + (r - m) * sat).coerceIn(0f, 255f)
        p[i * 4 + 1] = (m + (g - m) * sat).coerceIn(0f, 255f)
        p[i * 4 + 2] = (m + (b - m) * sat).coerceIn(0f, 255f)
    }
    return this
}

suspend fun backdrop(ctx: Context, url: String): Backdrop? = withContext(Dispatchers.Default) {
    val req = ImageRequest.Builder(ctx).data(url).size(128).allowHardware(false).build()
    // не вышло с первого раза — фон остался бы от прошлого трека
    val img = (0..2).firstNotNullOfOrNull { n ->
        if (n > 0) delay(1500L * n)
        (SingletonImageLoader.get(ctx).execute(req) as? SuccessResult)?.image?.toBitmap()
    } ?: return@withContext null
    // фон: крошечная размытая копия, растянутая на весь экран — сама превращается в мягкие пятна
    val bg = Bitmap.createScaledBitmap(img, 20, 20, true).px().blur(1.2f)
    // пятно с мягкими прозрачными краями, его таскаем поверх фона
    val blob = Bitmap.createScaledBitmap(img, 48, 48, true).px().blur(2.5f)
    for (y in 0 until 48) for (x in 0 until 48) {
        val d = sqrt((x - 23.5f).pow(2) + (y - 23.5f).pow(2)) / 24f
        blob.p[(y * 48 + x) * 4 + 3] = (1 - d).coerceIn(0f, 1f).pow(1.4f) * 255
    }
    val gain = bg.gain()
    Backdrop(bg.lift(gain).bitmap(), blob.lift(gain).bitmap())
}

private fun hsv(h: Float, s: Float, v: Float) = Color.hsv(((h % 360f) + 360f) % 360f, s, v)

private val MONO = Accent({ "" }, Color(0xFFA1A1AA), Color(0xFFE4E4E7), Color(0xFF1F1F23))

/** Тема по обложке — тот же алгоритм, что covers::palette на ПК: самый весомый насыщенный оттенок
 *  и второй, далёкий от него. Чёрно-белая обложка — серая тема, как «Моно» */
fun palette(img: Bitmap): Accent {
    val bm = Bitmap.createScaledBitmap(img, 48, 48, true)
    val a = IntArray(48 * 48)
    bm.getPixels(a, 0, 48, 0, 0, 48, 48)
    val bins = 36
    val w = FloatArray(bins)
    val hx = FloatArray(bins)
    val hy = FloatArray(bins)
    for (c in a) {
        val r = (c shr 16 and 0xFF) / 255f
        val g = (c shr 8 and 0xFF) / 255f
        val b = (c and 0xFF) / 255f
        val mx = maxOf(r, g, b)
        val mn = minOf(r, g, b)
        val s = if (mx > 0) (mx - mn) / mx else 0f
        if (s < 0.2f || mx < 0.15f) continue
        val d = mx - mn
        val h = 60f * when (mx) {
            r -> (((g - b) / d) % 6f + 6f) % 6f
            g -> (b - r) / d + 2f
            else -> (r - g) / d + 4f
        }
        val k = (h / 360f * bins).toInt().coerceIn(0, bins - 1)
        val wt = s * mx
        w[k] += wt
        hx[k] += wt * cos(Math.toRadians(h.toDouble())).toFloat()
        hy[k] += wt * sin(Math.toRadians(h.toDouble())).toFloat()
    }
    if (w.sum() / a.size < 0.04f) return MONO
    val sm = FloatArray(bins) { w[(it + bins - 1) % bins] * 0.5f + w[it] + w[(it + 1) % bins] * 0.5f }
    fun hue(i: Int): Float {
        var x = 0f
        var y = 0f
        for (d in -1..1) {
            val k = ((i + d) % bins + bins) % bins
            x += hx[k]; y += hy[k]
        }
        return ((Math.toDegrees(atan2(y, x).toDouble()).toFloat()) + 360f) % 360f
    }
    val best = sm.indices.maxBy { sm[it] }
    val h1 = hue(best)
    fun far(i: Int) = minOf(((i - best) % bins + bins) % bins, ((best - i) % bins + bins) % bins) >= 4
    val h2 = sm.indices.filter { far(it) && sm[it] > sm[best] * 0.05f }.maxByOrNull { sm[it] }?.let { hue(it) } ?: (h1 + 35f)
    return Accent({ "" }, hsv(h1, 0.65f, 0.97f), hsv(h2, 0.75f, 1f), hsv(h1, 0.68f, 0.28f))
}

/** Четыре цвета пятен фона плеера: самые весомые оттенки обложки, далёкие друг от друга. Не хватило — соседние
 *  к главному; чёрно-белая обложка — холодные серые */
fun glowColors(img: Bitmap): List<Color> {
    val bm = Bitmap.createScaledBitmap(img, 40, 40, true)
    val a = IntArray(40 * 40)
    bm.getPixels(a, 0, 40, 0, 0, 40, 40)
    val bins = 24
    val w = FloatArray(bins)
    val sat = FloatArray(bins)
    for (c in a) {
        val r = (c shr 16 and 0xFF) / 255f
        val g = (c shr 8 and 0xFF) / 255f
        val b = (c and 0xFF) / 255f
        val mx = maxOf(r, g, b)
        val mn = minOf(r, g, b)
        val s = if (mx > 0) (mx - mn) / mx else 0f
        if (s < 0.15f || mx < 0.12f) continue
        val d = mx - mn
        val h = 60f * when (mx) {
            r -> (((g - b) / d) % 6f + 6f) % 6f
            g -> (b - r) / d + 2f
            else -> (r - g) / d + 4f
        }
        val k = (h / 360f * bins).toInt().coerceIn(0, bins - 1)
        w[k] += s * mx
        sat[k] += s * s * mx
    }
    if (w.sum() / a.size < 0.03f) return listOf(Color(0xFF9AA6BD), Color(0xFF6F7C96), Color(0xFFB8C2D6), Color(0xFF59647A))
    val picked = ArrayList<Int>()
    for (i in w.indices.sortedByDescending { w[it] }) {
        if (w[i] < w.max() * 0.06f || picked.size == 4) break
        if (picked.all { minOf((it - i + bins) % bins, (i - it + bins) % bins) >= 3 }) picked += i
    }
    val hues = picked.map { (it + 0.5f) * 360f / bins }.toMutableList()
    val main = hues[0]
    var shift = 1
    while (hues.size < 4) hues += main + 22f * (if (shift % 2 == 0) -1 else 1) * ((shift++ + 1) / 2)
    return hues.mapIndexed { i, h ->
        val k = picked.getOrNull(i)
        val s = if (k != null && w[k] > 0) (sat[k] / w[k]).coerceIn(0.45f, 0.8f) else 0.6f
        hsv(h, s, 0.95f)
    }
}

/** Цвета пятен фона плеера по ссылке на обложку */
suspend fun coverGlow(ctx: Context, url: String): List<Color>? = withContext(Dispatchers.Default) {
    val req = ImageRequest.Builder(ctx).data(url).size(96).allowHardware(false).build()
    val img = (SingletonImageLoader.get(ctx).execute(req) as? SuccessResult)?.image?.toBitmap() ?: return@withContext null
    glowColors(img)
}

/** Палитра обложки по ссылке (картинка уже обычно в кэше Coil) */
suspend fun coverPalette(ctx: Context, url: String): Accent? = withContext(Dispatchers.Default) {
    val req = ImageRequest.Builder(ctx).data(url).size(96).allowHardware(false).build()
    val img = (0..2).firstNotNullOfOrNull { n ->
        if (n > 0) delay(1500L * n)
        (SingletonImageLoader.get(ctx).execute(req) as? SuccessResult)?.image?.toBitmap()
    } ?: return@withContext null
    palette(img)
}
