package app.blackhole

import androidx.media3.common.C
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

class RhythmTest {
    /** Синтетика: бочка 120 BPM (60 Гц с затуханием), хэт по восьмым (шум), тихий пэд. Удары ловятся, темп ≈120 */
    @Test
    fun beatsAndTempo() {
        val rate = 44100
        Rhythm.format(rate, 2, C.ENCODING_PCM_16BIT)
        Rhythm.on = true
        val rnd = java.util.Random(1)
        val secs = 12
        val total = rate * secs
        val chunk = 4096
        val out = Rhythm.State()
        var beats = 0
        var hats = 0
        var i = 0
        while (i < total) {
            val n = minOf(chunk, total - i)
            val buf = ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (j in 0 until n) {
                val t = (i + j).toDouble() / rate
                val kt = t % 0.5
                val ht = t % 0.25
                val x = 0.8 * exp(-kt / 0.08) * sin(2 * PI * 60 * kt) +
                    0.12 * exp(-ht / 0.02) * (rnd.nextDouble() * 2 - 1) +
                    0.05 * sin(2 * PI * 440 * t)
                val s = (x.coerceIn(-1.0, 1.0) * 32767).toInt().toShort()
                buf.putShort(s)
                buf.putShort(s)
            }
            buf.flip()
            Rhythm.feed(buf, i * 1_000_000L / rate)
            i += n
            Rhythm.position(i * 1_000_000L / rate)
            Rhythm.read(out)
            if (out.beat > 0f) beats++
            if (out.hat > 0f) hats++
        }
        println("удары $beats, хэты $hats, темп ${out.bpm}")
        assertTrue("удары: $beats", beats in 18..26)
        assertTrue("темп: ${out.bpm}", out.bpm in 115f..125f)
        assertTrue("хэты: $hats", hats >= 20)
    }
}
