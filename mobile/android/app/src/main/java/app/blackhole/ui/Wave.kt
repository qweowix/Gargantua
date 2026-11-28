package app.blackhole.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import app.blackhole.AppState
import app.blackhole.tr
import kotlin.math.cos
import kotlin.math.sin

/** «Моя волна» на главной: три пятна цветов темы медленно плывут, пока волна играет (как на ПК).
 *  Кадры идут только когда волна включена и не облегчённый режим; остановилась — картинка замирает */
@UnstableApi
@Composable
fun WaveCard(vm: AppState) {
    val a = LocalAccent.current
    val on = vm.waveOn
    val t = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(on, vm.lite) {
        if (!on || vm.lite) return@LaunchedEffect
        var last = 0L
        while (true) withFrameNanos { n ->
            if (last != 0L) t.floatValue += (n - last) / 1e9f
            last = n
        }
    }
    val src = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(28.dp)
    Box(
        Modifier
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .fillMaxWidth()
            .height(132.dp)
            .bouncy(src, 0.96f)
            .clip(shape)
            .background(Brush.linearGradient(listOf(a.deep, Color(0xFF0C0A14))))
            .border(1.dp, a.c1.copy(alpha = if (on) 0.5f else 0.2f), shape)
            .clickable(src, indication = null) { vm.toggleWave() },
    ) {
        Canvas(Modifier.matchParentSize()) {
            val s = t.floatValue
            val deg = (Math.PI / 180).toFloat()
            fun blob(c: Color, alpha: Float, r: Float, x: Float, y: Float) =
                drawCircle(Brush.radialGradient(listOf(c.copy(alpha = alpha), c.copy(alpha = 0f)), Offset(x, y), r), r, Offset(x, y))
            val w = size.width
            val h = size.height
            blob(a.c1, 0.6f, h * 1.1f, w * 0.12f + h * 0.55f * sin(s * 31 * deg), h * 0.5f + h * 0.27f * cos(s * 23 * deg))
            blob(a.c2, 0.45f, h * 1.25f, w * 0.55f + h * 0.7f * cos(s * 19 * deg), h * 0.5f + h * 0.3f * sin(s * 27 * deg))
            blob(a.c1, 0.35f, h * 0.85f, w * 0.88f + h * 0.45f * sin(s * 37 * deg + 90 * deg), h * 0.5f + h * 0.23f * cos(s * 41 * deg))
        }
        Row(Modifier.matchParentSize().padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("Моя волна", "My Wave", "Моя хвиля", "Moja vlna"), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    when {
                        vm.waveBusy -> tr("Ловлю волну…", "Catching the wave…", "Ловлю хвилю…", "Chytám vlnu…")
                        on -> tr("Играет и подстраивается под то, что дослушиваешь", "Playing and adapting to what you finish", "Грає й підлаштовується під те, що дослуховуєш", "Hrá a prispôsobuje sa tomu, čo dopočúvaš")
                        else -> tr("Бесконечный поток под твой вкус — новое вперемешку с любимым", "An endless stream tuned to your taste — new finds mixed with favorites", "Нескінченний потік під твій смак — нове впереміш з улюбленим", "Nekonečný prúd podľa tvojho vkusu — nové premiešané s obľúbeným")
                    },
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                )
            }
            Spacer(Modifier.width(14.dp))
            Box(
                Modifier.size(58.dp).shadow(14.dp, CircleShape, ambientColor = a.c1, spotColor = a.c1).clip(CircleShape).background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                PlayPauseIcon(on, a.deep, Modifier.size(26.dp))
            }
        }
    }
}
