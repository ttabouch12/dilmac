package io.github.ttabouch12.dilmac

import android.content.Context
import org.json.JSONObject
import java.util.Base64

/** Speech-to-text engines. Cloud ones are more accurate; the phone's own works offline. */
enum class AsrChoice(val label: String, val detail: String, val cloud: Boolean) {
    GROQ("Groq · Whisper large-v3-turbo", "Cloud, free key. Most accurate for Turkish, ~0.5 s.", true),
    GEMINI("Google Gemini", "Cloud, free key. Good with noise and accents, ~1–2 s.", true),
    PHONE("Phone (offline)", "Pixel's own recogniser. Works without internet.", false),
}

/** Translation engines. LLMs understand context and sound natural; ML Kit is instant and offline. */
enum class MtChoice(val label: String, val detail: String, val cloud: Boolean) {
    GROQ("Groq · LLM", "Cloud, free key. Natural, uses the conversation as context, ~0.3 s.", true),
    GEMINI("Google Gemini", "Cloud, free key. Natural and context-aware, ~1 s.", true),
    MLKIT("ML Kit (offline)", "Instant and offline, more literal.", false),
}

/** How the app decides which sentences are mine. */
enum class WhoIsMe(val label: String, val detail: String) {
    AUTO("Automatic", "By my voice when it has been taught, otherwise by my language"),
    VOICE("By my voice", "Best when several people speak my language"),
    LANGUAGE("By my language", "Best when I'm the only one speaking it"),
}

/** Every option of the app; saved as JSON. */
data class AppSettings(
    val me: Lang = Languages.ENGLISH,
    val them: Lang = Languages.TURKISH,
    // Engines
    val asr: AsrChoice = AsrChoice.GROQ,
    val mt: MtChoice = MtChoice.GROQ,
    val groqKey: String = "",
    val geminiKey: String = "",
    val groqWhisperModel: String = "whisper-large-v3-turbo",
    val groqLlmModel: String = "openai/gpt-oss-120b",
    val geminiModel: String = "gemini-flash-latest",
    val offlineFallback: Boolean = true,
    // Listening
    val noiseFilter: Boolean = true,
    val farFilter: Boolean = true,
    /** Speech quieter than this (dBFS, voiced parts only) counts as far away and is ignored. */
    val farGateDb: Float = -42f,
    /** Silero VAD speech probability needed to count as a human voice. */
    val vadThreshold: Float = 0.5f,
    /** Pause that ends a sentence. */
    val pauseSec: Float = 0.6f,
    /** Longer speech is cut here so translation keeps up. */
    val maxSentenceSec: Float = 10f,
    // People
    val identifySpeakers: Boolean = true,
    val maxPeople: Int = 4,
    /** Voice similarity needed to be the same person (higher = stricter, more new people). */
    val sameVoice: Float = 0.55f,
    val whoIsMe: WhoIsMe = WhoIsMe.AUTO,
    // Voice output
    val speakToThem: Boolean = false,
    val speakToMe: Boolean = false,
    val voiceForThem: String? = null,
    val voiceForMe: String? = null,
    val headsetMic: Boolean = true,
    // History
    val saveTranscripts: Boolean = true,
) {
    fun toJson(): String = JSONObject().apply {
        put("me", "${me.code}|${me.tag}|${me.name}")
        put("them", "${them.code}|${them.tag}|${them.name}")
        put("asr", asr.name); put("mt", mt.name)
        put("groqKey", groqKey); put("geminiKey", geminiKey)
        put("groqWhisperModel", groqWhisperModel); put("groqLlmModel", groqLlmModel); put("geminiModel", geminiModel)
        put("offlineFallback", offlineFallback)
        put("noiseFilter", noiseFilter); put("farFilter", farFilter); put("farGateDb", farGateDb.toDouble())
        put("vadThreshold", vadThreshold.toDouble()); put("pauseSec", pauseSec.toDouble()); put("maxSentenceSec", maxSentenceSec.toDouble())
        put("identifySpeakers", identifySpeakers); put("maxPeople", maxPeople); put("sameVoice", sameVoice.toDouble())
        put("whoIsMe", whoIsMe.name)
        put("speakToThem", speakToThem); put("speakToMe", speakToMe)
        put("voiceForThem", voiceForThem ?: ""); put("voiceForMe", voiceForMe ?: "")
        put("headsetMic", headsetMic); put("saveTranscripts", saveTranscripts)
    }.toString()

    companion object {
        /** Groq model IDs that were shut down; saved settings using them move to the default. */
        private val RETIRED = setOf("llama-3.3-70b-versatile", "llama-3.1-8b-instant", "qwen/qwen3-32b")

        fun fromJson(json: String?): AppSettings {
            val d = AppSettings()
            if (json.isNullOrBlank()) return d
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return d
            fun lang(key: String, def: Lang) = o.optString(key).split("|").takeIf { it.size == 3 }
                ?.let { Lang(it[0], it[1], it[2], installed = true) } ?: def
            fun f(key: String, def: Float) = o.optDouble(key, def.toDouble()).toFloat()
            return AppSettings(
                me = lang("me", d.me), them = lang("them", d.them),
                asr = runCatching { AsrChoice.valueOf(o.getString("asr")) }.getOrDefault(d.asr),
                mt = runCatching { MtChoice.valueOf(o.getString("mt")) }.getOrDefault(d.mt),
                groqKey = o.optString("groqKey").trim(), geminiKey = o.optString("geminiKey").trim(),
                groqWhisperModel = o.optString("groqWhisperModel").ifBlank { d.groqWhisperModel },
                groqLlmModel = o.optString("groqLlmModel").trim().takeUnless { it.isBlank() || it in RETIRED } ?: d.groqLlmModel,
                geminiModel = o.optString("geminiModel").trim().ifBlank { d.geminiModel },
                offlineFallback = o.optBoolean("offlineFallback", d.offlineFallback),
                noiseFilter = o.optBoolean("noiseFilter", d.noiseFilter),
                farFilter = o.optBoolean("farFilter", d.farFilter),
                farGateDb = f("farGateDb", d.farGateDb),
                vadThreshold = f("vadThreshold", d.vadThreshold),
                pauseSec = f("pauseSec", d.pauseSec),
                maxSentenceSec = f("maxSentenceSec", d.maxSentenceSec),
                identifySpeakers = o.optBoolean("identifySpeakers", d.identifySpeakers),
                maxPeople = o.optInt("maxPeople", d.maxPeople),
                sameVoice = f("sameVoice", d.sameVoice),
                whoIsMe = runCatching { WhoIsMe.valueOf(o.getString("whoIsMe")) }.getOrDefault(d.whoIsMe),
                speakToThem = o.optBoolean("speakToThem", d.speakToThem),
                speakToMe = o.optBoolean("speakToMe", d.speakToMe),
                voiceForThem = o.optString("voiceForThem").ifBlank { null },
                voiceForMe = o.optString("voiceForMe").ifBlank { null },
                headsetMic = o.optBoolean("headsetMic", d.headsetMic),
                saveTranscripts = o.optBoolean("saveTranscripts", d.saveTranscripts),
            )
        }
    }
}

