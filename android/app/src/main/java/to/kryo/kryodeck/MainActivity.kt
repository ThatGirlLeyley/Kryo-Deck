package to.kryo.kryodeck

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Save the next crash to kryoto/crash.txt so it shows in the Play log.
        Crash.install(applicationContext)
        setContent { App() }
    }

    // D-pad left/right changes tab only when no button on the page has focus;
    // with focus on a button, the D-pad moves focus between buttons as normal.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val dir = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> -1
                KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                else -> 0
            }
            val handler = MainActivity.onHorizontal
            if (dir != 0 && handler != null && !MainActivity.dialogsAreOpen()) {
                handler(dir)
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // Left analog stick (and hat switch) left/right changes tab, with a short pause between moves.
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val handler = MainActivity.onHorizontal
        if (event.action == MotionEvent.ACTION_MOVE && handler != null) {
            val hat = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val stick = event.getAxisValue(MotionEvent.AXIS_X)
            val dir = when {
                hat <= -0.5f || stick <= -0.6f -> -1
                hat >= 0.5f || stick >= 0.6f -> 1
                else -> 0
            }
            if (dir != 0 && event.eventTime - lastHorizontalAt > 350 && !MainActivity.dialogsAreOpen()) {
                lastHorizontalAt = event.eventTime
                handler(dir)
                return true
            }
        }
        return super.dispatchGenericMotionEvent(event)
    }

    companion object {
        var onHorizontal: ((Int) -> Unit)? = null
        private var lastHorizontalAt = 0L
        private var openDialogs = 0

        fun dialogOpened() { openDialogs++ }
        fun dialogClosed() { openDialogs = (openDialogs - 1).coerceAtLeast(0) }
        fun dialogsAreOpen(): Boolean = openDialogs > 0
    }
}

/** Tells MainActivity a dialog is open, so the D-pad and stick do not change tabs behind it. */
@Composable
fun BlockTabKeysWhileOpen() {
    DisposableEffect(Unit) {
        MainActivity.dialogOpened()
        onDispose { MainActivity.dialogClosed() }
    }
}

class Prefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("kryodeck", Context.MODE_PRIVATE)

    var deviceId: String?
        get() = sp.getString("device_id", null)
        set(v) = sp.edit().putString("device_id", v).apply()

    var inputMode: InputMode
        get() = InputMode.entries.firstOrNull { it.name == sp.getString("input_mode", null) } ?: InputMode.BOTH
        set(v) = sp.edit().putString("input_mode", v.name).apply()

    var setupDone: Boolean
        get() = sp.getBoolean("setup_done", false)
        set(v) = sp.edit().putBoolean("setup_done", v).apply()
}

@Composable
fun App() {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var setupDone by remember { mutableStateOf(prefs.setupDone) }
    var deviceId by remember {
        mutableStateOf(prefs.deviceId?.takeIf { Devices.inBuild(it) } ?: Devices.detect(ctx).first.id)
    }
    var inputMode by remember { mutableStateOf(prefs.inputMode) }
    var controllerOn by remember { mutableStateOf(false) }

    LaunchedEffect(inputMode) {
        while (true) {
            controllerOn = inputMode == InputMode.BOTH && Inputs.controllerConnected()
            delay(1000)
        }
    }

    // Kryoto's dark tokens from src/styles.css (oklch 0.15/0.19/0.22/0.28 grey scale).
    val colors = darkColorScheme(
        primary = Color(0xFFF5F5F5),
        onPrimary = Color(0xFF0B0B0B),
        background = Color(0xFF0B0B0B),
        surface = Color(0xFF141414),
        onSurface = Color(0xFFF2F2F2),
        onBackground = Color(0xFFF2F2F2),
        surfaceVariant = Color(0xFF1F1F1F),
        onSurfaceVariant = Color(0xFF8C8C8C),
        outline = Color(0xFF292929),
    )

    MaterialTheme(colorScheme = colors) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            // Android 15 draws under the status and navigation bars; keep content clear of them.
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            if (!setupDone) {
                SetupFlow { d, m ->
                    prefs.deviceId = d.id
                    prefs.inputMode = m
                    prefs.setupDone = true
                    deviceId = d.id
                    inputMode = m
                    setupDone = true
                }
            } else {
                MainScreen(
                    deviceId = deviceId,
                    inputMode = inputMode,
                    controllerOn = controllerOn,
                    onDevice = { deviceId = it; prefs.deviceId = it },
                    onInput = { inputMode = it; prefs.inputMode = it },
                )
            }
            }
        }
    }
}

