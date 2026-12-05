package io.max.paperplay.desktop.host.windows

import com.sun.jna.CallbackThreadInitializer
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.win32.StdCallLibrary
import io.max.paperplay.player.PlayLog
import io.max.paperplay.ui.app.DesktopWindowFrame
import java.awt.Window

/**
 * Hands the native caption of the main window to the app, the way Windows Terminal does it: the window keeps its normal frame (resize
 * edges, shadow, snapping, Aero shake, the system menu), but the client area reaches the top edge and the app paints its own top bar
 * there. Hit testing tells Windows which pixels are the caption ([DesktopWindowFrame.hit]) and which is the maximise button, so
 * Windows 11 shows its snap layouts on hover. Plain JDK on the desktop (no JetBrains Runtime), so this goes through JNA like
 * [TaskbarButtons]. Windows 10 1607 or newer, 64-bit only; anywhere else the native caption simply stays.
 */
internal object WindowsFrame {
    interface WndProc : StdCallLibrary.StdCallCallback {
        fun callback(hwnd: Pointer?, msg: Int, wParam: Long, lParam: Long): Long
    }

    interface EnumProc : StdCallLibrary.StdCallCallback {
        fun callback(hwnd: Pointer?, data: Pointer?): Boolean
    }

    private interface User32 : StdCallLibrary {
        fun EnumChildWindows(parent: Pointer, proc: EnumProc, data: Pointer?): Boolean
        fun SetWindowLongPtrW(hwnd: Pointer, index: Int, proc: WndProc): Pointer?
        fun CallWindowProcW(prev: Pointer, hwnd: Pointer?, msg: Int, wParam: Long, lParam: Long): Long
        fun GetWindowLongW(hwnd: Pointer, index: Int): Int
        fun SetWindowPos(hwnd: Pointer, after: Pointer?, x: Int, y: Int, cx: Int, cy: Int, flags: Int): Boolean
        fun GetDpiForWindow(hwnd: Pointer): Int
        fun GetSystemMetricsForDpi(index: Int, dpi: Int): Int
        fun IsZoomed(hwnd: Pointer): Boolean
        fun ShowWindow(hwnd: Pointer, cmd: Int): Boolean
        fun ScreenToClient(hwnd: Pointer, point: Memory): Boolean
        fun TrackMouseEvent(info: Memory): Boolean
    }

    private val user32: User32? = runCatching {
        if (System.getProperty("os.name").orEmpty().startsWith("Windows") && Native.POINTER_SIZE == 8) Native.load("user32", User32::class.java) else null
    }.getOrNull()

    @Volatile private var hwnd: Pointer? = null
    @Volatile private var previous: Pointer? = null
    private var tracking = false
    /** The drawing surface's own windows (Skia's canvas) over the client area, with the procedures they had. */
    private val children = java.util.concurrent.ConcurrentHashMap<Pointer, Pointer>()

    /**
     * Windows asks the window under the pointer what it is, and over the client area that is the canvas child, not the frame: without
     * this the top bar never reports a caption and the window cannot be dragged. The child answers "transparent" where the frame
     * has the caption, the maximise button or the top resize edge, so Windows asks the frame instead.
     */
    private val childProc = object : WndProc {
        override fun callback(hwnd: Pointer?, msg: Int, wParam: Long, lParam: Long): Long {
            val u = user32 ?: return 0
            val prev = hwnd?.let { children[it] } ?: return 0
            if (msg == WM_NCHITTEST) try {
                val h = this@WindowsFrame.hwnd
                if (h != null && captioned(u, h)) {
                    val pt = Memory(8).apply { setInt(0, lParam.toShort().toInt()); setInt(4, (lParam shr 16).toShort().toInt()) }
                    u.ScreenToClient(h, pt)
                    val x = pt.getInt(0); val y = pt.getInt(4)
                    val top = !u.IsZoomed(h) && y < frameHeight(u, h)
                    if (top || DesktopWindowFrame.hit(x.toFloat(), y.toFloat()) != DesktopWindowFrame.CLIENT) return HTTRANSPARENT
                }
            } catch (t: Throwable) {
                PlayLog.log("window", "canvas hit test failed: $t")
            }
            return u.CallWindowProcW(prev, hwnd, msg, wParam, lParam)
        }
    }

