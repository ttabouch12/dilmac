package io.github.ttabouch12.dilmac

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiser
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserGtcrnModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * The conversation pipeline, per microphone:
 *
 *   mic → Silero VAD (only human speech, cut at pauses) → far-voice gate (too quiet = far away)
 *       → noise filter (GTCRN) → speaker split (pyannote: one part per person, overlaps flagged)
 *       → voice fingerprint (CAM++: me, or Person 1, 2, 3…) → speech-to-text (cloud or offline)
 *       → translation (LLM with conversation context, or ML Kit) → screen, transcript, voice.
 *
 * With a Bluetooth headset, the headset mic is a second, "me only" channel. Every decision is
 * written to [EventLog]. Listener callbacks run on the main thread.
 */
class ConversationEngine(private val ctx: Context, private val listener: Listener) {
    interface Listener {
        fun onLine(line: Line)
        fun onRemove(id: Long)
        fun onStatus(text: String)
        /** Someone is talking right now (before their sentence is finished). */
        fun onHearing(hearing: Boolean)
    }

    /** [speaker]: 0 = me, 1..n = person n, [UNKNOWN] while still being worked out. */
    data class Line(
        val id: Long,
        val speaker: Int,
        val original: String,
        val translation: String,
        val final: Boolean,
        val crosstalk: Boolean = false,
        val note: String = "",
    ) {
        val mine get() = speaker == ME
    }

    data class VoiceOption(val name: String, val label: String, val online: Boolean)

    private class Channel(val forMe: Boolean, val feed: MicFeed, val vad: Vad) {
        /** Last second of audio, so each sentence gets back the soft first syllable the detector cuts off. */
        val history = FloatArray(MicFeed.RATE)
        var total = 0L
        @Volatile var hearing = false
    }

    private class Part(val samples: FloatArray, val crosstalk: Boolean)

    var settings = AppSettings()
        private set

    private val main = Handler(Looper.getMainLooper())
    private val audioThread = Executors.newSingleThreadExecutor { Thread(it, "vad") }
    private val brain = Executors.newSingleThreadExecutor { Thread(it, "brain") }
    private val engines = Engines(ctx)
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private val tracker = SpeakerTracker()
    private val transcript = TranscriptStore(ctx)
    private val nextId = AtomicLong(0)
    private val context = ArrayDeque<String>()
    private val recentlySpoken = ArrayDeque<Pair<Long, String>>()
    private var myVoice: FloatArray? = SettingsStore.myVoice(ctx)
    private var lastPerson = 1

    @Volatile private var running = false
    private var phone: Channel? = null
    private var headset: Channel? = null

    private val speakerId: SpeakerId? by lazy { SpeakerId.tryCreate(ctx) }
    private val denoiser: OfflineSpeechDenoiser? by lazy {
        runCatching {
            OfflineSpeechDenoiser(ctx.assets, OfflineSpeechDenoiserConfig(
                model = OfflineSpeechDenoiserModelConfig(gtcrn = OfflineSpeechDenoiserGtcrnModelConfig(model = DENOISE_MODEL)),
            ))
        }.onFailure { EventLog.log("init", "noise filter unavailable: ${it.message}") }.getOrNull()
    }
    private val diarizer: OfflineSpeakerDiarization? by lazy {
        runCatching {
            OfflineSpeakerDiarization(ctx.assets, OfflineSpeakerDiarizationConfig(
                segmentation = OfflineSpeakerSegmentationModelConfig(
                    pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(model = SEGMENT_MODEL), numThreads = 2,
                ),
                embedding = SpeakerEmbeddingExtractorConfig(model = SpeakerId.MODEL, numThreads = 2),
                clustering = FastClusteringConfig(numClusters = -1, threshold = 0.5f),
                minDurationOn = 0.3f,
                minDurationOff = 0.3f,
            ))
        }.onFailure { EventLog.log("init", "speaker splitter unavailable: ${it.message}") }.getOrNull()
    }

    // TTS state (main thread)
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speakingOnPhone = 0L
    private val phoneQueue = ArrayDeque<File>()
    /** Held so the garbage collector cannot drop it mid-playback (then completion never fires and the mic stays muted). */
    private var player: MediaPlayer? = null
    private var waitingToSpeak = false
    private val unmuteWatchdog = Runnable { EventLog.log("tts", "playback did not finish: mic back on"); finishPlayback() }
    private val pendingAudio = HashMap<String, File>()

