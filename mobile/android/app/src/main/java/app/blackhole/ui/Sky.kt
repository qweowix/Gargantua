package app.blackhole.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.blackhole.Rhythm
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// Живой фон и полоса перемотки плеера — по мотивам плеера exteraGram 13 (идеи и подобранные там величины;
// код свой, на Compose). Четыре световых пятна цветов обложки кружат вокруг неё и вздрагивают на ударах,
// из-под краёв обложки вылетают искры-снежинки, их несёт плавным вихрем

private const val BLOBS = 4
private const val SPARKS = 72
private const val TAU = (2 * PI).toFloat()

// орбиты пятен: доля ширины/высоты экрана, начальный угол, скорость и направление, размер, яркость, полоса звука
private val ORBIT_X = floatArrayOf(0.30f, 0.34f, 0.26f, 0.38f)
private val ORBIT_Y = floatArrayOf(0.26f, 0.30f, 0.22f, 0.34f)
private val START = floatArrayOf(0f, TAU / 4, TAU / 2, TAU * 3 / 4)
private val SPIN = floatArrayOf(1f, 0.75f, -1.25f, 0.6f)
private val SIZE = floatArrayOf(1.02f, 0.94f, 0.96f, 0.86f)
private val ALPHA = floatArrayOf(0.31f, 0.26f, 0.29f, 0.23f)
private val BAND = intArrayOf(0, 1, 0, 2) // бас, середина, бас, верх

/** Мягкое пятно радиусом 100 px в нуле — его масштабируем и двигаем, а не создаём градиент каждый кадр */
private fun glow(c: Color) = Brush.radialGradient(
    0f to c, 0.25f to c.copy(alpha = 0.82f), 0.5f to c.copy(alpha = 0.46f), 0.75f to c.copy(alpha = 0.16f), 1f to c.copy(alpha = 0f),
    center = Offset.Zero, radius = 100f,
)

/** Плавно к цели: вверх и вниз со своей скоростью */
private fun approach(v: Float, to: Float, dt: Float, up: Float, down: Float): Float {
    if (dt <= 0f) return v
    return v + (to - v) * (1f - exp(-dt / if (to > v) up else down))
}

private class Sky {
    val r = Rhythm.State()
    val rnd = java.util.Random()
    var w = 0f
    var h = 0f
    var dp = 1f
    var cover = Rect.Zero
    var coverR = 0f

    var angle = 0f
    var spin = 0f
    var pulse = 0f
    var surge = 0f
    var shimmer = 0f
    var bass = 0f
    var mid = 0f
    var high = 0f
    var energy = 0f
    var bpm = 0f
    var sparks = 0f // насколько видны искры
    var time = 0f

    val x = FloatArray(SPARKS)
    val y = FloatArray(SPARKS)
    val vx = FloatArray(SPARKS)
    val vy = FloatArray(SPARKS)
    val life = FloatArray(SPARKS)
    val pace = FloatArray(SPARKS)
    val bright = FloatArray(SPARKS)
    val flash = FloatArray(SPARKS)
    val rad = FloatArray(SPARKS)
    var ready = false

    fun idle(playing: Boolean) = !playing && sparks < 0.003f && pulse < 0.003f && spin < 0.0003f && shimmer < 0.003f

    /** Искра рождается на краю обложки (по скруглённому квадрату) и летит от неё */
    fun spawn(i: Int) {
        val a = rnd.nextFloat() * TAU
        val dx = cos(a)
        val dy = sin(a)
        val major = max(abs(dx), abs(dy))
        val minor = min(abs(dx), abs(dy)) / major
        val edge = cover.width / 2 / major - coverR * 0.3f * minor * minor
        x[i] = cover.center.x + dx * edge
        y[i] = cover.center.y + dy * edge
        val k = (cover.width / max(w, 1f)).coerceIn(0.4f, 1f)
        val speed = w * k * (0.06f + 0.08f * rnd.nextFloat())
        vx[i] = dx * speed
        vy[i] = dy * speed
        life[i] = 0f
        pace[i] = 0.5f + 2f * rnd.nextFloat()
        bright[i] = 0.6f + 0.4f * rnd.nextFloat()
    }

