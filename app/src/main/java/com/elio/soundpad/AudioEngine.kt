package com.elio.soundpad

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.tanh

/**
 * Por que o ganho é aplicado no sinal: a captura de áudio do Android (usada pelo scrcpy
 * para levar o som ao PC) pega o áudio ANTES do volume do player/sistema. Então
 * setVolume() só mudava o que se ouvia no tablet. Aqui o ganho é multiplicado nas
 * amostras, e o PC recebe exatamente o mesmo nível que o tablet toca.
 */
object Gain {
    /** Posição padrão dos sliders = 0 dB. */
    const val UNITY = 0.8f
    private const val DB_PER_UNIT = 30f   // slider 0..1 → -24 dB .. +6 dB (0 = mudo)

    fun sliderToDb(x: Float): Float? = if (x <= 0.01f) null else (x - UNITY) * DB_PER_UNIT

    fun sliderToLinear(x: Float): Float = sliderToDb(x)?.let { dbToLinear(it) } ?: 0f

    fun dbToLinear(db: Float): Float = 10f.pow(db / 20f)

    fun linearToDb(g: Float): Float = 20f * log10(max(g, 1e-6f))

    fun label(x: Float): String = sliderToDb(x)?.let {
        if (abs(it) < 0.5f) "0 dB" else "%+.0f dB".format(it)
    } ?: "MUDO"
}

/** Multiplica as amostras pelo ganho (com rampa, sem estalos) e limita os picos suavemente. */
@UnstableApi
class GainProcessor : BaseAudioProcessor() {
    @Volatile var targetGain = 1f
    /** Maior pico de saída desde a última leitura (para o medidor). */
    @Volatile var peak = 0f
    private var gain = -1f

    override fun onConfigure(input: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (input.encoding != C.ENCODING_PCM_16BIT && input.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(input)
        }
        return input
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val bytes = inputBuffer.remaining()
        val out = replaceOutputBuffer(bytes)
        val n = if (float) bytes / 4 else bytes / 2
        val target = targetGain
        val start = if (gain < 0f) target else gain
        var p = peak
        for (i in 0 until n) {
            val g = start + (target - start) * (i + 1) / n
            val s = if (float) inputBuffer.float else inputBuffer.short / 32768f
            val y = softClip(s * g)
            p = max(p, abs(y))
            if (float) out.putFloat(y) else out.putShort((y * 32767f).toInt().toShort())
        }
        gain = target
        peak = p
        out.flip()
    }

    override fun onReset() { gain = -1f; peak = 0f }

    private fun softClip(x: Float): Float {
        val a = abs(x)
        if (a <= KNEE) return x
        return sign(x) * (KNEE + (1f - KNEE) * tanh((a - KNEE) / (1f - KNEE)))
    }

    companion object { private const val KNEE = 0.89f } // ~ -1 dBFS
}

/**
 * Mede a intensidade percebida de um arquivo (RMS em blocos de 400 ms com "gate",
 * parecido com LUFS) e devolve o ganho para levá-lo ao nível-alvo.
 */
object LoudnessAnalyzer {
    const val TARGET_DB = -20f          // nível médio alvo (deixa folga para vários pads juntos)
    private const val MAX_BOOST_DB = 12f
    private const val MAX_CUT_DB = -24f
    private const val PEAK_CEILING = 0.89f
    private const val MAX_SECONDS = 30L // músicas longas: analisa só os primeiros 30 s

    fun normalizationGain(ctx: Context, uri: Uri): Float? {
        val (rmsDb, peak) = measure(ctx, uri) ?: return null
        var db = (TARGET_DB - rmsDb).coerceIn(MAX_CUT_DB, MAX_BOOST_DB)
        if (peak > 0f) db = min(db, Gain.linearToDb(PEAK_CEILING / peak))
        return Gain.dbToLinear(db)
    }

    private fun measure(ctx: Context, uri: Uri): Pair<Float, Float>? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(ctx, uri, null)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(fmt, null, null, 0)
            codec.start()

            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floatPcm = false
            val blocks = ArrayList<Double>()
            var blockSum = 0.0
            var blockFrames = 0
            var peak = 0f
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val limitUs = MAX_SECONDS * 1_000_000

            while (!outputDone) {
                if (!inputDone) {
                    val ii = codec.dequeueInputBuffer(0)
                    if (ii >= 0) {
                        val buf = codec.getInputBuffer(ii)!!
                        val size = ex.readSampleData(buf, 0)
                        if (size < 0 || ex.sampleTime > limitUs) {
                            codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(ii, 0, size, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 1_000)
                when {
                    oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val of = codec.outputFormat
                        rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        floatPcm = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    }
                    oi >= 0 -> {
                        val buf = codec.getOutputBuffer(oi)!!.order(ByteOrder.nativeOrder())
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        val blockLen = rate * 4 / 10
                        while (buf.remaining() >= channels * (if (floatPcm) 4 else 2)) {
                            var e = 0.0
                            repeat(channels) {
                                val s = if (floatPcm) buf.float else buf.short / 32768f
                                peak = max(peak, abs(s))
                                e += s * s
                            }
                            blockSum += e / channels
                            if (++blockFrames >= blockLen) {
                                blocks += blockSum / blockFrames
                                blockSum = 0.0; blockFrames = 0
                            }
                        }
                        codec.releaseOutputBuffer(oi, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            if (blockFrames > rate / 20) blocks += blockSum / blockFrames // sons curtos
            if (blocks.isEmpty()) return null

            // Gate absoluto (-70 dB) e relativo (-10 dB abaixo da média), como no LUFS.
            val abs = blocks.filter { it > 1e-7 }
            if (abs.isEmpty()) return null
            val rel = abs.average() * 0.1
            val gated = abs.filter { it > rel }.ifEmpty { abs }
            val rmsDb = 10 * log10(gated.average()).toFloat()
            return rmsDb to peak
        } catch (e: Exception) {
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            ex.release()
        }
    }
}