/** Loads and saves [AppSettings] and the enrolled voice of the phone's owner. */
object SettingsStore {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("dilmac", Context.MODE_PRIVATE)

    fun load(ctx: Context): AppSettings {
        val s = AppSettings.fromJson(prefs(ctx).getString("settings", null))
        // The Gemini key typed into the old lab screen carries over.
        val labKey = ctx.getSharedPreferences("lab", Context.MODE_PRIVATE).getString("key", "").orEmpty()
        return if (s.geminiKey.isBlank() && labKey.isNotBlank()) s.copy(geminiKey = labKey) else s
    }

    fun save(ctx: Context, s: AppSettings) = prefs(ctx).edit().putString("settings", s.toJson()).apply()

    /** Voice fingerprint recorded with "Teach my voice", or null. */
    fun myVoice(ctx: Context): FloatArray? = prefs(ctx).getString("myVoice", null)?.let { b64 ->
        val bytes = Base64.getDecoder().decode(b64)
        val buf = java.nio.ByteBuffer.wrap(bytes)
        FloatArray(bytes.size / 4) { buf.getFloat() }
    }

    fun setMyVoice(ctx: Context, v: FloatArray?) {
        val e = prefs(ctx).edit()
        if (v == null) e.remove("myVoice") else {
            val buf = java.nio.ByteBuffer.allocate(v.size * 4)
            v.forEach { buf.putFloat(it) }
            e.putString("myVoice", Base64.getEncoder().encodeToString(buf.array()))
        }
        e.apply()
    }
}
