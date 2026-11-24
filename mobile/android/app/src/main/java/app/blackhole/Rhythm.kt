package app.blackhole

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Ритм того, что сейчас звучит, — для живого фона плеера. Приём как у exteraGram (RhythmTap): звук разбирается,
 *  когда уходит в вывод, каждый кусок помечен временем трека, а отдаётся, только когда воспроизведение до него дошло —
 *  иначе удары фона опережали бы музыку на размер буфера (~0.3 с). Разбор свой и лёгкий: три полосы однополюсными
 *  фильтрами, удар — рывок баса над его средним, хэт — рывок верха */
object Rhythm {
    /** Что отдаётся фону за кадр: уровни 0..1 и события, случившиеся с прошлого чтения */
    class State {
        var bass = 0f
        var mid = 0f
        var high = 0f
        var energy = 0f
        var beat = 0f
        var hat = 0f
        var bpm = 0f
    }

    @Volatile var on = false

    private const val HOP = 1024
    private const val RING = 512
    private const val MAX_AHEAD_US = 120_000L
    private const val STALE_US = 150_000L

    private var rate = 44100
    private var channels = 2
    private var encoding = C.ENCODING_PCM_16BIT

    // фильтры и их состояние (поток вывода звука)
    private var lpBass = 0.0
    private var lpMid = 0.0
    private var lpHigh = 0.0
    private var aBass = 0.0
    private var aMid = 0.0
    private var aHigh = 0.0
    private var n = 0
    private var sb = 0.0
    private var sm = 0.0
    private var sh = 0.0
    private var st = 0.0
    private var hopStartUs = 0L

    // нормировка: громкость трека заранее не знаем — делим на медленно тающий пик
    private val peak = FloatArray(4) { 1e-4f }
    private var bassAvg = 0f
    private var highAvg = 0f
    // «давно не было»: Long.MIN_VALUE нельзя — t - MIN_VALUE переполняется в минус, и удары не ловились бы вовсе
    private const val NEVER = -60_000_000L
    private var lastBeatUs = NEVER
    private var lastHatUs = NEVER
    private val gaps = ArrayDeque<Long>()
    private var bpm = 0f

    // кольцо кадров: время трека и что в нём
    private val tUs = LongArray(RING)
    private val fBass = FloatArray(RING)
    private val fMid = FloatArray(RING)
    private val fHigh = FloatArray(RING)
    private val fEnergy = FloatArray(RING)
    private val fBeat = FloatArray(RING)
    private val fHat = FloatArray(RING)
    private var head = 0
    private var count = 0

    // где сейчас воспроизведение
    private var posUs = C.TIME_UNSET
    private var posAtNs = 0L
    private var playing = false
    private var speed = 1f
    private var last = State()

    @Synchronized
    fun format(sampleRate: Int, channelCount: Int, pcm: Int) {
        rate = max(sampleRate, 8000)
        channels = max(channelCount, 1)
        encoding = pcm
        fun a(hz: Double) = 1 - exp(-2 * Math.PI * hz / rate)
        aBass = a(150.0)
        aMid = a(2500.0)
        aHigh = a(5000.0)
        reset()
    }

    @Synchronized
    fun reset() {
        count = 0
        n = 0
        sb = 0.0; sm = 0.0; sh = 0.0; st = 0.0
        posUs = C.TIME_UNSET
        lastBeatUs = NEVER
        lastHatUs = NEVER
        gaps.clear()
        bpm = 0f
    }