    private val enumProc = object : EnumProc {
        override fun callback(hwnd: Pointer?, data: Pointer?): Boolean {
            val u = user32 ?: return false
            if (hwnd != null && !children.containsKey(hwnd)) {
                u.SetWindowLongPtrW(hwnd, GWLP_WNDPROC, childProc)?.let { children[hwnd] = it }
            }
            return true
        }
    }

    private fun hookChildren(u: User32, parent: Pointer) {
        runCatching {
            Native.setCallbackThreadInitializer(childProc, CallbackThreadInitializer(true, false, "window-frame"))
            u.EnumChildWindows(parent, enumProc, null)
        }.onFailure { PlayLog.log("window", "canvas hit test not installed: $it") }
    }

    // Kept in a field: the native side only holds a pointer to it, so it must not be collected.
    private val proc = object : WndProc {
        override fun callback(hwnd: Pointer?, msg: Int, wParam: Long, lParam: Long): Long {
            val prev = previous ?: return 0
            val u = user32 ?: return 0
            val h = hwnd
            if (h == null || h != this@WindowsFrame.hwnd) return u.CallWindowProcW(prev, hwnd, msg, wParam, lParam)
            try {
                when (msg) {
                    WM_NCCALCSIZE -> if (wParam != 0L && captioned(u, h)) {
                        // Windows works out the frame as usual, then the top goes back to the window's edge: no caption, same resize edges.
                        val params = Pointer(lParam)
                        val top = params.getInt(4)
                        val r = u.CallWindowProcW(prev, hwnd, msg, wParam, lParam)
                        if (r != 0L) return r
                        // A maximised window hangs its frame off the screen; keep the content inside it.
                        params.setInt(4, if (u.IsZoomed(h)) top + frameHeight(u, h) else top)
                        return 0
                    }
                    WM_NCHITTEST -> if (captioned(u, h)) {
                        val r = u.CallWindowProcW(prev, hwnd, msg, wParam, lParam)
                        if (r != HTCLIENT) return r
                        val pt = Memory(8).apply { setInt(0, lParam.toShort().toInt()); setInt(4, (lParam shr 16).toShort().toInt()) }
                        u.ScreenToClient(h, pt)
                        val x = pt.getInt(0); val y = pt.getInt(4)
                        if (!u.IsZoomed(h) && y < frameHeight(u, h)) return HTTOP
                        return when (DesktopWindowFrame.hit(x.toFloat(), y.toFloat())) {
                            DesktopWindowFrame.MAX_BUTTON -> HTMAXBUTTON
                            DesktopWindowFrame.CAPTION -> HTCAPTION
                            else -> HTCLIENT
                        }
                    }
                    WM_NCMOUSEMOVE -> {
                        val over = wParam == HTMAXBUTTON
                        if (DesktopWindowFrame.maxHover.value != over) DesktopWindowFrame.maxHover.value = over
                        if (over && !tracking) {
                            // Ask for WM_NCMOUSELEAVE, so the hover goes when the pointer leaves the window from the button.
                            val tme = Memory(24).apply { clear(); setInt(0, 24); setInt(4, TME_LEAVE or TME_NONCLIENT); setPointer(8, h) }
                            tracking = u.TrackMouseEvent(tme)
                        }
                    }
                    WM_NCMOUSELEAVE -> { tracking = false; DesktopWindowFrame.maxHover.value = false }
                    WM_MOUSEMOVE -> if (DesktopWindowFrame.maxHover.value) DesktopWindowFrame.maxHover.value = false
                    // Windows would draw its own classic button over the app's; the app's button acts on release instead.
                    WM_NCLBUTTONDOWN, WM_NCLBUTTONDBLCLK -> if (wParam == HTMAXBUTTON) return 0
                    WM_NCLBUTTONUP -> if (wParam == HTMAXBUTTON) {
                        u.ShowWindow(h, if (u.IsZoomed(h)) SW_RESTORE else SW_MAXIMIZE)
                        return 0
                    }
                    WM_SIZE -> { hookChildren(u, h); when (wParam) {
                        SIZE_MAXIMIZED -> DesktopWindowFrame.maximized.value = true
                        SIZE_RESTORED -> DesktopWindowFrame.maximized.value = false
                    } }
                }
            } catch (t: Throwable) {
                PlayLog.log("window", "frame handler failed: $t")
            }
            return u.CallWindowProcW(prev, hwnd, msg, wParam, lParam)
        }
    }

