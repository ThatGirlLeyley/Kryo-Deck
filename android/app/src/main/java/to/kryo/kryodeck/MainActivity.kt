package to.kryo.kryodeck

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { App() }
    }
}

class Prefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("kryodeck", Context.MODE_PRIVATE)
    var deviceId: String?
        get() = sp.getString("device_id", null)
        set(v) = sp.edit().putString("device_id", v).apply()
    var inputMode: String
        get() = sp.getString("input_mode", InputMode.BOTH.name) ?: InputMode.BOTH.name
        set(v) = sp.edit().putString("input_mode", v).apply()
    var setupDone: Boolean
        get() = sp.getBoolean("setup_done", false)
        set(v) = sp.edit().putBoolean("setup_done", v).apply()
}

private fun statusText(p: DeviceProfile): String =
    p.testedOn?.let { "Tested on $it" } ?: "Not tested yet"

@Composable
fun App() {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var setupDone by remember { mutableStateOf(prefs.setupDone) }
    var deviceId by remember { mutableStateOf(prefs.deviceId) }
    var inputMode by remember { mutableStateOf(InputMode.valueOf(prefs.inputMode)) }
    var controllerOn by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            controllerOn = Inputs.controllerConnected()
            delay(1000)
        }
    }

    val colors = darkColorScheme(
        primary = Color(0xFF7FD1FF),
        onPrimary = Color(0xFF06243A),
        background = Color(0xFF0E1116),
        surface = Color(0xFF161B22),
        onSurface = Color(0xFFE6EDF3),
        onBackground = Color(0xFFE6EDF3),
    )

    MaterialTheme(colorScheme = colors) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            if (!setupDone) {
                SetupFlow(
                    initialDevice = Devices.byId(deviceId),
                    initialInput = inputMode,
                    onDone = { d, m ->
                        prefs.deviceId = d.id
                        prefs.inputMode = m.name
                        prefs.setupDone = true
                        deviceId = d.id
                        inputMode = m
                        setupDone = true
                    },
                )
            } else {
                MainScreen(
                    prefs = prefs,
                    deviceId = deviceId ?: Devices.detect(ctx).first.id,
                    inputMode = inputMode,
                    controllerOn = controllerOn,
                    onDevice = { deviceId = it },
                    onInput = { inputMode = it },
                )
            }
        }
    }
}

@Composable
fun SetupFlow(
    initialDevice: DeviceProfile,
    initialInput: InputMode,
    onDone: (DeviceProfile, InputMode) -> Unit,
) {
    val ctx = LocalContext.current
    val detected = remember { Devices.detect(ctx) }
    var step by remember { mutableStateOf(0) }
    var chosen by remember { mutableStateOf(initialDevice) }
    var mode by remember { mutableStateOf(initialInput) }

    Column(
        Modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState()),
    ) {
        when (step) {
            0 -> {
                Text("Kryodeck", fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text("What are you running on?", fontSize = 20.sp)
                Spacer(Modifier.height(16.dp))
                Text(
                    "We think you are on: ${detected.first.name}",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    if (detected.second) "Detected from the device name." else "Best guess from the hardware.",
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(statusText(detected.first))
                Spacer(Modifier.height(20.dp))
                Button(onClick = {
                    chosen = detected.first
                    step = 2
                }) { Text("Yes, that's right") }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { step = 1 }) { Text("Change device") }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = {
                    chosen = Devices.profiles[2]
                    step = 2
                }) { Text("Not listed") }
            }
            1 -> {
                Text("Pick your device", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                Devices.profiles.forEach { p ->
                    Card(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp).clickable {
                            chosen = p
                            step = 2
                        },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text(p.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            Text(statusText(p), color = MaterialTheme.colorScheme.primary)
                            Text(p.note)
                        }
                    }
                }
            }
            else -> {
                Text("How will you use Kryodeck?", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text("Device: ${chosen.name} (${statusText(chosen)})")
                Spacer(Modifier.height(12.dp))
                InputMode.values().forEach { m ->
                    Row(
                        Modifier.fillMaxWidth().clickable { mode = m }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = mode == m, onClick = { mode = m })
                        Column {
                            Text(m.label, fontSize = 18.sp)
                            Text(m.note)
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Button(onClick = { onDone(chosen, mode) }) { Text("Start Kryodeck") }
            }
        }
    }
}

@Composable
fun MainScreen(
    prefs: Prefs,
    deviceId: String,
    inputMode: InputMode,
    controllerOn: Boolean,
    onDevice: (String) -> Unit,
    onInput: (InputMode) -> Unit,
) {
    val ctx = LocalContext.current
    val device = Devices.byId(deviceId)
    var tab by remember { mutableStateOf(0) }
    val useController = inputMode == InputMode.CONTROLLER || (inputMode == InputMode.BOTH && controllerOn)
    val tabs = listOf("Stats", "Cleanup", "Games", "Settings")

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Kryodeck", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(12.dp))
            Text(device.name, color = MaterialTheme.colorScheme.primary)
        }
        HorizontalDivider()

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                0 -> StatsScreen(ctx)
                1 -> Placeholder(
                    "Cleanup",
                    "Folder picker, junk scan and safe delete come next. Kryodeck cleans only folders you pick. It does not touch game saves.",
                )
                2 -> Placeholder(
                    "Games",
                    "Per-game presets live here. GameNative comes later as a plugin.",
                )
                else -> SettingsScreen(
                    device = device,
                    inputMode = inputMode,
                    controllerOn = controllerOn,
                    onInput = { onInput(it); prefs.inputMode = it.name },
                    onPickDevice = { onDevice(it.id); prefs.deviceId = it.id },
                )
            }
        }

        HorizontalDivider()
        Text(
            if (useController) "Press A to select  ·  D-pad to move  ·  Press B to go back"
            else "Tap to select  ·  Tap Back to go back",
            Modifier.fillMaxWidth().padding(10.dp),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.primary,
        )
        NavigationBar {
            tabs.forEachIndexed { i, name ->
                NavigationBarItem(
                    selected = tab == i,
                    onClick = { tab = i },
                    icon = { Text(name.take(1)) },
                    label = { Text(name) },
                )
            }
        }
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

@Composable
fun Placeholder(title: String, body: String) {
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Text(body, fontSize = 16.sp)
    }
}

@Composable
fun SettingsScreen(
    device: DeviceProfile,
    inputMode: InputMode,
    controllerOn: Boolean,
    onInput: (InputMode) -> Unit,
    onPickDevice: (DeviceProfile) -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        if (picking) {
            Text("Pick your device", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Devices.profiles.forEach { p ->
                Card(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp).clickable {
                        onPickDevice(p)
                        picking = false
                    },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(p.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text(statusText(p), color = MaterialTheme.colorScheme.primary)
                        Text(p.note)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { picking = false }) { Text("Cancel") }
        } else {
            Text("Device", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(device.name, fontSize = 18.sp)
            Text(statusText(device), color = MaterialTheme.colorScheme.primary)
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
        InputMode.values().forEach { m ->
            Row(
                Modifier.fillMaxWidth().clickable { onInput(m) }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = inputMode == m, onClick = { onInput(m) })
                Column {
                    Text(m.label, fontSize = 17.sp)
                    Text(m.note)
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        HorizontalDivider()
        Spacer(Modifier.height(12.dp))
        Text("Tested status", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(
            "A profile says \"Tested on ...\" only after Kryodeck ran on that device and worked. " +
                "Otherwise it says \"Not tested yet\" and uses safe defaults.",
        )
    }
}
