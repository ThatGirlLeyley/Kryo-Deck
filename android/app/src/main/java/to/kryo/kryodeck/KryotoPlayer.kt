package to.kryo.kryodeck

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Frost, the built-in player (object name KryotoPlayer): a Winlator-style
 * Wine container on the phone.
 *
 * Layout under the app's private files:
 *   kryoto/runtime/       the parts that make it run
 *     wine/               SNOW (Wine for Android, x86_64 glibc programs run by Box64)
 *     x64/lib/            x86_64 glibc libraries (libgcc_s.so.1 and friends)
 *     box64               optional Box64 copy; normally libbox64.so from the APK
 *     dxvk/               DXVK (Direct3D to Vulkan) - not shipped yet
 *     drivers/            selectable GPU drivers (phone driver, Turnip) - not shipped yet
 *   kryoto/containers/<name>/   one Wine prefix per container
 *     prefix/             the Wine prefix (drive_c, dosdevices, ktmp)
 *     container.json      settings this container was made with
 *
 * play() starts the game's first .exe the same way Test SNOW runs: Box64 runs
 * SNOW's wine with the container prefix, and the game's folder as the exe path.
 * DXVK and the graphics drivers are needed for Direct3D games; a program that
 * only shows a window or a console does not need them.
 */
object KryotoPlayer : GamePlayer {
    override val id = "kryoto"
    override val name = "Frost"

    const val CONTAINER_NAME = "Kryodeck"

    private const val PREFS = "kryodeck"
    private const val KEY_DRIVER = "player_driver"
    private const val KEY_DXVK = "player_dxvk"
    private const val KEY_BOX64 = "player_box64"
    private const val KEY_WINE = "player_wine"
    private const val KEY_SCREEN = "player_screen"

    /** The game process started by play(), so stop() can end it. */
    @Volatile
    private var running: Process? = null

    /** True while play() is starting, so two taps cannot start two games. */
    @Volatile
    private var starting = false

    @Volatile
    var runningGame: String? = null
        private set

    // Temporary: last Play command and the output from Box64/Wine, shown by the
    // "Play log" button on the Games tab. Keeps the first 8000 characters (the
    // X11 trace at the start) and the last 32000 characters (the crash).
    @Volatile
    var lastLogText: String = ""
        private set
    private val logLock = Any()
    private val LOG_HEAD = 8000
    private val LOG_TAIL = 32000

    /** Routine Box64 loader lines that push the Wine errors out of the Play log. */
    private fun isRoutineBox64(line: String): Boolean {
        if (!line.startsWith("[BOX64] ")) return false
        if (line.startsWith("[BOX64] Trying to load ") ||
            line.startsWith("[BOX64] Simplified name is ") ||
            line.startsWith("[BOX64] dlopen: New handle ")) return true
        return line.contains("|Call to dlopen(") || line.contains("|Call to dlsym(")
    }

    /** Adds one line to the Play log (also used by the X11 server trace). */
    private fun appendLog(sb: StringBuilder, line: String) {
        if (isRoutineBox64(line)) return
        synchronized(logLock) {
            sb.append(line).append('\n')
            if (sb.length > LOG_HEAD + LOG_TAIL + 2000) sb.delete(LOG_HEAD, sb.length - LOG_TAIL)
            lastLogText = sb.toString()
        }
    }

    fun runtimeDir(ctx: Context): File = File(File(ctx.filesDir, "kryoto"), "runtime")
    fun containersDir(ctx: Context): File = File(File(ctx.filesDir, "kryoto"), "containers")
    fun containerDir(ctx: Context, name: String = CONTAINER_NAME): File = File(containersDir(ctx), name)

    // ---- settings (Winlator-style choices), kept as the defaults for play() ----

    fun loadSettings(ctx: Context, turnip: Boolean = false): PlaySettings {
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return PlaySettings(
            container = CONTAINER_NAME,
            wine = sp.getString(KEY_WINE, "SNOW") ?: "SNOW",
            graphicsDriver = if (turnip) "Turnip"
                else sp.getString(KEY_DRIVER, "Phone driver") ?: "Phone driver",
            dxvk = sp.getString(KEY_DXVK, "DXVK") ?: "DXVK",
            box64 = sp.getString(KEY_BOX64, "Performance") ?: "Performance",
            screenSize = sp.getString(KEY_SCREEN, "1280x720") ?: "1280x720",
        )
    }