    fun prepare() {
        if (ready || cover.isEmpty || w <= 0f) return
        for (i in 0 until SPARKS) {
            spawn(i)
            life[i] = rnd.nextFloat()
            rad[i] = dp * if (rnd.nextFloat() < 0.2f) 1.5f else 0.9f
        }
        ready = true
        // сразу разлетевшиеся, а не все у обложки
        repeat(90) { move(1f / 30f) }
    }

    fun move(dt: Float) {
        time += dt
        val k = 6f * PI.toFloat() / w
        val accel = 0.07f * w
        val push = 0.05f * w
        val cap = 0.13f * w * (1f + 1.5f * surge)
        val drag = exp(-dt * 1.2f)
        val fade = exp(-dt / 0.14f)
        val m = 8 * dp
        val cx = cover.center.x
        val cy = cover.center.y
        for (i in 0 until SPARKS) {
            life[i] += dt * pace[i] / 1.4f
            if (life[i] >= 1f || x[i] < -m || x[i] > w + m || y[i] < -m || y[i] > h + m) {
                spawn(i)
                continue
            }
            // вихрь: направление течения — гладкая функция места и времени
            val px = x[i] + time * 0.04f * w
            val f = sin(px * k * 0.9f + 0.6f * time) + cos(y[i] * k * 0.7f - 0.45f * time) + 0.85f * sin((0.6f * px + 0.8f * y[i]) * k * 1.7f + 0.8f * time)
            val fx = cos(f * 1.7f)
            val fy = sin(f * 1.7f)
            val ox = x[i] - cx
            val oy = y[i] - cy
            val d = max(1f, hypot(ox, oy))
            vx[i] += (fx * accel + ox / d * push) * dt
            vy[i] += (fy * accel + oy / d * push) * dt
            val v = hypot(vx[i], vy[i])
            if (v > cap) {
                val s = (cap + (v - cap) * drag) / v
                vx[i] *= s
                vy[i] *= s
            }
            x[i] += vx[i] * dt
            y[i] += vy[i] * dt
            flash[i] *= fade
        }
    }

    /** Удар: искры толкает от обложки */
    fun kick(strength: Float) {
        if (!ready) return
        for (i in 0 until SPARKS) {
            val ox = x[i] - cover.center.x
            val oy = y[i] - cover.center.y
            val d = max(1f, hypot(ox, oy))
            val p = w * 0.09f * strength * (0.6f + 0.4f * rnd.nextFloat())
            vx[i] += ox / d * p
            vy[i] += oy / d * p
        }
    }

    fun step(dt: Float, playing: Boolean, show: Float) {
        var tb = 0f
        var tm = 0f
        var th = 0f
        var te = 0f
        if (playing && Rhythm.read(r)) {
            if (r.beat > 0f) {
                pulse = max(pulse, 0.28f + 0.47f * r.beat)
                surge = max(surge, 0.6f + r.beat)
                kick(0.35f + 0.65f * r.beat)
            }
            if (r.hat > 0.35f) {
                shimmer = max(shimmer, r.hat)
                for (i in 0 until SPARKS) flash[i] = if (rnd.nextFloat() < 0.4f) 1f else max(flash[i], 0.15f)
            }
            tb = r.bass; tm = r.mid; th = r.high; te = r.energy
            bpm = r.bpm
        }
        bass = approach(bass, tb, dt, 0.04f, 0.22f)
        mid = approach(mid, tm, dt, 0.08f, 0.3f)
        high = approach(high, th, dt, 0.05f, 0.25f)
        energy = approach(energy, te, dt, 0.12f, 0.35f)
        pulse *= exp(-dt / 0.22f)
        surge *= exp(-dt / 0.3f)
        shimmer *= exp(-dt / 0.12f)
        sparks = approach(sparks, if (playing) show else 0f, dt, 0.3f, 0.6f)
        if (sparks > 0.003f) {
            prepare()
            if (ready && dt > 0f) move(dt * 0.65f * (0.6f + 0.8f * energy) * (1f + 0.6f * surge) * if (playing) 1f else 0.3f)
        }
        val turns = if (!playing) 0f else if (bpm > 0f) bpm / 60f / 16f * (0.6f + 0.8f * energy) else 0.02f + 0.06f * energy
        spin = approach(spin, turns, dt, 0.6f, 0.6f)
        angle = (angle + dt * spin * (1f + 1.6f * surge) * TAU) % (TAU * 60)
    }
}

