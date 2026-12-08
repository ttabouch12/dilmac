package io.github.ttabouch12.dilmac

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.ttabouch12.dilmac.ConversationEngine.Line
import kotlinx.coroutines.delay
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var engine: ConversationEngine
    private val lines = mutableStateListOf<Line>()
    private val languages = mutableStateListOf(Languages.ENGLISH, Languages.TURKISH)
    private var status by mutableStateOf("Tap the mic and start talking")
    private var listening by mutableStateOf(false)
    private var hearing by mutableStateOf(false)
    private var settings by mutableStateOf(AppSettings())

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        EventLog.init(this)
        engine = ConversationEngine(this, object : ConversationEngine.Listener {
            override fun onLine(line: Line) {
                val i = lines.indexOfFirst { it.id == line.id }
                if (i >= 0) lines[i] = line else lines.add(line)
            }

            override fun onRemove(id: Long) {
                lines.removeAll { it.id == id }
            }

            override fun onStatus(text: String) {
                status = text
            }

            override fun onHearing(hearing: Boolean) {
                this@MainActivity.hearing = hearing
            }
        })
        update(SettingsStore.load(this))
        Languages.load(this) { found ->
            languages.clear()
            languages.addAll(found)
            update(settings.copy( // refresh the "installed" flags of the saved choices
                me = found.firstOrNull { it.code == settings.me.code } ?: settings.me,
                them = found.firstOrNull { it.code == settings.them.code } ?: settings.them,
            ))
        }
        val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) switchListening(true) else status = "Dilmaç needs the microphone to hear the conversation"
        }
        setContent {
            DilmacTheme {
                ConversationScreen(
                    lines = lines,
                    languages = languages,
                    status = status,
                    listening = listening,
                    hearing = hearing,
                    settings = settings,
                    level = { engine.level() },
                    onSettings = ::update,
                    onMic = {
                        when {
                            listening -> switchListening(false)
                            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> switchListening(true)
                            else -> askMic.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    onClear = { lines.clear(); engine.newConversation() },
                    onOpenSettings = { startActivity(Intent(this, SettingsActivity::class.java)) },
                    onOpenHistory = { startActivity(Intent(this, HistoryActivity::class.java)) },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Settings may have changed on the settings screen.
        update(SettingsStore.load(this))
        engine.reloadMyVoice()
    }

    private fun update(s: AppSettings) {
        settings = s
        engine.apply(s)
        SettingsStore.save(this, s)
    }

    private fun switchListening(on: Boolean) {
        listening = on
        if (on) {
            engine.start()
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            engine.stop()
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun onDestroy() {
        engine.destroy()
        super.onDestroy()
    }
}

// ── screen ───────────────────────────────────────────────────────────────

@Composable
private fun ConversationScreen(
    lines: List<Line>,
    languages: List<Lang>,
    status: String,
    listening: Boolean,
    hearing: Boolean,
    settings: AppSettings,
    level: () -> Float,
    onSettings: (AppSettings) -> Unit,
    onMic: () -> Unit,
    onClear: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHistory: () -> Unit,
) {
    var picking by remember { mutableStateOf<String?>(null) } // "me" or "them"
    val c = MaterialTheme.colorScheme

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(c.primaryContainer.copy(alpha = 0.55f), c.surface, c.surface)))
    ) {
        Column(Modifier.fillMaxSize()) {
            Header(status, listening, lines.isNotEmpty(), onClear, onHistory = onOpenHistory, onSettings = onOpenSettings)
            LanguageCard(settings, onPick = { picking = it }, onSwap = { onSettings(settings.copy(me = settings.them, them = settings.me)) })
            Box(Modifier.weight(1f)) {
                if (lines.isEmpty() && !(listening && hearing)) EmptyHint(settings) else Conversation(lines, listening && hearing)
            }
            Dock(listening, settings, level, onSettings, onMic, onOpenSettings)
        }
    }

    picking?.let { who ->
        LanguagePicker(
            title = if (who == "me") "I speak" else "They speak",
            languages = languages,
            selected = if (who == "me") settings.me else settings.them,
            onPick = { lang ->
                picking = null
                val s = if (who == "me") settings.copy(me = lang) else settings.copy(them = lang)
                // Picking the other side's language swaps the two.
                onSettings(
                    when {
                        s.me.code != s.them.code -> s
                        who == "me" -> s.copy(them = settings.me)
                        else -> s.copy(me = settings.them)
                    }
                )
            },
            onDismiss = { picking = null },
        )
    }
}

@Composable
private fun Header(status: String, listening: Boolean, hasLines: Boolean, onClear: () -> Unit, onHistory: () -> Unit, onSettings: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 8.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Dilmaç", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Black)
            StatusPill(status, listening)
        }
        IconButton(onClick = onClear, enabled = hasLines) { Icon(Icons.Default.Add, "New conversation") }
        IconButton(onClick = onHistory) { Icon(Icons.AutoMirrored.Filled.List, "Saved conversations") }
        IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Settings") }
    }
}

