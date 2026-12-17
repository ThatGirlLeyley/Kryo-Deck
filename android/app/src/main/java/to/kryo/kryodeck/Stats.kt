package to.kryo.kryodeck

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.util.DisplayMetrics
import android.view.Display

object Stats {
    data class Row(val label: String, val value: String)

    private fun gb(bytes: Long): String = "%.1f GB".format(bytes / 1_073_217_024.0)

    fun collect(ctx: Context): List<Row> {
        val rows = mutableListOf<Row>()

        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        rows += Row("RAM", "${gb(mi.totalMem - mi.availMem)} used of ${gb(mi.totalMem)}")
        rows += Row("RAM free", gb(mi.availMem))

        val data = StatFs(Environment.getDataDirectory().absolutePath)
        val total = data.blockCountLong * data.blockSizeLong
        val free = data.availableBlocksLong * data.blockSizeLong
        rows += Row("Storage", "${gb(total - free)} used of ${gb(total)}")
        rows += Row("Storage free", gb(free))

        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        rows += Row("Battery", if (pct in 0..100) "$pct%" else "unknown")

        val battery = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val temp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        if (temp != Int.MIN_VALUE) rows += Row("Battery temp", "%.1f °C".format(temp / 10.0))

        val dm = ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        rows += Row("Screens", "${dm.displays.size}")
        val main = dm.getDisplay(Display.DEFAULT_DISPLAY)
        if (main != null) {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION")
            main.getRealMetrics(m)
            val density = if (m.density > 0) m.density else 1f
            rows += Row(
                "Main screen",
                "${m.widthPixels} × ${m.heightPixels} (${"%.0f".format(m.widthPixels / density)} × ${"%.0f".format(m.heightPixels / density)} dp)",
            )
        }

        val soc = if (Build.VERSION.SDK_INT >= 31) {
            listOf(Build.SOC_MANUFACTURER, Build.SOC_MODEL).filter { !it.isNullOrBlank() }.joinToString(" ")
        } else ""
        rows += Row("Chip", soc.ifBlank { Build.HARDWARE })
        rows += Row("Device", Devices.deviceName())
        rows += Row("ABIs", Build.SUPPORTED_ABIS.joinToString(", "))
        rows += Row("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        return rows
    }
}