/** Фон плеера: подложка цвета обложки, пятна, искры и затемнение к низу (под управление).
 *  cover — где сейчас обложка (в координатах фона), compact — насколько она свёрнута в строку названия (0..1) */
@Composable
fun PlayerSky(cover: String, playing: Boolean, coverRect: () -> Rect, coverRadius: () -> Float, compact: () -> Float, lite: Boolean, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val deep = LocalAccent.current.deep
    val acc = LocalAccent.current
    var glowC by remember { mutableStateOf(listOf(acc.c1, acc.c2, acc.c1, acc.c2)) }
    LaunchedEffect(cover) { if (cover.isNotEmpty()) runCatching { coverGlow(ctx, cover) }.getOrNull()?.let { glowC = it } }
    val c = List(BLOBS) { i -> animateColorAsState(glowC[i], tween(700), label = "glow$i").value }
    val brushes = remember(c) { c.map(::glow) }
    val sparkC = remember(c) { c.map { lerp(Color.White, it, 0.3f) } }
    val top = remember(deep) { lerp(deep, Color(0xFF3B3F4C), 0.55f) }
    val bottom = remember(deep) { lerp(Color(0xFF0B0E14), deep, 0.22f) }
    val sky = remember { Sky() }
    var tick by remember { mutableIntStateOf(0) }
    val playingNow = rememberUpdatedState(playing)
    val dpPx = with(LocalDensity.current) { 1.dp.toPx() }
    DisposableEffect(lite) {
        Rhythm.on = !lite
        onDispose { Rhythm.on = false }
    }
    LaunchedEffect(lite) {
        if (lite) return@LaunchedEffect
        var last = 0L
        while (true) {
            if (sky.idle(playingNow.value)) {
                last = 0L
                snapshotFlow { playingNow.value }.first { it }
            }
            withFrameNanos { now ->
                val dt = if (last == 0L) 0f else min(0.05f, (now - last) / 1e9f)
                last = now
                sky.cover = coverRect()
                sky.coverR = coverRadius()
                sky.step(dt, playingNow.value, 1f - compact())
                tick++
            }
        }
    }
    Canvas(modifier.fillMaxSize()) {
        tick
        sky.w = size.width
        sky.h = size.height
        sky.dp = dpPx
        drawRect(Brush.verticalGradient(listOf(top, bottom)))
        drawSky(sky, brushes, sparkC, compact(), bottom)
    }
}

