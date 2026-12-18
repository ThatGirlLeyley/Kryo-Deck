package to.kryo.kryodeck

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.InputDevice

data class DeviceProfile(
    val id: String,
    val name: String,
    val note: String,
    val testedOn: String?, // null = not tested yet
)

object Devices {
    val thor = DeviceProfile("thor", "AYN Thor", "Dual screen handheld", null)
    val thorPro = DeviceProfile("thor_pro", "AYN Thor Pro", "Dual screen handheld", null)
    val thorMax = DeviceProfile("thor_max", "AYN Thor Max", "Dual screen handheld", null)
    val odin = DeviceProfile("odin", "AYN Odin (Odin 2 / Odin 3)", "Single screen handheld", null)
    val retroid = DeviceProfile("retroid", "Retroid Pocket", "Single screen handheld", null)
    val pixel8a = DeviceProfile("pixel8a", "Google Pixel 8a", "Normal Android phone, one screen", "Google Pixel 8a")
    val armor28Ultra = DeviceProfile("armor28ultra", "Ulefone Armor 28 Ultra", "Rugged Android phone, one screen, Dimensity 9300+ (Mali GPU)", null)
    val phone = DeviceProfile("phone", "Generic ARM phone", "Normal Android phone, one screen", null)
    val other = DeviceProfile("other", "Other / not listed", "Safe defaults", null)

    val profiles = listOf(thor, thorPro, thorMax, odin, retroid, pixel8a, armor28Ultra, phone, other)

    fun byId(id: String?): DeviceProfile = profiles.firstOrNull { it.id == id } ?: phone

    fun statusText(p: DeviceProfile): String =
        p.testedOn?.let { "Tested on $it" } ?: "Not tested yet"

    /** Returns the best profile and whether it was an exact name match. */
    fun detect(ctx: Context): Pair<DeviceProfile, Boolean> {
        val name = "${Build.MANUFACTURER} ${Build.MODEL} ${Build.DEVICE}".lowercase()

        if (name.contains("ayn")) {
            if (name.contains("thor")) {
                if (name.contains("pro")) return thorPro to true
                if (name.contains("max")) return thorMax to true
                return thor to true
            }
            if (name.contains("odin")) return odin to true
        }
        if (name.contains("retroid")) return retroid to true
        if (name.contains("google") && name.contains("pixel 8a")) return pixel8a to true
        if (name.contains("ulefone") && (name.contains("armor 28") || name.contains("armor28"))) return armor28Ultra to true

        val screens = (ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).displays.size
        if (screens >= 2) return thor to false

        if (Build.SUPPORTED_ABIS.any { it.contains("arm") }) return phone to false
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
