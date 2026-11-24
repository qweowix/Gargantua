package app.blackhole.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

// Отклик кнопок на нажатие — как на ПК (IconBtn): под пальцем кнопка вдавливается, отпустил — выпрыгивает
// с перелётом; плюс «пинок» иконки по смыслу кнопки: ⏭/⏮ — толчок в сторону, повтор — оборот, перемешка —
// переворот, ♥ — удар сердца, остальное — нырок. ⏸ ↔ ▶ — морф с поворотом на пол-оборота

enum class Kick { Dip, Right, Left, Spin, Flip, Beat }

/** Масштаб нажатия. Короткий тап тоже виден: отпустили раньше, чем вдавилось, — сперва доныриваем, потом пружина */
@Composable
fun rememberPress(src: InteractionSource, depth: Float = 0.86f): Animatable<Float, AnimationVector1D> {
    val k = remember { Animatable(1f) }
    LaunchedEffect(src) {
        src.interactions.collectLatest { i ->
            when (i) {
                is PressInteraction.Press -> k.animateTo(depth, tween(110))
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    val half = depth + (1 - depth) * 0.45f
                    if (k.value > half) k.animateTo(half, tween(70))
                    k.animateTo(1f, spring(dampingRatio = 0.38f, stiffness = 520f))
                }
            }
        }
    }
    return k
}

@Composable
fun Modifier.bouncy(src: InteractionSource, depth: Float = 0.86f): Modifier {
    val k = rememberPress(src, depth)
    return graphicsLayer { scaleX = k.value; scaleY = k.value }
}

/** Один «пинок» на каждое нажатие: 0 → 1 */
class KickState {
    val a = Animatable(0f)
    suspend fun fire() {
        a.snapTo(0f)
        a.animateTo(1f, tween(460, easing = FastOutSlowInEasing))
    }
}

@Composable
fun rememberKick() = remember { KickState() }

fun Modifier.kick(k: KickState, fx: Kick): Modifier = graphicsLayer {
    val p = k.a.value
    val b = sin(p * PI).toFloat()
    when (fx) {
        Kick.Right -> translationX = b * 7.dp.toPx()
        Kick.Left -> translationX = -b * 7.dp.toPx()
        Kick.Spin -> rotationZ = p * 360f
        Kick.Flip -> {
            rotationY = p * 360f
            cameraDistance = 12f * density
        }
        Kick.Beat -> {
            scaleX = 1f + 0.32f * b
            scaleY = scaleX
        }
        Kick.Dip -> {
            scaleX = 1f - 0.16f * b
            scaleY = scaleX
        }
    }
}

/** Кнопка-иконка с откликом. Заменяет материаловскую во всём интерфейсе (те же параметры + kick) */
@Composable
fun IconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    kick: Kick = Kick.Dip,
    content: @Composable () -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    val k = rememberKick()
    val scope = rememberCoroutineScope()
    androidx.compose.material3.IconButton(
        onClick = {
            scope.launch { k.fire() }
            onClick()
        },
        modifier = modifier.bouncy(src),
        enabled = enabled,
        interactionSource = src,
    ) { Box(Modifier.kick(k, kick), contentAlignment = Alignment.Center) { content() } }
}

private val Morph = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)

/** ⏸ ↔ ▶: две палочки, проворачиваясь на пол-оборота, сливаются в треугольник. Треугольник из двух кусков:
 *  «тело» — из правой палочки, «нос» — из левой; до поворота он смотрит влево (координаты как на ПК, 24×24) */
@Composable
fun PlayPauseIcon(playing: Boolean, color: Color, modifier: Modifier) {
    val k by animateFloatAsState(if (playing) 0f else 1f, tween(420, easing = Morph), label = "playpause")
    val path = remember { Path() }
    Canvas(modifier) {
        fun m(a: Float, b: Float) = a + (b - a) * k
        path.rewind()
        path.moveTo(m(6f, 5f), m(4f, 12f))
        path.lineTo(m(10f, 10.9f), m(4f, 8.25f))
        path.lineTo(m(10f, 10.9f), m(20f, 15.75f))
        path.lineTo(m(6f, 5f), m(20f, 12f))
        path.close()
        path.moveTo(m(14f, 10.5f), m(4f, 8.5f))
        path.lineTo(m(18f, 16f), m(4f, 5f))
        path.lineTo(m(18f, 16f), m(20f, 19f))
        path.lineTo(m(14f, 10.5f), m(20f, 15.5f))
        path.close()
        val s = size.minDimension / 24f
        // путь в координатах 24×24: двигаем в центр и масштабируем, поворот — вокруг центра
        rotate(180f * k) {
            translate((size.width - 24f * s) / 2, (size.height - 24f * s) / 2) {
                scale(s, s, pivot = androidx.compose.ui.geometry.Offset.Zero) { drawPath(path, color) }
            }
        }
    }
}