    val isRunning get() = running
    val twoMics get() = headset != null

    /** Mic loudness 0..1 for the on-screen meter. */
    fun level(): Float = maxOf(phone?.feed?.level ?: 0f, headset?.feed?.level ?: 0f)

    fun apply(s: AppSettings) {
        val old = settings
        settings = s
        tracker.join = s.sameVoice
        tracker.split = s.sameVoice - 0.2f
        tracker.maxSpeakers = s.maxPeople
        if (old.me != s.me || old.them != s.them) engines.warmOffline(s.me, s.them)
        val restart = old.headsetMic != s.headsetMic || old.vadThreshold != s.vadThreshold ||
            old.pauseSec != s.pauseSec || old.maxSentenceSec != s.maxSentenceSec
        if (running && restart) { stop(); start() }
    }

    fun reloadMyVoice() {
        myVoice = SettingsStore.myVoice(ctx)
    }

    // ── start / stop ──────────────────────────────────────────────────────

    fun start() {
        if (running) return
        running = true
        speakingOnPhone = 0L
        brain.execute { speakerId; denoiser; diarizer } // load models off the main thread
        val headsetMic = if (settings.headsetMic) connectHeadset() else null
        val builtIn = audio.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
        phone = openChannel(forMe = false, MicFeed(MediaRecorder.AudioSource.VOICE_RECOGNITION, builtIn))
        headset = headsetMic?.let { openChannel(forMe = true, MicFeed(MediaRecorder.AudioSource.VOICE_COMMUNICATION, it)) }
        if (headsetMic != null && headset == null) disconnectHeadset()
        val s = settings
        EventLog.log("start", "asr=${s.asr} mt=${s.mt} noise=${s.noiseFilter} far=${s.farFilter}@${s.farGateDb}dB " +
            "vad=${s.vadThreshold} pause=${s.pauseSec}s people=${s.identifySpeakers}/${s.maxPeople} me=${s.whoIsMe} " +
            "myVoice=${myVoice != null} headset=${headset != null} ${s.them.code}→${s.me.code}")
        when {
            phone == null -> listener.onStatus("Microphone busy or not allowed")
            headset != null -> listener.onStatus("Listening · you on headset, others on phone")
            else -> listener.onStatus("Listening…")
        }
        if (s.asr.cloud && keyFor(s.asr.name, s).isBlank() || s.mt.cloud && keyFor(s.mt.name, s).isBlank()) {
            listener.onStatus("No cloud key yet: using offline engines. Add a free key in Settings for best accuracy.")
        }
    }

    fun stop() {
        if (!running) return
        running = false
        listOfNotNull(phone, headset).forEach { it.feed.stop() }
        val channels = listOfNotNull(phone, headset)
        audioThread.execute { channels.forEach { it.vad.release() } }
        phone = null
        headset = null
        disconnectHeadset()
        listener.onHearing(false)
        listener.onStatus("Paused")
        EventLog.log("stop", "listening stopped")
    }

    /** New conversation: forget the people, start a new transcript file. */
    fun newConversation() = brain.execute { // after any sentence still being processed
        tracker.reset()
        lastPerson = 1
        context.clear()
        transcript.newConversation()
        EventLog.log("conv", "new conversation")
    }

    fun destroy() {
        stop()
        tts?.shutdown()
        brain.execute {
            engines.close()
            runCatching { speakerId?.release(); denoiser?.release(); diarizer?.release() }
        }
        brain.shutdown()
        audioThread.shutdown()
    }

