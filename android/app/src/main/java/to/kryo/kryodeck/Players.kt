package to.kryo.kryodeck

import android.content.Context
import java.io.File

/** A game the Games tab wants to run. Folder is null when the game is not on this phone. */
data class PlayableGame(
    val key: String,
    val title: String,
    val kind: GameKind,
    val folder: File?,
)

/**
 * Winlator-style settings for one game: a container (Wine prefix) plus the
 * pieces Winlator lets you pick. The player decides what it uses; the Games
 * tab only collects the choices.
 */
data class PlaySettings(
    val container: String = "Kryodeck",
    val wine: String = "Wine",
    /** Graphics driver: "Phone driver" or "Turnip" (see the per-game tick). */
    val graphicsDriver: String = "Phone driver",
    /** Direct3D on Vulkan translation, like Winlator's DXVK choice. */
    val dxvk: String = "DXVK",
    /** x86 to ARM translation preset, like Winlator's Box64 presets. */
    val box64: String = "Performance",
    val screenSize: String = "1280x720",
)

/**
 * One way to run a game on the phone. The Games tab calls only these three
 * things: [canPlay], [play] and [stop]. A player that is not ready says so
 * with [available] and [unavailableReason].
 */
interface GamePlayer {
    val id: String
    val name: String

    /** True when this player is installed and ready on this phone. */
    fun available(ctx: Context): Boolean

    /** True when this player can run this game. */
    fun canPlay(game: PlayableGame): Boolean

    /** Start the game. Returns null when it started, or a short error message. */
    suspend fun play(ctx: Context, game: PlayableGame, settings: PlaySettings): String?

    /** Stop the game. Returns null when it stopped, or a short error message. */
    suspend fun stop(ctx: Context, game: PlayableGame): String?

    /** Why the player is not ready, for the Games tab. Empty when available. */
    fun unavailableReason(ctx: Context): String
}

/**
 * The built-in player. It will work like Winlator, not like GameNative: a
 * container (Wine prefix) on the phone, launched directly on the device with
 * Wine for Windows games, Box64 for x86 code and a selectable graphics driver
 * (phone driver or Turnip), plus DXVK for Direct3D. It is not built yet.
 */
object KryotoPlayer : GamePlayer {
    override val id = "kryoto"
    override val name = "Kryoto player"

    override fun available(ctx: Context): Boolean = false

    override fun canPlay(game: PlayableGame): Boolean =
        game.folder != null && (game.kind == GameKind.WINDOWS || game.kind == GameKind.LINUX_ARM)

    override suspend fun play(ctx: Context, game: PlayableGame, settings: PlaySettings): String? {
        if (!canPlay(game)) return "The Kryoto player cannot run this game type yet."
        return "The Kryoto player is not built yet. It will run this game in a Wine container on the phone (Winlator style)."
    }

    override suspend fun stop(ctx: Context, game: PlayableGame): String? {
        return "The Kryoto player is not built yet, so nothing is running."
    }

    override fun unavailableReason(ctx: Context): String =
        "not built yet (Winlator-style Wine container on the phone)"
}

/**
 * The optional GameNative add-on. It is a separate download, not required:
 * the Games tab only uses it when it is installed and can play the game.
 */
object GameNativePlayer : GamePlayer {
    override val id = "gamenative"
    override val name = "GameNative add-on"

    override fun available(ctx: Context): Boolean = false

    override fun canPlay(game: PlayableGame): Boolean =
        game.folder != null && game.kind == GameKind.WINDOWS

    override suspend fun play(ctx: Context, game: PlayableGame, settings: PlaySettings): String? {
        if (!canPlay(game)) return "GameNative cannot run this game type."
        return "The GameNative add-on is not installed. It will be an optional download."
    }

    override suspend fun stop(ctx: Context, game: PlayableGame): String? {
        return "The GameNative add-on is not installed, so nothing is running."
    }

    override fun unavailableReason(ctx: Context): String = "not installed (optional add-on download)"
}

/** All players the Games tab knows. Kryoto is the default; add-ons come after it. */
object Players {
    val all: List<GamePlayer> = listOf(KryotoPlayer, GameNativePlayer)

    fun forGame(game: PlayableGame): List<GamePlayer> = all.filter { it.canPlay(game) }

    /** The player the Games tab uses when you tap Play: the first ready one, else the default that knows the game. */
    fun pick(ctx: Context, game: PlayableGame): GamePlayer? {
        val known = forGame(game)
        return known.firstOrNull { it.available(ctx) } ?: known.firstOrNull()
    }

    /** One line for the game row: which players can run it and whether they are ready. */
    fun summary(ctx: Context, game: PlayableGame): String {
        val known = forGame(game)
        if (known.isEmpty()) {
            return when {
                game.folder == null -> "Download it to this phone first (not built yet)"
                game.kind == GameKind.ANDROID -> "Android installer"
                else -> "Nothing yet"
            }
        }
        return known.joinToString("; ") { p ->
            if (p.available(ctx)) "${p.name}: ready" else "${p.name}: ${p.unavailableReason(ctx)}"
        }
    }
}
