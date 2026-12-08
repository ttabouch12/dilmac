package io.github.ttabouch12.dilmac

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

class SettingsActivity : ComponentActivity() {
    private lateinit var catalog: VoiceCatalog

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        catalog = VoiceCatalog(this)
        setContent {
            DilmacTheme {
                val s = remember { mutableStateOf(SettingsStore.load(this)) }
                val languages = remember { mutableStateListOf<Lang>(Languages.ENGLISH, Languages.TURKISH) }
                LaunchedEffect(Unit) { Languages.load(this@SettingsActivity) { list -> languages.clear(); languages.addAll(list) } }
                var langPicker by remember { mutableStateOf<Pair<String, Lang>?>(null) }
                data class VP(val title: String, val opts: List<ConversationEngine.VoiceOption>, val sel: String?)
                var voicePicker by remember { mutableStateOf<VP?>(null) }
                fun change(n: AppSettings) { s.value = n; SettingsStore.save(this@SettingsActivity, n) }
                Scaffold(topBar = {
                    LargeTopAppBar(title = { Text("Settings", fontWeight = FontWeight.Bold) },
                        navigationIcon = { IconButton(onClick = ::finish) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
                }) { padding ->
                    LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
                        // Languages
                        item { Section("Languages") }
                        item {
                            ListItem(headlineContent = { Text("They speak") },
                                supportingContent = { Text("${flag(s.value.them.tag)} ${s.value.them.name}") },
                                modifier = Modifier.clickable { langPicker = "They speak" to s.value.them })
                        }
                        item {
                            ListItem(headlineContent = { Text("I speak") },
                                supportingContent = { Text("${flag(s.value.me.tag)} ${s.value.me.name}") },
                                modifier = Modifier.clickable { langPicker = "I speak" to s.value.me })
                        }
                        // Speech recognition
                        item { Section("Speech recognition") }
                        items(AsrChoice.entries) { c ->
                            ListItem(headlineContent = { Text(c.label) }, supportingContent = { Text(c.detail) },
                                leadingContent = { RadioButton(selected = s.value.asr == c, onClick = { change(s.value.copy(asr = c)) }) },
                                modifier = Modifier.clickable { change(s.value.copy(asr = c)) })
                        }
                        // Translation
                        item { Section("Translation") }
                        items(MtChoice.entries) { c ->
                            ListItem(headlineContent = { Text(c.label) }, supportingContent = { Text(c.detail) },
                                leadingContent = { RadioButton(selected = s.value.mt == c, onClick = { change(s.value.copy(mt = c)) }) },
                                modifier = Modifier.clickable { change(s.value.copy(mt = c)) })
                        }
                        // Free cloud keys
                        item { Section("Free cloud keys") }
                        item { TextField(s.value.groqKey, "Groq API key", "Free at console.groq.com, no card needed", secret = true) { change(s.value.copy(groqKey = it.trim())) } }
                        item { TextField(s.value.geminiKey, "Gemini API key", "Free at aistudio.google.com", secret = true) { change(s.value.copy(geminiKey = it.trim())) } }
                        item { TextField(s.value.groqWhisperModel, "Groq speech model", null) { change(s.value.copy(groqWhisperModel = it)) } }
                        item { TextField(s.value.groqLlmModel, "Groq translation model", null) { change(s.value.copy(groqLlmModel = it)) } }
                        item { TextField(s.value.geminiModel, "Gemini model", null) { change(s.value.copy(geminiModel = it)) } }
                        item { SwitchRow("Fall back to offline", "Use the phone's own engines when the cloud fails or is rate-limited", s.value.offlineFallback) { change(s.value.copy(offlineFallback = it)) } }
                        // Listening
                        item { Section("Listening") }
                        item { SwitchRow("Noise filter", "Removes background noise before recognition", s.value.noiseFilter) { change(s.value.copy(noiseFilter = it)) } }
                        item { SwitchRow("Ignore far-away voices", "Only translate people close to the phone", s.value.farFilter) { change(s.value.copy(farFilter = it)) } }
                        item { SliderRow("Far-away gate (higher = only close voices)", s.value.farGateDb, -60f..-25f, 34, "${s.value.farGateDb.toInt()} dB") { change(s.value.copy(farGateDb = it)) } }
                        item { SliderRow("Voice detection strictness", s.value.vadThreshold, 0.3f..0.9f, 11, "%.2f".format(s.value.vadThreshold)) { change(s.value.copy(vadThreshold = it)) } }
                        item { SliderRow("Pause that ends a sentence", s.value.pauseSec, 0.3f..1.5f, 11, "%.1f s".format(s.value.pauseSec)) { change(s.value.copy(pauseSec = it)) } }
                        item { SliderRow("Longest sentence before it's cut", s.value.maxSentenceSec, 4f..20f, 15, "%.0f s".format(s.value.maxSentenceSec)) { change(s.value.copy(maxSentenceSec = it)) } }
                        // People
                        item { Section("People") }
                        item { SwitchRow("Tell people apart", "Person 1, 2, 3… by voice, offline", s.value.identifySpeakers) { change(s.value.copy(identifySpeakers = it)) } }
                        item { SliderRow("Maximum people", s.value.maxPeople.toFloat(), 2f..8f, 5, "${s.value.maxPeople}") { change(s.value.copy(maxPeople = it.roundToInt())) } }
                        item { SliderRow("Same-person strictness (higher = more separate people)", s.value.sameVoice, 0.4f..0.8f, 7, "%.2f".format(s.value.sameVoice)) { change(s.value.copy(sameVoice = it)) } }
                        item { Text("Which sentences are mine?", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 24.dp, top = 8.dp, bottom = 4.dp)) }
                        items(WhoIsMe.entries) { w ->
                            ListItem(headlineContent = { Text(w.label) }, supportingContent = { Text(w.detail) },
                                leadingContent = { RadioButton(selected = s.value.whoIsMe == w, onClick = { change(s.value.copy(whoIsMe = w)) }) },
                                modifier = Modifier.clickable { change(s.value.copy(whoIsMe = w)) })
                        }
                        item { TeachVoiceItem() }
                        // Voice output
                        item { Section("Voice output") }
                        item { SwitchRow("Say my words aloud", "Your translated words play from the phone speaker", s.value.speakToThem) { change(s.value.copy(speakToThem = it)) } }
                        item { SwitchRow("Hear them in my headphones", "Each person in a different voice", s.value.speakToMe) { change(s.value.copy(speakToMe = it)) } }
                        item { SwitchRow("Headset mic for me", "With a Bluetooth headset: you on the headset, others on the phone", s.value.headsetMic) { change(s.value.copy(headsetMic = it)) } }
                        item {
                            val vo = catalog.voices(s.value.them)
                            ListItem(headlineContent = { Text("Voice they hear") }, supportingContent = { Text(voiceLabel(s.value.voiceForThem, vo)) },
                                modifier = Modifier.clickable { voicePicker = VP("Voice they hear", catalog.voices(s.value.them), s.value.voiceForThem) })
                        }
                        item {
                            val vo = catalog.voices(s.value.me)
                            ListItem(headlineContent = { Text("Voice I hear") }, supportingContent = { Text(voiceLabel(s.value.voiceForMe, vo)) },
                                modifier = Modifier.clickable { voicePicker = VP("Voice I hear", catalog.voices(s.value.me), s.value.voiceForMe) })
                        }
                        // Saved conversations
                        item { Section("Saved conversations") }
                        item { SwitchRow("Save transcripts", "Every conversation is kept on this phone as text", s.value.saveTranscripts) { change(s.value.copy(saveTranscripts = it)) } }
                        item { ListItem(headlineContent = { Text("Open saved conversations") }, modifier = Modifier.clickable { startActivity(Intent(this@SettingsActivity, HistoryActivity::class.java)) }) }
                        // Diagnostics
                        item { Section("Diagnostics") }
                        item { ListItem(headlineContent = { Text("Logs") }, supportingContent = { Text("Everything the app decided, live; share it to diagnose") },
                            modifier = Modifier.clickable { startActivity(Intent(this@SettingsActivity, LogsActivity::class.java)) }) }
                        item { ListItem(headlineContent = { Text("Health check & engine test") },
                            modifier = Modifier.clickable { startActivity(Intent(this@SettingsActivity, LabActivity::class.java)) }) }
                    }
                }
                // Dialogs
                langPicker?.let { (title, cur) ->
                    LanguagePicker(title = title, languages = languages, selected = cur,
                        onPick = { lang ->
                            // Picking the other side's language swaps the two.
                            val cur0 = s.value
                            val n = if (title == "I speak") cur0.copy(me = lang) else cur0.copy(them = lang)
                            change(when {
                                n.me.code != n.them.code -> n
                                title == "I speak" -> n.copy(them = cur0.me)
                                else -> n.copy(me = cur0.them)
                            })
                            langPicker = null
                        }, onDismiss = { langPicker = null })
                }
                voicePicker?.let { vp ->
                    val forMe = vp.title == "Voice I hear"
                    VoicePicker(title = vp.title, options = vp.opts, selected = vp.sel,
                        onPreview = { catalog.preview(it, if (forMe) s.value.me else s.value.them) },
                        onPick = { if (forMe) change(s.value.copy(voiceForMe = it)) else change(s.value.copy(voiceForThem = it)); voicePicker = null },
                        onDismiss = { voicePicker = null })
                }
            }
        }
    }
    override fun onDestroy() { super.onDestroy(); catalog.shutdown() }

    @Composable private fun TextField(value: String, label: String, support: String?, secret: Boolean = false, onChange: (String) -> Unit) {
        OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) },
            supportingText = support?.let { { Text(it) } }, visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
    }

    @Composable private fun SliderRow(title: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int, valueText: String, onChange: (Float) -> Unit) {
        Column(Modifier.padding(horizontal = 24.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(title, style = MaterialTheme.typography.bodyMedium)
                Text(valueText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(4.dp))
            Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps)
        }
    }
}