    private fun openChannel(forMe: Boolean, feed: MicFeed): Channel? {
        val s = settings
        val vad = runCatching {
            Vad(ctx.assets, VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = VAD_MODEL,
                    threshold = s.vadThreshold,
                    minSilenceDuration = s.pauseSec,
                    minSpeechDuration = 0.25f,
                    windowSize = 512,
                    maxSpeechDuration = s.maxSentenceSec,
                ),
                sampleRate = MicFeed.RATE,
                numThreads = 1,
            ))
        }.onFailure { EventLog.log("init", "voice detector failed: ${it.message}") }.getOrNull() ?: return null
        val ch = Channel(forMe, feed, vad)
        val ok = feed.start { chunk -> audioThread.execute { onAudio(ch, chunk) } }
        if (!ok) {
            vad.release()
            EventLog.log("init", "${if (forMe) "headset" else "phone"} mic could not start")
            return null
        }
        return ch
    }

    // ── voice detection (audio thread) ────────────────────────────────────

    private fun onAudio(ch: Channel, chunk: FloatArray) {
        if (!running) return
        for (x in chunk) { ch.history[(ch.total % ch.history.size).toInt()] = x; ch.total++ }
        ch.vad.acceptWaveform(chunk)
        val hearing = ch.vad.isSpeechDetected()
        if (hearing != ch.hearing) {
            ch.hearing = hearing
            main.post { listener.onHearing(hearing) }
        }
        while (!ch.vad.empty()) {
            val seg = ch.vad.front()
            ch.vad.pop()
            onSegment(ch, withLeadIn(ch, seg.start.toLong(), seg.samples))
        }
    }

    private fun withLeadIn(ch: Channel, start: Long, samples: FloatArray): FloatArray {
        val from = maxOf(0L, start - LEAD_IN, ch.total - ch.history.size)
        if (from >= start) return samples
        val lead = FloatArray((start - from).toInt()) { ch.history[((from + it) % ch.history.size).toInt()] }
        return lead + samples
    }

    private fun onSegment(ch: Channel, samples: FloatArray) {
        val s = settings
        val sec = samples.size / MicFeed.RATE.toFloat()
        val db = MicFeed.voiceDb(samples)
        val where = if (ch.forMe) "headset" else "phone"
        if (sec < 0.35f) return
        if (s.farFilter && !ch.forMe && db < s.farGateDb) {
            EventLog.log("vad", "ignored far/quiet voice: %.1f s at %.0f dB (gate %.0f dB)".format(sec, db, s.farGateDb))
            return
        }
        EventLog.log("vad", "speech on $where: %.1f s at %.0f dB".format(sec, db))
        brain.execute { runCatching { process(ch, samples) }.onFailure { EventLog.log("error", "processing failed: $it") } }
    }

    // ── one sentence (brain thread) ───────────────────────────────────────

    private fun process(ch: Channel, samples: FloatArray) {
        val s = settings
        val clean = if (s.noiseFilter) denoise(samples) else samples
        val parts = if (!ch.forMe && s.identifySpeakers && clean.size >= MicFeed.RATE * 16 / 10) split(clean) else listOf(Part(clean, false))
        for (p in parts) handlePart(ch, p, s)
    }

    private fun denoise(samples: FloatArray): FloatArray {
        val d = denoiser ?: return samples
        return runCatching { d.run(samples, MicFeed.RATE).samples }.getOrNull()?.takeIf { it.isNotEmpty() } ?: samples
    }

    /** Splits a stretch of speech where the speaker changes; overlapping talk goes to the louder/longer one and is flagged. */
    private fun split(audio: FloatArray): List<Part> {
        val whole = listOf(Part(audio, false))
        val d = diarizer ?: return whole
        val segs = runCatching { d.process(audio) }.getOrNull()?.sortedBy { it.start } ?: return whole
        if (segs.map { it.speaker }.distinct().size <= 1) return whole
        class Turn(var start: Float, var end: Float, val speaker: Int, var cross: Boolean)
        val turns = mutableListOf<Turn>()
        for (g in segs) {
            val last = turns.lastOrNull()
            if (last != null && last.speaker == g.speaker && g.start - last.end < 0.5f) {
                last.end = maxOf(last.end, g.end)
                continue
            }
            if (last != null && g.start < last.end) { // two people at once
                val next = Turn(g.start, g.end, g.speaker, true)
                last.cross = true
                if (g.end - g.start > last.end - last.start) last.end = g.start else next.start = last.end
                if (next.end - next.start > 0.3f) turns += next
            } else {
                turns += Turn(g.start, g.end, g.speaker, false)
            }
        }
        val kept = turns.filter { it.end - it.start >= 0.5f }
        if (kept.size <= 1) return whole
        EventLog.log("split", kept.joinToString(" | ", "speaker change: ") {
            "s${it.speaker} %.1f–%.1fs%s".format(it.start, it.end, if (it.cross) " crosstalk" else "")
        })
        return kept.map {
            val a = (it.start * MicFeed.RATE).toInt().coerceIn(0, audio.size)
            val b = (it.end * MicFeed.RATE).toInt().coerceIn(a, audio.size)
            Part(audio.copyOfRange(a, b), it.cross)
        }
    }

    private fun handlePart(ch: Channel, p: Part, s: AppSettings) {
        val id = nextId.incrementAndGet()
        main.post { listener.onLine(Line(id, if (ch.forMe) ME else UNKNOWN, "", "", final = false, crosstalk = p.crosstalk)) }

        // Who is it? A voice fingerprint, compared with mine (if taught) and later with the others.
        val voice = MicFeed.voiceOnly(p.samples)
        val embedding = if (!ch.forMe && voice.size >= MicFeed.RATE / 2) speakerId?.embed(voice) else null
        val mine0 = myVoice
        val meSim = if (embedding != null && mine0 != null) MicFeed.cosine(embedding, mine0) else Float.NaN

        val heard = transcribe(s, p.samples, if (ch.forMe) s.me else s.them)
        if (heard == null || heard.text.isBlank()) {
            EventLog.log("asr", "no words in %.1f s (%s)".format(p.samples.size / 16000f, heard?.engine ?: "failed"))
            main.post { listener.onRemove(id) }
            return
        }
        val lang = heard.lang ?: engines.identifyLanguage(heard.text)
        val mine = ch.forMe || isMine(s, lang, meSim)
        if (mine && !ch.forMe && headset != null) { // the headset already heard me
            main.post { listener.onRemove(id) }
            return
        }
        if (!mine && TextRules.isEcho(heard.text, spokenRecently())) {
            EventLog.log("echo", "ignored our own voice: ${heard.text}")
            main.post { listener.onRemove(id) }
            return
        }
        val speaker = when {
            mine -> ME
            !s.identifySpeakers -> 1
            embedding == null -> lastPerson
            else -> tracker.assign(embedding, canBeNew = voice.size >= MicFeed.RATE * 6 / 5).let { (who, sim) ->
                EventLog.log("people", "Person $who (similarity %.2f, %.1f s voice%s)".format(sim, voice.size / 16000f,
                    if (meSim.isNaN()) "" else ", me %.2f".format(meSim)))
                who
            }
        }
        if (speaker > 0) lastPerson = speaker

        // Translate from the language actually spoken into the other one.
        val from = if (lang == s.me.code) s.me else s.them
        val to = if (from == s.me) s.them else s.me
        val (translation, mtNote) = translate(s, heard.text, from, to)
        val who = if (speaker == ME) "Me" else "Person $speaker"
        val note = "${heard.engine.substringBefore(" ·")} ${heard.ms} ms · $mtNote"
        EventLog.log("line", "$who [$lang${if (p.crosstalk) ", crosstalk" else ""}] ${heard.text} → $translation ($note)")
        main.post {
            listener.onLine(Line(id, speaker, heard.text, translation, final = true, crosstalk = p.crosstalk, note = note))
            speak(translation, speaker)
        }
        context.addLast("$who: ${heard.text} → $translation")
        while (context.size > 6) context.removeFirst()
        if (s.saveTranscripts) runCatching { transcript.append(who, heard.text, translation, lang) }
    }

    private fun isMine(s: AppSettings, lang: String, meSim: Float): Boolean {
        val byLanguage = lang == s.me.code
        val taught = !meSim.isNaN()
        return when (s.whoIsMe) {
            WhoIsMe.LANGUAGE -> byLanguage
            WhoIsMe.VOICE -> if (taught) meSim >= ME_SIM else byLanguage
            WhoIsMe.AUTO -> when {
                taught && meSim >= ME_SIM -> true
                taught && meSim < NOT_ME_SIM -> false
                else -> byLanguage
            }
        }
    }

    private fun transcribe(s: AppSettings, audio: FloatArray, hint: Lang): Heard? {
        // Chosen engine, then the other cloud engine if it has a key, then the phone.
        val chain = listOf(s.asr) + AsrChoice.values().filter { it.cloud && it != s.asr && keyFor(it.name, s).isNotBlank() } +
            listOfNotNull(AsrChoice.PHONE.takeIf { s.offlineFallback && s.asr != AsrChoice.PHONE })
        for ((i, c) in chain.withIndex()) {
            try {
                val h = engines.transcribe(c, s, audio, hint)
                return if (i == 0) h else h.copy(engine = "${c.label.substringBefore(" ·")} (fallback)")
            } catch (e: Exception) {
                noteFailure(s, c.name, e)
            }
        }
        return null
    }

    private fun translate(s: AppSettings, text: String, from: Lang, to: Lang): Pair<String, String> {
        val chain = listOf(s.mt) + MtChoice.values().filter { it != MtChoice.MLKIT && it != s.mt && keyFor(it.name, s).isNotBlank() } +
            listOfNotNull(MtChoice.MLKIT.takeIf { s.offlineFallback && s.mt != MtChoice.MLKIT })
        for ((i, c) in chain.withIndex()) {
            try {
                val (out, ms) = engines.translate(c, s, text, from, to, if (c == MtChoice.MLKIT) emptyList() else context.toList())
                if (out.isNotBlank()) return out to "${c.label.substringBefore(" ·")} $ms ms" + if (i == 0) "" else " (fallback)"
            } catch (e: Exception) {
                noteFailure(s, c.name, e)
            }
        }
        return "…" to "translation failed"
    }

    private var lastWarn = 0L

    /** Logs every failure and tells the user the reason in plain words, at most every 20 s. */
    private fun noteFailure(s: AppSettings, engine: String, e: Exception) {
        val msg = e.message.orEmpty()
        EventLog.log("engine", "$engine failed: $msg")
        val name = engine.lowercase().replaceFirstChar { it.uppercase() }
        val why = when {
            msg.startsWith("no ") -> "$name has no key: add it in Settings"
            e is EngineException && e.rateLimited -> "$name free limit reached for a moment"
            "HTTP 401" in msg || "HTTP 403" in msg -> "$name rejected the key: check it in Settings"
            "HTTP 404" in msg || "model_not_found" in msg -> "$name model not found: check the model name in Settings"
            Regex("HTTP 5\\d\\d").containsMatchIn(msg) -> "$name is overloaded right now"
            e is java.io.IOException -> "$name not reachable: check internet"
            else -> "$name failed: ${msg.take(60)}"
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastWarn > 20_000) {
            lastWarn = now
            main.post { listener.onStatus("$why. Using backup engine.") }
        }
    }

    private fun keyFor(engine: String, s: AppSettings) = (if (engine == "GEMINI") s.geminiKey else s.groqKey).trim()

    // ── voice output ──────────────────────────────────────────────────────

    /** Voices for [lang], offline first; online ("HD") ones sound more natural but need internet. */
    fun voices(lang: Lang): List<VoiceOption> = voicesFor(lang).map {
        val code = it.name.substringAfter("-x-", it.name).substringBefore("-").uppercase()
        VoiceOption(it.name, "Voice $code", it.isNetworkConnectionRequired)
    }

    fun preview(voiceName: String?, forThem: Boolean) {
        val t = tts ?: return
        val lang = if (forThem) settings.them else settings.me
        brain.execute {
            val text = runCatching { engines.mlKit(PREVIEW, Languages.ENGLISH, lang) }.getOrDefault(PREVIEW)
                .let { if (lang.code == "en") PREVIEW else it }
            main.post {
                selectVoice(t, lang, voiceName, 0)
                t.setAudioAttributes(outputAttributes())
                t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "preview")
            }
        }
    }

    private fun voicesFor(lang: Lang): List<Voice> = tts?.voices.orEmpty()
        .filter {
            it.locale.language == Locale.forLanguageTag(lang.tag).language &&
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
        }
        .sortedWith(compareBy({ it.isNetworkConnectionRequired }, { it.name }))

    private fun selectVoice(t: TextToSpeech, lang: Lang, chosen: String?, person: Int) {
        val all = voicesFor(lang)
        val ordered = all.filter { it.name == chosen } + all.filter { it.name != chosen && !it.isNetworkConnectionRequired }
        if (ordered.isEmpty()) t.language = Locale.forLanguageTag(lang.tag) else t.voice = ordered[person % ordered.size]
        t.setPitch(PITCHES[(person / maxOf(ordered.size, 1)) % PITCHES.size])
    }

    private fun outputAttributes() = AudioAttributes.Builder()
        .setUsage(if (twoMics) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    private fun speak(text: String, speaker: Int) {
        val t = tts ?: return
        val s = settings
        if (!ttsReady || text.isBlank() || text == "…") return
        if (speaker == ME && s.speakToThem) {
            val id = "them${System.nanoTime()}"
            val file = File(ctx.cacheDir, "$id.wav")
            pendingAudio[id] = file
            selectVoice(t, s.them, s.voiceForThem, 0)
            t.synthesizeToFile(text, null, file, id)
            synchronized(recentlySpoken) { recentlySpoken.addLast(SystemClock.elapsedRealtime() to text) }
        } else if (speaker != ME && s.speakToMe && headphonesConnected()) {
            selectVoice(t, s.me, s.voiceForMe, maxOf(speaker, 1) - 1)
            t.setAudioAttributes(outputAttributes())
            t.speak(text, TextToSpeech.QUEUE_ADD, null, "me${System.nanoTime()}")
        }
    }

    private fun spokenRecently(): List<String> = synchronized(recentlySpoken) {
        val cutoff = SystemClock.elapsedRealtime() - 15_000
        while (recentlySpoken.isNotEmpty() && recentlySpoken.first().first < cutoff) recentlySpoken.removeFirst()
        recentlySpoken.map { it.second }
    }

    private val ttsProgress = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String) {}
        override fun onDone(utteranceId: String) {
            main.post {
                pendingAudio.remove(utteranceId)?.let {
                    phoneQueue.addLast(it)
                    if (speakingOnPhone == 0L && !waitingToSpeak) playNext()
                }
            }
        }
        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String) {
            main.post { pendingAudio.remove(utteranceId)?.delete() }
        }
    }

    /** Plays my translated words on the phone speaker; the phone mic is muted meanwhile (no echo). */
    private fun playNext(waited: Int = 0) {
        // Let whoever is talking finish first (the mic is muted while we speak), but don't wait more than 5 s.
        waitingToSpeak = phoneQueue.isNotEmpty() && speakingOnPhone == 0L && phone?.hearing == true && waited < 5_000
        if (waitingToSpeak) {
            main.postDelayed({ playNext(waited + 250) }, 250)
            return
        }
        val file = phoneQueue.removeFirstOrNull() ?: return phoneDone()
        speakingOnPhone = SystemClock.elapsedRealtime()
        phone?.feed?.muted = true
        try {
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                setDataSource(file.path)
                prepare()
                audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    ?.let { setPreferredDevice(it) }
                setOnCompletionListener { finishPlayback(); file.delete() }
                setOnErrorListener { _, _, _ -> finishPlayback(); file.delete(); true }
                start()
                main.postDelayed(unmuteWatchdog, duration.coerceAtLeast(0) + 2_000L)
            }
        } catch (e: Exception) {
            EventLog.log("tts", "speaker playback failed: ${e.message}")
            file.delete()
            playNext()
        }
    }

    private fun finishPlayback() {
        main.removeCallbacks(unmuteWatchdog)
        player?.release()
        player = null
        playNext()
    }

    private fun phoneDone() {
        speakingOnPhone = 0L
        phone?.feed?.muted = false
    }

    private fun headphonesConnected() = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
        it.type in setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
        )
    }

    // ── headset (me) ──────────────────────────────────────────────────────

    private fun connectHeadset(): AudioDeviceInfo? {
        val bt = audio.availableCommunicationDevices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        } ?: return null
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        if (!audio.setCommunicationDevice(bt)) {
            audio.mode = AudioManager.MODE_NORMAL
            return null
        }
        return audio.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        } ?: bt
    }

    private fun disconnectHeadset() {
        if (audio.communicationDevice != null) audio.clearCommunicationDevice()
        audio.mode = AudioManager.MODE_NORMAL
    }

    // Last in the class: everything it uses must already exist.
    init {
        EventLog.init(ctx)
        tts = TextToSpeech(ctx) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            tts?.setOnUtteranceProgressListener(ttsProgress)
        }
    }

    companion object {
        const val ME = 0
        const val UNKNOWN = -1
        const val VAD_MODEL = "silero_vad.onnx"
        private const val LEAD_IN = MicFeed.RATE * 3 / 10
        const val DENOISE_MODEL = "gtcrn_simple.onnx"
        const val SEGMENT_MODEL = "pyannote-segmentation-3-0.int8.onnx"
        /** Similarity to my taught voice that means "this is me" / "this is certainly not me". */
        private const val ME_SIM = 0.5f
        private const val NOT_ME_SIM = 0.25f
        private const val PREVIEW = "Hello, I'll be your voice today. Nice to meet you."
        private val PITCHES = floatArrayOf(1f, 0.85f, 1.15f, 0.93f, 1.08f)
    }
}