    /** Full screen drops the caption style; then everything is left to Windows. */
    private fun captioned(u: User32, h: Pointer) = (u.GetWindowLongW(h, GWL_STYLE) and WS_CAPTION) == WS_CAPTION

    private fun frameHeight(u: User32, h: Pointer): Int {
        val dpi = u.GetDpiForWindow(h).takeIf { it > 0 } ?: 96
        return u.GetSystemMetricsForDpi(SM_CYSIZEFRAME, dpi) + u.GetSystemMetricsForDpi(SM_CXPADDEDBORDER, dpi)
    }

    /** Takes over the caption of [window]. Returns false (native caption kept) off Windows or when the window has no handle yet. */
    fun install(window: Window): Boolean {
        val u = user32 ?: return false
        return runCatching {
            val handle = Native.getComponentPointer(window) ?: return false
            if (handle == hwnd) { hookChildren(u, handle); return true }
            // The callback runs on the window's own thread; it must not keep the JVM from exiting.
            Native.setCallbackThreadInitializer(proc, CallbackThreadInitializer(true, false, "window-frame"))
            // A window reopened from the tray is a new window; the procedure it replaces is its own.
            hwnd = null
            previous = u.SetWindowLongPtrW(handle, GWLP_WNDPROC, proc) ?: error("could not replace the window procedure")
            hwnd = handle
            hookChildren(u, handle)
            DesktopWindowFrame.maximized.value = u.IsZoomed(handle)
            DesktopWindowFrame.on.value = true
            // Makes Windows measure the frame again with the new rule.
            u.SetWindowPos(handle, null, 0, 0, 0, 0, SWP_NOMOVE or SWP_NOSIZE or SWP_NOZORDER or SWP_NOACTIVATE or SWP_FRAMECHANGED)
            true
        }.getOrElse {
            PlayLog.log("window", "own title bar not installed: $it")
            false
        }
    }

    private const val GWLP_WNDPROC = -4
    private const val GWL_STYLE = -16
    private const val WS_CAPTION = 0x00C00000
    private const val WM_SIZE = 0x0005
    private const val WM_NCCALCSIZE = 0x0083
    private const val WM_NCHITTEST = 0x0084
    private const val WM_NCMOUSEMOVE = 0x00A0
    private const val WM_NCLBUTTONDOWN = 0x00A1
    private const val WM_NCLBUTTONUP = 0x00A2
    private const val WM_NCLBUTTONDBLCLK = 0x00A3
    private const val WM_NCMOUSELEAVE = 0x02A2
    private const val WM_MOUSEMOVE = 0x0200
    private const val HTCLIENT = 1L
    private const val HTTRANSPARENT = -1L
    private const val HTCAPTION = 2L
    private const val HTMAXBUTTON = 9L
    private const val HTTOP = 12L
    private const val SIZE_RESTORED = 0L
    private const val SIZE_MAXIMIZED = 2L
    private const val SW_MAXIMIZE = 3
    private const val SW_RESTORE = 9
    private const val SM_CYSIZEFRAME = 33
    private const val SM_CXPADDEDBORDER = 92
    private const val TME_LEAVE = 0x2
    private const val TME_NONCLIENT = 0x10
    private const val SWP_NOSIZE = 0x0001
    private const val SWP_NOMOVE = 0x0002
    private const val SWP_NOZORDER = 0x0004
    private const val SWP_NOACTIVATE = 0x0010
    private const val SWP_FRAMECHANGED = 0x0020
}
