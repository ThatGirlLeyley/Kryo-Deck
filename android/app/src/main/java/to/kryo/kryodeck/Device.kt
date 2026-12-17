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
    val makerKeys: List<String>,
    val modelKeys: List<String>,
)

object Devices {
    val profiles = listOf(
        DeviceProfile(
            id = "thor",
            name = "AYN Thor (Thor Max)",
            note = "Dual screen handheld",
            testedOn = null,
            makerKeys = listOf("ayn"),
            modelKeys = listOf("thor"),
        ),
        DeviceProfile(
            id = "phone",
            name = "Generic ARM phone",
            note = "Normal Android phone, one screen",
            testedOn = null,
            makerKeys = emptyList(),
            modelKeys = emptyList(),
        ),
        DeviceProfile(
            id = "other",
            name = "Other / not listed",
            note = "Safe defaults",
            testedOn = null,
            makerKeys = emptyList(),
            modelKeys = emptyList(),
        ),
    )

    fun byId(id: String?): DeviceProfile = profiles.firstOrNull { it.id == id } ?: profiles[1]

    fun screenCount(ctx: Context): Int {
        val dm = ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        return dm.displays.size
    }

    fun isArm64(): Boolean = Build.SUPPORTED_ABIS.any { it.contains("arm") }

    /** Returns the best profile and whether it was an exact name match. */
    fun detect(ctx: Context): Pair<DeviceProfile, Boolean> {
        val maker = Build.MANUFACTURER.lowercase()
        val model = Build.MODEL.lowercase()
        val device = Build.DEVICE.lowercase()
        val thor = profiles[0]
        if (thor.makerKeys.any { maker.contains(it) } &&
            thor.modelKeys.any { model.contains(it) || device.contains(it) }
        ) {
            return thor to true
        }
        if (screenCount(ctx) >= 2) return thor to false
        if (isArm64()) return profiles[1] to false
        return profiles[2] to false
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
            val dev = InputDevice.getDevice(id) ?: continue
            val src = dev.sources
            if (src and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
                src and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
            ) return true
        }
        return false
    }
}