@Composable
private fun StatusPill(status: String, listening: Boolean) {
    val c = MaterialTheme.colorScheme
    val dot by rememberInfiniteTransition(label = "dot").animateFloat(
        0.3f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "dotAlpha",
    )
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp).animateContentSize()) {
        Box(
            Modifier.size(8.dp).clip(CircleShape)
                .background(if (listening) c.primary.copy(alpha = dot) else c.outline)
        )
        Spacer(Modifier.width(8.dp))
        Text(status, style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant, maxLines = 1)
    }
}

/** "They speak  ⇄  I speak" with flags, tappable, and a swap button that spins. */
@Composable
private fun LanguageCard(settings: AppSettings, onPick: (String) -> Unit, onSwap: () -> Unit) {
    var turns by remember { mutableFloatStateOf(0f) }
    val spin by animateFloatAsState(turns, spring(dampingRatio = 0.55f), label = "swap")
    ElevatedCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), shape = RoundedCornerShape(28.dp)) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            LangSide("They speak", settings.them, Modifier.weight(1f)) { onPick("them") }
            FilledIconButton(
                onClick = { turns += 180f; onSwap() },
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
            ) {
                Icon(Icons.Default.Refresh, "Swap languages", modifier = Modifier.rotate(spin), tint = MaterialTheme.colorScheme.onTertiaryContainer)
            }
            LangSide("I speak", settings.me, Modifier.weight(1f)) { onPick("me") }
        }
    }
}

@Composable
private fun LangSide(caption: String, lang: Lang, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(caption, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("${flag(lang.tag)}  ${lang.name}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun EmptyHint(settings: AppSettings) {
    val c = MaterialTheme.colorScheme
    val float by rememberInfiniteTransition(label = "float").animateFloat(
        -6f, 6f, infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "y",
    )
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.padding(top = (12 + float).dp).size(112.dp).clip(RoundedCornerShape(36.dp))
                .background(Brush.linearGradient(listOf(c.primary, c.tertiary))),
            contentAlignment = Alignment.Center,
        ) {
            Text("💬", style = MaterialTheme.typography.displayMedium)
        }
        Spacer(Modifier.height(24.dp))
        Text("Ready when you are", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = c.onSurface)
        Spacer(Modifier.height(8.dp))
        Text(
            "Tap the mic and put the phone between you. Each person's ${settings.them.name} turns into " +
                "${settings.me.name}, in their own colour. Far-away voices and noise are ignored.",
            style = MaterialTheme.typography.bodyMedium,
            color = c.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Conversation(lines: List<Line>, hearing: Boolean) {
    val list = rememberLazyListState()
    val last = lines.lastOrNull()
    LaunchedEffect(lines.size, last?.translation, hearing) {
        val end = lines.size + (if (hearing) 1 else 0) - 1
        if (end >= 0) list.animateScrollToItem(end)
    }
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(lines, key = { it.id }) { Bubble(it, Modifier.animateItem()) }
        if (hearing) item(key = "hearing") { HearingRow(Modifier.animateItem()) }
    }
}

/** Colours per speaker, all from the Material You palette. */
@Composable
private fun speakerColors(speaker: Int): Pair<Color, Color> {
    val c = MaterialTheme.colorScheme
    return when {
        speaker == ConversationEngine.ME -> c.primary to c.onPrimary
        speaker <= 0 -> c.surfaceContainerHighest to c.onSurface
        else -> listOf(
            c.secondaryContainer to c.onSecondaryContainer,
            c.tertiaryContainer to c.onTertiaryContainer,
            c.errorContainer to c.onErrorContainer,
            c.inversePrimary to c.onSurface,
        )[(speaker - 1) % 4]
    }
}

@Composable
private fun Bubble(line: Line, modifier: Modifier) {
    if (line.speaker == ConversationEngine.UNKNOWN && !line.final) return PendingBubble(modifier)
    val mine = line.mine
    val (bg, fg) = speakerColors(line.speaker)
    val color by animateColorAsState(bg, label = "bubble")
    val label = when {
        mine -> "Me"
        line.speaker == ConversationEngine.UNKNOWN -> "…"
        else -> "P${line.speaker}"
    }
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        if (!mine) Avatar(label, color, fg)
        Spacer(Modifier.width(8.dp))
        Surface(
            color = color,
            contentColor = fg,
            shape = RoundedCornerShape(
                topStart = 24.dp, topEnd = 24.dp,
                bottomStart = if (mine) 24.dp else 6.dp,
                bottomEnd = if (mine) 6.dp else 24.dp,
            ),
            modifier = Modifier.widthIn(max = 300.dp),
        ) {
            Column(Modifier.animateContentSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (!mine && line.speaker > 0) {
                    Text("Person ${line.speaker}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(2.dp))
                }
                if (line.crosstalk) {
                    Text("⚠ people talking at once: may be mixed", style = MaterialTheme.typography.labelSmall, modifier = Modifier.alpha(0.8f))
                    Spacer(Modifier.height(2.dp))
                }
                if (!line.final) {
                    Text("Translating…", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.alpha(0.75f))
                    TypingDots()
                } else {
                    // Big text = what the reader needs: my language for me, theirs for them.
                    Text(line.translation, style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(4.dp))
                    Text(line.original, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.alpha(0.7f))
                    if (line.note.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(line.note, style = MaterialTheme.typography.labelSmall, modifier = Modifier.alpha(0.5f))
                    }
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        if (mine) Avatar(label, color, fg)
    }
}

@Composable
private fun PendingBubble(modifier: Modifier) {
    Row(modifier.fillMaxWidth().padding(start = 42.dp)) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Listening to who said what", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.alpha(0.75f))
                Spacer(Modifier.width(8.dp))
                TypingDots()
            }
        }
    }
}

@Composable
private fun HearingRow(modifier: Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Someone is talking", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.width(8.dp))
                TypingDots()
            }
        }
    }
}

