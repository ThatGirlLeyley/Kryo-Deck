package to.kryo.kryodeck

import android.graphics.Bitmap
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Arrays
import kotlin.concurrent.thread

/**
 * A very small X11 server for Frost: the display part of the Frost graphics plan.
 *
 * Wine's X11 driver (winex11.so) opens a display with DISPLAY set, makes a
 * window and draws its picture with XPutImage. This server speaks just enough
 * of the core X11 protocol for that: connection setup, atoms, properties,
 * windows, GCs, pixmaps, PutImage/CopyArea/fill/line drawing, colors and the
 * usual "no extension" answers. There is no input yet and no extension.
 *
 * It listens on 127.0.0.1:6000 (display ":0" over TCP). The picture is kept
 * in an ARGB bitmap; [bitmap] and [frameVersion] let the app show it.
 * Own code, Apache-2.0 (no third-party server code).
 */
object X11Server {
    /** The value for the DISPLAY environment variable. Display 0 = port 6000. */
    const val DISPLAY = "127.0.0.1:0"
    private const val PORT = 6000

    private const val ROOT = 0x100
    private const val COLORMAP = 0x20
    private const val VISUAL_24 = 0x21
    private const val VISUAL_32 = 0x22

    // Event masks (ChangeWindowAttributes).
    private const val EXPOSURE = 1L shl 15
    private const val STRUCTURE = 1L shl 17
    private const val SUBSTRUCTURE = 1L shl 19
    private const val PROPERTY_CHANGE = 1L shl 22

    @Volatile
    var frameVersion = 0L
        private set

    /** The current screen picture, or null while the server is stopped. */
    @Volatile
    var bitmap: Bitmap? = null
        private set

    @Volatile
    var running = false
        private set

    // Temporary: one-line notes for the Play log, so a phone test shows if
    // Wine connects to this server. KryotoPlayer sets this while a game runs.
    @Volatile
    var trace: ((String) -> Unit)? = null

    // The last few trace lines, so KryotoPlayer can add them at the end of the
    // Play log when a game exits (the log drops its middle part).
    private val traceRing = ArrayDeque<String>()

    private fun note(line: String) {
        val full = "X11: $line"
        synchronized(lock) {
            while (traceRing.size >= 60) traceRing.removeFirst()
            traceRing.add(full)
        }
        try { trace?.invoke(full) } catch (_: Exception) {}
    }

    /** The last X11 trace lines (each starts with "X11: "), newest last. */
    fun traceDump(): List<String> = synchronized(lock) { traceRing.toList() }

    private val lock = Any()
    private var server: ServerSocket? = null
    private var screenW = 1280
    private var screenH = 720
    private var screen = IntArray(0)

    private class Win(val id: Int, var parent: Int) {
        var x = 0
        var y = 0
        var w = 1
        var h = 1
        var border = 0
        var mapped = false
        var override = false
        var depth = 24
        var visual = VISUAL_24
        var colormap = COLORMAP
        var background = 0
        var buf = IntArray(0)
        val children = ArrayList<Int>()
    }

    private class Pix(val id: Int, val w: Int, val h: Int, val depth: Int, val buf: IntArray)

    private class Gc(val id: Int) {
        var fg = 0
        var bg = 0xffffff
        var function = 3 // GXcopy
        var lineWidth = 0
        var font = 0
    }

    private class Prop(val type: Int, val format: Int, val data: ByteArray)

    private class Client(val socket: Socket, var order: ByteOrder) {
        val out = BufferedOutputStream(socket.getOutputStream())
        var seq = 0
        /** Event mask this client selected on each window. */
        val masks = HashMap<Int, Long>()
    }

    private val clients = ArrayList<Client>()
    private val windows = LinkedHashMap<Int, Win>()
    private val pixmaps = HashMap<Int, Pix>()
    private val gcs = HashMap<Int, Gc>()
    private val props = HashMap<Long, Prop>()
    private val cursors = HashSet<Int>()
    private val colormaps = HashSet<Int>()
    private val selections = HashMap<Int, Int>()
    private val fonts = HashMap<Int, String>()
    private var focus = 0

    // ---- start / stop ----