private fun DrawScope.drawSky(s: Sky, brushes: List<Brush>, sparkC: List<Color>, compact: Float, base: Color) {
    val w = size.width
    val h = size.height
    val dim = 1f - 0.6f * compact.coerceIn(0f, 1f)
    val cx = w / 2
    val cy = h * 0.42f
    val live = 0.7f + 0.45f * (0.5f + 0.5f * s.energy)
    for (i in 0 until BLOBS) {
        val a = s.angle * SPIN[i] + START[i]
        val x = cx + cos(a) * ORBIT_X[i] * w
        val y = cy + sin(a) * ORBIT_Y[i] * h
        val band = when (BAND[i]) { 0 -> s.bass; 1 -> s.mid; else -> s.high }
        val r = SIZE[i] * w * (1f + 0.05f * s.pulse + 0.1f * band)
        val alpha = min(0.95f, (ALPHA[i] + 0.08f * s.pulse + 0.12f * s.energy) * live) * dim
        blob(brushes[i], x, y, r, alpha)
    }
    // удар — вспышка света от самой обложки
    if (s.pulse > 0.003f && !s.cover.isEmpty) blob(brushes[0], s.cover.center.x, s.cover.center.y, 0.7f * w * (1f + 0.12f * s.pulse), 0.14f * s.pulse * dim)
    if (s.sparks > 0.003f && s.ready) {
        val level = 0.16f + 0.2f * s.energy
        for (i in 0 until SPARKS) {
            val lf = sin(s.life[i] * PI.toFloat()) * s.bright[i]
            val fl = s.flash[i] * s.shimmer
            val a = min(1f, lf * (level + 0.68f * fl)) * s.sparks
            if (a < 0.01f) continue
            drawCircle(sparkC[i % BLOBS], s.rad[i] * (1f + 0.5f * fl), Offset(s.x[i], s.y[i]), a)
        }
    }
    // к низу темнее: там управление
    drawRect(Brush.verticalGradient(0f to base.copy(alpha = 0f), 1f to base.copy(alpha = 0.72f), startY = h * 0.52f, endY = h))
}

private fun DrawScope.blob(b: Brush, x: Float, y: Float, r: Float, alpha: Float) {
    if (alpha <= 0f || r <= 0f) return
    withTransform({
        translate(x, y)
        scale(r / 100f, r / 100f, Offset.Zero)
    }) { drawCircle(b, 100f, Offset.Zero, alpha.coerceAtMost(1f)) }
}

/** Полоса перемотки волной: пройденное — бегущая синусоида, пока играет (на паузе и под пальцем выпрямляется),
 *  ручка — вертикальная палочка, пока тянешь — над ней пузырь со временем. Перескок (перемотка с другого
 *  устройства, следующий трек) доезжает пружиной */