    fun saveSetting(ctx: Context, key: String, value: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(key, value).apply()
    }

    const val SETTING_DRIVER = KEY_DRIVER
    const val SETTING_DXVK = KEY_DXVK
    const val SETTING_BOX64 = KEY_BOX64
    const val SETTING_WINE = KEY_WINE
    const val SETTING_SCREEN = KEY_SCREEN

    // ---- runtime parts ----

    /** Names of runtime parts missing in this install. Empty means play() can start.
     *  SNOW unpacks from the APK on the first Play, so it is not listed here. */
    fun missingParts(ctx: Context): List<String> {
        val missing = ArrayList<String>()
        if (!Box64.isPresent(ctx) && !File(runtimeDir(ctx), "box64").isFile) missing.add("Box64")
        return missing
    }

    override fun available(ctx: Context): Boolean = missingParts(ctx).isEmpty()

    override fun unavailableReason(ctx: Context): String {
        val missing = missingParts(ctx)
        if (missing.isEmpty()) return "ready"
        return "not built yet (missing ${missing.joinToString(", ")})"
    }

    override fun canPlay(game: PlayableGame): Boolean {
        if (game.folder == null || !game.folder.isDirectory) return false
        if (game.kind != GameKind.WINDOWS) return false
        return findExe(game.folder) != null
    }

    /** First .exe in the game folder: the file Wine starts. */
    fun findExe(folder: File): File? {
        val top = folder.listFiles()?.filter { it.isFile && it.name.lowercase().endsWith(".exe") } ?: emptyList()
        return top.firstOrNull { it.name.lowercase() != "unins000.exe" }
            ?: top.firstOrNull()
            ?: folder.walkTopDown().maxDepth(2).firstOrNull { it.isFile && it.name.lowercase().endsWith(".exe") }
    }

    /**
     * Makes the Wine prefix folders for a container if they are not there yet.
     * Wine fills them in on first start (wineboot) through the launcher script.
     */
    fun ensureContainer(ctx: Context, settings: PlaySettings): File {
        val dir = containerDir(ctx, settings.container)
        val prefix = File(dir, "prefix")
        File(prefix, "drive_c/Windows").mkdirs()
        File(prefix, "drive_c/users").mkdirs()
        File(prefix, "dosdevices").mkdirs()
        File(dir, "tmp").mkdirs()
        val cfg = File(dir, "container.json")
        if (!cfg.exists()) {
            cfg.writeText(
                "{\n" +
                    "  \"name\": \"${settings.container}\",\n" +
                    "  \"wine\": \"${settings.wine}\",\n" +
                    "  \"graphicsDriver\": \"${settings.graphicsDriver}\",\n" +
                    "  \"dxvk\": \"${settings.dxvk}\",\n" +
                    "  \"box64\": \"${settings.box64}\",\n" +
                    "  \"screenSize\": \"${settings.screenSize}\"\n" +
                    "}\n"
            )
        }
        return dir
    }

