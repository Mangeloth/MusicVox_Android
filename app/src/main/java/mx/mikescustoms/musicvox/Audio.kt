@file:Suppress("UnsafeOptInUsageError")
package mx.mikescustoms.musicvox

import android.content.Context
import android.content.SharedPreferences
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.*

/** Preset de ecualizador de 10 bandas (32 Hz … 16 kHz), ganancias en dB. Iguales a la versión de iPhone. */
class EQPreset(val id: String, val name: String, val gains: FloatArray) {
    companion object {
        val frequencies = floatArrayOf(32f, 64f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
        val labels = listOf("32", "64", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
        private fun g(vararg v: Int) = FloatArray(v.size) { v[it].toFloat() }
        val all = listOf(
            EQPreset("flat", "Plano", g(0, 0, 0, 0, 0, 0, 0, 0, 0, 0)),
            EQPreset("bass", "Graves +", g(6, 5, 4, 2, 0, 0, 0, 0, 0, 0)),
            EQPreset("treble", "Agudos +", g(0, 0, 0, 0, 0, 1, 2, 4, 5, 6)),
            EQPreset("vocal", "Voz", g(-2, -2, -1, 1, 3, 4, 3, 2, 0, -1)),
            EQPreset("rock", "Rock", g(5, 4, 2, 0, -1, -1, 1, 3, 4, 4)),
            EQPreset("pop", "Pop", g(-1, 0, 2, 3, 4, 3, 1, 0, -1, -1)),
            EQPreset("edm", "Electrónica", g(6, 5, 2, 0, -1, 1, 0, 2, 4, 5)),
            EQPreset("hiphop", "Hip-hop", g(6, 5, 3, 1, -1, -1, 1, 0, 2, 3)),
            EQPreset("acoustic", "Acústico", g(3, 2, 1, 1, 2, 2, 3, 3, 2, 1)),
            EQPreset("jazz", "Jazz", g(3, 2, 1, 2, -1, -1, 0, 1, 2, 3)),
            EQPreset("classic", "Clásica", g(4, 3, 2, 1, -1, -1, 0, 2, 3, 4)),
            EQPreset("night", "Noche", g(5, 4, 2, 0, 0, 0, 0, 1, 2, 3)),
            EQPreset("custom", "Personal", g(0, 0, 0, 0, 0, 0, 0, 0, 0, 0))
        )
    }
}

/** Ajustes del motor de audio. Mismas claves y valores iniciales que en iPhone. */
object AudioSettings {
    const val CHANGED = "audio"
    private lateinit var d: SharedPreferences
    fun init(ctx: Context) { d = ctx.getSharedPreferences("audio", Context.MODE_PRIVATE) }
    private fun notifyChange() = Events.post(CHANGED)

    var eqOn: Boolean get() = d.getBoolean("eqOn", true); set(v) { d.edit().putBoolean("eqOn", v).apply(); notifyChange() }
    var presetId: String get() = d.getString("eqPreset", "flat") ?: "flat"; set(v) { d.edit().putString("eqPreset", v).apply(); notifyChange() }
    var customGains: FloatArray
        get() = d.getString("eqCustom", null)?.split(",")?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 10 }?.toFloatArray() ?: FloatArray(10)
        set(v) { d.edit().putString("eqCustom", v.joinToString(",")).apply(); notifyChange() }
    /** Segundos de fundido entre canciones (0 = sin pausas). */
    var crossfade: Double get() = d.getFloat("crossfade", 0f).toDouble(); set(v) { d.edit().putFloat("crossfade", v.toFloat()).apply(); notifyChange() }
    var normalize: Boolean get() = d.getBoolean("normalize", true); set(v) { d.edit().putBoolean("normalize", v).apply(); notifyChange() }
    /** 0.5 … 2.0 */
    var speed: Double get() = d.getFloat("speed", 1f).toDouble(); set(v) { d.edit().putFloat("speed", v.toFloat()).apply(); notifyChange() }
    /** Semitonos −6 … +6 */
    var pitch: Double get() = d.getFloat("pitch", 0f).toDouble(); set(v) { d.edit().putFloat("pitch", v.toFloat()).apply(); notifyChange() }

    val currentGains: FloatArray get() {
        if (!eqOn) return FloatArray(10)
        if (presetId == "custom") return customGains
        return (EQPreset.all.firstOrNull { it.id == presetId } ?: EQPreset.all[0]).gains
    }
}

/**
 * Procesa el audio de un deck: ecualizador de 10 bandas, ganancia de normalización y medición de graves/agudos
 * para las animaciones. Trabaja sobre PCM de 16 bits, como sale de los decodificadores de Android.
 */
class DeckProcessor : BaseAudioProcessor() {
    @Volatile var gainDb = 0f
    @Volatile var gains = FloatArray(10)
    private var appliedGains = FloatArray(10) { Float.NaN }
    private var channels = 2
    private var rate = 44100
    // Coeficientes y estado por banda y canal.
    private var b0 = FloatArray(10); private var b1 = FloatArray(10); private var b2 = FloatArray(10)
    private var a1 = FloatArray(10); private var a2 = FloatArray(10)
    private var z1 = Array(2) { FloatArray(10) }; private var z2 = Array(2) { FloatArray(10) }
    // Medición
    private var lowpass = 0f; private var lastSample = 0f
    private var energyPeak = 0.02f; private var treblePeak = 0.005f
    @Volatile var energy = 0.0
    @Volatile var treble = 0.0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        channels = inputAudioFormat.channelCount
        rate = inputAudioFormat.sampleRate
        z1 = Array(channels) { FloatArray(10) }; z2 = Array(channels) { FloatArray(10) }
        appliedGains = FloatArray(10) { Float.NaN }
        return inputAudioFormat
    }