    /** Starts the server on 127.0.0.1:6000 and makes a w x h screen. Null on success, or an error. */
    fun start(w: Int, h: Int): String? = synchronized(lock) {
        if (running) return null
        screenW = w.coerceIn(320, 1920)
        screenH = h.coerceIn(240, 1080)
        screen = IntArray(screenW * screenH) { 0xFF000000.toInt() }
        try {
            val bmp = Bitmap.createBitmap(screenW, screenH, Bitmap.Config.ARGB_8888)
            bmp.setPixels(screen, 0, screenW, 0, 0, screenW, screenH)
            bitmap = bmp
        } catch (_: Exception) {
            bitmap = null
        }
        traceRing.clear()
        clients.clear()
        windows.clear()
        pixmaps.clear()
        gcs.clear()
        props.clear()
        cursors.clear()
        colormaps.clear()
        selections.clear()
        fonts.clear()
        focus = 0
        val root = Win(ROOT, 0)
        root.w = screenW
        root.h = screenH
        root.mapped = true
        root.buf = screen
        windows[ROOT] = root
        screenH = root.h
        colormaps.add(COLORMAP)
        val ss = try {
            val s = ServerSocket()
            s.reuseAddress = true
            s.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT))
            s
        } catch (e: Exception) {
            bitmap = null
            return "could not listen on 127.0.0.1:$PORT (${e.message ?: e.javaClass.simpleName})"
        }
        server = ss
        running = true
        frameVersion++
        note("server started on 127.0.0.1:$PORT (${screenW}x${screenH})")
        thread(name = "kryodeck-x11", isDaemon = true) {
            while (running) {
                val s = try {
                    ss.accept()
                } catch (_: Exception) {
                    break
                }
                note("connection accepted")
                thread(name = "kryodeck-x11-client", isDaemon = true) { serve(s) }
            }
        }
        null
    }

    /** Stops the server and drops all windows and the picture. */
    fun stop() = synchronized(lock) {
        if (running) note("server stopped")
        running = false
        try { server?.close() } catch (_: Exception) {}
        server = null
        for (c in clients) try { c.socket.close() } catch (_: Exception) {}
        clients.clear()
        windows.clear()
        pixmaps.clear()
        gcs.clear()
        props.clear()
        cursors.clear()
        colormaps.clear()
        selections.clear()
        fonts.clear()
        bitmap = null
        screen = IntArray(0)
        frameVersion++
    }

    // ---- connection and setup ----

    // Temporary: short hex dump for the Play log, to check request layouts.
    private fun hexOf(b: ByteArray, max: Int = 48): String {
        val sb = StringBuilder()
        val n = minOf(b.size, max)
        for (i in 0 until n) {
            val v = b[i].toInt() and 0xff
            sb.append("0123456789abcdef"[v ushr 4]).append("0123456789abcdef"[v and 15])
            if ((i and 3) == 3) sb.append(' ')
        }
        if (b.size > max) sb.append("...(${b.size} bytes)")
        return sb.toString().trim()
    }

    private fun readFully(inp: InputStream, b: ByteArray) {
        var off = 0
        while (off < b.size) {
            val n = inp.read(b, off, b.size - off)
            if (n < 0) throw java.io.EOFException()
            off += n
        }
    }

    private fun serve(sock: Socket) {
        var client: Client? = null
        try {
            sock.tcpNoDelay = true
            val inp = BufferedInputStream(sock.getInputStream())
            val head = ByteArray(12)
            readFully(inp, head)
            // Byte 0: 0x42 = big-endian client, 0x6c ('l') = little-endian client.
            val order = if (head[0].toInt() == 0x42) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN
            val hb = ByteBuffer.wrap(head).order(order)
            val nameLen = hb.getShort(6).toInt() and 0xffff
            val authLen = hb.getShort(8).toInt() and 0xffff
            val skip = ByteArray(((nameLen + 3) / 4) * 4 + ((authLen + 3) / 4) * 4)
            if (skip.isNotEmpty()) readFully(inp, skip)
            val c = Client(sock, order)
            synchronized(lock) {
                if (!running) return
                clients.add(c)
            }
            client = c
            note("client connected, sending setup reply")
            c.out.write(setupReply(order, screenW, screenH))
            c.out.flush()
            note("setup reply sent")
            while (true) {
                val rh = ByteArray(4)
                readFully(inp, rh)
                val op = rh[0].toInt() and 0xff
                val arg = rh[1].toInt() and 0xff
                val units = ByteBuffer.wrap(rh).order(order).getShort(2).toInt() and 0xffff
                val bodyLen = (units - 1) * 4
                val body = ByteArray(if (bodyLen > 0) bodyLen else 0)
                if (body.isNotEmpty()) readFully(inp, body)
                synchronized(lock) {
                    if (!running) return
                    c.seq = (c.seq + 1) and 0xffff
                    if (c.seq == 1) note("first request: opcode $op")
                    if (c.seq <= 16) {
                        note("req ${c.seq}: hdr=${hexOf(rh)} op=$op arg=$arg units=$units body=[${hexOf(body)}]")
                    } else {
                        note("req ${c.seq}: op=$op arg=$arg units=$units")
                    }
                    try {
                        handle(c, op, arg, ByteBuffer.wrap(body).order(order))
                    } catch (e: Throwable) {
                        // A malformed request must not kill the connection.
                        note("request opcode $op failed: ${e.javaClass.simpleName}")
                        Crash.record("X11 request opcode $op", e)
                        sendError(c, 16, 0, op) // BadLength
                    }
                    c.out.flush()
                }
            }
        } catch (_: java.io.EOFException) {
            // The client closed the connection: normal.
        } catch (_: java.net.SocketException) {
            // The client went away (closed or reset): normal.
        } catch (e: Throwable) {
            // Save it for the Play log instead of losing it on this thread.
            Crash.record("X11 server client", e)
        } finally {
            if (client != null) note("client disconnected")
            synchronized(lock) {
                if (client != null) clients.remove(client)
            }
            try { sock.close() } catch (_: Exception) {}
        }
    }

    private fun setupReply(order: ByteOrder, w: Int, h: Int): ByteArray {
        val vendor = "Kryodeck".toByteArray(Charsets.US_ASCII)
        val vendorPad = ((vendor.size + 3) / 4) * 4
        val nFormats = 3
        val screenBytes = 40 + (8 + 24) * 2
        val body = 32 + vendorPad + nFormats * 8 + screenBytes
        val buf = ByteBuffer.allocate(8 + body).order(order)
        buf.put(1) // Success
        buf.put(0)
        buf.putShort(11) // protocol major
        buf.putShort(0) // protocol minor
        buf.putShort((body / 4).toShort())
        buf.putInt(12101000) // release number
        buf.putInt(0x02000000) // resource-id-base
        buf.putInt(0x001fffff) // resource-id-mask
        buf.putInt(0) // motion buffer size
        buf.putShort(vendor.size.toShort())
        buf.putShort(65535.toShort()) // maximum request length (4-byte units)
        buf.put(1) // number of screens
        buf.put(nFormats.toByte())
        buf.put(0) // image byte order: LSBFirst
        buf.put(0) // bitmap bit order: LeastSignificantFirst
        buf.put(32) // bitmap scanline unit
        buf.put(32) // bitmap scanline pad
        buf.put(8) // min keycode
        buf.put(255.toByte()) // max keycode
        buf.putInt(0) // unused
        buf.put(vendor)
        repeat(vendorPad - vendor.size) { buf.put(0) }
        // Pixmap formats: depth, bits per pixel, scanline pad, 5 unused bytes.
        format(buf, 1, 1, 32)
        format(buf, 24, 32, 32)
        format(buf, 32, 32, 32)
        // One screen.
        buf.putInt(ROOT)
        buf.putInt(COLORMAP)
        buf.putInt(0xffffff) // white pixel
        buf.putInt(0) // black pixel
        buf.putInt(0) // current input masks
        buf.putShort(w.toShort())
        buf.putShort(h.toShort())
        buf.putShort((w * 254 / 960).toShort()) // width in mm (96 dpi)
        buf.putShort((h * 254 / 960).toShort())
        buf.putShort(1) // min installed maps
        buf.putShort(1) // max installed maps
        buf.putInt(VISUAL_24) // root visual
        buf.put(0) // backing stores
        buf.put(0) // save unders
        buf.put(24) // root depth
        buf.put(2) // number of allowed depths
        // Depth 24 and depth 32, each with one TrueColor visual.
        for (d in intArrayOf(24, 32)) {
            buf.put(d.toByte())
            buf.put(0)
            buf.putShort(1)
            buf.putInt(0)
            val vid = if (d == 32) VISUAL_32 else VISUAL_24
            buf.putInt(vid)
            buf.put(4) // class TrueColor
            buf.put(8) // bits per RGB
            buf.putShort(256) // colormap entries
            buf.putInt(0xff0000)
            buf.putInt(0x00ff00)
            buf.putInt(0x0000ff)
            buf.putInt(0)
        }
        return buf.array()
    }

    private fun format(b: ByteBuffer, depth: Int, bpp: Int, pad: Int) {
        b.put(depth.toByte())
        b.put(bpp.toByte())
        b.put(pad.toByte())
        b.put(0) // unused
        b.putInt(0) // unused (5 bytes in all)
    }

    // ---- replies, errors and events ----

    private val EMPTY = ByteArray(0)

    /** Sends a reply: 8-byte header, 24 fixed bytes, then optional variable data. */
    private fun reply(c: Client, data: Int, fixed: ByteArray, varData: ByteArray = EMPTY) {
        val vlen = ((varData.size + 3) / 4) * 4
        val buf = ByteBuffer.allocate(32 + vlen).order(c.order)
        buf.put(1)
        buf.put(data.toByte())
        buf.putShort((c.seq and 0xffff).toShort())
        buf.putInt(vlen / 4)
        buf.put(fixed, 0, minOf(fixed.size, 24))
        for (i in fixed.size until 24) buf.put(0)
        if (varData.isNotEmpty()) buf.put(varData, 0, varData.size)
        c.out.write(buf.array())
    }

    private fun fixed24(order: ByteOrder, block: (ByteBuffer) -> Unit): ByteArray {
        val b = ByteBuffer.allocate(24).order(order)
        block(b)
        return b.array()
    }

    private fun sendError(c: Client, code: Int, value: Int, major: Int, minor: Int = 0) {
        val buf = ByteBuffer.allocate(32).order(c.order)
        buf.put(0)
        buf.put(code.toByte())
        buf.putShort((c.seq and 0xffff).toShort())
        buf.putInt(value)
        buf.putShort(minor.toShort())
        buf.put(major.toByte())
        c.out.write(buf.array())
    }

    private fun writeEvent(c: Client, b: ByteBuffer) {
        try {
            c.out.write(b.array())
            c.out.flush()
        } catch (_: Exception) {}
    }

    private fun emitExpose(win: Win, x: Int, y: Int, w: Int, h: Int) {
        for (c in ArrayList(clients)) {
            if (((c.masks[win.id] ?: 0L) and EXPOSURE) == 0L) continue
            val b = ByteBuffer.allocate(32).order(c.order)
            b.put(12); b.put(0); b.putShort((c.seq and 0xffff).toShort())
            b.putInt(win.id)
            b.putShort(x.toShort()); b.putShort(y.toShort())
            b.putShort(w.toShort()); b.putShort(h.toShort())
            b.putShort(0) // count
            b.putInt(0); b.putInt(0); b.putInt(0); b.putShort(0) // pad 14
            writeEvent(c, b)
        }
    }

    private fun emitMapNotify(win: Win) {
        for (c in ArrayList(clients)) {
            val m = c.masks[win.id] ?: 0L
            val pm = if (win.parent != 0) (c.masks[win.parent] ?: 0L) else 0L
            if ((m and STRUCTURE) == 0L && (pm and SUBSTRUCTURE) == 0L) continue
            val b = ByteBuffer.allocate(32).order(c.order)
            b.put(19); b.put(if (win.override) 1 else 0); b.putShort((c.seq and 0xffff).toShort())
            b.putInt(win.id); b.putInt(win.id); b.put(0)
            repeat(19) { b.put(0) }
            writeEvent(c, b)
        }
    }

    private fun emitUnmapNotify(win: Win) {
        for (c in ArrayList(clients)) {
            val m = c.masks[win.id] ?: 0L
            val pm = if (win.parent != 0) (c.masks[win.parent] ?: 0L) else 0L
            if ((m and STRUCTURE) == 0L && (pm and SUBSTRUCTURE) == 0L) continue
            val b = ByteBuffer.allocate(32).order(c.order)
            b.put(18); b.put(0); b.putShort((c.seq and 0xffff).toShort())
            b.putInt(win.id); b.putInt(win.id); b.put(0)
            repeat(19) { b.put(0) }
            writeEvent(c, b)
        }
    }

    private fun emitDestroyNotify(win: Win) {
        for (c in ArrayList(clients)) {
            val m = c.masks[win.id] ?: 0L
            val pm = if (win.parent != 0) (c.masks[win.parent] ?: 0L) else 0L
            if ((m and STRUCTURE) == 0L && (pm and SUBSTRUCTURE) == 0L) continue
            val b = ByteBuffer.allocate(32).order(c.order)
            b.put(17); b.put(0); b.putShort((c.seq and 0xffff).toShort())
            b.putInt(win.id); b.putInt(win.id)
            repeat(20) { b.put(0) }
            writeEvent(c, b)
        }
    }

    private fun emitConfigureNotify(win: Win) {
        for (c in ArrayList(clients)) {
            val m = c.masks[win.id] ?: 0L
            val pm = if (win.parent != 0) (c.masks[win.parent] ?: 0L) else 0L
            if ((m and STRUCTURE) == 0L && (pm and SUBSTRUCTURE) == 0L) continue
            val b = ByteBuffer.allocate(32).order(c.order)
            b.put(22); b.put(0); b.putShort((c.seq and 0xffff).toShort())
            b.putInt(win.id); b.putInt(win.id); b.putInt(0)
            b.putShort(win.x.toShort()); b.putShort(win.y.toShort())
            b.putShort(win.w.toShort()); b.putShort(win.h.toShort())
            b.putShort(win.border.toShort())
            b.put(if (win.override) 1 else 0)
            repeat(5) { b.put(0) }
            writeEvent(c, b)
        }
    }

    private fun emitPropertyNotify(win: Win, atom: Int, deleted: Boolean) {
        for (c in ArrayList(clients)) {
            if (((c.masks[win.id] ?: 0L) and PROPERTY_CHANGE) == 0L) continue
            val b = ByteBuffer.allocate(32).order(c.order)
            b.put(28); b.put(0); b.putShort((c.seq and 0xffff).toShort())
            b.putInt(win.id); b.putInt(atom); b.putInt(0)
            b.put(if (deleted) 1 else 0)
            repeat(15) { b.put(0) }
            writeEvent(c, b)
        }
    }

    private fun emitSelectionNotify(c: Client, requestor: Int, selection: Int, target: Int, property: Int) {
        val b = ByteBuffer.allocate(32).order(c.order)
        b.put(31); b.put(0); b.putShort((c.seq and 0xffff).toShort())
        b.putInt(requestor); b.putInt(selection); b.putInt(target); b.putInt(property); b.putInt(0)
        repeat(8) { b.put(0) }
        writeEvent(c, b)
    }

    // ---- picture helpers ----

    private fun publish() {
        val bmp = bitmap
        if (bmp != null && screen.size == screenW * screenH) {
            try {
                bmp.setPixels(screen, 0, screenW, 0, 0, screenW, screenH)
            } catch (_: Exception) {}
        }
        frameVersion++
    }

    /** Draws all mapped windows onto the screen (black under them). */
    private fun composite() {
        Arrays.fill(screen, 0xFF000000.toInt())
        for (w in windows.values) {
            if (w.id == ROOT || !w.mapped || w.w <= 0 || w.h <= 0) continue
            if (w.buf.size != w.w * w.h) continue
            blit(w.buf, w.w, w.h, 0, 0, w.w, w.h, screen, screenW, screenH, w.x, w.y)
        }
        publish()
    }

    private fun blit(
        src: IntArray, sw: Int, sh: Int, sx: Int, sy: Int, w: Int, h: Int,
        dst: IntArray, dw: Int, dh: Int, dx: Int, dy: Int,
    ) {
        for (row in 0 until h) {
            val ty = dy + row
            if (ty < 0 || ty >= dh) continue
            val srow = (sy + row) * sw + sx
            val drow = ty * dw + dx
            for (col in 0 until w) {
                val tx = dx + col
                if (tx < 0 || tx >= dw) continue
                val s = src[srow + col]
                val a = (s ushr 24) and 0xff
                if (a == 0) continue
                if (a == 255) {
                    dst[drow + col] = s
                } else {
                    val d = dst[drow + col]
                    val r = (((s shr 16) and 0xff) * a + ((d shr 16) and 0xff) * (255 - a)) / 255
                    val g = (((s shr 8) and 0xff) * a + ((d shr 8) and 0xff) * (255 - a)) / 255
                    val b = ((s and 0xff) * a + (d and 0xff) * (255 - a)) / 255
                    dst[drow + col] = (255 shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }
    }

    private fun fillRect(buf: IntArray, w: Int, h: Int, x0: Int, y0: Int, rw: Int, rh: Int, color: Int) {
        val xa = maxOf(0, x0)
        val ya = maxOf(0, y0)
        val xb = minOf(w, x0 + rw)
        val yb = minOf(h, y0 + rh)
        var y = ya
        while (y < yb) {
            val row = y * w
            var x = xa
            while (x < xb) {
                buf[row + x] = color
                x++
            }
            y++
        }
    }

    private fun drawLine(buf: IntArray, w: Int, h: Int, x0in: Int, y0in: Int, x1in: Int, y1in: Int, color: Int, thick: Int) {
        var x0 = x0in
        var y0 = y0in
        val dx = Math.abs(x1in - x0in)
        val dy = Math.abs(y1in - y0in)
        val sx = if (x0in < x1in) 1 else -1
        val sy = if (y0in < y1in) 1 else -1
        var err = dx - dy
        val t = maxOf(1, thick)
        while (true) {
            for (i in 0 until t) {
                for (j in 0 until t) {
                    val px = x0 + i
                    val py = y0 + j
                    if (px in 0 until w && py in 0 until h) buf[py * w + px] = color
                }
            }
            if (x0 == x1in && y0 == y1in) break
            val e2 = 2 * err
            if (e2 > -dy) {
                err -= dy
                x0 += sx
            }
            if (e2 < dx) {
                err += dx
                y0 += sy
            }
        }
    }

    private fun copyArea(
        src: IntArray, sw: Int, sh: Int, dst: IntArray, dw: Int, dh: Int,
        sx: Int, sy: Int, dx: Int, dy: Int, w: Int, h: Int,
    ) {
        if (w <= 0 || h <= 0) return
        if (src === dst) {
            val tmp = IntArray(w * h)
            for (row in 0 until h) {
                val syp = sy + row
                for (col in 0 until w) {
                    val sxp = sx + col
                    tmp[row * w + col] = if (sxp in 0 until sw && syp in 0 until sh) src[syp * sw + sxp] else 0
                }
            }
            for (row in 0 until h) {
                val ty = dy + row
                if (ty < 0 || ty >= dh) continue
                for (col in 0 until w) {
                    val tx = dx + col
                    if (tx < 0 || tx >= dw) continue
                    dst[ty * dw + tx] = tmp[row * w + col]
                }
            }
        } else {
            for (row in 0 until h) {
                val syp = sy + row
                val ty = dy + row
                if (syp < 0 || syp >= sh || ty < 0 || ty >= dh) continue
                for (col in 0 until w) {
                    val sxp = sx + col
                    val tx = dx + col
                    if (sxp < 0 || sxp >= sw || tx < 0 || tx >= dw) continue
                    dst[ty * dw + tx] = src[syp * sw + sxp]
                }
            }
        }
    }

    private class Target(val id: Int, val buf: IntArray, val w: Int, val h: Int, val depth: Int, val isWindow: Boolean)

    private fun target(id: Int): Target? {
        windows[id]?.let { w ->
            if (w.buf.size != w.w * w.h) w.buf = IntArray(w.w * w.h)
            return Target(id, w.buf, w.w, w.h, w.depth, true)
        }
        pixmaps[id]?.let { p -> return Target(id, p.buf, p.w, p.h, p.depth, false) }
        return null
    }

    private fun afterDraw(t: Target) {
        if (!t.isWindow) return
        if (t.id == ROOT) publish() else composite()
    }

    // ---- atoms ----

    private val predefinedAtoms = arrayOf(
        "", // 0 None
        "PRIMARY", "SECONDARY", "ARC", "ATOM", "BITMAP", "CARDINAL", "COLORMAP", "CURSOR",
        "CUT_BUFFER0", "CUT_BUFFER1", "CUT_BUFFER2", "CUT_BUFFER3", "CUT_BUFFER4",
        "CUT_BUFFER5", "CUT_BUFFER6", "CUT_BUFFER7", "DRAWABLE", "FONT", "INTEGER", "PIXMAP",
        "POINT", "RECTANGLE", "RESOURCE_MANAGER", "RGB_COLOR_MAP", "RGB_BEST_MAP",
        "RGB_BLUE_MAP", "RGB_DEFAULT_MAP", "RGB_GRAY_MAP", "RGB_GREEN_MAP", "RGB_RED_MAP",
        "STRING", "VISUALID", "WINDOW", "WM_COMMAND", "WM_HINTS", "WM_CLIENT_MACHINE",
        "WM_ICON_NAME", "WM_ICON_SIZE", "WM_NAME", "WM_NORMAL_HINTS", "WM_SIZE_HINTS",
        "WM_ZOOM_HINTS", "MIN_SPACE", "NORM_SPACE", "MAX_SPACE", "END_SPACE",
        "SUPERSCRIPT_X", "SUPERSCRIPT_Y", "SUBSCRIPT_X", "SUBSCRIPT_Y", "UNDERLINE_POSITION",
        "UNDERLINE_THICKNESS", "STRIKEOUT_ASCENT", "STRIKEOUT_DESCENT", "ITALIC_ANGLE",
        "X_HEIGHT", "QUAD_WIDTH", "WEIGHT", "POINT_SIZE", "RESOLUTION", "COPYRIGHT",
        "NOTICE", "FONT_NAME", "FAMILY_NAME", "FULL_NAME", "CAP_HEIGHT", "WM_CLASS",
        "WM_TRANSIENT_FOR",
    )
    private val atomNames = HashMap<String, Int>()
    private val atomIds = HashMap<Int, String>()
    private var nextAtom = 69

    private fun resetAtoms() {
        atomNames.clear()
        atomIds.clear()
        for (i in predefinedAtoms.indices) {
            if (predefinedAtoms[i].isEmpty()) continue
            atomNames[predefinedAtoms[i]] = i
            atomIds[i] = predefinedAtoms[i]
        }
        nextAtom = 69
    }

    init {
        resetAtoms()
    }

    private fun internAtom(name: String, onlyIfExists: Boolean): Int {
        atomNames[name]?.let { return it }
        if (onlyIfExists) return 0
        val id = nextAtom++
        atomNames[name] = id
        atomIds[id] = name
        return id
    }

    // ---- attributes and GC values ----

    private fun applyAttrs(c: Client, win: Win, mask: Long, bb: ByteBuffer) {
        var m = mask and 0x7fffL
        var bit = 0
        while (m != 0L) {
            if ((m and 1L) != 0L) {
                when (bit) {
                    0 -> bb.getInt() // background pixmap
                    1 -> win.background = bb.getInt()
                    2 -> bb.getInt() // border pixmap
                    3 -> bb.getInt() // border pixel
                    4, 5, 6, 7, 8 -> bb.getInt() // gravities, backing store/planes/pixel
                    9 -> win.override = bb.getInt() != 0
                    10 -> bb.getInt() // save under
                    11 -> c.masks[win.id] = bb.getInt().toLong() and 0xffffffffL
                    12 -> bb.getInt() // do not propagate
                    13 -> win.colormap = bb.getInt()
                    14 -> bb.getInt() // cursor
                }
            }
            m = m shr 1
            bit++
        }
    }

    private fun applyGc(gc: Gc, mask: Long, bb: ByteBuffer) {
        var m = mask and 0x7fffffL
        var bit = 0
        while (m != 0L) {
            if ((m and 1L) != 0L) {
                when (bit) {
                    0 -> gc.function = bb.getInt()
                    1 -> bb.getInt() // plane mask
                    2 -> gc.fg = bb.getInt()
                    3 -> gc.bg = bb.getInt()
                    4 -> gc.lineWidth = bb.getInt()
                    10, 11 -> bb.getInt() // tile, stipple
                    14 -> gc.font = bb.getInt()
                    21 -> {
                        val n = bb.getInt()
                        val pad = ((n + 3) / 4) * 4
                        bb.position(minOf(bb.limit(), bb.position() + pad))
                    }
                    else -> bb.getInt()
                }
            }
            m = m shr 1
            bit++
        }
    }

    private fun gcOf(id: Int): Gc = gcs.getOrPut(id) { Gc(id) }

    // ---- request handler ----

    private fun handle(c: Client, op: Int, arg: Int, bb: ByteBuffer) {
        when (op) {
            1 -> { // CreateWindow
                val wid = bb.getInt()
                val parent = bb.getInt()
                val x = bb.getShort().toInt()
                val y = bb.getShort().toInt()
                var w = bb.getShort().toInt() and 0xffff
                var h = bb.getShort().toInt() and 0xffff
                // Wine has sent 65535 x 65535 for its explorer window.
                // Use the screen size for such a request instead of failing.
                if (w > 4096) w = screenW
                if (h > 4096) h = screenH
                val bw = bb.getShort().toInt() and 0xffff
                bb.getShort() // window class
                val visual = bb.getInt()
                val mask = bb.getInt().toLong() and 0xffffffffL
                val win = Win(wid, parent)
                win.x = x
                win.y = y
                win.w = maxOf(1, w)
                win.h = maxOf(1, h)
                win.border = bw
                win.visual = visual
                win.depth = if (visual == VISUAL_32) 32 else 24
                if (windows.containsKey(parent) && windows[parent]?.depth == 32) win.depth = 32
                win.buf = IntArray(win.w * win.h)
                applyAttrs(c, win, mask, bb)
                windows[wid] = win
                windows[parent]?.children?.add(wid)
            }

            2 -> { // ChangeWindowAttributes
                val wid = bb.getInt()
                val mask = bb.getInt().toLong() and 0xffffffffL
                val win = windows[wid] ?: run { sendError(c, 3, wid, op); return }
                applyAttrs(c, win, mask, bb)
            }

            3 -> { // GetWindowAttributes
                val wid = bb.getInt()
                val win = windows[wid] ?: run { sendError(c, 3, wid, op); return }
                val fixed = fixed24(c.order) { b ->
                    b.putInt(win.visual)
                    b.putShort(1) // class InputOutput
                    b.put(0) // bit gravity
                    b.put(0) // win gravity
                    b.putInt(0xffffffff.toInt()) // backing planes
                    b.putInt(0) // backing pixel
                    b.put(0) // save under
                    b.put(1) // map is installed
                    b.put(if (win.mapped) 2 else 0) // map state
                    b.put(if (win.override) 1 else 0)
                    b.putInt(win.colormap)
                }
                val extra = ByteBuffer.allocate(12).order(c.order)
                extra.putInt((c.masks[wid] ?: 0L).toInt())
                extra.putInt((c.masks[wid] ?: 0L).toInt())
                extra.putShort(0) // do not propagate mask
                extra.putShort(0)
                reply(c, 0, fixed, extra.array())
            }

            4 -> { // DestroyWindow
                val wid = bb.getInt()
                val win = windows[wid] ?: run { sendError(c, 3, wid, op); return }
                removeWindow(win)
            }

            5 -> { // DestroySubwindows
                val wid = bb.getInt()
                val win = windows[wid] ?: run { sendError(c, 3, wid, op); return }
                for (child in ArrayList(win.children)) {
                    windows[child]?.let { removeWindow(it) }
                }
            }

            6, 7 -> { // ChangeSaveSet, ReparentWindow
                if (op == 7) {
                    val wid = bb.getInt()
                    val parent = bb.getInt()
                    val x = bb.getShort().toInt()
                    val y = bb.getShort().toInt()
                    val win = windows[wid]
                    if (win != null) {
                        windows[win.parent]?.children?.remove(wid)
                        win.parent = parent
                        windows[parent]?.children?.add(wid)
                        win.x = x
                        win.y = y
                        composite()
                    }
                }
            }

            8 -> { // MapWindow
                val wid = bb.getInt()
                val win = windows[wid] ?: run { sendError(c, 3, wid, op); return }
                if (!win.mapped) {
                    win.mapped = true
                    composite()
                    emitMapNotify(win)
                    emitExpose(win, 0, 0, win.w, win.h)
                }
            }

            9 -> { // MapSubwindows
                val wid = bb.getInt()
                val win = windows[wid] ?: run { sendError(c, 3, wid, op); return }
                for (child in ArrayList(win.children)) {
                    val cw = windows[child] ?: continue
                    if (!cw.mapped) {
                        cw.mapped = true
                        composite()
                        emitMapNotify(cw)
                        emitExpose(cw, 0, 0, cw.w, cw.h)
                    }
                }
            }

            10 -> { // UnmapWindow
                val wid = bb.getInt()
                val win = windows[wid] ?: run { sendError(c, 3, wid, op); return }
                if (win.mapped) {
                    win.mapped = false
                    composite()
                    emitUnmapNotify(win)
                }
            }

            11 -> { // UnmapSubwindows
                val wid = bb.getInt()
                val win = windows[wid] ?: run { sendError(c, 3, wid, op); return }
                for (child in ArrayList(win.children)) {
                    val cw = windows[child] ?: continue
                    if (cw.mapped) {
                        cw.mapped = false
                        composite()
                        emitUnmapNotify(cw)
                    }
                }
            }

            12 -> { // ConfigureWindow
                val wid = bb.getInt()
                val win = windows[wid] ?: run { sendError(c, 3, wid, op); return }
                val mask = bb.getShort().toInt() and 0xffff
                bb.getShort() // unused pad before the value list
                var m = mask and 0x7f
                var bit = 0
                while (m != 0) {
                    if ((m and 1) != 0) {
                        // Every value in the list is 32 bits wide.
                        when (bit) {
                            0 -> win.x = bb.getInt().toShort().toInt()
                            1 -> win.y = bb.getInt().toShort().toInt()
                            2 -> win.w = bb.getInt().let { if (it > 4096) screenW else maxOf(1, it) }
                            3 -> win.h = bb.getInt().let { if (it > 4096) screenH else maxOf(1, it) }
                            4 -> win.border = bb.getInt()
                            5, 6 -> bb.getInt() // sibling, stack mode
                        }
                    }
                    m = m shr 1
                    bit++
                }
                if (win.buf.size != win.w * win.h) {
                    // The window was resized: start it blank (the old picture does not fit).
                    win.buf = IntArray(win.w * win.h)
                }
                composite()
                emitConfigureNotify(win)
            }

            13 -> {} // CirculateWindow

            14 -> { // GetGeometry
                val did = bb.getInt()
                val t = target(did) ?: run { sendError(c, 9, did, op); return }
                val win = windows[did]
                val fixed = fixed24(c.order) { b ->
                    b.putInt(ROOT)
                    b.putShort((win?.x ?: 0).toShort())
                    b.putShort((win?.y ?: 0).toShort())
                    b.putShort(t.w.toShort())
                    b.putShort(t.h.toShort())
                    b.putShort((win?.border ?: 0).toShort())
                    repeat(10) { b.put(0) }
                }
                reply(c, t.depth, fixed)
            }

            15 -> { // QueryTree
                val wid = bb.getInt()
                val win = windows[wid] ?: run { sendError(c, 3, wid, op); return }
                val kids = win.children.filter { windows.containsKey(it) }
                val fixed = fixed24(c.order) { b ->
                    b.putInt(ROOT)
                    b.putInt(if (wid == ROOT) 0 else win.parent)
                    b.putShort(kids.size.toShort())
                    repeat(14) { b.put(0) }
                }
                val varData = ByteBuffer.allocate(kids.size * 4).order(c.order)
                for (k in kids) varData.putInt(k)
                reply(c, 0, fixed, varData.array())
            }

            16 -> { // InternAtom
                val len = bb.getShort().toInt() and 0xffff
                bb.getShort()
                val bytes = ByteArray(len)
                bb.get(bytes)
                val atom = internAtom(String(bytes, Charsets.US_ASCII), arg != 0)
                reply(c, 0, fixed24(c.order) { it.putInt(atom) })
            }

            17 -> { // GetAtomName
                val atom = bb.getInt()
                val name = atomIds[atom]
                if (name == null) {
                    sendError(c, 5, atom, op)
                    return
                }
                val bytes = name.toByteArray(Charsets.US_ASCII)
                reply(c, bytes.size, ByteArray(24), bytes)
            }

            18 -> { // ChangeProperty
                val wid = bb.getInt()
                val propAtom = bb.getInt()
                val type = bb.getInt()
                val format = bb.get().toInt() and 0xff
                bb.position(bb.position() + 3)
                val n = bb.getInt()
                val byteLen = n * (if (format == 8) 1 else format / 8)
                val data = ByteArray(byteLen)
                if (byteLen > 0) bb.get(data)
                val win = windows[wid] ?: run { sendError(c, 3, wid, op); return }
                val key = (wid.toLong() shl 32) or (propAtom.toLong() and 0xffffffffL)
                val old = props[key]
                val newData = when (arg) {
                    1 -> (old?.data ?: EMPTY) + data // Prepend
                    2 -> (old?.data ?: EMPTY) + data // Append (order kept simple)
                    else -> data
                }
                props[key] = Prop(type, format, newData)
                emitPropertyNotify(win, propAtom, false)
            }

            19 -> { // DeleteProperty
                val wid = bb.getInt()
                val propAtom = bb.getInt()
                val win = windows[wid] ?: run { sendError(c, 3, wid, op); return }
                val key = (wid.toLong() shl 32) or (propAtom.toLong() and 0xffffffffL)
                if (props.remove(key) != null) emitPropertyNotify(win, propAtom, true)
            }

            20 -> { // GetProperty
                val wid = bb.getInt()
                val propAtom = bb.getInt()
                val type = bb.getInt()
                val longOffset = bb.getInt()
                val longLength = bb.getInt()
                val win = windows[wid] ?: run { sendError(c, 3, wid, op); return }
                val key = (wid.toLong() shl 32) or (propAtom.toLong() and 0xffffffffL)
                val p = props[key]
                if (p == null || (type != 0 && type != p.type)) {
                    val fixed = fixed24(c.order) { b ->
                        b.putInt(p?.type ?: 0)
                        b.putInt(0) // bytes after
                        b.putInt(0) // value length
                        repeat(12) { b.put(0) }
                    }
                    reply(c, 0, fixed)
                    return
                }
                val unit = if (p.format == 8) 1 else p.format / 8
                val start = longOffset * 4
                val maxBytes = longLength * 4
                var end = minOf(p.data.size, start + maxBytes)
                if (end < start) end = start
                end = start + ((end - start) / unit) * unit
                val value = if (start >= p.data.size) EMPTY else Arrays.copyOfRange(p.data, start, minOf(end, p.data.size))
                val after = (p.data.size - start - value.size).coerceAtLeast(0)
                val fixed = fixed24(c.order) { b ->
                    b.putInt(p.type)
                    b.putInt(after)
                    b.putInt(value.size / unit)
                    repeat(12) { b.put(0) }
                }
                if (arg != 0) {
                    props.remove(key)
                    emitPropertyNotify(win, propAtom, true)
                }
                reply(c, p.format, fixed, value)
            }

            21 -> { // ListProperties
                val wid = bb.getInt()
                if (!windows.containsKey(wid)) { sendError(c, 3, wid, op); return }
                val ids = props.keys.filter { (it ushr 32).toInt() == wid }.map { (it and 0xffffffffL).toInt() }
                val fixed = fixed24(c.order) { b ->
                    b.putShort(ids.size.toShort())
                    repeat(22) { b.put(0) }
                }
                val varData = ByteBuffer.allocate(ids.size * 4).order(c.order)
                for (a in ids) varData.putInt(a)
                reply(c, 0, fixed, varData.array())
            }

            22 -> { // SetSelectionOwner
                val win = bb.getInt()
                val selection = bb.getInt()
                bb.getInt() // time
                if (win == 0) selections.remove(selection) else selections[selection] = win
            }

            23 -> { // GetSelectionOwner
                val selection = bb.getInt()
                reply(c, 0, fixed24(c.order) { it.putInt(selections[selection] ?: 0) })
            }

            24 -> { // ConvertSelection
                val requestor = bb.getInt()
                val selection = bb.getInt()
                val target = bb.getInt()
                bb.getInt() // property
                // No clipboard/selection data yet: answer "refused" (property None).
                emitSelectionNotify(c, requestor, selection, target, 0)
            }

            25 -> {} // SendEvent (ignored)

            26, 31 -> // GrabPointer, GrabKeyboard
                reply(c, 0, ByteArray(24))

            27, 28, 29, 30, 32, 33, 34, 35, 36, 37 -> {} // ungrab / allow events / grab server

            38 -> { // QueryPointer
                val wid = bb.getInt()
                val win = windows[wid] ?: run { sendError(c, 3, wid, op); return }
                val fixed = fixed24(c.order) { b ->
                    b.putInt(ROOT)
                    b.putInt(0) // child
                    b.putShort((win.x + win.w / 2).toShort())
                    b.putShort((win.y + win.h / 2).toShort())
                    b.putShort((win.w / 2).toShort())
                    b.putShort((win.h / 2).toShort())
                    b.putShort(0) // key/button mask
                    repeat(6) { b.put(0) }
                }
                reply(c, 1, fixed)
            }

            39 -> // GetMotionEvents
                reply(c, 0, ByteArray(24))

            40 -> { // TranslateCoordinates
                val src = bb.getInt()
                val dst = bb.getInt()
                val sx = bb.getShort().toInt()
                val sy = bb.getShort().toInt()
                val sw = windows[src]
                val dw = windows[dst]
                val dx = sx + ((sw?.x ?: 0) - (dw?.x ?: 0))
                val dy = sy + ((sw?.y ?: 0) - (dw?.y ?: 0))
                val fixed = fixed24(c.order) { b ->
                    b.putInt(0) // child
                    b.putShort(dx.toShort())
                    b.putShort(dy.toShort())
                    repeat(16) { b.put(0) }
                }
                reply(c, 1, fixed)
            }

            41 -> {} // WarpPointer

            42 -> { // SetInputFocus
                val win = bb.getInt()
                bb.getInt() // time
                focus = win
            }

            43 -> { // GetInputFocus
                val f = if (focus == 0) 1 else focus
                reply(c, 0, fixed24(c.order) { it.putInt(f) })
            }

            44 -> // QueryKeymap
                reply(c, 0, ByteArray(24), ByteArray(32))

            45 -> { // OpenFont
                val fid = bb.getInt()
                val len = bb.getShort().toInt() and 0xffff
                bb.getShort() // unused pad
                val bytes = ByteArray(len)
                bb.get(bytes)
                fonts[fid] = String(bytes, Charsets.US_ASCII)
            }

            46 -> fonts.remove(bb.getInt()) // CloseFont

            47 -> { // QueryFont
                val fid = bb.getInt()
                if (!fonts.containsKey(fid)) sendError(c, 7, fid, op) else sendError(c, 17, 0, op)
            }

            48 -> { // QueryTextExtents
                val fixed = fixed24(c.order) { b ->
                    b.putShort(0); b.putShort(0) // ascent, descent
                    b.putInt(0); b.putInt(0); b.putInt(0) // width, left, right
                    repeat(8) { b.put(0) }
                }
                reply(c, 0, fixed)
            }

            49, 50, 51 -> { // ListFonts, ListFontsWithInfo, SetFontPath
                if (op == 49) reply(c, 0, ByteArray(24))
            }

            52 -> // GetFontPath
                reply(c, 0, ByteArray(24))

            53 -> { // CreatePixmap
                val pid = bb.getInt()
                val drawable = bb.getInt()
                val w = (bb.getShort().toInt() and 0xffff).coerceIn(1, 4096)
                val h = (bb.getShort().toInt() and 0xffff).coerceIn(1, 4096)
                if (!windows.containsKey(drawable) && !pixmaps.containsKey(drawable)) {
                    sendError(c, 9, drawable, op)
                    return
                }
                pixmaps[pid] = Pix(pid, w, h, arg, IntArray(w * h))
            }

            54 -> pixmaps.remove(bb.getInt()) // FreePixmap

            55 -> { // CreateGC
                val gid = bb.getInt()
                bb.getInt() // drawable
                val mask = bb.getInt().toLong() and 0xffffffffL
                val gc = gcOf(gid)
                applyGc(gc, mask, bb)
            }

            56 -> { // ChangeGC
                val gid = bb.getInt()
                val mask = bb.getInt().toLong() and 0xffffffffL
                applyGc(gcOf(gid), mask, bb)
            }

            57, 58, 59 -> {} // CopyGC, SetDashes, SetClipRectangles

            60 -> gcs.remove(bb.getInt()) // FreeGC

            61 -> { // ClearArea
                val wid = bb.getInt()
                val x = bb.getShort().toInt()
                val y = bb.getShort().toInt()
                var w = bb.getShort().toInt() and 0xffff
                var h = bb.getShort().toInt() and 0xffff
                val win = windows[wid] ?: run { sendError(c, 3, wid, op); return }
                if (w == 0) w = win.w - x
                if (h == 0) h = win.h - y
                val t = target(wid) ?: return
                fillRect(t.buf, t.w, t.h, x, y, w, h, 0xFF000000.toInt() or (win.background and 0xffffff))
                afterDraw(t)
                if (arg != 0) emitExpose(win, x, y, w, h)
            }

            62 -> { // CopyArea
                val srcId = bb.getInt()
                val dstId = bb.getInt()
                bb.getInt() // gc
                val sx = bb.getShort().toInt()
                val sy = bb.getShort().toInt()
                val dx = bb.getShort().toInt()
                val dy = bb.getShort().toInt()
                val w = bb.getShort().toInt() and 0xffff
                val h = bb.getShort().toInt() and 0xffff
                val src = target(srcId) ?: run { sendError(c, 9, srcId, op); return }
                val dst = target(dstId) ?: run { sendError(c, 9, dstId, op); return }
                copyArea(src.buf, src.w, src.h, dst.buf, dst.w, dst.h, sx, sy, dx, dy, w, h)
                afterDraw(dst)
            }

            63 -> {} // CopyPlane

            64 -> { // PolyPoint
                val did = bb.getInt()
                val gc = gcOf(bb.getInt())
                val t = target(did) ?: run { sendError(c, 9, did, op); return }
                while (bb.remaining() >= 4) {
                    val x = bb.getShort().toInt()
                    val y = bb.getShort().toInt()
                    if (x in 0 until t.w && y in 0 until t.h) t.buf[y * t.w + x] = 0xFF000000.toInt() or (gc.fg and 0xffffff)
                }
                afterDraw(t)
            }

            65 -> { // PolyLine
                val did = bb.getInt()
                val gc = gcOf(bb.getInt())
                val t = target(did) ?: run { sendError(c, 9, did, op); return }
                val color = 0xFF000000.toInt() or (gc.fg and 0xffffff)
                if (bb.remaining() >= 4) {
                    var px = bb.getShort().toInt()
                    var py = bb.getShort().toInt()
                    while (bb.remaining() >= 4) {
                        val x = bb.getShort().toInt()
                        val y = bb.getShort().toInt()
                        drawLine(t.buf, t.w, t.h, px, py, x, y, color, gc.lineWidth)
                        px = x
                        py = y
                    }
                }
                afterDraw(t)
            }

            66 -> { // PolySegment
                val did = bb.getInt()
                val gc = gcOf(bb.getInt())
                val t = target(did) ?: run { sendError(c, 9, did, op); return }
                val color = 0xFF000000.toInt() or (gc.fg and 0xffffff)
                while (bb.remaining() >= 8) {
                    val x1 = bb.getShort().toInt()
                    val y1 = bb.getShort().toInt()
                    val x2 = bb.getShort().toInt()
                    val y2 = bb.getShort().toInt()
                    drawLine(t.buf, t.w, t.h, x1, y1, x2, y2, color, gc.lineWidth)
                }
                afterDraw(t)
            }

            67 -> { // PolyRectangle
                val did = bb.getInt()
                val gc = gcOf(bb.getInt())
                val t = target(did) ?: run { sendError(c, 9, did, op); return }
                val color = 0xFF000000.toInt() or (gc.fg and 0xffffff)
                while (bb.remaining() >= 8) {
                    val x = bb.getShort().toInt()
                    val y = bb.getShort().toInt()
                    val w = bb.getShort().toInt() and 0xffff
                    val h = bb.getShort().toInt() and 0xffff
                    drawLine(t.buf, t.w, t.h, x, y, x + w - 1, y, color, 1)
                    drawLine(t.buf, t.w, t.h, x, y + h - 1, x + w - 1, y + h - 1, color, 1)
                    drawLine(t.buf, t.w, t.h, x, y, x, y + h - 1, color, 1)
                    drawLine(t.buf, t.w, t.h, x + w - 1, y, x + w - 1, y + h - 1, color, 1)
                }
                afterDraw(t)
            }

            68, 69, 71 -> { // PolyArc, FillPoly, PolyFillArc: skipped
            }

            70 -> { // PolyFillRectangle
                val did = bb.getInt()
                val gc = gcOf(bb.getInt())
                val t = target(did) ?: run { sendError(c, 9, did, op); return }
                val color = 0xFF000000.toInt() or (gc.fg and 0xffffff)
                while (bb.remaining() >= 8) {
                    val x = bb.getShort().toInt()
                    val y = bb.getShort().toInt()
                    val w = bb.getShort().toInt()
                    val h = bb.getShort().toInt()
                    fillRect(t.buf, t.w, t.h, x, y, w, h, color)
                }
                afterDraw(t)
            }

            72 -> { // PutImage
                val did = bb.getInt()
                bb.getInt() // gc
                val w = bb.getShort().toInt() and 0xffff
                val h = bb.getShort().toInt() and 0xffff
                val dx = bb.getShort().toInt()
                val dy = bb.getShort().toInt()
                bb.get() // left pad
                val depth = bb.get().toInt() and 0xff
                bb.getShort() // pad
                val t = target(did) ?: run { sendError(c, 9, did, op); return }
                if (arg == 2) { // ZPixmap, 32 bits per pixel
                    val total = w * h * 4
                    if (bb.remaining() >= total) {
                        val rowBytes = w * 4
                        val row = ByteArray(rowBytes)
                        for (y in 0 until h) {
                            bb.get(row)
                            val ty = dy + y
                            if (ty < 0 || ty >= t.h) continue
                            val rb = ByteBuffer.wrap(row).order(c.order)
                            for (x in 0 until w) {
                                val tx = dx + x
                                if (tx < 0 || tx >= t.w) continue
                                val px = rb.getInt()
                                t.buf[ty * t.w + tx] = if (depth == 32) px else (0xFF000000.toInt() or (px and 0xffffff))
                            }
                        }
                        afterDraw(t)
                    }
                } else if (arg == 0) { // Bitmap (depth 1), LSBFirst bits
                    val rowBytes = ((w + 31) / 32) * 4
                    val total = rowBytes * h
                    if (bb.remaining() >= total) {
                        val data = ByteArray(total)
                        bb.get(data)
                        for (y in 0 until h) {
                            val ty = dy + y
                            if (ty < 0 || ty >= t.h) continue
                            for (x in 0 until w) {
                                val tx = dx + x
                                if (tx < 0 || tx >= t.w) continue
                                val bit = (data[y * rowBytes + (x shr 3)].toInt() shr (x and 7)) and 1
                                t.buf[ty * t.w + tx] = if (bit != 0) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
                            }
                        }
                        afterDraw(t)
                    }
                }
            }

            73 -> { // GetImage
                val did = bb.getInt()
                val x = bb.getShort().toInt()
                val y = bb.getShort().toInt()
                val w = bb.getShort().toInt() and 0xffff
                val h = bb.getShort().toInt() and 0xffff
                bb.getInt() // plane mask
                val t = target(did) ?: run { sendError(c, 9, did, op); return }
                val data = ByteBuffer.allocate(w * h * 4).order(c.order)
                for (row in 0 until h) {
                    for (col in 0 until w) {
                        val sx = x + col
                        val sy = y + row
                        val px = if (sx in 0 until t.w && sy in 0 until t.h) t.buf[sy * t.w + sx] else 0
                        data.putInt(px and 0xffffff or (if (t.depth == 32) px else 0))
                    }
                }
                val fixed = fixed24(c.order) { b ->
                    b.putInt(if (t.depth == 32) VISUAL_32 else VISUAL_24)
                    repeat(20) { b.put(0) }
                }
                reply(c, t.depth, fixed, data.array())
            }

            74, 75, 76, 77 -> { // PolyText8/16, ImageText8/16: text drawing skipped
            }

            78 -> { // CreateColormap
                val cmap = bb.getInt()
                val win = bb.getInt()
                bb.getInt()
                if (!windows.containsKey(win)) { sendError(c, 3, win, op); return }
                colormaps.add(cmap)
            }

            79 -> colormaps.remove(bb.getInt()) // FreeColormap

            80, 81, 82 -> {} // CopyColormapAndFree, InstallColormap, UninstallColormap

            83 -> { // ListInstalledColormaps
                val wid = bb.getInt()
                if (!windows.containsKey(wid)) { sendError(c, 3, wid, op); return }
                val fixed = fixed24(c.order) { b ->
                    b.putShort(1)
                    repeat(22) { b.put(0) }
                }
                reply(c, 0, fixed, ByteBuffer.allocate(4).order(c.order).putInt(COLORMAP).array())
            }

            84 -> { // AllocColor
                bb.getInt() // colormap
                val r = bb.getShort().toInt() and 0xffff
                val g = bb.getShort().toInt() and 0xffff
                val b = bb.getShort().toInt() and 0xffff
                val pixel = ((r shr 8) shl 16) or ((g shr 8) shl 8) or (b shr 8)
                val fixed = fixed24(c.order) { f ->
                    f.putShort(r.toShort())
                    f.putShort(g.toShort())
                    f.putShort(b.toShort())
                    f.putShort(0)
                    f.putInt(pixel)
                    repeat(12) { f.put(0) }
                }
                reply(c, 0, fixed)
            }

            85, 86, 87, 92 -> sendError(c, if (op == 85 || op == 92) 15 else 17, 0, op) // color allocation not supported

            88 -> {} // FreeColors

            89, 90 -> {} // StoreColors, StoreNamedColor

            91 -> { // QueryColors
                bb.getInt() // colormap
                val n = bb.remaining() / 4
                val fixed = ByteArray(24)
                val data = ByteBuffer.allocate(n * 8).order(c.order)
                repeat(n) {
                    data.putShort(0); data.putShort(0); data.putShort(0); data.putShort(0)
                }
                reply(c, 0, fixed, data.array())
            }

            93 -> { // CreateCursor
                val cid = bb.getInt()
                bb.position(minOf(bb.limit(), bb.position() + 24))
                cursors.add(cid)
            }

            94 -> { // CreateGlyphCursor
                val cid = bb.getInt()
                cursors.add(cid)
            }

            95 -> cursors.remove(bb.getInt()) // FreeCursor

            96 -> {} // RecolorCursor

            97 -> { // QueryBestSize
                val did = bb.getInt()
                val w = bb.getShort().toInt() and 0xffff
                val h = bb.getShort().toInt() and 0xffff
                if (!windows.containsKey(did) && !pixmaps.containsKey(did)) { sendError(c, 9, did, op); return }
                val fixed = fixed24(c.order) { b ->
                    b.putShort(w.toShort())
                    b.putShort(h.toShort())
                    repeat(20) { b.put(0) }
                }
                reply(c, 0, fixed)
            }

            98 -> { // QueryExtension: no extension is present
                reply(c, 0, ByteArray(24))
            }

            99 -> // ListExtensions
                reply(c, 0, ByteArray(24))

            100, 102 -> {} // ChangeKeyboardMapping, ChangeKeyboardControl

            101 -> { // GetKeyboardMapping
                val first = bb.get().toInt() and 0xff
                val count = bb.get().toInt() and 0xff
                @Suppress("UNUSED_VARIABLE") val ignored = first
                val ksPerKey = 2
                val data = ByteArray(count * ksPerKey * 4)
                reply(c, ksPerKey, ByteArray(24), data)
            }

            103 -> { // GetKeyboardControl
                val fixed = ByteArray(24)
                fixed[10] = 1 // global auto repeat on
                reply(c, 0, fixed, ByteArray(20))
            }

            104 -> {} // Bell

            105 -> {} // ChangePointerControl

            106 -> { // GetPointerControl
                val fixed = fixed24(c.order) { b ->
                    b.putShort(1); b.putShort(1); b.putShort(1)
                    repeat(18) { b.put(0) }
                }
                reply(c, 0, fixed)
            }

            107 -> {} // SetScreenSaver

            108 -> // GetScreenSaver
                reply(c, 0, ByteArray(24))

            109 -> {} // ChangeHosts

            110 -> // ListHosts
                reply(c, 0, ByteArray(24))

            111 -> {} // SetAccessControl

            112 -> {} // SetCloseDownMode

            113 -> {} // KillClient

            114 -> {} // RotateProperties

            115 -> {} // ForceScreenSaver

            116 -> // SetPointerMapping
                reply(c, 0, ByteArray(24))

            117 -> { // GetPointerMapping
                reply(c, 3, ByteArray(24), byteArrayOf(1, 2, 3))
            }

            118 -> // SetModifierMapping
                reply(c, 0, ByteArray(24))

            119 -> // GetModifierMapping: 8 modifiers, 8 keycodes each
                reply(c, 8, ByteArray(24), ByteArray(64))

            127 -> {} // NoOperation

            else -> sendError(c, 17, 0, op) // BadImplementation
        }
    }

    private fun removeWindow(win: Win) {
        if (win.id == ROOT) return
        for (child in ArrayList(win.children)) {
            windows[child]?.let { removeWindow(it) }
        }
        windows.remove(win.id)
        windows[win.parent]?.children?.remove(win.id)
        val prefix = win.id
        props.keys.removeAll { ((it ushr 32).toInt()) == prefix } // clear this window's properties
        if (win.mapped) {
            composite()
            emitUnmapNotify(win)
        }
        emitDestroyNotify(win)
    }
}
