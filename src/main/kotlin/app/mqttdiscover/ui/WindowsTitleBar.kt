package app.mqttdiscover.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.mqttdiscover.ui.theme.Tokens
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.ptr.IntByReference
import org.jboss.logging.Logger
import java.awt.Window

/**
 * Asks the Windows desktop window manager to draw the native title bar in the theme's background, so it does not stand
 * out as a strip of another color above the UI. Windows 11 takes the caption and text colours; Windows 10 (20H1+)
 * only the dark mode flag. Elsewhere the window manager owns the title bar and follows the desktop theme.
 */
object WindowsTitleBar {
    private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
    private const val DWMWA_BORDER_COLOR = 34
    private const val DWMWA_CAPTION_COLOR = 35
    private const val DWMWA_TEXT_COLOR = 36

    private val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows")

    @Suppress("FunctionName", "ktlint:standard:function-naming")
    private interface Dwmapi : Library {
        fun DwmSetWindowAttribute(hwnd: WinDef.HWND, attribute: Int, value: IntByReference, size: Int): Int
    }

    fun apply(window: Window) {
        if (!isWindows) return
        // A missing dwmapi or an older Windows only leaves the default title bar; never fail the window over it.
        runCatching {
            val dwm = Native.load("dwmapi", Dwmapi::class.java)
            val hwnd = WinDef.HWND(Native.getWindowPointer(window))
            fun set(attribute: Int, value: Int) = dwm.DwmSetWindowAttribute(hwnd, attribute, IntByReference(value), Int.SIZE_BYTES)
            set(DWMWA_USE_IMMERSIVE_DARK_MODE, if (Tokens.theme.light) 0 else 1)
            set(DWMWA_CAPTION_COLOR, colorRef(Tokens.bg))
            set(DWMWA_TEXT_COLOR, colorRef(Tokens.text))
            set(DWMWA_BORDER_COLOR, colorRef(Tokens.line))
        }.onFailure { LOG.debugf(it, "Could not color the title bar") }
    }

    /** Win32 COLORREF 0x00BBGGRR from 0xAARRGGBB: byte-swap to 0xBBGGRRAA, then drop the alpha byte. */
    private fun colorRef(color: Color): Int = Integer.reverseBytes(color.toArgb()) ushr Byte.SIZE_BITS

    private val LOG: Logger = Logger.getLogger("app.mqttdiscover.ui.WindowsTitleBar")
}