    private fun design() {
        val g = gains
        if (g.contentEquals(appliedGains)) return
        appliedGains = g.copyOf()
        for (k in 0 until 10) {
            val f = EQPreset.frequencies[k]
            if (f >= rate / 2f) { b0[k] = 1f; b1[k] = 0f; b2[k] = 0f; a1[k] = 0f; a2[k] = 0f; continue }
            // Filtro de pico (RBJ) de una octava de ancho, como el EQ paramétrico de iOS.
            val A = 10.0.pow(g[k] / 40.0)
            val w = 2 * PI * f / rate
            val alpha = sin(w) * sinh(ln(2.0) / 2 * 1.0 * w / sin(w))
            val a0 = 1 + alpha / A
            b0[k] = ((1 + alpha * A) / a0).toFloat(); b1[k] = (-2 * cos(w) / a0).toFloat(); b2[k] = ((1 - alpha * A) / a0).toFloat()
            a1[k] = (-2 * cos(w) / a0).toFloat(); a2[k] = ((1 - alpha / A) / a0).toFloat()
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(size)
        val inS = inputBuffer.order(ByteOrder.nativeOrder()).asShortBuffer()
        val frames = inS.remaining() / channels
        design()
        val eq = appliedGains.any { it != 0f }
        val lin = 10f.pow(gainDb / 20f)
        var lp = lowpass; var prev = lastSample; var sum = 0f; var hsum = 0f
        for (i in 0 until frames) {
            for (ch in 0 until channels) {
                var x = inS.get() / 32768f
                if (ch == 0) {
                    lp += 0.04f * (x - lp); sum += lp * lp
                    val h = x - prev; hsum += h * h; prev = x
                }
                if (eq) {
                    val zz1 = z1[ch]; val zz2 = z2[ch]
                    for (k in 0 until 10) {
                        val y = b0[k] * x + zz1[k]
                        zz1[k] = b1[k] * x - a1[k] * y + zz2[k]
                        zz2[k] = b2[k] * x - a2[k] * y
                        x = y
                    }
                }
                x *= lin
                out.putShort((x * 32767f).roundToInt().coerceIn(-32768, 32767).toShort())
            }
        }
        inputBuffer.position(inputBuffer.limit())
        out.flip()
        lowpass = lp; lastSample = prev
        if (frames > 0) {
            val hrms = sqrt(hsum / frames)
            treblePeak = max(max(treblePeak * 0.996f, hrms), 0.005f)
            val ht = min(hrms / treblePeak, 1f).toDouble()
            treble = if (ht > treble) ht else treble + (ht - treble) * 0.35
            val rms = sqrt(sum / frames)
            energyPeak = max(max(energyPeak * 0.997f, rms), 0.02f)
            val target = min(rms / energyPeak, 1f).toDouble()
            val e = energy
            energy = if (target > e) e + (target - e) * 0.8 else e + (target - e) * 0.15
        }
    }

    override fun onFlush() {
        for (c in z1) c.fill(0f); for (c in z2) c.fill(0f)
    }
}

/** Volumen medio de cada canción, medido en segundo plano para igualar el volumen entre canciones. */
object Loudness {
    private lateinit var d: SharedPreferences
    private val memo = HashMap<String, Double>()
    private val work = Executors.newSingleThreadExecutor()
    private val pending = HashSet<String>()