@Composable
private fun Avatar(label: String, bg: Color, fg: Color) {
    Box(Modifier.size(34.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = fg, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun TypingDots() {
    val t = rememberInfiniteTransition(label = "typing")
    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(3) { i ->
            val a by t.animateFloat(
                0.2f, 1f,
                infiniteRepeatable(tween(500, delayMillis = i * 150, easing = LinearEasing), RepeatMode.Reverse),
                label = "dot$i",
            )
            Box(Modifier.size(6.dp).clip(CircleShape).background(LocalContentColor.current.copy(alpha = a)))
        }
    }
}

// ── bottom dock ──────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Dock(
    listening: Boolean,
    settings: AppSettings,
    level: () -> Float,
    onSettings: (AppSettings) -> Unit,
    onMic: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Surface(tonalElevation = 4.dp, shape = RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp)) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AssistChip(
                onClick = onOpenSettings,
                label = { Text("🎙 ${settings.asr.label.substringBefore(" ·")}  ·  🌐 ${settings.mt.label.substringBefore(" ·")}") },
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                DockToggle("🔊", "Say aloud", settings.speakToThem) { onSettings(settings.copy(speakToThem = it)) }
                MicButton(listening, level, onMic)
                DockToggle("🎧", "Hear them", settings.speakToMe) { onSettings(settings.copy(speakToMe = it)) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DockToggle(emoji: String, label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    FilterChip(
        selected = on,
        onClick = { onChange(!on) },
        label = { Text("$emoji $label") },
        shape = RoundedCornerShape(16.dp),
        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer),
    )
}

/** The mic: a gradient blob that rounds into a softer shape, spins slowly and pulses with your voice while listening. */
@Composable
private fun MicButton(listening: Boolean, level: () -> Float, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    var loud by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(listening) {
        while (listening) {
            loud = loud * 0.6f + level() * 0.4f // smooth it out so the ring breathes, not flickers
            delay(50)
        }
        loud = 0f
    }
    val corner by animateDpAsState(if (listening) 30.dp else 44.dp, spring(dampingRatio = 0.5f), label = "corner")
    val spin by rememberInfiniteTransition(label = "spin").animateFloat(
        0f, 360f, infiniteRepeatable(tween(9000, easing = LinearEasing)), label = "angle",
    )
    val ring by animateFloatAsState(1f + loud * 0.45f, spring(stiffness = 300f), label = "ring")
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(120.dp)) {
        if (listening) {
            Box(
                Modifier.size(88.dp).scale(ring).drawBehind {
                    drawCircle(Brush.radialGradient(listOf(c.tertiary.copy(alpha = 0.45f), Color.Transparent)))
                }
            )
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(88.dp)
                .rotate(if (listening) spin else 0f)
                .clip(RoundedCornerShape(corner))
                .background(
                    if (listening) Brush.linearGradient(listOf(c.error, c.tertiary))
                    else Brush.linearGradient(listOf(c.primary, c.tertiary))
                )
                .clickable(onClick = onClick),
        ) {
            Box(Modifier.rotate(if (listening) -spin else 0f)) {
                if (listening) {
                    Box(Modifier.size(26.dp).clip(RoundedCornerShape(7.dp)).background(c.onError))
                } else {
                    Icon(painterResource(R.drawable.ic_mic), "Start listening", tint = c.onPrimary, modifier = Modifier.size(38.dp))
                }
            }
        }
    }
}

