package to.kryo.kryodeck

import android.content.Context
import android.os.Build
import java.io.File

/**
 * The built-in Kryoto player: a Winlator-style Wine container on the phone.
 *
 * Layout under the app's private files:
 *   kryoto/runtime/       the parts that make it run (not shipped yet)
 *     launch.sh           entry script: starts Wine with the chosen parts
 *     wine/               Wine (ARM64 build for Android)
 *     box64               Box64 (runs x86/x64 code on ARM)
 *     dxvk/               DXVK (Direct3D to Vulkan)
 *     drivers/            selectable GPU drivers (phone driver, Turnip)
 *   kryoto/containers/<name>/   one Wine prefix per container
 *     drive_c/            the virtual C: drive
 *     dosdevices/         drive mappings
 *     container.json      settings this container was made with
 *
 * The player only runs a game when every part is present. Until the runtime
 * is added, [available] is false and play() says what is missing.
 */
object KryotoPlayer : GamePlayer {
    override val id = "kryoto"
    override val name = "Kryoto player"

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

    @Volatile
    var runningGame: String? = null
        private set

    fun runtimeDir(ctx: Context): File = File(File(ctx.filesDir, "kryoto"), "runtime")
    fun containersDir(ctx: Context): File = File(File(ctx.filesDir, "kryoto"), "containers")
    fun containerDir(ctx: Context, name: String = CONTAINER_NAME): File = File(containersDir(ctx), name)

    // ---- settings (Winlator-style choices), kept as the defaults for play() ----

    fun loadSettings(ctx: Context, turnip: Boolean = false): PlaySettings {
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return PlaySettings(
            container = CONTAINER_NAME,
            wine = sp.getString(KEY_WINE, "Wine") ?: "Wine",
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

    /** Names of runtime parts that are missing right now. Empty means ready. */
    fun missingParts(ctx: Context): List<String> {
        val rt = runtimeDir(ctx)
        val missing = ArrayList<String>()
        if (!File(rt, "launch.sh").isFile) missing.add("launcher script")
        val wine = File(rt, "wine")
        if (!wine.isDirectory || wine.list()?.isEmpty() != false) missing.add("Wine")
        val box64 = File(rt, "box64")
        // Box64 can come from the APK native libs (libbox64.so) or the runtime folder.
        if (!box64.isFile && !Box64.isPresent(ctx)) missing.add("Box64")
        val dxvk = File(rt, "dxvk")
        if (!dxvk.isDirectory || dxvk.list()?.isEmpty() != false) missing.add("DXVK")
        val drivers = File(rt, "drivers")
        if (!drivers.isDirectory || drivers.list()?.isEmpty() != false) missing.add("graphics drivers")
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

    override suspend fun play(ctx: Context, game: PlayableGame, settings: PlaySettings): String? {
        return try {
            if (running?.isAlive == true) {
                return "A game is already running in the Kryoto player (${runningGame ?: "game"}). Stop it first."
            }
            if (game.folder == null || !game.folder.isDirectory) return "This game is not on the phone."
            if (game.kind != GameKind.WINDOWS) {
                return "The Kryoto player runs Windows games in a Wine container. This game type is not supported yet."
            }
            val exe = findExe(game.folder) ?: return "No .exe found in the game folder."
            val missing = missingParts(ctx)
            if (missing.isNotEmpty()) {
                return "Kryoto player is not ready: missing ${missing.joinToString(", ")}. " +
                    "The runtime goes in ${runtimeDir(ctx).path}."
            }
            val container = ensureContainer(ctx, settings)
            val rt = runtimeDir(ctx)
            val driver = when (settings.graphicsDriver) {
                "Turnip" -> File(rt, "drivers/turnip")
                else -> File(rt, "drivers/phone")
            }
            val dxvk = if (settings.dxvk == "WineD3D") "wined3d" else "dxvk"
            // The launcher script owns Wine, Box64 and the driver; the app only
            // prepares the container and passes the choices.
            val cmd = listOf(
                "sh", File(rt, "launch.sh").path,
                "--container", File(container, "prefix").path,
                "--game", exe.path,
                "--workdir", exe.parentFile?.path ?: game.folder.path,
                "--wine", File(rt, "wine").path,
                "--box64", File(rt, "box64").path,
                "--dxvk", dxvk,
                "--dxvk-path", File(rt, "dxvk").path,
                "--driver", driver.path,
                "--box64-preset", settings.box64,
                "--resolution", settings.screenSize,
                "--name", game.title,
            )
            val pb = ProcessBuilder(cmd)
                .directory(container)
                .redirectErrorStream(true)
            pb.environment()["BOX64_PRESET"] = settings.box64
            pb.environment()["WINEPREFIX"] = File(container, "prefix").path
            pb.environment()["KRYODECK_DRIVER"] = settings.graphicsDriver
            val p = pb.start()
            running = p
            runningGame = game.title
            // Watch it in the background so runningGame clears when the game exits.
            Thread {
                try {
                    p.inputStream.bufferedReader().use { r -> while (r.readLine() != null) { /* drain output */ } }
                } catch (_: Exception) {}
                try { p.waitFor() } catch (_: Exception) {}
                if (running === p) {
                    running = null
                    runningGame = null
                }
            }.start()
            null
        } catch (e: Exception) {
            "Could not start the Kryoto player: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    override suspend fun stop(ctx: Context, game: PlayableGame): String? {
        val p = running ?: return "Nothing is running in the Kryoto player."
        return try {
            p.destroy()
            if (Build.VERSION.SDK_INT >= 26) {
                Thread.sleep(400)
                if (p.isAlive) p.destroyForcibly()
            }
            running = null
            runningGame = null
            null
        } catch (e: Exception) {
            "Could not stop the game: ${e.message ?: e.javaClass.simpleName}"
        }
    }
}