    fun init(ctx: Context) {
        d = ctx.getSharedPreferences("loudness", Context.MODE_PRIVATE)
        for ((k, v) in d.all) (v as? Float)?.let { memo[k] = it.toDouble() }
    }

    @Synchronized fun cached(id: String) = memo[id]

    /** Ganancia en dB para llegar a −14 dB, limitada a −12 … +6 (igual que en iPhone). */
    fun gainFor(t: Track?): Float {
        if (!AudioSettings.normalize || t == null) return 0f
        val db = cached(t.id) ?: return 0f
        return (-14 - db).coerceIn(-12.0, 6.0).toFloat()
    }

    fun analyzeIfNeeded(t: Track) {
        if (cached(t.id) != null) return
        synchronized(this) { if (!pending.add(t.id)) return }
        work.execute {
            try { measure(t) } catch (_: Throwable) {}
            synchronized(this) { pending.remove(t.id) }
            Events.post(Events.LOUDNESS)
        }
    }

    /** Lee un trozo cada 4 segundos de la canción y calcula su volumen medio. */
    private fun measure(t: Track) {
        val ex = MediaExtractor()
        ex.setDataSource(ArtworkCache.ctx, t.uri, null)
        val ti = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: run { ex.release(); return }
        ex.selectTrack(ti)
        val fmt = ex.getTrackFormat(ti)
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(fmt, null, null, 0); codec.start()
        val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else (t.duration * 1e6).toLong()
        var sum = 0.0; var count = 0.0
        val info = MediaCodec.BufferInfo()
        var pos = 0L
        try {
            while (pos < durUs) {
                ex.seekTo(pos, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                codec.flush()
                var got = 0; var tries = 0
                while (got < 8192 && tries < 60) {
                    tries++
                    val inIx = codec.dequeueInputBuffer(5000)
                    if (inIx >= 0) {
                        val n = ex.readSampleData(codec.getInputBuffer(inIx)!!, 0)
                        if (n < 0) { codec.queueInputBuffer(inIx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); break }
                        codec.queueInputBuffer(inIx, 0, n, ex.sampleTime, 0); ex.advance()
                    }
                    val outIx = codec.dequeueOutputBuffer(info, 5000)
                    if (outIx >= 0) {
                        val b = codec.getOutputBuffer(outIx)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
                        val n = info.size / 2
                        for (i in 0 until n) { val x = b.get(i) / 32768.0; sum += x * x }
                        count += n; got += n
                        codec.releaseOutputBuffer(outIx, false)
                    }
                }
                pos += 4_000_000L
            }
        } finally { codec.stop(); codec.release(); ex.release() }
        if (count <= 0 || sum <= 0) return
        val db = 10 * log10(sum / count)
        synchronized(this) { memo[t.id] = db }
        d.edit().putFloat(t.id, db.toFloat()).apply()
    }
}
