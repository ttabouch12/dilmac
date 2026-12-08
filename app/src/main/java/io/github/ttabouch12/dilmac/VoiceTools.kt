package io.github.ttabouch12.dilmac

import android.content.Context
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Lists the phone's text-to-speech voices and plays previews, for the voice pickers. */
class VoiceCatalog(ctx: Context) {
    private var ready = false
    private val tts = TextToSpeech(ctx) { ready = it == TextToSpeech.SUCCESS }

    fun voices(lang: Lang): List<ConversationEngine.VoiceOption> = if (!ready) emptyList() else tts.voices.orEmpty()
        .filter {
            it.locale.language == Locale.forLanguageTag(lang.tag).language &&
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
        }
        .sortedWith(compareBy({ it.isNetworkConnectionRequired }, { it.name }))
        .map {
            val code = it.name.substringAfter("-x-", it.name).substringBefore("-").uppercase()
            ConversationEngine.VoiceOption(it.name, "Voice $code", it.isNetworkConnectionRequired)
        }

    fun preview(voiceName: String?, lang: Lang) {
        if (!ready) return
        val v = tts.voices.orEmpty().firstOrNull { it.name == voiceName }
        if (v != null) tts.voice = v else tts.language = Locale.forLanguageTag(lang.tag)
        val sample = when (lang.code) {
            "tr" -> "Merhaba, bugün senin sesin olacağım. Tanıştığımıza memnun oldum."
            else -> "Hello, I'll be your voice today. Nice to meet you."
        }
        tts.speak(sample, TextToSpeech.QUEUE_FLUSH, null, "preview")
    }

    fun shutdown() = tts.shutdown()
}

/**
 * "Teach my voice": records 8 s of the owner reading aloud and stores a voice fingerprint, so
 * their sentences are recognised as "Me" even when other people speak the same language.
 * Needs the microphone permission (asked on the main screen).
 */
@Composable
fun TeachVoiceItem() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var taught by remember { mutableStateOf(SettingsStore.myVoice(ctx) != null) }
    var busy by remember { mutableStateOf<String?>(null) }
    ListItem(
        headlineContent = { Text("Teach my voice") },
        supportingContent = {
            Text(busy ?: if (taught) "Taught ✓ Your sentences are recognised by your voice."
            else "Read a sentence aloud for 8 seconds so Dilmaç knows which voice is yours.")
        },
        trailingContent = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (taught && busy == null) TextButton(onClick = {
                    SettingsStore.setMyVoice(ctx, null)
                    taught = false
                    EventLog.log("voice", "taught voice forgotten")
                }) { Text("Forget") }
                Button(enabled = busy == null, onClick = {
                    scope.launch {
                        val chunks = ArrayList<FloatArray>()
                        val feed = MicFeed()
                        if (!feed.start { synchronized(chunks) { chunks += it } }) {
                            busy = "Microphone busy or not allowed"
                            delay(2500); busy = null
                            return@launch
                        }
                        for (left in 8 downTo 1) {
                            busy = "Recording… read aloud: “I am teaching Dilmaç what my voice sounds like, so it knows when I'm speaking.” ($left s)"
                            delay(1000)
                        }
                        feed.stop()
                        busy = "Learning your voice…"
                        val result = withContext(Dispatchers.Default) {
                            val audio = synchronized(chunks) { chunks.flatMap { it.asList() }.toFloatArray() }
                            val voice = MicFeed.voiceOnly(audio)
                            if (voice.size < MicFeed.RATE * 3) return@withContext "Not enough speech heard. Try again, a little closer."
                            val id = SpeakerId.tryCreate(ctx) ?: return@withContext "Voice model unavailable"
                            val fp = id.embed(voice)
                            id.release()
                            if (fp == null) "Couldn't make a voice fingerprint. Try again." else {
                                SettingsStore.setMyVoice(ctx, fp)
                                EventLog.log("voice", "taught voice saved (%.1f s of speech)".format(voice.size / 16000f))
                                null
                            }
                        }
                        if (result == null) taught = true
                        busy = result
                        if (result != null) { delay(3000); busy = null }
                    }
                }) { Text(if (taught) "Redo" else "Record") }
            }
        },
    )
}
