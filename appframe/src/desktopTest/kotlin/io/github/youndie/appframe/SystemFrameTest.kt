package io.github.youndie.appframe

import androidx.compose.ui.awt.ComposeWindow
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import java.awt.Frame
import java.awt.Rectangle
import java.awt.Toolkit
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import javax.swing.SwingUtilities
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SystemFrameTest {
    @Test
    fun `a point survives the packing, on a monitor to the left or above too`() {
        listOf(0 to 0, 1280 to 32, -1920 to 40, 300 to -1080, -5 to -7).forEach { (x, y) ->
            val packed = packPoint(x, y)

            assertEquals(x to y, packedX(packed) to packedY(packed))
        }
    }

    @Test
    fun `the maximize button is where it was reported, minus the strip that resizes`() {
        val button = Rectangle(1200, 0, 92, 64)

        assertTrue(isMaximizeButton(button, resizeStrip = 16, x = 1246, y = 32))
        assertTrue(isMaximizeButton(button, resizeStrip = 16, x = 1200, y = 16))
        assertFalse(isMaximizeButton(button, resizeStrip = 16, x = 1246, y = 15))
        assertTrue(isMaximizeButton(button, resizeStrip = 0, x = 1246, y = 0))
        assertFalse(isMaximizeButton(button, resizeStrip = 16, x = 1292, y = 32))
        assertFalse(isMaximizeButton(null, resizeStrip = 0, x = 0, y = 0))
    }

    @Test
    fun `the button gets back the messages it clicks and lights up by, and no others`() {
        assertEquals(0x0200, clientMessageOf(0x00A0)) // WM_NCMOUSEMOVE -> WM_MOUSEMOVE
        assertEquals(0x0201, clientMessageOf(0x00A1)) // WM_NCLBUTTONDOWN -> WM_LBUTTONDOWN
        assertEquals(0x0202, clientMessageOf(0x00A2)) // WM_NCLBUTTONUP -> WM_LBUTTONUP
        assertEquals(0x0203, clientMessageOf(0x00A3)) // WM_NCLBUTTONDBLCLK -> WM_LBUTTONDBLCLK
        assertNull(clientMessageOf(0x00A4)) // WM_NCRBUTTONDOWN
        assertNull(clientMessageOf(0x0084)) // WM_NCHITTEST
    }

    /**
     * On a real window, asking it what Windows asks: the style snapping needs, no frame taken off
     * the content for it, and "maximize button" for an answer over the button — from the window,
     * with the canvas in front of it stepping aside.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    fun `Windows finds a frame to snap on a window that draws its own`() {
        val user32 = assertNotNull(User32.instance)
        val window = onSwing { undecoratedWindow() }
        try {
            val frame = assertNotNull(onSwing { SystemFrame.of(window) })
            frame.maximizeButton = Rectangle(100, 0, 50, 40)
            frame.resizeStrip = 10
            val handle = window.windowHandle
            val canvas = user32.firstChild(handle)
            val origin = user32.screenToClient(handle, 0L)

            fun ask(
                target: Long,
                x: Int,
                y: Int,
            ) = user32.sendMessage(target, WM_NCHITTEST, 0L, packPoint(x - packedX(origin), y - packedY(origin)))

            assertTrue(user32.getWindowLong(handle, GWL_STYLE) and WS_THICKFRAME != 0L)
            val scale = window.graphicsConfiguration.defaultTransform
            assertEquals(
                (window.x * scale.scaleX).roundToInt() to (window.y * scale.scaleY).roundToInt(),
                -packedX(origin) to -packedY(origin),
                "the content starts at the window's corner, with no border in between",
            )
            assertEquals(HTMAXBUTTON, ask(handle, 120, 20))
            assertEquals(HTTRANSPARENT, ask(canvas, 120, 20))
            assertEquals(HTCLIENT, ask(canvas, 120, 5))
            assertEquals(HTCLIENT, ask(canvas, 20, 20))

            onSwing { window.isResizable = false }

            assertTrue(user32.getWindowLong(handle, GWL_STYLE) and WS_THICKFRAME == 0L)
            assertEquals(HTCLIENT, ask(canvas, 120, 20))
            assertFalse(frame.startMove())
        } finally {
            onSwing { window.dispose() }
        }
    }

    /**
     * The bounds given to AWT are twice too large, which is what the JetBrains Runtime makes of the
     * right ones at 200 %: whatever AWT answers, the window goes to the work area.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    fun `a maximized window keeps to the work area whatever AWT makes of its bounds`() {
        val window = onSwing { undecoratedWindow() }
        try {
            val workArea =
                onSwing {
                    assertNotNull(SystemFrame.of(window))
                    val screen = window.graphicsConfiguration
                    workAreaOf(screen.bounds, Toolkit.getDefaultToolkit().getScreenInsets(screen))
                }
            onSwing {
                window.maximizedBounds = Rectangle(0, 0, workArea.width * 2, workArea.height * 2)
                window.extendedState = Frame.MAXIMIZED_BOTH
            }

            assertEquals(workArea, onSwing { window.bounds })
        } finally {
            onSwing { window.dispose() }
        }
    }

    @Test
    fun `physical bounds are scaled from the corner of the window's own screen`() {
        val second = Rectangle(2560, 0, 1280, 720)

        assertEquals(
            Rectangle(600, 300, 1400, 900),
            physicalBoundsOf(Rectangle(300, 150, 700, 450), Rectangle(0, 0, 1280, 800), 2.0, 2.0),
        )
        assertEquals(
            Rectangle(2710, 151, 1051, 675),
            physicalBoundsOf(Rectangle(2660, 101, 701, 450), second, 1.5, 1.5),
        )
    }

    /** Only a display scaled above 100 % and a JDK drawing through Direct3D can fail this. */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    fun `a window leaves fullscreen for the place it had`() {
        val user32 = assertNotNull(User32.instance)
        val window = onSwing { undecoratedWindow() }
        try {
            assertNotNull(onSwing { SystemFrame.of(window) })
            val device = window.graphicsConfiguration.device

            fun corner() = user32.screenToClient(window.windowHandle, 0L).let { -packedX(it) to -packedY(it) }
            val before = corner()

            onSwing { device.fullScreenWindow = window }
            waitUntil { corner() == 0 to 0 }
            onSwing { device.fullScreenWindow = null }
            waitUntil { corner() == before }

            assertEquals(before, corner())
        } finally {
            onSwing {
                window.releaseScreen()
                window.dispose()
            }
        }
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 3_000_000_000
        while (!condition() && System.nanoTime() < deadline) Thread.sleep(20)
        onSwing {} // what the change made AWT report has been handled
    }

    private fun undecoratedWindow(): ComposeWindow =
        ComposeWindow().apply {
            isUndecorated = true
            setBounds(100, 100, 400, 300)
            isVisible = true
        }

    private fun <T> onSwing(block: () -> T): T =
        FutureTask(Callable { block() }).also { SwingUtilities.invokeAndWait(it) }.get()
}
