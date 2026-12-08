package io.github.ttabouch12.dilmac

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import kotlin.concurrent.thread
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * One microphone. Hands every 100 ms of audio to [start]'s sink (for voice detection) and keeps
 * the last 20 s so a sentence can be cut out again later.
 */
class MicFeed(
    private val source: Int = MediaRecorder.AudioSource.VOICE_RECOGNITION,
    private val device: AudioDeviceInfo? = null,
) {
    private val ring = FloatArray(RATE * 20)
    @Volatile private var written = 0L
    @Volatile private var running = false
    @Volatile private var generation = 0
    /** Feed silence instead of the mic, e.g. while our own voice plays from the speaker. */
    @Volatile var muted = false
    /** Loudness of the last 100 ms, 0..1, for the on-screen level meter. */
    @Volatile var level = 0f
        private set

    /** Total samples recorded so far. */
    fun position() = written

    @SuppressLint("MissingPermission") // callers only start after the mic permission is granted
    fun start(sink: (FloatArray) -> Unit): Boolean {
        if (running) return true
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 8)
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return false }
        device?.let { r.setPreferredDevice(it) }
        val gen = ++generation // a quick stop+start must not leave the old thread running
        running = true
        r.startRecording()
        thread(name = "mic") {
            val buf = ShortArray(RATE / 10)
            while (running && generation == gen) {
                val n = r.read(buf, 0, buf.size)
                if (n <= 0) continue
                val chunk = FloatArray(n) { if (muted) 0f else buf[it] / 32768f }
                val base = written
                var sum = 0f
                for (i in 0 until n) {
                    ring[((base + i) % ring.size).toInt()] = chunk[i]
                    sum += chunk[i] * chunk[i]
                }
                written = base + n
                level = minOf(1f, sqrt(sum / n) * 8)
                sink(chunk)
            }
            level = 0f
            r.stop()
            r.release()
        }
        return true
    }

    fun stop() {
        running = false
    }

    /** Audio between two [position] values, clipped to what is still in the buffer. */
    fun slice(from: Long, to: Long): FloatArray {
        val start = maxOf(from, to - ring.size + RATE / 2, 0L)
        if (to <= start) return FloatArray(0)
        return FloatArray((to - start).toInt()) { ring[((start + it) % ring.size).toInt()] }
    }

    companion object {
        const val RATE = 16000
        private const val FRAME = RATE * 3 / 100 // 30 ms

        /** Drops quiet 30 ms frames so pauses between words don't blur a voice fingerprint. */
        fun voiceOnly(samples: FloatArray): FloatArray {
            val frames = frameRms(samples)
            val loud = (frames.maxOrNull() ?: 0f) * 0.3f
            val threshold = maxOf(loud, 0.005f)
            val kept = frames.indices.filter { frames[it] >= threshold }
            val out = FloatArray(kept.size * FRAME)
            kept.forEachIndexed { k, f -> System.arraycopy(samples, f * FRAME, out, k * FRAME, FRAME) }
            return out
        }

        /**
         * Loudness of the voice itself in dBFS: the average of the louder half of the 30 ms frames,
         * so pauses inside a sentence don't make a nearby speaker look far away.
         */
        fun voiceDb(samples: FloatArray): Float {
            val frames = frameRms(samples).sortedDescending()
            if (frames.isEmpty()) return -100f
            val top = frames.take(maxOf(1, frames.size / 2))
            val rms = top.average().toFloat()
            return if (rms <= 1e-6f) -100f else (20 * log10(rms))
        }

        private fun frameRms(samples: FloatArray): List<Float> = (0 until samples.size / FRAME).map { f ->
            var sum = 0f
            for (i in f * FRAME until (f + 1) * FRAME) sum += samples[i] * samples[i]
            sqrt(sum / FRAME)
        }

        fun cosine(a: FloatArray, b: FloatArray): Float {
            var dot = 0f; var na = 0f; var nb = 0f
            for (i in a.indices) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
            return if (na == 0f || nb == 0f) 0f else dot / (sqrt(na) * sqrt(nb))
        }
    }
}

/** Voice fingerprints (CAM++ model via sherpa-onnx, fully offline). */
class SpeakerId(ctx: Context) {
    private val extractor = SpeakerEmbeddingExtractor(
        ctx.assets, SpeakerEmbeddingExtractorConfig(model = MODEL, numThreads = 2),
    )

    fun embed(samples: FloatArray): FloatArray? {
        val stream = extractor.createStream()
        stream.acceptWaveform(samples, MicFeed.RATE)
        stream.inputFinished()
        val out = if (extractor.isReady(stream)) extractor.compute(stream) else null
        stream.release()
        return out
    }

    fun release() = extractor.release()

    companion object {
        const val MODEL = "3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx"

        /** null when the model is missing or the native library can't load: the app then uses "Person 1" only. */
        fun tryCreate(ctx: Context): SpeakerId? = try {
            SpeakerId(ctx)
        } catch (e: Throwable) {
            Log.w("Dilmac", "speaker ID unavailable", e)
            null
        }
    }
}

/**
 * Online clustering of voice fingerprints. A sentence joins the closest known speaker when the
 * cosine similarity is at least [join]; it becomes a new person only when it is clearly different
 * (below [split]) and long enough to trust. In between it goes to the closest speaker without
 * changing that speaker's profile, so one unclear sentence can't blur someone's voice.
 */
class SpeakerTracker(
    var join: Float = 0.55f,
    var split: Float = 0.35f,
    var maxSpeakers: Int = 8,
) {
    private val centroids = mutableListOf<FloatArray>()
    private val counts = mutableListOf<Int>()

    /** @return speaker number, starting at 1, and the similarity that decided it. */
    @Synchronized
    fun assign(embedding: FloatArray, canBeNew: Boolean = true): Pair<Int, Float> {
        val e = normalize(embedding)
        var best = -1
        var bestSim = -1f
        centroids.forEachIndexed { i, c ->
            val s = dot(c, e)
            if (s > bestSim) { bestSim = s; best = i }
        }
        val isNew = best < 0 || (bestSim < split && canBeNew && centroids.size < maxSpeakers)
        if (isNew) {
            centroids += e
            counts += 1
            return centroids.size to bestSim
        }
        if (bestSim >= join) {
            val n = minOf(counts[best], 20) // recent sentences keep counting, so the profile can adapt
            val c = centroids[best]
            for (k in c.indices) c[k] = (c[k] * n + e[k]) / (n + 1)
            centroids[best] = normalize(c)
            counts[best] = counts[best] + 1
        }
        return best + 1 to bestSim
    }

    @Synchronized
    fun reset() {
        centroids.clear()
        counts.clear()
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    private fun normalize(v: FloatArray): FloatArray {
        val n = sqrt(dot(v, v)).takeIf { it > 0f } ?: 1f
        return FloatArray(v.size) { v[it] / n }
    }
}
