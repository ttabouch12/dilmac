package io.github.ttabouch12.dilmac

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

class LogsActivity : ComponentActivity() {

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        EventLog.init(this)
        super.onCreate(savedInstanceState)
        setContent {
            DilmacTheme {
                var filter by remember { mutableStateOf("All") }
                val version by EventLog.changes.collectAsState()
                val lines = remember(version, filter) {
                    EventLog.recent().filter { matches(it, filter) }
                }

                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = {
                                Column {
                                    Text("Logs")
                                    Text(
                                        "${lines.size} lines",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            },
                            navigationIcon = {
                                IconButton(onClick = ::finish) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                                }
                            },
                            actions = {
                                IconButton(onClick = {
                                    val text = EventLog.fullText()
                                    startActivity(Intent.createChooser(
                                        Intent(Intent.ACTION_SEND).setType("text/plain")
                                            .putExtra(Intent.EXTRA_TEXT, text), "Share logs"))
                                }) { Icon(Icons.Default.Share, "Share") }
                                IconButton(onClick = { EventLog.clear() }) {
                                    Icon(Icons.Default.Delete, "Clear")
                                }
                            },
                        )
                    },
                ) { padding ->
                    Column(
                        Modifier.padding(padding).fillMaxSize(),
                    ) {
                        Row(
                            Modifier.horizontalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp)
                                .padding(top = 8.dp, bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf("All", "Problems", "People", "Engines", "Voice detection").forEach { f ->
                                FilterChip(
                                    selected = filter == f,
                                    onClick = { filter = f },
                                    label = { Text(f) },
                                )
                            }
                        }

                        Text(
                            "Start a conversation, then come back here. Share the log to diagnose a problem.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        )

                        if (lines.isEmpty()) {
                            Text(
                                "No log lines yet.",
                                modifier = Modifier.fillMaxSize()
                                    .padding(12.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            val listState = rememberLazyListState()
                            LaunchedEffect(lines.size) {
                                listState.animateScrollToItem(lines.lastIndex)
                            }
                            SelectionContainer {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    itemsIndexed(lines) { index, line ->
                                        val isProblem = matches(line, "Problems")
                                        val isLine = line.contains("[line]")
                                        val textColor = when {
                                            isProblem -> MaterialTheme.colorScheme.error
                                            isLine -> MaterialTheme.colorScheme.primary
                                            else -> MaterialTheme.colorScheme.onSurface
                                        }
                                        Text(
                                            text = line,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = textColor,
                                            modifier = Modifier.padding(vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun matches(line: String, filter: String): Boolean = when (filter) {
    "All" -> true
    "Problems" -> listOf("[error]","failed","unavailable","rate limit","429","missing").any { line.contains(it, true) }
    "People" -> listOf("[people]","[split]","[voice]").any { line.contains(it, true) }
    "Engines" -> listOf("[line]","[asr]","[mt]","[engine]").any { line.contains(it, true) }
    "Voice detection" -> listOf("[vad]","[echo]").any { line.contains(it, true) }
    else -> true
}
