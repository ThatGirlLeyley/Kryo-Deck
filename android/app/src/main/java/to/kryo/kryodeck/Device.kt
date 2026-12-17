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
    val thor = DeviceProfile("thor", "AYN Thor (Thor Max)", "Dual screen handheld", null)
    val pixel8a = DeviceProfile("pixel8a", "Google Pixel 8a", "Normal Android phone, one screen", null)
    val phone = DeviceProfile("phone", "Generic ARM phone", "Normal Android phone, one screen", null)
    val other = DeviceProfile("other", "Other / not listed", "Safe defaults", null)

    val profiles = listOf(thor, pixel8a, phone, other)

    fun byId(id: String?): DeviceProfile = profiles.firstOrNull { it.id == id } ?: phone

    fun statusText(p: DeviceProfile): String =
        p.testedOn?.let { "Tested on $it" } ?: "Not tested yet"

    /** Returns the best profile and whether it was an exact name match. */
    fun detect(ctx: Context): Pair<DeviceProfile, Boolean> {
        val name = "${Build.MANUFACTURER} ${Build.MODEL} ${Build.DEVICE}".lowercase()
        if (name.contains("ayn") && name.contains("thor")) return thor to true
        if (name.contains("google") && name.contains("pixel 8a")) return pixel8a to true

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