    override suspend fun play(ctx: Context, game: PlayableGame, settings: PlaySettings): String? = withContext(Dispatchers.IO) {
        try {
            if (starting || running?.isAlive == true) {
                return@withContext "A game is already running in Frost (${runningGame ?: "game"}). Stop it first."
            }
            starting = true
            if (displayTestRunning) stopDisplayTest()
            if (Build.VERSION.SDK_INT < Wine.MIN_API) {
                return@withContext "Box64 needs Android 9 (API ${Wine.MIN_API}) or newer; this phone is API ${Build.VERSION.SDK_INT}."
            }
            if (game.folder == null || !game.folder.isDirectory) return@withContext "This game is not on the phone."
            if (game.kind != GameKind.WINDOWS) {
                return@withContext "Frost runs Windows games in a SNOW (Wine) container. This game type is not supported yet."
            }
            val exe = findExe(game.folder) ?: return@withContext "No .exe found in the game folder."
            val missing = missingParts(ctx)
            if (missing.isNotEmpty()) {
                return@withContext "Frost is not ready: missing ${missing.joinToString(", ")}. " +
                    "The runtime goes in ${runtimeDir(ctx).path}."
            }
            val lib = Box64.libFile(ctx) ?: File(runtimeDir(ctx), "box64")
            if (!lib.isFile) return@withContext "Box64 is not in this install."
            // Unpacks SNOW and the x86_64 libs on the first start.
            Wine.prepareSnow(ctx)?.let { return@withContext it }
            val wine = File(Wine.wineDir(ctx), "bin/wine")
            if (!wine.isFile) return@withContext "SNOW (Wine) is missing: ${wine.path}"
            val container = ensureContainer(ctx, settings)
            val prefix = File(container, "prefix")
            // Same folders the Test SNOW run makes: the prefix and its ktmp socket folder.
            File(prefix, "drive_c/Windows").mkdirs()
            File(prefix, "dosdevices").mkdirs()
            File(prefix, "ktmp").mkdirs()
            Wine.killStaleWine()
            // Start the Frost X11 display at the container's screen size before Wine.
            val sw = settings.screenSize.substringBefore('x').toIntOrNull()?.coerceIn(320, 1920) ?: 1280
            val sh = settings.screenSize.substringAfter('x', "720").substringBefore('x').toIntOrNull()?.coerceIn(240, 1080) ?: 720
            val sb = StringBuilder()
            X11Server.trace = { line -> appendLog(sb, line) }
            X11Server.start(sw, sh)?.let { X11Server.trace = null; return@withContext "Could not start the Frost X11 display: $it" }
            val env = HashMap(Wine.snowEnv(ctx, debug = false))
            env["WINEPREFIX"] = prefix.path
            env["BOX64_PRESET"] = settings.box64
            env["KRYODECK_DRIVER"] = settings.graphicsDriver
            // Temporary phone-test log: Wine's error lines and load details, so
            // the Play log shows why wined3d.dll stops before the game starts.
            env["WINEDEBUG"] = "err+fixme+warn+loaddll+module+wined3d+dxgi+d3d+x11drv+vulkan+seh+tid+server+process"
            // Box64 details for the same run: show failed symbol lookups (for
            // example libGL, libvulkan) and a backtrace if a native signal happens.
            env["BOX64_DLSYM_ERROR"] = "1"
            // No BOX64_SHOWBT here: its EmulatedBT lines repeat for each signal
            // and push the X11 trace out of the log. SHOWSEGV keeps the fault.
            env["BOX64_SHOWSEGV"] = "1"
            // Temporary X11 probe: show what the X11 client libraries see inside
            // Box64 (DISPLAY value, loopback TCP, XOpenDisplay), with the same
            // environment and X11 server that Wine uses below.
            appendLog(sb, "Display: ${env["DISPLAY"]}")
            try {
                val probe = File(Wine.rootDir(ctx), "x11probe.x86_64")
                ctx.assets.open("x11probe.x86_64").use { input -> probe.outputStream().use { input.copyTo(it) } }
                probe.setReadable(true, false)
                probe.setExecutable(true, false)
                val ppb = ProcessBuilder(lib.absolutePath, probe.absolutePath)
                    .directory(prefix)
                    .redirectErrorStream(true)
                ppb.environment().putAll(env)
                val pp = ppb.start()
                val pout = StringBuilder()
                val pReader = Thread {
                    try {
                        pp.inputStream.bufferedReader().use { r ->
                            while (true) {
                                val line = r.readLine() ?: break
                                synchronized(pout) { if (pout.length < 6000) pout.append(line).append('\n') }
                            }
                        }
                    } catch (_: Throwable) {}
                }
                pReader.start()
                val pDone = pp.waitFor(15, java.util.concurrent.TimeUnit.SECONDS)
                if (!pDone) pp.destroyForcibly()
                pReader.join(1000)
                appendLog(sb, "--- X11 probe (exit ${if (pDone) pp.exitValue() else -1}) ---")
                val pLines = synchronized(pout) { pout.toString().trim() }
                if (pLines.isEmpty()) appendLog(sb, "(no output from probe)")
                else for (l in pLines.split('\n')) appendLog(sb, l)
            } catch (e: Throwable) {
                appendLog(sb, "X11 probe failed: ${e.message ?: e.javaClass.simpleName}")
            }
            // The same command Test SNOW runs: Box64 runs Wine, Wine runs the exe.
            val cmd = listOf(lib.absolutePath, wine.absolutePath, exe.absolutePath)
            val pb = ProcessBuilder(cmd)
                .directory(prefix)
                .redirectErrorStream(true)
            pb.environment().putAll(env)
            appendLog(sb, "Command: ${cmd.joinToString(" ")}")
            appendLog(sb, "Folder: ${prefix.path}")
            appendLog(sb, "Exe: ${exe.path}")
            appendLog(sb, "Wine: $wine")
            appendLog(sb, "Starting...")
            val p = pb.start()
            runningGame = game.title
            running = p
            // Watch it in the background: keep the output in lastLogText, and
            // clear runningGame when the game exits.
            Thread {
                try {
                    p.inputStream.bufferedReader().use { r ->
                        while (true) {
                            val line = r.readLine() ?: break
                            appendLog(sb, line)
                        }
                    }
                } catch (e: Throwable) {
                    Crash.record("Frost output reader", e)
                }
                try {
                    val code = p.waitFor()
                    appendLog(sb, "[process exited with code $code]")
                } catch (e: Throwable) {
                    Crash.record("Frost process waiter", e)
                }
                if (running === p) {
                    running = null
                    runningGame = null
                    // The game is gone: close its X11 display too, then add the
                    // last X11 trace lines at the end of the Play log.
                    X11Server.trace = null
                    X11Server.stop()
                    val x11 = X11Server.traceDump()
                    if (x11.isNotEmpty()) {
                        appendLog(sb, "--- X11 server trace (last ${x11.size} lines) ---")
                        for (l in x11) appendLog(sb, l)
                    }
                }
            }.start()
            null
        } catch (e: Throwable) {
            Crash.record("Frost start", e)
            X11Server.trace = null
            X11Server.stop()
            "Could not start Frost: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            starting = false
        }
    }

