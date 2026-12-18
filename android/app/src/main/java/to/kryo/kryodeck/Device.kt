package to.kryo.kryodeck

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.InputDevice

/** Phone or handheld: DECKARD only lists phones, Garden only lists handhelds. */
enum class DeviceClass { PHONE, HANDHELD, OTHER }

data class DeviceProfile(
    val id: String,
    val name: String,
    val note: String,
    val testedOn: String?, // null = not tested yet
    val deviceClass: DeviceClass = DeviceClass.PHONE,
)

object Devices {
    val thor = DeviceProfile("thor", "AYN Thor", "Dual screen handheld", null, DeviceClass.HANDHELD)
    val thorPro = DeviceProfile("thor_pro", "AYN Thor Pro", "Dual screen handheld", null, DeviceClass.HANDHELD)
    val thorMax = DeviceProfile("thor_max", "AYN Thor Max", "Dual screen handheld", null, DeviceClass.HANDHELD)
    val odin = DeviceProfile("odin", "AYN Odin (Odin 2 / Odin 3)", "Single screen handheld", null, DeviceClass.HANDHELD)
    val retroid = DeviceProfile("retroid", "Retroid Pocket", "Single screen handheld", null, DeviceClass.HANDHELD)
    val pixel8a = DeviceProfile("pixel8a", "Google Pixel 8a", "Normal Android phone, one screen", "Google Pixel 8a", DeviceClass.PHONE)
    val armor28Ultra = DeviceProfile("armor28ultra", "Ulefone Armor 28 Ultra", "Rugged Android phone, one screen, Dimensity 9300+ (Mali GPU)", null, DeviceClass.PHONE)
    val phone = DeviceProfile("phone", "Generic ARM phone", "Normal Android phone, one screen", null, DeviceClass.PHONE)
    val other = DeviceProfile("other", "Other / not listed", "Safe defaults", null, DeviceClass.OTHER)

    private val handhelds = listOf(thor, thorPro, thorMax, odin, retroid)
    private val phones = listOf(pixel8a, armor28Ultra, phone)

    /** True for the Garden build, which is for handhelds only. */
    private val isGarden: Boolean = BuildConfig.DRIVER_ID == "garden"

    /** Device list for this build: phones for DECKARD, handhelds for Garden, plus Other. */
    val profiles: List<DeviceProfile> = (if (isGarden) handhelds else phones) + other

    /** Fallback profile for this build when nothing else fits. */
    val fallback: DeviceProfile = if (isGarden) other else phone

    fun inBuild(id: String?): Boolean = profiles.any { it.id == id }

    fun byId(id: String?): DeviceProfile = profiles.firstOrNull { it.id == id } ?: fallback

    fun statusText(p: DeviceProfile): String =
        p.testedOn?.let { "Tested on $it" } ?: "Not tested yet"

    /** Returns the best profile and whether it was an exact name match. */
    fun detect(ctx: Context): Pair<DeviceProfile, Boolean> {
        val name = "${Build.MANUFACTURER} ${Build.MODEL} ${Build.DEVICE}".lowercase()
        // Only offer a profile that belongs to this build (phones or handhelds).
        fun pick(p: DeviceProfile, exact: Boolean): Pair<DeviceProfile, Boolean> =
            if (inBuild(p.id)) p to exact else other to false

        if (name.contains("ayn")) {
            if (name.contains("thor")) {
                if (name.contains("pro")) return pick(thorPro, true)
                if (name.contains("max")) return pick(thorMax, true)
                return pick(thor, true)
            }
            if (name.contains("odin")) return pick(odin, true)
        }
        if (name.contains("retroid")) return pick(retroid, true)
        if (name.contains("google") && name.contains("pixel 8a")) return pick(pixel8a, true)
        if (name.contains("ulefone") && (name.contains("armor 28") || name.contains("armor28"))) return pick(armor28Ultra, true)

        val screens = (ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).displays.size
        if (screens >= 2) return pick(thor, false)

        if (Build.SUPPORTED_ABIS.any { it.contains("arm") }) return pick(phone, false)
        return other to false
    }

    fun deviceName(): String = "${Build.MANUFACTURER.trim()} ${Build.MODEL.trim()}".trim()
}

enum class InputMode(val label: String, val note: String) {
    TOUCH("Touchscreen", "Hints use tap words"),
    CONTROLLER("Controller", "Hints use buttons"),
    BOTH("Both", "Follows what is connected"),
}

object Inputs {
    fun controllerConnected(): Boolean {
        for (id in InputDevice.getDeviceIds()) {
            val sources = InputDevice.getDevice(id)?.sources ?: continue
            if (sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
                sources and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
            ) return true
        }
        return false
    }
}