@Composable
fun WavySeek(
    progress: () -> Float,
    playing: Boolean,
    speed: Float,
    color: Color,
    label: (Float) -> String,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    marks: List<Float> = emptyList(),
    lite: Boolean = false,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var drag by remember { mutableStateOf<Float?>(null) }
    val seekNow by rememberUpdatedState(onSeek)
    val amp by animateFloatAsState(if (playing && drag == null) 3f else 0f, spring(dampingRatio = 1f, stiffness = 260f), label = "amp")
    val handle by animateFloatAsState(if (drag != null) 2f else 4f, spring(dampingRatio = 0.9f, stiffness = 1400f), label = "handle")
    val bubble by animateFloatAsState(if (drag != null) 1f else 0f, spring(dampingRatio = 0.9f, stiffness = 1400f), label = "bubble")
    val jump = remember { Animatable(0f) }
    var shown by remember { mutableFloatStateOf(progress()) }
    val progressNow by rememberUpdatedState(progress)
    LaunchedEffect(Unit) {
        snapshotFlow { progressNow() }.collect { p ->
            if (drag == null && abs(p - shown) >= 0.05f) {
                val from = shown + jump.value - p
                shown = p
                launch {
                    jump.snapTo(from)
                    jump.animateTo(0f, spring(dampingRatio = 1f, stiffness = 300f))
                }
            } else {
                shown = p
            }
        }
    }
    var phase by remember { mutableFloatStateOf(0f) }
    val waveOn = playing && amp > 0f && !lite
    LaunchedEffect(waveOn, speed) {
        if (!waveOn) return@LaunchedEffect
        var last = 0L
        val perSec = TAU * 24f / 40f * min(speed, 2f)
        while (true) withFrameNanos { now ->
            if (last != 0L) phase = (phase + min(0.05f, (now - last) / 1e9f) * perSec) % (TAU * 1000)
            last = now
        }
    }
    val text = rememberTextMeasurer()
    val track = color.copy(alpha = 0.3f)
    val bubbleBg = color
    val bubbleFg = lerp(color, Color.Black, 0.85f)
    val path = remember { Path() }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .pointerInput(Unit) {
                fun at(x: Float) = ((x - 2.dp.toPx()) / (size.width - 4.dp.toPx())).coerceIn(0f, 1f)
                awaitEachGesture {
                    val down = awaitFirstDown()
                    // ловим только у самой полосы, а не всю высоту под пузырь
                    if (abs(down.position.y - (size.height - 16.dp.toPx())) > 24.dp.toPx()) return@awaitEachGesture
                    down.consume()
                    scope.launch { jump.snapTo(0f) }
                    drag = at(down.position.x)
                    while (true) {
                        val e = awaitPointerEvent()
                        val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) {
                            drag?.let { shown = it; seekNow(it) }
                            break
                        }
                        if (ch.positionChange() != Offset.Zero) ch.consume()
                        drag = at(ch.position.x)
                    }
                    drag = null
                }
            },
    ) {
        val cy = size.height - 16.dp.toPx()
        val x0 = 2.dp.toPx()
        val x1 = size.width - 2.dp.toPx()
        val p = drag ?: (progress() + jump.value).coerceIn(0f, 1f)
        val hx = x0 + (x1 - x0) * p
        val line = 4.dp.toPx()
        val half = handle.dp.toPx() / 2 + 4.dp.toPx()
        val start = min(x1, hx + half)
        if (start < x1) drawLine(track, Offset(start, cy), Offset(x1, cy), line, StrokeCap.Round)
        val end = hx - half
        if (end > x0) {
            // у краёв волна сходит на нет
            val ramp = (if (p < 0.1f) p / 0.1f else if (p > 0.9f) (1f - p) / 0.1f else 1f).coerceIn(0f, 1f)
            val a = amp.dp.toPx() * ramp
            if (a < 0.25f) {
                drawLine(color, Offset(x0, cy), Offset(end, cy), line, StrokeCap.Round)
            } else {
                val k = TAU / 40.dp.toPx()
                val st = 1.5.dp.toPx()
                path.rewind()
                path.moveTo(x0, cy + a * sin(x0 * k + phase))
                var x = x0 + st
                while (x < end) {
                    path.lineTo(x, cy + a * sin(x * k + phase))
                    x += st
                }
                path.lineTo(end, cy + a * sin(end * k + phase))
                drawPath(path, color, style = Stroke(line, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
            }
        }
        // заметки к моментам — точками над полосой
        for (m in marks) drawCircle(color, 2.5.dp.toPx(), Offset(x0 + (x1 - x0) * m.coerceIn(0f, 1f), cy - 14.dp.toPx()))
        val hw = handle.dp.toPx()
        val hh = 18.dp.toPx()
        drawRoundRect(color, Offset(hx - hw / 2, cy - hh / 2), Size(hw, hh), CornerRadius(hw / 2))
        if (bubble > 0.01f) {
            val layout = text.measure(label(p), TextStyle(color = bubbleFg, fontSize = 13.sp, fontWeight = FontWeight.Bold))
            val bw = layout.size.width + 20.dp.toPx()
            val bh = 26.dp.toPx()
            val left = (hx - bw / 2).coerceIn(-4.dp.toPx(), size.width - bw + 4.dp.toPx())
            val topY = cy - 30.dp.toPx() - bh / 2 + 2.dp.toPx()
            val sc = 0.6f + 0.4f * bubble.coerceIn(0f, 1f)
            withTransform({ scale(sc, sc, Offset(left + bw / 2, topY + bh)) }) {
                drawRoundRect(bubbleBg, Offset(left, topY), Size(bw, bh), CornerRadius(bh / 2), alpha = bubble.coerceIn(0f, 1f))
                drawText(layout, topLeft = Offset(left + (bw - layout.size.width) / 2, topY + (bh - layout.size.height) / 2), alpha = bubble.coerceIn(0f, 1f))
            }
        }
    }
}
