package to.kryo.kryodeck

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatSize(bytes: Long): String = when {
    bytes >= 1_073_741_824L -> "%.2f GB".format(bytes / 1_073_741_824.0)
    bytes >= 1_048_576L -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

@Composable
fun CleanupScreen(ctx: Context) {
    val sp = remember { ctx.getSharedPreferences("kryodeck", Context.MODE_PRIVATE) }
    var tree by remember { mutableStateOf(sp.getString("cleanup_tree", null)?.let { Uri.parse(it) }) }
    var items by remember { mutableStateOf<List<CleanupItem>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var scanning by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(Cleanup.history(ctx)) }
    val scope = rememberCoroutineScope()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                ctx.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            } catch (_: Exception) {
            }
            sp.edit().putString("cleanup_tree", uri.toString()).apply()
            tree = uri
            message = null
            items = emptyList()
            selected = emptySet()
        }
    }

    fun scan() {
        val t = tree ?: return
        scanning = true
        message = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { Cleanup.scan(ctx, t) } }
            scanning = false
            result.onSuccess {
                items = it
                selected = it.map { i -> i.relPath }.toSet()
                if (it.isEmpty()) message = "No junk found in this folder."
            }.onFailure {
                items = emptyList()
                selected = emptySet()
                message = "Scan failed: ${it.message ?: it.javaClass.simpleName}"
            }
        }
    }

    fun deleteSelected() {
        val t = tree ?: return
        val chosen = items.filter { it.relPath in selected }
        if (chosen.isEmpty()) return
        val folder = t.lastPathSegment ?: "folder"
        scope.launch {
            // ok, failed, freed (only items where every part was deleted count as freed)
            val res = withContext(Dispatchers.IO) {
                var ok = 0
                var failed = 0
                var freed = 0L
                for (i in chosen) {
                    val (a, b, f) = Cleanup.delete(ctx, i)
                    ok += a
                    failed += b
                    freed += f
                }
                Triple(ok, failed, freed)
            }
            val freed = res.third
            Cleanup.addHistory(ctx, CleanupEntry(System.currentTimeMillis(), folder, freed, res.first, res.second))
            history = Cleanup.history(ctx)
            val rescanned = withContext(Dispatchers.IO) { runCatching { Cleanup.scan(ctx, t) } }
            rescanned.onSuccess {
                items = it
                selected = it.map { i -> i.relPath }.toSet()
            }
            message = "Deleted ${res.first}  ·  freed ${formatSize(freed)}" +
                if (res.second > 0) "  ·  ${res.second} failed" else ""
        }
    }

    LaunchedEffect(tree) { if (tree != null) scan() }

    if (confirm) {
        val chosen = items.filter { it.relPath in selected }
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Delete selected items?") },
            text = {
                BlockTabKeysWhileOpen()
                Text(
                    "This deletes ${chosen.size} item(s) (${formatSize(chosen.sumOf { it.size })}) " +
                        "from ${tree?.lastPathSegment ?: "the chosen folder"}. This cannot be undone. " +
                        "Game saves are not touched unless you ticked them.",
                )
            },
            confirmButton = {
                TextButton(onClick = { confirm = false; deleteSelected() }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }

    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Text("Cleanup", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(
            "Pick a folder. Kryodeck finds logs, temp files, caches and empty folders inside it. " +
                "It deletes only what you tick, and only inside that folder.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))

        if (tree == null) {
            Button(onClick = { picker.launch(null) }) { Text("Pick folder") }
        } else {
            Text("Folder: ${tree?.lastPathSegment ?: "?"}", fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Row {
                OutlinedButton(onClick = { scan() }, enabled = !scanning) { Text(if (scanning) "Scanning..." else "Rescan") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { picker.launch(null) }) { Text("Change folder") }
            }
            Spacer(Modifier.height(8.dp))
            message?.let {
                Text(it, color = if (it.startsWith("Scan failed")) Color(0xFFFF6B6B) else MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(6.dp))
            }

            if (items.isNotEmpty()) {
                val selectedSize = items.filter { it.relPath in selected }.sumOf { it.size }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { selected = items.map { it.relPath }.toSet() }) { Text("Select all") }
                    TextButton(onClick = { selected = emptySet() }) { Text("Clear") }
                }
                items.forEach { item ->
                    val checked = item.relPath in selected
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            selected = if (checked) selected - item.relPath else selected + item.relPath
                        }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = checked, onCheckedChange = {
                            selected = if (checked) selected - item.relPath else selected + item.relPath
                        })
                        Column(Modifier.weight(1f)) {
                            Text(item.name, fontWeight = FontWeight.SemiBold)
                            Text(item.relPath, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(item.kind, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(formatSize(item.size))
                    }
                    HorizontalDivider()
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { confirm = true },
                    enabled = selected.isNotEmpty(),
                ) { Text("Delete ${selected.size} item(s) (${formatSize(selectedSize)})") }
            }
        }

        if (history.isNotEmpty()) {
            Spacer(Modifier.height(20.dp))
            HorizontalDivider()
            Spacer(Modifier.height(12.dp))
            Text("History", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            val fmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
            history.forEach { h ->
                Text(
                    "${fmt.format(Date(h.time))}  ·  ${h.folder}  ·  freed ${formatSize(h.freed)}" +
                        (if (h.failed > 0) "  ·  ${h.failed} failed" else ""),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 3.dp),
                )
            }
        }
    }
}