    override suspend fun stop(ctx: Context, game: PlayableGame): String? = withContext(Dispatchers.IO) {
        val p = running ?: return@withContext "Nothing is running in Frost."
        return@withContext try {
            p.destroy()
            if (Build.VERSION.SDK_INT >= 26) {
                Thread.sleep(400)
                if (p.isAlive) p.destroyForcibly()
            }
            // Wine keeps the game in wineserver, so end the leftover Wine processes too.
            Wine.killStaleWine()
            X11Server.trace = null
            X11Server.stop()
            running = null
            runningGame = null
            null
        } catch (e: Exception) {
            "Could not stop the game: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    // ---- Temporary display test: Wine's own Notepad, which needs no graphics driver ----

    @Volatile
    private var displayTest: Process? = null

    @Volatile
    var displayTestRunning: Boolean = false
        private set
    private val displayTestLock = Any()

    // Short live status and the full log of the Notepad display test, shown in
    // its dialog so a phone test tells us where it stops.
    @Volatile
    var displayTestStatus: String = ""
        private set
    private val displayTestLogLock = Any()
    private val displayTestLog = StringBuilder()

    fun displayTestLogText(): String = synchronized(displayTestLogLock) { displayTestLog.toString() }

    private fun testLog(line: String) {
        synchronized(displayTestLogLock) {
            displayTestLog.append(line).append('\n')
            if (displayTestLog.length > 40000) displayTestLog.delete(0, displayTestLog.length - 40000)
        }
    }

    /**
     * Starts the Frost X11 server and Wine's own Notepad in it, to check that a
     * window is shown and drawn without DXVK or a graphics driver. Returns null
     * when it started, or a short error message.
     */
    suspend fun startDisplayTest(ctx: Context): String? = withContext(Dispatchers.IO) {
        if (starting || running?.isAlive == true) {
            return@withContext "A game is already running in Frost (${runningGame ?: "game"}). Stop it first."
        }
        if (Build.VERSION.SDK_INT < Wine.MIN_API) {
            return@withContext "Box64 needs Android 9 (API ${Wine.MIN_API}) or newer; this phone is API ${Build.VERSION.SDK_INT}."
        }
        val lib = Box64.libFile(ctx) ?: File(runtimeDir(ctx), "box64")
        if (!lib.isFile) return@withContext "Box64 is not in this install."
        stopDisplayTest()
        Wine.prepareSnow(ctx)?.let { return@withContext it }
        val wine = File(Wine.wineDir(ctx), "bin/wine")
        if (!wine.isFile) return@withContext "SNOW (Wine) is missing: ${wine.path}"
        val notepad = File(Wine.wineDir(ctx), "lib/wine/x86_64-windows/notepad.exe")
        if (!notepad.isFile) return@withContext "Wine's Notepad is missing: ${notepad.path}"
        val settings = loadSettings(ctx)
        val container = ensureContainer(ctx, settings)
        val prefix = File(container, "prefix")
        File(prefix, "drive_c/Windows").mkdirs()
        File(prefix, "dosdevices").mkdirs()
        File(prefix, "ktmp").mkdirs()
        Wine.killStaleWine()
        X11Server.start(1280, 720)?.let { return@withContext "Could not start the Frost X11 display: $it" }
        val env = HashMap(Wine.snowEnv(ctx, debug = false))
        env["WINEPREFIX"] = prefix.path
        env["KRYODECK_DRIVER"] = settings.graphicsDriver
        // Only the lines that help with a missing picture; Notepad is a small test.
        env["WINEDEBUG"] = "err+fixme+warn+x11drv+seh+tid"
        val cmd = listOf(lib.absolutePath, wine.absolutePath, notepad.absolutePath)
        val p = try {
            val pb = ProcessBuilder(cmd).directory(prefix).redirectErrorStream(true)
            pb.environment().putAll(env)
            pb.start()
        } catch (e: Throwable) {
            X11Server.stop()
            return@withContext "Could not start Notepad: ${e.message ?: e.javaClass.simpleName}"
        }
        displayTest = p
        displayTestRunning = true
        synchronized(displayTestLogLock) { displayTestLog.setLength(0) }
        testLog("Command: ${cmd.joinToString(" ")}")
        class Status {
            var state: String = "Notepad: starting..."
            var clients: Int = 0      // X11 client connections
            var creates: Int = 0      // CreateWindow requests
            var maps: Int = 0         // MapWindow requests
            var puts: Int = 0         // PutImage requests
            var last: String = ""     // last short line (Wine output or X11 event)
        }
        val status = Status()
        fun publish() {
            displayTestStatus = status.state + "\n" +
                "X11: ${status.clients} client(s), window create ${status.creates}, MapWindow ${status.maps}, PutImage ${status.puts}" +
                (if (status.last.isNotEmpty()) "\nLast: ${status.last}" else "")
        }
        // X11 trace: remember the lines and count the requests that show a window.
        // The first 8 requests come as a full hex dump ("hdr=... op=..."), the
        // rest as "req N: op=... arg=... units=...".
        X11Server.trace = { line ->
            testLog(line)
            when {
                line.contains("client connected") -> status.clients++
                line.contains(" op=1 ") -> status.creates++
                line.contains(" op=8 ") -> {
                    status.maps++
                    status.last = line
                }
                line.contains(" op=72 ") -> {
                    status.puts++
                    status.last = line
                }
                line.startsWith("X11: client") -> status.last = line
            }
            publish()
        }
        publish()
        // Drain the output so Wine cannot block on a full pipe, keep the useful
        // lines in the log, and stop the server when Notepad exits on its own.
        Thread {
            try {
                p.inputStream.bufferedReader().use { r ->
                    while (true) {
                        val line = r.readLine() ?: break
                        testLog(line)
                        val t = line.trim()
                        if (t.isNotEmpty() && !t.startsWith("[BOX64]") && !t.startsWith("sh: lscpu")) {
                            status.last = t.take(160)
                            publish()
                        }
                    }
                }
            } catch (_: Throwable) {}
            try {
                val code = p.waitFor()
                testLog("[Notepad exited with code $code]")
                status.state = "Notepad: exited with code $code"
                publish()
            } catch (_: Throwable) {}
            synchronized(displayTestLock) {
                if (displayTest === p) {
                    displayTest = null
                    displayTestRunning = false
                    X11Server.trace = null
                    X11Server.stop()
                }
            }
        }.start()
        null
    }

    /** Stops the Notepad display test and its X11 server. */
    fun stopDisplayTest() {
        val p = synchronized(displayTestLock) {
            val old = displayTest
            displayTest = null
            displayTestRunning = false
            old
        }
        try {
            p?.destroy()
            if (p != null) {
                Thread.sleep(300)
                if (p.isAlive) p.destroyForcibly()
            }
        } catch (_: Throwable) {}
        Wine.killStaleWine()
        X11Server.trace = null
        X11Server.stop()
        displayTestStatus = "Notepad: stopped."
    }
}