    /** Кусок звука перед выводом: 16 бит или float, каналы сводим в моно */
    fun feed(buf: ByteBuffer, ptsUs: Long) {
        if (!on) return
        val step = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_FLOAT -> 4
            else -> return
        }
        synchronized(this) {
            val b = buf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            val frame = step * channels
            val frames = b.remaining() / frame
            var p = b.position()
            for (i in 0 until frames) {
                var x = 0.0
                for (c in 0 until channels) {
                    x += if (step == 2) b.getShort(p).toDouble() / 32768.0 else b.getFloat(p).toDouble()
                    p += step
                }
                x /= channels
                if (n == 0) hopStartUs = ptsUs + i * 1_000_000L / rate
                lpBass += aBass * (x - lpBass)
                lpMid += aMid * (x - lpMid)
                lpHigh += aHigh * (x - lpHigh)
                val m = lpMid - lpBass
                val h = x - lpHigh
                sb += lpBass * lpBass
                sm += m * m
                sh += h * h
                st += x * x
                if (++n == HOP) hop()
            }
        }
    }

    private fun norm(i: Int, v: Float): Float {
        // пик тает примерно за 20 с, тишина его не обнуляет
        peak[i] = max(v, max(peak[i] * 0.9988f, 1e-4f))
        return min(1f, v / peak[i])
    }

    private fun hop() {
        val k = 1.0 / n
        val bass = norm(0, sqrt(sb * k).toFloat())
        val mid = norm(1, sqrt(sm * k).toFloat())
        val high = norm(2, sqrt(sh * k).toFloat())
        val energy = norm(3, sqrt(st * k).toFloat())
        n = 0
        sb = 0.0; sm = 0.0; sh = 0.0; st = 0.0
        val t = hopStartUs
        // удар: бас резко выше своего недавнего среднего и не чаще, чем раз в 0.28 с
        var beat = 0f
        val flux = bass - bassAvg
        if (flux > 0.16f && bass > 0.35f && t - lastBeatUs > 280_000L) {
            beat = min(1f, flux * 2.6f)
            if (lastBeatUs != NEVER) {
                val g = t - lastBeatUs
                if (g in 300_000L..1_000_000L) {
                    gaps.addLast(g)
                    if (gaps.size > 12) gaps.removeFirst()
                    // окна по 23 мс дробят интервал (21 или 22 окна на 0.5 с) — среднее серединных, а не медиана
                    if (gaps.size >= 4) {
                        val g2 = gaps.sorted().let { it.subList(it.size / 4, it.size - it.size / 4) }
                        bpm = 60_000_000f / g2.average().toFloat()
                    }
                }
            }
            lastBeatUs = t
        }
        bassAvg += 0.08f * (bass - bassAvg)
        var hat = 0f
        val hf = high - highAvg
        if (hf > 0.2f && high > 0.3f && t - lastHatUs > 80_000L) {
            hat = min(1f, hf * 2.5f)
            lastHatUs = t
        }
        highAvg += 0.15f * (high - highAvg)
        val i = (head + count) % RING
        if (count == RING) head = (head + 1) % RING else count++
        tUs[i] = t
        fBass[i] = bass; fMid[i] = mid; fHigh[i] = high; fEnergy[i] = energy; fBeat[i] = beat; fHat[i] = hat
    }

    @Synchronized
    fun position(us: Long) {
        if (us == AudioSink.CURRENT_POSITION_NOT_SET) return
        posUs = us
        posAtNs = System.nanoTime()
    }

    @Synchronized
    fun playing(p: Boolean) {
        playing = p
        posAtNs = System.nanoTime()
    }

    @Synchronized
    fun speed(s: Float) {
        speed = s
    }

    /** Кадры, до которых дошло воспроизведение: уровни — последние, события — сильнейшие. false — звука нет */
    @Synchronized
    fun read(out: State): Boolean {
        out.beat = 0f
        out.hat = 0f
        out.bpm = bpm
        if (posUs == C.TIME_UNSET) return false
        var at = posUs
        if (playing) at += min(MAX_AHEAD_US, ((System.nanoTime() - posAtNs) / 1000 * speed).toLong())
        while (count > 0 && tUs[head] <= at) {
            val fresh = at - tUs[head] <= STALE_US
            if (fresh) {
                out.beat = max(out.beat, fBeat[head])
                out.hat = max(out.hat, fHat[head])
            }
            out.bass = fBass[head]; out.mid = fMid[head]; out.high = fHigh[head]; out.energy = fEnergy[head]
            head = (head + 1) % RING
            count--
        }
        return true
    }
}

/** Обёртка вывода звука главного плеера: отдаёт куски в Rhythm и сообщает, где воспроизведение */
@UnstableApi
class RhythmSink(sink: AudioSink) : ForwardingAudioSink(sink) {
    private var lastPts = Long.MIN_VALUE

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        Rhythm.format(inputFormat.sampleRate, inputFormat.channelCount, inputFormat.pcmEncoding)
        lastPts = Long.MIN_VALUE
        super.configure(inputFormat, specifiedBufferSize, outputChannels)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        // буфер, который вывод не доел, приходит снова с тем же временем — второй раз не разбираем
        if (presentationTimeUs != lastPts) {
            lastPts = presentationTimeUs
            Rhythm.feed(buffer, presentationTimeUs)
        }
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long = super.getCurrentPositionUs(sourceEnded).also { Rhythm.position(it) }

    override fun play() {
        super.play()
        Rhythm.playing(true)
    }

    override fun pause() {
        super.pause()
        Rhythm.playing(false)
    }

    override fun flush() {
        super.flush()
        lastPts = Long.MIN_VALUE
        Rhythm.reset()
    }

    override fun reset() {
        super.reset()
        Rhythm.reset()
    }

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        super.setPlaybackParameters(playbackParameters)
        Rhythm.speed(playbackParameters.speed)
    }
}
