package app.linklens.android.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.linklens.android.Phase
import app.linklens.android.R
import app.linklens.android.StreamController
import app.linklens.android.UiState
import app.linklens.android.ads.BannerAd
import app.linklens.android.net.Discovery
import app.linklens.android.net.PcTarget
import app.linklens.android.net.Proto
import app.linklens.android.ui.AppLogo
import app.linklens.android.ui.ListRow
import app.linklens.android.ui.SectionCard
import app.linklens.android.ui.SectionTitle
import app.linklens.android.ui.theme.BrandGradient
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

@Composable
fun HomeScreen(state: UiState, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val discovery = remember { Discovery(ctx) }
    DisposableEffect(Unit) {
        discovery.start()
        onDispose { discovery.stop() }
    }
    val pcs by discovery.pcs.collectAsState()
    val searching by discovery.searching.collectAsState()
    val recent = remember(state.phase) { StreamController.prefs.recent }
    var manual by remember { mutableStateOf(false) }
    var usbHelp by remember { mutableStateOf(false) }
    val invalidQr = stringResource(R.string.invalid_qr)

    fun scan() {
        val opts = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).enableAutoZoom().build()
        GmsBarcodeScanning.getClient(ctx, opts).startScan()
            .addOnSuccessListener { code ->
                val t = PcTarget.fromUri(code.rawValue ?: "")
                if (t != null) StreamController.connect(t) else Toast.makeText(ctx, invalidQr, Toast.LENGTH_LONG).show()
            }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).statusBarsPadding().padding(horizontal = 20.dp)
        ) {
            // Header
            Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                AppLogo(40)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
                    Text(stringResource(R.string.tagline), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onSettings) { Icon(Icons.Rounded.Settings, stringResource(R.string.settings), tint = MaterialTheme.colorScheme.onBackground) }
            }

            Text(stringResource(R.string.connect_title), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground)
            Text(stringResource(R.string.connect_sub), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))

            // Big QR button
            Surface(
                onClick = { scan() },
                shape = RoundedCornerShape(20.dp),
                color = Color.Transparent,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.background(BrandGradient).padding(20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(56.dp).background(Color.White.copy(alpha = .18f), RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.QrCodeScanner, null, tint = Color.White, modifier = Modifier.size(32.dp))
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.scan_qr), color = Color.White, style = MaterialTheme.typography.titleLarge)
                        Text(stringResource(R.string.scan_qr_sub), color = Color.White.copy(alpha = .85f), style = MaterialTheme.typography.bodySmall)
                    }
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Color.White)
                }
            }

            Spacer(Modifier.height(16.dp))

            // Recent
            if (recent.isNotEmpty()) {
                SectionCard(Modifier.padding(bottom = 12.dp)) {
                    SectionTitle(Icons.Rounded.History, stringResource(R.string.recent))
                    recent.take(3).forEach { pc ->
                        ListRow(Icons.Rounded.Computer, pc.name, pc.hosts.firstOrNull(), onClick = { StreamController.connect(pc, "") }) {
                            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
                        }
                    }
                }
            }

            // Discovered PCs
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SectionTitle(Icons.Rounded.Lan, stringResource(R.string.pcs_nearby)) }
                    if (searching) CircularProgressIndicator(Modifier.size(18.dp).padding(bottom = 12.dp), strokeWidth = 2.dp)
                }
                if (pcs.isEmpty()) {
                    Text(
                        if (searching) stringResource(R.string.searching) + "  " + stringResource(R.string.no_pcs) else stringResource(R.string.no_pcs),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    pcs.forEach { pc ->
                        ListRow(Icons.Rounded.Computer, pc.name, pc.hosts.joinToString(), onClick = { StreamController.connect(pc, "") }) {
                            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            // Manual IP / USB: full-width rows so long (e.g. Bengali) labels never get cut off
            SectionCard {
                ListRow(Icons.Rounded.Edit, stringResource(R.string.manual_ip), onClick = { manual = true }) {
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
                }
                ListRow(Icons.Rounded.Usb, stringResource(R.string.usb), onClick = { usbHelp = true }) {
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
                }
            }
            Spacer(Modifier.height(20.dp))
        }
        Box(Modifier.navigationBarsPadding()) { BannerAd() }
    }

    // ---- Dialogs ----
    if (state.phase == Phase.Connecting) {
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            icon = { CircularProgressIndicator() },
            title = { Text(stringResource(R.string.connecting)) },
            text = { Text(state.pcName) },
        )
    }
    if (state.phase == Phase.NeedPin) PinDialog(state)
    if (state.phase == Phase.Error) {
        AlertDialog(
            onDismissRequest = { StreamController.clearError() },
            confirmButton = { TextButton(onClick = { StreamController.clearError() }) { Text("OK") } },
            title = { Text(state.pcName.ifEmpty { stringResource(R.string.app_name) }) },
            text = { Text(stringResource(if (state.error == "busy") R.string.pc_busy else R.string.connect_failed)) },
        )
    }
    if (manual) ManualDialog(onDismiss = { manual = false })
    if (usbHelp) {
        AlertDialog(
            onDismissRequest = { usbHelp = false },
            icon = { Icon(Icons.Rounded.Usb, null) },
            title = { Text(stringResource(R.string.usb)) },
            text = { Text(stringResource(R.string.usb_help)) },
            confirmButton = {
                Button(onClick = {
                    usbHelp = false
                    StreamController.connect(PcTarget("USB", listOf("127.0.0.1"), Proto.DEFAULT_PORT))
                }) { Text(stringResource(R.string.connect)) }
            },
            dismissButton = { TextButton(onClick = { usbHelp = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun PinDialog(state: UiState) {
    var pin by remember { mutableStateOf("") }
    LaunchedEffect(state.wrongPin) { if (state.wrongPin) pin = "" }
    AlertDialog(
        onDismissRequest = { StreamController.cancelPin() },
        icon = { Icon(Icons.Rounded.Password, null) },
        title = { Text(stringResource(R.string.enter_pin)) },
        text = {
            Column {
                Text(stringResource(R.string.enter_pin_sub, state.pcName))
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = pin,
                    onValueChange = { v -> pin = v.filter { it.isDigit() }.take(6) },
                    singleLine = true,
                    isError = state.wrongPin,
                    supportingText = { if (state.wrongPin) Text(stringResource(R.string.wrong_pin)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    textStyle = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(enabled = pin.length == 6, onClick = { state.target?.let { StreamController.connect(it, pin) } }) {
                Text(stringResource(R.string.connect))
            }
        },
        dismissButton = { TextButton(onClick = { StreamController.cancelPin() }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ManualDialog(onDismiss: () -> Unit) {
    var ip by remember { mutableStateOf("") }
    var port by remember { mutableStateOf(Proto.DEFAULT_PORT.toString()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Edit, null) },
        title = { Text(stringResource(R.string.manual_ip)) },
        text = {
            Column {
                OutlinedTextField(
                    value = ip, onValueChange = { ip = it.trim() }, singleLine = true,
                    label = { Text(stringResource(R.string.ip_address)) }, placeholder = { Text("192.168.1.10") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = port, onValueChange = { port = it.filter { c -> c.isDigit() }.take(5) }, singleLine = true,
                    label = { Text(stringResource(R.string.port)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(enabled = ip.isNotEmpty(), onClick = {
                onDismiss()
                StreamController.connect(PcTarget(ip, listOf(ip), port.toIntOrNull() ?: Proto.DEFAULT_PORT))
            }) { Text(stringResource(R.string.connect)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
