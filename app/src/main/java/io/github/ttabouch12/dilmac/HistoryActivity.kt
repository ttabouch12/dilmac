package io.github.ttabouch12.dilmac

import android.content.Intent
import android.os.Bundle

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

class HistoryActivity : ComponentActivity() {

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        val ctx = this
        super.onCreate(savedInstanceState)
        setContent {
            DilmacTheme {
                var files by mutableStateOf(TranscriptStore.list(ctx))
                var open by mutableStateOf<File?>(null)
                var confirmDelete by mutableStateOf<File?>(null)

                BackHandler(enabled = open != null) { open = null }

                Scaffold(topBar = {
                    if (open == null) {
                        LargeTopAppBar(
                            title = { Text("Saved conversations", fontWeight = FontWeight.Bold) },
                            navigationIcon = {
                                IconButton(onClick = ::finish) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                                }
                            }
                        )
                    } else {
                        val fmt = remember { SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US) }
                        val dateStr = remember(open) {
                            open?.let { f ->
                                runCatching { fmt.parse(f.nameWithoutExtension)?.let { sdf.format(it) } }
                                    .getOrNull() ?: f.nameWithoutExtension
                            } ?: ""
                        }
                        LargeTopAppBar(
                            title = { Text(dateStr, fontWeight = FontWeight.Bold) },
                            navigationIcon = {
                                IconButton(onClick = { open = null }) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                                }
                            },
                            actions = {
                                open?.let { file ->
                                    IconButton(onClick = {
                                        val text = TranscriptStore.toText(file)
                                        startActivity(Intent.createChooser(
                                            Intent(Intent.ACTION_SEND).setType("text/plain")
                                                .putExtra(Intent.EXTRA_TEXT, text), "Share conversation"))
                                    }) {
                                        Icon(Icons.Default.Share, "Share")
                                    }
                                    IconButton(onClick = { confirmDelete = file }) {
                                        Icon(Icons.Default.Delete, "Delete")
                                    }
                                }
                            }
                        )
                    }
                }) { padding ->
                    if (open == null) {
                        if (files.isEmpty()) {
                            Column(
                                Modifier.padding(padding).fillMaxSize(),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    "No saved conversations yet.\nTurn on Settings → Save transcripts and start talking.",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    modifier = Modifier.padding(32.dp),
                                )
                            }
                        } else {
                            LazyColumn(
                                Modifier.padding(padding).fillMaxSize(),
                                contentPadding = PaddingValues(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                items(files) { file ->
                                    ConversationCard(file) { open = file }
                                }
                            }
                        }
                    } else {
                        open?.let { file ->
                            LazyColumn(
                                Modifier.padding(padding).fillMaxSize(),
                                contentPadding = PaddingValues(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                items(TranscriptStore.read(file)) { entry ->
                                    EntryBubble(entry)
                                }
                            }
                        }
                    }
                }

                confirmDelete?.let { file ->
                    AlertDialog(
                        onDismissRequest = { confirmDelete = null },
                        title = { Text("Delete this conversation?") },
                        text = { Text("This cannot be undone.") },
                        confirmButton = {
                            TextButton(onClick = {
                                file.delete()
                                files = TranscriptStore.list(this)
                                open = null
                                confirmDelete = null
                            }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmDelete = null }) { Text("Cancel") }
                        }
                    )
                }
            }
        }
    }
}

// ── helpers ──────────────────────────────────────────────────────────────

private val sdf = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.US)

@Composable
private fun ConversationCard(file: File, onClick: () -> Unit) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            val name = file.nameWithoutExtension
            val title = runCatching {
                SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).parse(name)?.let { sdf.format(it) }
            }.getOrNull() ?: name
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Text("${TranscriptStore.read(file).size} lines",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val first = TranscriptStore.read(file).firstOrNull()
            first?.let {
                Spacer(Modifier.height(4.dp))
                Text(it.translation, style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun EntryBubble(entry: TranscriptStore.Entry) {
    val mine = entry.who == "Me"
    val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
    ) {
        Text(entry.who + "  " + clock.format(java.util.Date(entry.time)),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Surface(
            shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
            color = if (mine) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Column(Modifier.padding(14.dp)) {
                Text(entry.translation, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(entry.original, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.alpha(0.7f))
            }
        }
    }
}
