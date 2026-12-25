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

    private fun undecoratedWindow(): ComposeWindow =
        ComposeWindow().apply {
            isUndecorated = true
            setBounds(100, 100, 400, 300)
            isVisible = true
        }

    private fun <T> onSwing(block: () -> T): T =
        FutureTask(Callable { block() }).also { SwingUtilities.invokeAndWait(it) }.get()
}
