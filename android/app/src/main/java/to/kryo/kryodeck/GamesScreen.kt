package to.kryo.kryodeck

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val MUTED = Color(0xFF8C8C8C)
private val ERROR_RED = Color(0xFFFF6B6B)

private fun playtime(seconds: Long): String {
    if (seconds <= 0) return ""
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    return when {
        h > 0 -> "${h}h ${m}m played"
        m > 0 -> "${m}m played"
        else -> "Under a minute played"
    }
}

/** Games tab: the Kryoto Desktop library on the same Wi-Fi, start and stop games. */
@Composable
fun GamesScreen(ctx: Context) {
    val scope = rememberCoroutineScope()
    var paired by remember { mutableStateOf(Kryoto.isPaired(ctx)) }
    var pcName by remember { mutableStateOf(Kryoto.pcName(ctx)) }
    var address by remember { mutableStateOf(Kryoto.address(ctx)) }

    // Pairing form
    var inputAddress by remember { mutableStateOf("") }
    var inputCode by remember { mutableStateOf("") }
    var pairing by remember { mutableStateOf(false) }
    var pairError by remember { mutableStateOf<String?>(null) }

    fun pairWithQr(text: String) {
        val qr = Kryoto.parsePairQr(text)
        if (qr == null) {
            pairError = "That is not a Kryoto pair QR code."
            return
        }
        if (qr.hosts.isEmpty()) {
            pairError = "This QR code has no PC address. Use the address and code instead."
            return
        }
        pairing = true
        pairError = null
        scope.launch {
            var lastError = "Could not pair."
            for (host in qr.hosts) {
                val r = Kryoto.pair(ctx, host, qr.code)
                if (r.isSuccess) {
                    pairing = false
                    pcName = r.getOrThrow()
                    address = Kryoto.address(ctx)
                    inputCode = ""
                    paired = true
                    return@launch
                }
                val e = r.exceptionOrNull() as? Kryoto.KryotoException
                lastError = e?.message ?: "Could not pair."
                // A wrong code is the same for every address: stop, do not burn tries.
                if (e != null && e.status == 401) break
            }
            pairing = false
            pairError = lastError
        }
    }

    val scanner = rememberLauncherForActivityResult(ScanContract()) { res ->
        val contents = res.contents
        if (!contents.isNullOrEmpty()) pairWithQr(contents)
    }

    fun startScan() {
        pairError = null
        scanner.launch(
            ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt("Scan the QR code shown in Kryoto Desktop")
                .setBeepEnabled(false)
                .setOrientationLocked(false)
        )
    }

    // Library
    var snapshot by remember { mutableStateOf<KryotoSnapshot?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var busyId by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        scope.launch {
            loading = true
            val r = Kryoto.snapshot(ctx)
            loading = false
            r.onSuccess {
                snapshot = it
                error = null
                if (it.name.isNotEmpty()) pcName = it.name
            }.onFailure {
                error = it.message ?: "Can't load games."
            }
        }
    }

    // While paired, refresh now and then so Play/Stop state stays current.
    LaunchedEffect(paired) {
        if (!paired) return@LaunchedEffect
        while (true) {
            refresh()
            delay(6000)
        }
    }

    Column(
        Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
    ) {
        Text("Kryoto Desktop", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(
            "Games from your PC. Start and stop them from here.",
            fontSize = 14.sp,
            color = MUTED,
            modifier = Modifier.padding(top = 2.dp, bottom = 12.dp),
        )

        if (!paired) {
            Text(
                "On the PC: Settings > Devices > Phone > \"On this network\". Then scan the QR code, " +
                    "or type the address and the 6-digit code from \"Enter details manually\".",
                fontSize = 14.sp,
                color = MUTED,
                modifier = Modifier.padding(bottom = 12.dp),
            )
            Button(
                enabled = !pairing,
                onClick = { startScan() },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (pairing) "Connecting..." else "Scan QR code")
            }
            if (pairError != null) {
                Text(pairError ?: "", color = ERROR_RED, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
            }
            Text("Or type it in:", fontSize = 13.sp, color = MUTED, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
            OutlinedTextField(
                value = inputAddress,
                onValueChange = { inputAddress = it },
                label = { Text("PC address (like 192.168.1.20:47821)") },
                singleLine = true,
                enabled = !pairing,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = inputCode,
                onValueChange = { s -> inputCode = s.filter { it.isDigit() }.take(6) },
                label = { Text("6-digit code") },
                singleLine = true,
                enabled = !pairing,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            Button(
                enabled = !pairing && inputAddress.isNotBlank() && inputCode.length == 6,
                modifier = Modifier.padding(top = 0.dp),
                onClick = {
                    pairing = true
                    pairError = null
                    scope.launch {
                        Kryoto.pair(ctx, inputAddress, inputCode)
                            .onSuccess { name ->
                                pairing = false
                                pcName = name
                                address = Kryoto.address(ctx)
                                inputCode = ""
                                paired = true
                            }
                            .onFailure {
                                pairing = false
                                pairError = it.message ?: "Could not pair."
                            }
                    }
                },
            ) {
                Text(if (pairing) "Connecting..." else "Connect")
            }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(pcName.ifEmpty { "Kryoto Desktop" }, fontWeight = FontWeight.SemiBold)
                    Text(address, fontSize = 13.sp, color = MUTED)
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { refresh() }, enabled = !loading) { Text("Refresh") }
            }
            Spacer(Modifier.height(4.dp))
            OutlinedButton(
                onClick = {
                    Kryoto.forget(ctx)
                    paired = false
                    snapshot = null
                    error = null
                    inputAddress = address
                },
                modifier = Modifier.padding(bottom = 8.dp),
            ) { Text("Disconnect") }

            error?.let {
                Text(it, color = ERROR_RED, fontSize = 14.sp, modifier = Modifier.padding(vertical = 6.dp))
                if (it.contains("Pair again", ignoreCase = true)) {
                    OutlinedButton(
                        onClick = {
                            // Keep the address, drop the dead token, show the form again.
                            val a = address
                            Kryoto.forget(ctx)
                            paired = false
                            snapshot = null
                            error = null
                            inputAddress = a
                        },
                        modifier = Modifier.padding(bottom = 8.dp),
                    ) { Text("Pair again") }
                }
            }

            val snap = snapshot
            if (snap == null) {
                if (error == null) {
                    Text(if (loading) "Loading games..." else "No games loaded yet.", color = MUTED)
                }
            } else {
                Text(
                    if (snap.games.isEmpty()) "No games in the library on this PC."
                    else "${snap.games.size} game${if (snap.games.size == 1) "" else "s"}",
                    fontSize = 13.sp,
                    color = MUTED,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                snap.games.forEach { g ->
                    val running = snap.running.contains(g.id)
                    val busy = busyId == g.id
                    HorizontalDivider(Modifier.padding(vertical = 6.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(g.title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                            val sub = buildString {
                                if (running) append("Running")
                                val pt = playtime(g.playtimeSeconds)
                                if (pt.isNotEmpty()) {
                                    if (isNotEmpty()) append("  ·  ")
                                    append(pt)
                                }
                            }
                            if (sub.isNotEmpty()) Text(sub, fontSize = 13.sp, color = MUTED)
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            enabled = busyId == null,
                            onClick = {
                                busyId = g.id
                                error = null
                                scope.launch {
                                    val r = if (running) Kryoto.stop(ctx, g.id) else Kryoto.play(ctx, g.id)
                                    busyId = null
                                    r.onFailure { error = it.message ?: "Could not ${if (running) "stop" else "start"} the game." }
                                    // Reload so the Running state and errors come from the PC.
                                    val s = Kryoto.snapshot(ctx)
                                    s.onSuccess { snapshot = it }
                                    s.onFailure { if (error == null) error = it.message }
                                }
                            },
                        ) {
                            Text(
                                when {
                                    busy -> "..."
                                    running -> "Stop"
                                    else -> "Play"
                                }
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        HorizontalDivider()
        Text(
            "Kryoto Desktop is the default way to play. GameNative (an Android launcher add-on) is optional and comes later as a download.",
            fontSize = 13.sp,
            color = MUTED,
            modifier = Modifier.padding(top = 10.dp, bottom = 8.dp),
        )
    }
}