/** Kryoto brand: the logo and the uppercase, wide-spaced mono name. */
@Composable
fun KryoBrand(subtitle: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(
            painter = painterResource(R.drawable.kryodeck_icon),
            contentDescription = "Kryodeck logo",
            modifier = Modifier.size(34.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column {
            Text(
                "KRYODECK",
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                letterSpacing = 3.sp,
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    letterSpacing = 1.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun DeviceList(onPick: (DeviceProfile) -> Unit) {
    Devices.profiles.forEach { p ->
        Card(
            Modifier.fillMaxWidth().padding(vertical = 6.dp).clickable { onPick(p) },
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(14.dp)) {
                Text(p.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(Devices.statusText(p), color = MaterialTheme.colorScheme.primary)
                Text(p.note)
            }
        }
    }
}

@Composable
fun SetupFlow(onDone: (DeviceProfile, InputMode) -> Unit) {
    val ctx = LocalContext.current
    val (detected, exact) = remember { Devices.detect(ctx) }
    var step by remember { mutableStateOf(0) }
    var chosen by remember { mutableStateOf(detected) }
    var mode by remember { mutableStateOf(InputMode.BOTH) }

    Column(Modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState())) {
        when (step) {
            0 -> {
                KryoBrand()
                Spacer(Modifier.height(16.dp))
                Text("What are you running on?", fontSize = 20.sp)
                Spacer(Modifier.height(16.dp))
                Text("We think you are on: ${detected.name}", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    if (exact) "Detected from the device name." else "Best guess from the hardware.",
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(Devices.statusText(detected))
                Spacer(Modifier.height(20.dp))
                Button(onClick = { chosen = detected; step = 2 }) { Text("Yes, that's right") }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { step = 1 }) { Text("Change device") }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { chosen = Devices.other; step = 2 }) { Text("Not listed") }
            }
            1 -> {
                Text("Pick your device", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                DeviceList { chosen = it; step = 2 }
            }
            else -> {
                Text("How will you use Kryodeck?", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text("Device: ${chosen.name} (${Devices.statusText(chosen)})")
                Spacer(Modifier.height(12.dp))
                InputChoices(mode) { mode = it }
                Spacer(Modifier.height(16.dp))
                Button(onClick = { onDone(chosen, mode) }) { Text("Start Kryodeck") }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { step = 0 }) { Text("Back") }
            }
        }
    }
}

@Composable
fun InputChoices(selected: InputMode, onPick: (InputMode) -> Unit) {
    InputMode.entries.forEach { m ->
        Row(
            Modifier.fillMaxWidth().clickable { onPick(m) }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected == m, onClick = { onPick(m) })
            Column {
                Text(m.label, fontSize = 18.sp)
                Text(m.note)
            }
        }
    }
}

@Composable
fun MainScreen(
    deviceId: String,
    inputMode: InputMode,
    controllerOn: Boolean,
    onDevice: (String) -> Unit,
    onInput: (InputMode) -> Unit,
) {
    val ctx = LocalContext.current
    val device = Devices.byId(deviceId)
    val tabs = listOf("Stats", "Store", "Games", "Settings")
    // The picked tab survives a rotation or other recreation.
    var savedPage by rememberSaveable { mutableIntStateOf(0) }
    val pager = rememberPagerState(initialPage = savedPage, pageCount = { tabs.size })
    LaunchedEffect(pager.currentPage) { savedPage = pager.currentPage }
    val scope = rememberCoroutineScope()
    var update by remember { mutableStateOf<Updater.Info?>(null) }
    var updateMsg by remember { mutableStateOf<String?>(null) }
    var updateError by remember { mutableStateOf<String?>(null) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }
    // Update download progress (0..1, or -1 if the server gave no size), shown
    // as a bar in the update card while the APK downloads.
    var updateDownloading by remember { mutableStateOf(false) }
    var updateProgress by remember { mutableStateOf(-1f) }
    var updateDone by remember { mutableStateOf(0L) }
    var updateTotal by remember { mutableStateOf(-1L) }
    val buildNumber = remember { BuildConfig.BUILD_NUMBER }
    LaunchedEffect(Unit) { update = Updater.check(ctx) }
    LaunchedEffect(Unit) {
        while (true) {
            updateError = Updater.lastError
            downloadedApk = Updater.downloaded
            updateProgress = Updater.downloadProgress
            updateDone = Updater.downloadDone
            updateTotal = Updater.downloadTotal
            delay(250)
        }
    }
    val checkUpdate: () -> Unit = {
        scope.launch {
            updateMsg = "Checking..."
            val found = Updater.check(ctx)
            update = found
            updateMsg = if (found != null && found.buildNumber > buildNumber) "New build ${found.buildNumber} is ready." else "Kryodeck is up to date."
        }
    }
    val installUpdate: () -> Unit = {
        update?.let { found ->
            scope.launch {
                // Only this build's own codename: DECKARD updates over the standard
                // build or DECKARD, Garden over the standard build or Garden.
                updateMsg = "Downloading build ${found.buildNumber} (${BuildConfig.DRIVER_CODENAME})..."
                updateDownloading = true
                updateMsg = Updater.downloadAndInstall(ctx, found)
                updateDownloading = false
            }
        }
    }
    var showChangelog by remember { mutableStateOf(false) }
    // Show the changelog for the new build(s) first, then install.
    val askInstall: () -> Unit = {
        val found = update?.takeIf { it.buildNumber > buildNumber }
        if (found != null && found.notes.isNotBlank()) showChangelog = true else installUpdate()
    }
    val useController = inputMode == InputMode.CONTROLLER || controllerOn
    var contentFocused by remember { mutableStateOf(false) }
    LaunchedEffect(contentFocused) {
        MainActivity.onHorizontal = if (contentFocused) null else { dir ->
            scope.launch {
                val target = (pager.currentPage + dir).coerceIn(0, tabs.size - 1)
                if (target != pager.currentPage) pager.animateScrollToPage(target)
            }
        }
    }
    DisposableEffect(Unit) { onDispose { MainActivity.onHorizontal = null } }

    Column(Modifier.fillMaxSize()) {
        // Header and tabs sit in their own layer above the pages: a WebView (Store)
        // draws in its own surface and can otherwise paint over them.
        Column(Modifier.fillMaxWidth().zIndex(1f)) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                KryoBrand(subtitle = device.name.uppercase())
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth()) {
                tabs.forEachIndexed { i, name ->
                    Box(
                        Modifier.weight(1f).clickable {
                            scope.launch { pager.animateScrollToPage(i) }
                        }.padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            name,
                            fontWeight = if (pager.currentPage == i) FontWeight.Bold else FontWeight.Normal,
                            color = if (pager.currentPage == i) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            HorizontalDivider()
        }

        val newer = update?.takeIf { it.buildNumber > buildNumber }
        if (newer != null) {
            Card(
                Modifier.fillMaxWidth().padding(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("New build ${newer.buildNumber}", fontWeight = FontWeight.Bold)
                        Text(
                            updateError ?: updateMsg ?: "Ready to update (${BuildConfig.DRIVER_CODENAME})",
                            color = if (updateError != null) Color(0xFFFF6B6B) else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (updateDownloading) {
                            Spacer(Modifier.height(6.dp))
                            if (updateProgress >= 0f) {
                                LinearProgressIndicator(
                                    progress = { updateProgress },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                            val pct = if (updateProgress >= 0f) "${(updateProgress * 100).toInt()}% downloaded" else "Downloading..."
                            val size = if (updateTotal > 0) " (${formatBytes(updateDone)} of ${formatBytes(updateTotal)})" else ""
                            Text(
                                pct + size,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Button(onClick = askInstall) { Text("Update now") }
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
        HorizontalPager(
            state = pager,
            // Touch swipe between tabs is off: it took over slightly diagonal
            // drags and made vertical scrolling of the pages harder. Change tabs
            // with the tabs at the top, or with a controller's D-pad or left stick.
            userScrollEnabled = false,
            // Keep every tab alive, so a running download and the store page survive a tab change.
            beyondViewportPageCount = tabs.size - 1,
            modifier = Modifier.fillMaxSize().onFocusChanged { contentFocused = it.hasFocus },
        ) { page ->
            when (page) {
                0 -> StatsScreen(ctx)
                1 -> StoreScreen(ctx)
                2 -> GamesScreen(ctx)
                else -> SettingsScreen(
                    ctx = ctx,
                    device = device,
                    inputMode = inputMode,
                    controllerOn = controllerOn,
                    buildNumber = buildNumber,
                    update = update,
                    updateMsg = updateMsg,
                    updateError = updateError,
                    downloadedApk = downloadedApk,
                    onCheck = checkUpdate,
                    onInstall = askInstall,
                    onOpenInstaller = {
                        downloadedApk?.let { apk -> Updater.lastError = Updater.openSystemInstaller(ctx, apk) }
                    },
                    onInput = onInput,
                    onPickDevice = { onDevice(it.id) },
                )
            }
        }
        }

        val changelogFor = update?.takeIf { showChangelog && it.buildNumber > buildNumber && it.notes.isNotBlank() }
        if (changelogFor != null) {
            AlertDialog(
                onDismissRequest = { showChangelog = false },
                title = { Text("What's new in build ${changelogFor.buildNumber}") },
                text = {
                    BlockTabKeysWhileOpen()
                    SelectionContainer {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            Text(changelogFor.notes, fontSize = 13.sp)
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        showChangelog = false
                        installUpdate()
                    }) { Text("Install update") }
                },
                dismissButton = {
                    TextButton(onClick = { showChangelog = false }) { Text("Later") }
                },
            )
        }

        HorizontalDivider()
        Text(
            if (useController) "D-pad up to the tabs, left/right changes tab  ·  Press A to select"
            else "Tap the tabs at the top to change tab  ·  Drag up or down to scroll",
            Modifier.fillMaxWidth().padding(10.dp),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
fun StatsScreen(ctx: Context) {
    var rows by remember { mutableStateOf(Stats.collect(ctx)) }
    LaunchedEffect(Unit) {
        while (true) {
            rows = Stats.collect(ctx)
            delay(2000)
        }
    }
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        rows.forEach { r ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(r.label, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(12.dp))
                Text(r.value)
            }
            HorizontalDivider()
        }
    }
}

private fun openLink(ctx: Context, url: String) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: Exception) {}
}

@Composable
fun SettingsScreen(
    ctx: Context,
    device: DeviceProfile,
    inputMode: InputMode,
    controllerOn: Boolean,
    buildNumber: Int,
    update: Updater.Info?,
    updateMsg: String?,
    updateError: String?,
    downloadedApk: File?,
    onCheck: () -> Unit,
    onInstall: () -> Unit,
    onOpenInstaller: () -> Unit,
    onInput: (InputMode) -> Unit,
    onPickDevice: (DeviceProfile) -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        // Shown so the installed build can be checked at a glance.
        Text(
            "Kryodeck build $buildNumber (${BuildConfig.DRIVER_CODENAME})",
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(10.dp))
        if (picking) {
            Text("Pick your device", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            DeviceList { onPickDevice(it); picking = false }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { picking = false }) { Text("Cancel") }
        } else {
            Text("Device", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(device.name, fontSize = 18.sp)
            Text(Devices.statusText(device), color = MaterialTheme.colorScheme.primary)
            Text(device.note)
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = { picking = true }) { Text("Change device") }
        }

        Spacer(Modifier.height(20.dp))
        HorizontalDivider()
        Spacer(Modifier.height(12.dp))
        Text("How you use Kryodeck", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(
            if (controllerOn) "A controller is connected now." else "No controller connected now.",
            color = MaterialTheme.colorScheme.primary,
        )
        InputChoices(inputMode, onInput)
        Spacer(Modifier.height(20.dp))
        HorizontalDivider()
        Spacer(Modifier.height(12.dp))
        Text("Tested status", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(
            "A profile says \"Tested on ...\" only after Kryodeck ran on that device and worked. " +
                "Otherwise it says \"Not tested yet\" and uses safe defaults.",
        )
        Spacer(Modifier.height(20.dp))
        HorizontalDivider()
        Spacer(Modifier.height(12.dp))
        Text("Frost", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        val ps = remember { KryotoPlayer.loadSettings(ctx) }
        var driver by remember { mutableStateOf(ps.graphicsDriver) }
        var dxvk by remember { mutableStateOf(ps.dxvk) }
        var box64 by remember { mutableStateOf(ps.box64) }
        Text("Frost is the built-in player. Winlator-style Windows container on the phone with SNOW (Wine), Box64, DXVK and a selectable graphics driver. SNOW = Software Not On Windows.")
        Text("Container: ${KryotoPlayer.containerDir(ctx).path}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            "Runtime: " + KryotoPlayer.missingParts(ctx).let { if (it.isEmpty()) "ready" else "missing ${it.joinToString(", ")}" },
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            "Box64: " + (if (Box64.isPresent(ctx)) "in the APK (libbox64.so)" else "not in this install"),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.primary,
        )
        var boxTest by remember { mutableStateOf<String?>(null) }
        var boxTesting by remember { mutableStateOf(false) }
        val testScope = rememberCoroutineScope()
        OutlinedButton(
            enabled = !boxTesting,
            onClick = {
                boxTesting = true
                boxTest = null
                testScope.launch {
                    boxTest = Box64.runTest(ctx)
                    boxTesting = false
                }
            },
        ) { Text(if (boxTesting) "Running Box64 test..." else "Test Box64 (run a tiny x86_64 program)") }
        boxTest?.let { t ->
            SelectionContainer {
                Text(
                    t,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = if (t.contains("KRYODECK BOX64 TEST OK")) MaterialTheme.colorScheme.primary else Color(0xFFFF6B6B),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        var glibcTest by remember { mutableStateOf<String?>(null) }
        var glibcTesting by remember { mutableStateOf(false) }
        OutlinedButton(
            enabled = !glibcTesting,
            onClick = {
                glibcTesting = true
                glibcTest = null
                testScope.launch {
                    glibcTest = Wine.runGlibcTest(ctx)
                    glibcTesting = false
                }
            },
        ) { Text(if (glibcTesting) "Running glibc test..." else "Test glibc (dynamic x86_64 program)") }
        glibcTest?.let { t ->
            SelectionContainer {
                Text(
                    t,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = if (t.startsWith("OK:")) MaterialTheme.colorScheme.primary else Color(0xFFFF6B6B),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        // Temporary display test: Wine's own Notepad needs no graphics driver,
        // so it checks if a window is shown and drawn in the X11 server.
        var displayTestOpen by remember { mutableStateOf(false) }
        var displayTestMsg by remember { mutableStateOf<String?>(null) }
        var displayTestBusy by remember { mutableStateOf(false) }
        val displayScope = rememberCoroutineScope()
        OutlinedButton(
            enabled = !displayTestBusy,
            onClick = {
                displayTestBusy = true
                displayTestMsg = null
                displayTestOpen = true
                displayScope.launch {
                    val err = KryotoPlayer.startDisplayTest(ctx)
                    displayTestBusy = false
                    displayTestMsg = err ?: "Notepad is starting. Its window should draw in the dialog."
                }
            },
        ) { Text(if (displayTestBusy) "Starting Notepad..." else "Test display (open Notepad)") }
        displayTestMsg?.let {
            Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (displayTestOpen) {
            var dtStatus by remember { mutableStateOf(KryotoPlayer.displayTestStatus) }
            LaunchedEffect(displayTestOpen) {
                while (displayTestOpen) {
                    dtStatus = KryotoPlayer.displayTestStatus
                    delay(500)
                }
            }
            AlertDialog(
                onDismissRequest = {
                    KryotoPlayer.stopDisplayTest()
                    displayTestOpen = false
                },
                title = { Text("Frost display (Notepad)") },
                text = {
                    Column {
                        FrostDisplay(Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                        if (dtStatus.isNotEmpty()) {
                            Text(
                                dtStatus,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                        Text(
                            "Notepad is a plain Windows window. It needs no graphics driver. " +
                                "The first start can take a while. Close stops it.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        KryotoPlayer.stopDisplayTest()
                        displayTestOpen = false
                    }) { Text("Stop") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        try {
                            val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cb.setPrimaryClip(ClipData.newPlainText("Kryodeck display test log", KryotoPlayer.displayTestLogText()))
                        } catch (_: Exception) {}
                    }) { Text("Copy log") }
                },
            )
        }
        var snowTest by remember { mutableStateOf<String?>(null) }
        var snowTesting by remember { mutableStateOf(false) }
        OutlinedButton(
            enabled = !snowTesting,
            onClick = {
                snowTesting = true
                snowTest = null
                testScope.launch {
                    snowTest = Wine.runSnowTest(ctx)
                    snowTesting = false
                }
            },
        ) { Text(if (snowTesting) "Running SNOW test (first run unpacks Wine)..." else "Test SNOW (run a tiny Windows program)") }
        var snowDebug by remember { mutableStateOf(Wine.isDebug(ctx)) }
        TextButton(onClick = {
            snowDebug = !snowDebug
            Wine.setDebug(ctx, snowDebug)
        }) { Text("Debug log: " + if (snowDebug) "On" else "Off", fontSize = 12.sp) }
        var adBlock by remember { mutableStateOf(AdBlock.isEnabled(ctx)) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Ad blocker in the download window", fontSize = 13.sp)
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = adBlock,
                onCheckedChange = {
                    adBlock = it
                    AdBlock.setEnabled(ctx, it)
                },
            )
        }
        Text(
            "Closes ad pages that open in the kryo.to download window and sends you back to the " +
                "game page. kryo.to and Cloudflare's check stay allowed. On by default. Turn it off " +
                "here if a download stops working.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        snowTest?.let { t ->
            SelectionContainer {
                Text(
                    t,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = if (t.startsWith("OK:")) MaterialTheme.colorScheme.primary else Color(0xFFFF6B6B),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = {
                driver = if (driver == "Turnip") "Phone driver" else "Turnip"
                KryotoPlayer.saveSetting(ctx, KryotoPlayer.SETTING_DRIVER, driver)
            }) { Text("Driver: $driver") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = {
                dxvk = if (dxvk == "DXVK") "WineD3D" else "DXVK"
                KryotoPlayer.saveSetting(ctx, KryotoPlayer.SETTING_DXVK, dxvk)
            }) { Text("Direct3D: $dxvk") }
        }
        Spacer(Modifier.height(6.dp))
        OutlinedButton(onClick = {
            val order = listOf("Performance", "Compatibility", "Stability")
            box64 = order[(order.indexOf(box64).coerceAtLeast(0) + 1) % order.size]
            KryotoPlayer.saveSetting(ctx, KryotoPlayer.SETTING_BOX64, box64)
        }) { Text("Box64 preset: $box64") }
        Text(
            "The per-game Turnip tick overrides the driver for that game.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )

        Spacer(Modifier.height(20.dp))
        HorizontalDivider()
        Spacer(Modifier.height(12.dp))
        Text("Updates", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text("Updates come from this fork's GitHub releases (channel: kryodeck-beta). Android asks you to confirm each install.")
        if (updateMsg != null) {
            Text(updateMsg, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (updateError != null) {
            Text(updateError, color = Color(0xFFFF6B6B))
        }
        Spacer(Modifier.height(6.dp))
        if (update != null && update.buildNumber > buildNumber) {
            Button(onClick = onInstall) { Text("Update to build ${update.buildNumber} (${BuildConfig.DRIVER_CODENAME})") }
        }
        Spacer(Modifier.height(6.dp))
        OutlinedButton(onClick = onCheck) { Text("Check for updates") }
        if (downloadedApk != null) {
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = onOpenInstaller) { Text("Open downloaded APK in system installer") }
        }

        Spacer(Modifier.height(20.dp))
        HorizontalDivider()
        Spacer(Modifier.height(12.dp))
        Text("Community and support", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        OutlinedButton(onClick = { openLink(ctx, "https://discord.gg/feu4bt4Jnz") }) { Text("Join Discord") }
        Spacer(Modifier.height(6.dp))
        OutlinedButton(onClick = { openLink(ctx, "https://ko-fi.com/thatgirlleyley") }) { Text("Support on Ko-fi") }

        Spacer(Modifier.height(20.dp))
        HorizontalDivider()
        Spacer(Modifier.height(12.dp))
        Text("Kryodeck 0.1 beta (build $buildNumber)", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        Text(
            "Codename ${BuildConfig.DRIVER_CODENAME}  ·  ${BuildConfig.DRIVER_LABEL}",
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Based on Kryoto Desktop 0.4.2",
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
