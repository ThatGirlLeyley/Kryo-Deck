package to.kryo.kryodeck

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val MUTED = Color(0xFF8C8C8C)
private val ERROR_RED = Color(0xFFFF6B6B)

/** One row in the Downloads panel. state: running, waiting, done, failed or cancelled. */
private data class DownloadItem(
    val id: Int,
    val title: String,
    val state: String,
    val text: String,
    val frac: Float? = null,
    // Full error text for the Details button: build, exception chain and stack trace.
    val details: String = "",
)

/** Full text for a failed download: build, time, exception chain and stack trace. */
private fun errorDetails(e: Throwable): String {
    val sb = StringBuilder()
    sb.append("Kryodeck ${BuildConfig.DRIVER_CODENAME} build ${BuildConfig.BUILD_NUMBER}\n")
    sb.append("Time: ${java.util.Date()}\n")
    var t: Throwable? = e
    var depth = 0
    while (t != null && depth < 8) {
        sb.append("${t.javaClass.name}: ${t.message}\n")
        t = t.cause
        depth++
    }
    sb.append("\n")
    try { sb.append(e.stackTraceToString()) } catch (_: Exception) {}
    return sb.toString().take(12000)
}

/** Games tab: games on this phone (Games folder) and games on the kryo.to account. */
@Composable
fun GamesScreen(ctx: Context) {
    val scope = rememberCoroutineScope()
    val folder = remember { Games.folder(ctx) }

    // Games folder
    var games by remember { mutableStateOf<List<DeviceGame>?>(null) }
    var busyPlay by remember { mutableStateOf<String?>(null) }
    var playMsg by remember { mutableStateOf<String?>(null) }
    // Temporary: the Play log dialog (last Box64/Wine command and output).
    var playLogOpen by remember { mutableStateOf(false) }
    // Frost's X11 display (the small X11 server's picture).
    var displayOpen by remember { mutableStateOf(false) }

    // kryo.to account
    var signedIn by remember { mutableStateOf(KryotoAccount.isSignedIn(ctx)) }
    var accountName by remember { mutableStateOf(KryotoAccount.name(ctx)) }
    var accountGames by remember { mutableStateOf<List<AccountGame>?>(null) }
    var accountError by remember { mutableStateOf<String?>(null) }
    var accountLoading by remember { mutableStateOf(false) }
    var signIn by remember { mutableStateOf<DeviceSignIn?>(null) }
    var signInBusy by remember { mutableStateOf(false) }
    var signInError by remember { mutableStateOf<String?>(null) }

    // Install from the kryo.to account into the Games folder
    var installingSlug by remember { mutableStateOf<String?>(null) }
    var installMsg by remember { mutableStateOf<String?>(null) }
    var installJob by remember { mutableStateOf<Job?>(null) }
    // kryo.to's browser check: the game whose download needs it, and its page
    var webGame by remember { mutableStateOf<AccountGame?>(null) }
    var webPage by remember { mutableStateOf("") }
    // Downloads panel: newest first, keeps the last 10. Saved across rotation.
    val downloadListSaver = listSaver<List<DownloadItem>, String>(
        save = { list -> list.flatMap { listOf(it.id.toString(), it.title, it.state, it.text, it.frac?.toString() ?: "", it.details) } },
        restore = { flat ->
            flat.chunked(6).mapNotNull { p ->
                if (p.size != 6) return@mapNotNull null
                DownloadItem(p[0].toIntOrNull() ?: return@mapNotNull null, p[1], p[2], p[3], p[4].toFloatOrNull(), p[5])
            }
        },
    )
    var downloads by rememberSaveable(stateSaver = downloadListSaver) { mutableStateOf<List<DownloadItem>>(emptyList()) }
    var nextDownloadId by rememberSaveable { mutableStateOf(1) }
    // Failed download whose full error text is open in the Details dialog.
    var detailsFor by remember { mutableStateOf<DownloadItem?>(null) }

    fun updateDownload(id: Int, change: (DownloadItem) -> DownloadItem) {
        downloads = downloads.map { if (it.id == id) change(it) else it }
    }

    fun loadFolder() {
        scope.launch { games = Games.scan(ctx) }
    }

    fun loadAccount() {
        if (!KryotoAccount.isSignedIn(ctx)) return
        scope.launch {
            accountLoading = true
            val r = KryotoAccount.library(ctx)
            accountLoading = false
            r.onSuccess {
                accountGames = it
                accountError = null
            }.onFailure {
                accountError = it.message ?: "Can't load your kryo.to games."
                if ((it as? AccountException)?.code == 401) {
                    KryotoAccount.signOut(ctx)
                    signedIn = false
                    accountName = ""
                    accountGames = null
                }
            }
        }
    }

    fun startInstall(g: AccountGame, link: String? = null) {
        installingSlug = g.slug
        installMsg = null
        val id = nextDownloadId++
        downloads = (listOf(DownloadItem(id, g.title, "running", "Starting...")) +
            downloads.filter { it.state != "waiting" }).take(10)
        installJob = scope.launch {
            try {
                val folder = Installer.install(ctx, g.slug, g.title, link) { p ->
                    val t = p.text()
                    val f = if ((p.stage == "download" || p.stage == "check") && p.total > 0)
                        (p.done.toFloat() / p.total.toFloat()).coerceIn(0f, 1f) else null
                    updateDownload(id) { it.copy(text = t, frac = f) }
                }
                installMsg = "Installed ${g.title} into Games/$folder."
                updateDownload(id) { it.copy(state = "done", text = "Installed into Games/$folder.", frac = 1f) }
                loadFolder()
            } catch (e: Installer.BrowserCheckNeeded) {
                // Open kryo.to's game page so the check can be passed there.
                updateDownload(id) { it.copy(state = "waiting", text = "Waiting for the browser check on kryo.to...", frac = null) }
                webPage = e.pageUrl
                webGame = g
            } catch (e: CancellationException) {
                installMsg = "Install of ${g.title} was cancelled."
                updateDownload(id) { it.copy(state = "cancelled", text = "Cancelled.", frac = null) }
            } catch (e: Exception) {
                val short = e.message ?: e.javaClass.simpleName
                installMsg = "Install of ${g.title} failed: $short"
                updateDownload(id) {
                    it.copy(state = "failed", text = "Failed: $short", frac = null, details = errorDetails(e))
                }
            } finally {
                // The browser dialog blocks Install buttons on its own (webGame != null),
                // so clear the job here in every case, including BrowserCheckNeeded.
                installingSlug = null
                installJob = null
            }
        }
    }

    fun beginSignIn() {
        signInError = null
        signInBusy = true
        scope.launch {
            val r = KryotoAccount.startSignIn()
            signInBusy = false
            r.onSuccess { signIn = it }
                .onFailure { signInError = it.message ?: "Could not start sign-in." }
        }
    }

    fun openUrl(url: String) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            signInError = "No browser to open kryo.to/link."
        }
    }

    // Scan on first open, and again when the tab comes back.
    LaunchedEffect(Unit) {
        loadFolder()
        loadAccount()
    }

    // Wait for the person to approve the code on kryo.to/link.
    LaunchedEffect(signIn) {
        val s = signIn ?: return@LaunchedEffect
        val r = KryotoAccount.waitForSignIn(ctx, s)
        r.onSuccess { who ->
            signIn = null
            accountName = who
            signedIn = true
            loadAccount()
        }.onFailure {
            signInError = it.message ?: "Sign-in did not finish."
            signIn = null
        }
    }

    val wg = webGame
    if (wg != null) {
        InstallBrowserDialog(
            ctx = ctx,
            slug = wg.slug,
            title = wg.title,
            pageUrl = webPage,
            onLink = { link ->
                webGame = null
                webPage = ""
                startInstall(wg, link)
            },
            onClose = {
                webGame = null
                webPage = ""
                installMsg = "Install of ${wg.title} was cancelled."
                downloads = downloads.map {
                    if (it.state == "waiting" && it.title == wg.title)
                        it.copy(state = "cancelled", text = "Cancelled.", frac = null)
                    else it
                }
            },
        )
    }

    Column(
        Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Games", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("Games on this phone and on your kryo.to account", fontSize = 14.sp, color = MUTED)
            }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(
                onClick = {
                    games = null
                    accountGames = null
                    loadFolder()
                    loadAccount()
                },
                enabled = games != null && !accountLoading,
            ) { Text("Refresh") }
        }

        Spacer(Modifier.height(10.dp))

        // ---------- Downloads ----------
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Downloads", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            if (downloads.any { it.state != "running" && it.state != "waiting" }) {
                TextButton(onClick = {
                    downloads = downloads.filter { it.state == "running" || it.state == "waiting" }
                }) { Text("Clear finished") }
            }
        }
        if (downloads.isEmpty()) {
            Text(
                "No downloads yet. Tap Install on a kryo.to game to start one.",
                fontSize = 13.sp,
                color = MUTED,
                modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
            )
        } else {
            Column(
                Modifier.fillMaxWidth().background(MaterialThemeSurface, RoundedCornerShape(10.dp)).padding(12.dp),
            ) {
                downloads.forEachIndexed { i, d ->
                    if (i > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text(d.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    if (d.state == "running") {
                        if (d.frac != null) {
                            LinearProgressIndicator(
                                progress = { d.frac },
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            )
                        } else {
                            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                        }
                    }
                    Row(
                        Modifier.padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (d.state == "running" || d.state == "waiting") {
                            CircularProgressIndicator(Modifier.width(12.dp).height(12.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            d.text,
                            fontSize = 13.sp,
                            color = if (d.state == "failed") ERROR_RED else MUTED,
                            modifier = Modifier.weight(1f),
                        )
                        if (d.state == "failed" && d.details.isNotEmpty()) {
                            TextButton(onClick = { detailsFor = d }) { Text("Details") }
                        }
                    }
                }
            }
        }

        // Temporary: full error text for a failed download, with Copy.
        val showDetails = detailsFor
        if (showDetails != null) {
            AlertDialog(
                onDismissRequest = { detailsFor = null },
                title = { Text("Error details: ${showDetails.title}") },
                text = {
                    SelectionContainer {
                        Text(
                            showDetails.details,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        try {
                            val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cb.setPrimaryClip(ClipData.newPlainText("Kryodeck error details", showDetails.details))
                        } catch (_: Exception) {}
                    }) { Text("Copy") }
                },
                dismissButton = {
                    TextButton(onClick = { detailsFor = null }) { Text("Close") }
                },
            )
        }

        Spacer(Modifier.height(10.dp))

        // ---------- kryo.to account ----------
        Text("On your kryo.to account", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)

        if (!signedIn) {
                                    Text("Sign in to see the games on your kryo.to account here. Signed-in games can be installed to this phone with Install.",
                fontSize = 13.sp,
                color = MUTED,
                modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
            )
            val s = signIn
            if (s == null) {
                Button(onClick = { beginSignIn() }, enabled = !signInBusy) {
                    Text(if (signInBusy) "Starting..." else "Sign in to kryo.to")
                }
            } else {
                Column(
                    Modifier.fillMaxWidth().background(MaterialThemeSurface, RoundedCornerShape(10.dp)).padding(14.dp),
                ) {
                    Text("Your sign-in code", fontSize = 13.sp, color = MUTED)
                    Text(
                        s.userCode,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 4.sp,
                        modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                    )
                    Text(
                        "Open kryo.to/link on any device, sign in, and approve this code. " +
                            "This screen moves on by itself when it is approved.",
                        fontSize = 13.sp,
                        color = MUTED,
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { openUrl(s.verifyUrl) }) { Text("Open kryo.to/link") }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = {
                            signIn = null
                            signInError = null
                        }) { Text("Cancel") }
                    }
                    Row(
                        Modifier.padding(top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.width(16.dp).height(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Waiting for approval...", fontSize = 13.sp, color = MUTED)
                    }
                }
            }
            signInError?.let {
                Text(it, color = ERROR_RED, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
            }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Signed in as ${accountName.ifEmpty { "kryo.to account" }}",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = {
                    KryotoAccount.signOut(ctx)
                    signedIn = false
                    accountName = ""
                    accountGames = null
                    accountError = null
                }) { Text("Sign out") }
            }
            accountError?.let {
                Text(it, color = ERROR_RED, fontSize = 14.sp, modifier = Modifier.padding(vertical = 5.dp))
                if (it.contains("Sign in again", ignoreCase = true)) {
                    OutlinedButton(onClick = { beginSignIn() }) { Text("Sign in again") }
                }
            }
            val list = accountGames
            if (list == null) {
                Text(
                    if (accountLoading) "Loading your kryo.to games..." else "No account games loaded yet.",
                    fontSize = 13.sp,
                    color = MUTED,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            } else if (list.isEmpty()) {
                Text(
                    "No games saved on your kryo.to account yet.",
                    fontSize = 14.sp,
                    color = MUTED,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                Text(
                    "${list.size} game${if (list.size == 1) "" else "s"} on your account",
                    fontSize = 13.sp,
                    color = MUTED,
                    modifier = Modifier.padding(top = 2.dp),
                )
                list.forEach { g ->
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(g.title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                            Text(
                                "${g.statusLabel}  ·  Size: ${g.size ?: "unknown"}",
                                fontSize = 13.sp,
                                color = MUTED,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                            Text(
                                "Can play with: ${g.kind.canPlay}",
                                fontSize = 13.sp,
                                color = MUTED,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        if (installingSlug == g.slug) {
                            OutlinedButton(onClick = {
                                Installer.cancel()
                                installJob?.cancel()
                            }) { Text("Cancel") }
                        } else {
                            OutlinedButton(
                                enabled = installingSlug == null && webGame == null,
                                onClick = { startInstall(g) },
                            ) { Text("Install") }
                        }
                    }
                }
            }
            installMsg?.let {
                Text(
                    it,
                    fontSize = 13.sp,
                    color = Color(0xFFF5F5F5),
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }

        Spacer(Modifier.height(18.dp))
        HorizontalDivider()
        Spacer(Modifier.height(12.dp))

        // ---------- Games folder ----------
        Text("On this phone", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        playMsg?.let {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    it,
                    fontSize = 13.sp,
                    color = Color(0xFFF5F5F5),
                    modifier = Modifier.weight(1f).padding(bottom = 4.dp),
                )
                TextButton(onClick = { playLogOpen = true }) { Text("Play log") }
                TextButton(onClick = { displayOpen = true }) { Text("Display") }
            }
        }
        if (displayOpen) {
            AlertDialog(
                onDismissRequest = { displayOpen = false },
                title = { Text("Frost display (X11)") },
                text = { FrostDisplay(Modifier.fillMaxWidth()) },
                confirmButton = {
                    TextButton(onClick = { displayOpen = false }) { Text("Close") }
                },
            )
        }
        if (playLogOpen) {
            var logText by remember { mutableStateOf(KryotoPlayer.lastLogText) }
            var crashText by remember { mutableStateOf(Crash.read(ctx)) }
            LaunchedEffect(playLogOpen) {
                while (playLogOpen) {
                    logText = KryotoPlayer.lastLogText
                    crashText = Crash.read(ctx)
                    kotlinx.coroutines.delay(700)
                }
            }
            // The Play log and, below it, the last saved crash (kryoto/crash.txt).
            val fullText = buildString {
                append(if (logText.isBlank()) "No log yet. Tap Play first." else logText)
                if (crashText.isNotBlank()) {
                    append("\n\n--- Crash (saved to ${Crash.file(ctx).path}) ---\n")
                    append(crashText)
                }
            }
            AlertDialog(
                onDismissRequest = { playLogOpen = false },
                title = { Text("Play log") },
                text = {
                    SelectionContainer {
                        Text(
                            fullText,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        try {
                            val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cb.setPrimaryClip(ClipData.newPlainText("Kryodeck play log", fullText))
                        } catch (_: Exception) {}
                    }) { Text("Copy") }
                },
                dismissButton = {
                    TextButton(onClick = { playLogOpen = false }) { Text("Close") }
                },
            )
        }
        Text(
            "Games folder: ${folder.path}",
            fontSize = 12.sp,
            color = MUTED,
            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
        )
        Text(
            "Put each game in its own folder inside the Games folder, then tap Refresh.",
            fontSize = 13.sp,
            color = MUTED,
            modifier = Modifier.padding(bottom = 6.dp),
        )

        val list = games
        if (list == null) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 20.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.width(22.dp).height(22.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Scanning the Games folder...", color = MUTED)
            }
        } else if (list.isEmpty()) {
            Text(
                "No games in the Games folder yet.",
                fontSize = 14.sp,
                color = MUTED,
                modifier = Modifier.padding(vertical = 12.dp),
            )
        } else {
            Text(
                "${list.size} game${if (list.size == 1) "" else "s"}  ·  ${formatBytes(list.sumOf { it.sizeBytes })} total",
                fontSize = 13.sp,
                color = MUTED,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            list.forEach { g ->
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            g.title,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 17.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(formatBytes(g.sizeBytes), fontSize = 14.sp, color = MUTED)
                    }
                    val playable = PlayableGame(g.key, g.title, g.kind, java.io.File(folder, g.key))
                    Text(
                        "${g.kind.label}  ·  Can play with: ${Players.summary(ctx, playable)}",
                        fontSize = 13.sp,
                        color = MUTED,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    // Ask the picked player through the small interface: canPlay, play, stop.
                    val player = Players.pick(ctx, playable)
                    if (player != null) {
                        val settings = KryotoPlayer.loadSettings(ctx, turnip = g.turnip)
                        Row(
                            Modifier.fillMaxWidth().padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(
                                enabled = busyPlay == null,
                                onClick = {
                                    busyPlay = g.key
                                    playMsg = null
                                    scope.launch {
                                        val err = if (player.canPlay(playable)) player.play(ctx, playable, settings)
                                        else "This player cannot run this game."
                                        busyPlay = null
                                        playMsg = (err ?: "Started in ${player.name}.") + "  [${g.title}]"
                                    }
                                },
                            ) { Text(if (busyPlay == g.key) "Starting..." else "Play (${player.name})") }
                        }
                    }
                    // Turnip is the open Vulkan driver for Adreno GPUs. The choice is
                    // saved per game now and will be handed to the player later.
                    Row(
                        Modifier.fillMaxWidth().padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = g.turnip,
                            onCheckedChange = { on ->
                                Games.setTurnip(ctx, g.key, on)
                                games = list.map { if (it.key == g.key) it.copy(turnip = on) else it }
                            },
                        )
                        Text("Use Turnip driver", fontSize = 14.sp)
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        HorizontalDivider()
        Text(
            "Frost (the built-in player) works like Winlator: a SNOW (Wine) container on the phone " +
                "with Box64, DXVK and a phone driver or Turnip. Play starts the game's first .exe with " +
                "Box64 and SNOW (Wine). DXVK and the graphics drivers are not built yet. " +
                "GameNative is an optional add-on, not required.",
            fontSize = 13.sp,
            color = MUTED,
            modifier = Modifier.padding(top = 10.dp, bottom = 8.dp),
        )
    }
}

private val MaterialThemeSurface = Color(0xFF141414)
