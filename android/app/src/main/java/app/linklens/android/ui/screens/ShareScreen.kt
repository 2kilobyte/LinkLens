package app.linklens.android.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Folder
import app.linklens.android.share.Open
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.linklens.android.R
import app.linklens.android.share.ShareMessage
import app.linklens.android.share.Sharing
import app.linklens.android.share.TransferItem
import app.linklens.android.ui.IconTile
import app.linklens.android.ui.SectionCard
import app.linklens.android.ui.SectionTitle
import java.text.DateFormat
import java.util.Date

private val URL_RE = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

fun formatBytes(n: Long): String {
    if (n <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var v = n.toDouble()
    var i = 0
    while (v >= 1024 && i < units.size - 1) { v /= 1024; i++ }
    return if (i == 0) "$n B" else "%.1f %s".format(v, units[i])
}

@Composable
fun ShareScreen(connected: Boolean, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val st by Sharing.state.collectAsState()
    var text by remember { mutableStateOf("") }
    val activity = ctx as? android.app.Activity
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            Sharing.sendUris(uris)
            activity?.let { app.linklens.android.ads.Ads.showForTransfer(it) }
        }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            Sharing.sendTree(uri)
            activity?.let { app.linklens.android.ads.Ads.showForTransfer(it) }
        }
    }
    // Android 8/9 need storage permission to save into the public Download folder.
    val storagePerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) storagePerm.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }
    // Toast for links/text that arrive while this screen is open
    var seen by remember { mutableIntStateOf(st.messages.size) }
    LaunchedEffect(st.messages.size) {
        val newest = st.messages.firstOrNull()
        if (st.messages.size > seen && newest != null && newest.incoming) {
            Toast.makeText(ctx, ctx.getString(R.string.got_from_pc, newest.text.take(80)), Toast.LENGTH_SHORT).show()
        }
        seen = st.messages.size
    }
    val ready = connected && st.connected

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back), tint = MaterialTheme.colorScheme.onBackground) }
            Text(stringResource(R.string.share_title), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f))
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!ready) {
                val msg = when {
                    !connected -> stringResource(R.string.share_need_connect)
                    st.unsupported -> stringResource(R.string.share_unsupported)
                    else -> stringResource(R.string.share_connecting)
                }
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconTile(Icons.Rounded.Info)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(msg, style = MaterialTheme.typography.bodyMedium)
                            if (st.pending > 0) Text(stringResource(R.string.share_pending, st.pending), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            // Text & links
            SectionCard {
                SectionTitle(Icons.Rounded.Link, stringResource(R.string.text_links))
                OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    placeholder = { Text(stringResource(R.string.text_hint)) },
                    minLines = 2, maxLines = 6, modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()?.let { text = if (text.isBlank()) it else "$text $it" }
                    }) { Icon(Icons.Rounded.ContentPaste, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.paste)) }
                    Spacer(Modifier.weight(1f))
                    Button(enabled = text.isNotBlank(), onClick = { Sharing.sendText(text); text = "" }) {
                        Icon(Icons.AutoMirrored.Rounded.Send, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.send))
                    }
                }
                Spacer(Modifier.height(12.dp))
                if (st.messages.isEmpty()) {
                    Text(stringResource(R.string.nothing_shared), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    st.messages.take(20).forEach { MessageRow(ctx, it) }
                }
            }

            // Files & folders
            SectionCard {
                SectionTitle(Icons.Rounded.Folder, stringResource(R.string.files_folders))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { pickFiles.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f).height(52.dp)) {
                        Icon(Icons.Rounded.Description, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.send_files), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FilledTonalButton(onClick = { pickFolder.launch(null) }, modifier = Modifier.weight(1f).height(52.dp)) {
                        Icon(Icons.Rounded.Folder, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.send_folder), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(stringResource(R.string.received_in, Sharing.receiveFolderLabel()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { Open.folder(ctx) }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                    Icon(Icons.Rounded.FolderOpen, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.open_received_folder))
                }
            }

            // Transfers
            SectionCard(Modifier.padding(bottom = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f)) { SectionTitle(Icons.Rounded.SwapVert, stringResource(R.string.transfers)) }
                    if (st.items.isNotEmpty()) TextButton(onClick = { Sharing.clearHistory() }) {
                        Icon(Icons.Rounded.DeleteSweep, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.clear))
                    }
                }
                if (st.items.isEmpty()) {
                    Text(stringResource(R.string.no_transfers), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    st.items.forEach { TransferRow(ctx, it) }
                }
            }
        }
    }
}

@Composable
private fun MessageRow(ctx: Context, m: ShareMessage) {
    val url = URL_RE.find(m.text)?.value
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (m.incoming) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(4.dp))
            Text(stringResource(if (m.incoming) R.string.from_pc else R.string.to_pc), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(m.at)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(4.dp))
        Text(m.text, style = MaterialTheme.typography.bodyMedium)
        Row {
            TextButton(onClick = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("LinkLens", m.text))
                if (Build.VERSION.SDK_INT < 33) Toast.makeText(ctx, R.string.copied, Toast.LENGTH_SHORT).show()
            }) { Icon(Icons.Rounded.ContentCopy, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.copy)) }
            if (url != null) TextButton(onClick = {
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.open)) }
        }
    }
}

@Composable
private fun TransferRow(ctx: Context, it: TransferItem) {
    val pct = if (it.bytes > 0) (it.bytesDone.toFloat() / it.bytes).coerceIn(0f, 1f) else if (it.state == "done") 1f else 0f
    val status = when (it.state) {
        "queued" -> stringResource(R.string.st_queued)
        "active" -> stringResource(if (it.incoming) R.string.st_receiving else R.string.st_sending) + " ${(pct * 100).toInt()}%"
        "done" -> stringResource(R.string.st_done)
        "failed" -> stringResource(R.string.st_failed)
        else -> stringResource(R.string.st_cancelled)
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTile(if (it.files > 1) Icons.Rounded.Folder else Icons.Rounded.Description, size = 36)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(if (it.incoming) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(4.dp))
                Text(it.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(4.dp))
            val sizes = "${formatBytes(it.bytesDone)} / ${formatBytes(it.bytes)}" +
                (if (it.files > 1) " · " + stringResource(R.string.n_files, it.filesDone, it.files) else "")
            Text("$status · $sizes", style = MaterialTheme.typography.bodySmall, color = if (it.state == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
        if (it.state == "active" || it.state == "queued") {
            IconButton(onClick = { Sharing.cancel(it.id) }) { Icon(Icons.Rounded.Close, stringResource(R.string.cancel)) }
        } else if (it.incoming && it.state == "done") {
            // One file: open it. Several files or a folder: open the folder they were saved in.
            if (it.files == 1 && it.openUri?.startsWith("content:") == true) {
                IconButton(onClick = { Open.folder(ctx, it.folder.orEmpty()) }) { Icon(Icons.Rounded.Folder, stringResource(R.string.open_folder)) }
                IconButton(onClick = { Open.file(ctx, it.openUri) }) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, stringResource(R.string.open)) }
            } else {
                IconButton(onClick = { Open.folder(ctx, it.folder.orEmpty()) }) { Icon(Icons.Rounded.FolderOpen, stringResource(R.string.open_folder)) }
            }
        }
    }
}
