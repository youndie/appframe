package io.github.youndie.appframe

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.awt.ComposeWindow
import java.awt.Frame
import java.awt.Rectangle
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.beans.PropertyChangeListener
import kotlin.math.ceil

/**
 * What Windows does with a window's frame, given back to a window that draws its own.
 *
 * Snapping belongs to the system: Aero Snap lives in the system's move loop, Win+arrow works on
 * windows with a sizing border, and the Snap Layouts flyout opens over whatever a window says is its
 * maximize button. An undecorated window has none of the three. This gives it
 *
 * - the sizing border's style, with the border itself — which would take a strip off every edge of
 *   the content — answered away in `WM_NCCALCSIZE`. Resizing stays Compose's, by its own strip;
 * - the system's move loop, entered by [startMove] once the title bar has decided a press is a drag.
 *   What is a press on the bar and what is one on a menu stays Compose's decision;
 * - a hit test that says "maximize button" over [maximizeButton]. Windows then sends the mouse there
 *   as non-client messages, which AWT does not pass on, so they are handed to the canvas Compose
 *   draws in as the client messages they would have been, and the button lights up and clicks as
 *   before.
 *
 * Only a resizable window gets any of the three, the way Windows itself does not snap one that is not.
 *
 * Any window is told where to go when maximized: the work area of the monitor it is on. And any
 * window is put back where it was after fullscreen, see [placeAfterFullscreen].
 */
internal class SystemFrame private constructor(
    private val user32: User32,
    private val window: ComposeWindow,
) {
    /** The maximize button in the window, in physical pixels. Written by Compose, read by AWT's thread. */
    @Volatile
    var maximizeButton: Rectangle? = null

    /** How much of the window's top edge resizes it, in physical pixels: not the button's, there. */
    @Volatile
    var resizeStrip: Int = 0

    @Volatile
    private var frame = 0L

    @Volatile
    private var canvas = 0L

    @Volatile
    private var active = false

    /** Read and written on AWT's thread only. */
    private var overButton = false

    /** Where the button went down last, on the screen. Written on AWT's thread. */
    @Volatile
    private var pressedAt = 0L

    private val onDisplayable =
        HierarchyListener { event ->
            if (event.changeFlags and HierarchyEvent.DISPLAYABILITY_CHANGED.toLong() != 0L) attach()
        }

    private val onResizable = PropertyChangeListener { applyStyle() }

    /** Read and written on the event thread only. */
    private var wasFullscreen = false

    private val onBounds =
        object : ComponentAdapter() {
            override fun componentMoved(event: ComponentEvent) = placeAfterFullscreen()

            override fun componentResized(event: ComponentEvent) = placeAfterFullscreen()
        }

    private fun install() {
        attach()
        window.addHierarchyListener(onDisplayable)
        window.addPropertyChangeListener("resizable", onResizable)
        window.addComponentListener(onBounds)
    }

    fun uninstall() {
        window.removeHierarchyListener(onDisplayable)
        window.removePropertyChangeListener("resizable", onResizable)
        window.removeComponentListener(onBounds)
        maximizeButton = null
    }

    private fun attach() {
        val handle = if (window.isDisplayable) window.windowHandle else 0L
        if (handle == frame) return
        frame = handle
        active = false
        if (handle == 0L) return

        canvas = user32.firstChild(handle)
        user32.subclass(handle, ::onFrameMessage)
        if (canvas != 0L) user32.subclass(canvas, ::onCanvasMessage)
        applyStyle()
    }

    private fun applyStyle() {
        val handle = frame
        if (handle == 0L) return
        val style = user32.getWindowLong(handle, GWL_STYLE)
        val wanted = if (window.isResizable) style or WS_THICKFRAME else style and WS_THICKFRAME.inv()
        // Before the style: the first WM_NCCALCSIZE comes from inside the call that sets it.
        active = window.isResizable
        if (wanted != style) {
            user32.setWindowLong(handle, GWL_STYLE, wanted)
            user32.refreshFrame(handle)
        }
    }

    /**
     * Puts a window that has just left fullscreen where AWT believes it is.
     *
     * Where AWT draws through Direct3D — any JDK but the JetBrains Runtime — leaving fullscreen
     * changes the display mode, and AWT's native side forgets the display's scale until the event
     * thread gets to that change. The window's bounds are given back before that, so they arrive
     * unscaled: at 200 % the window came back at half its size. By the time it reports the move the
     * scale is known again, and AWT's own idea of the bounds was right all along.
     */
    private fun placeAfterFullscreen() {
        val screen = window.graphicsConfiguration ?: return
        val isFullscreen = screen.device.fullScreenWindow === window
        val left = wasFullscreen && !isFullscreen
        wasFullscreen = isFullscreen
        // A maximized window is where Windows put it, and its bounds are not the ones to go back to.
        if (!left || frame == 0L || window.extendedState and Frame.MAXIMIZED_BOTH != 0) return
        val scale = screen.defaultTransform
        user32.placeWindow(frame, physicalBoundsOf(window.bounds, screen.bounds, scale.scaleX, scale.scaleY))
    }

    /**
     * Hands the press the pointer is holding to the system's move loop, and returns whether it did.
     *
     * The loop ends with the button, whose release it swallows; one is sent to the canvas in its
     * place, so whoever waits for it in Compose is not left waiting.
     */
    fun startMove(): Boolean =
        active && canvas != 0L && user32.postMessage(frame, WM_NCLBUTTONDOWN, HTCAPTION, pressedAt)

    private fun onFrameMessage(
        message: Int,
        wParam: Long,
        lParam: Long,
        original: () -> Long,
    ): Long {
        if (message == WM_GETMINMAXINFO) {
            // AWT first: the smallest size is its to say. The maximized one is said over it, resizable
            // window or not; see `WorkArea.kt` for what AWT makes of it.
            return original().also { user32.maximizeToWorkArea(frame, lParam) }
        }
        if (!active) return original()
        return when {
            // The client area is the whole window.
            message == WM_NCCALCSIZE && wParam != 0L -> {
                0L
            }

            message == WM_NCHITTEST -> {
                if (canvas != 0L && isOverButton(lParam)) HTMAXBUTTON else HTCLIENT
            }

            message == WM_NCMOUSELEAVE && overButton -> {
                overButton = false
                // AWT has no message for "left"; a move to a place off every screen says the same. A held
                // button keeps the canvas informed by itself: it has the mouse captured.
                if (!user32.isPrimaryButtonDown()) user32.postMessage(canvas, WM_MOUSEMOVE, 0L, OFF_SCREEN)
                original()
            }

            message == WM_NCLBUTTONDOWN && wParam == HTCAPTION -> {
                moveWithPointer(pressed = lParam)
                0L
            }

            wParam == HTMAXBUTTON -> {
                forwardFromButton(message, lParam) ?: original()
            }

            else -> {
                original()
            }
        }
    }

    private fun onCanvasMessage(
        message: Int,
        @Suppress("UNUSED_PARAMETER") wParam: Long,
        lParam: Long,
        original: () -> Long,
    ): Long {
        if (message == WM_LBUTTONDOWN || message == WM_LBUTTONDBLCLK) pressedAt = user32.messagePosition()
        return if (active && message == WM_NCHITTEST && isOverButton(lParam)) HTTRANSPARENT else original()
    }

    private fun isOverButton(screen: Long): Boolean {
        val point = user32.screenToClient(frame, screen)
        return isMaximizeButton(maximizeButton, resizeStrip, packedX(point), packedY(point))
    }

    /**
     * Sent from inside the message it stands for, never posted: AWT ignores the position a mouse
     * message carries and asks `GetMessagePos` instead, which is only right for as long as the
     * original is being handled.
     */
    private fun forwardFromButton(
        message: Int,
        screen: Long,
    ): Long? {
        val client = clientMessageOf(message) ?: return null
        if (message == WM_NCMOUSEMOVE && !overButton) overButton = user32.trackNonClientLeave(frame)
        val pressed = client == WM_LBUTTONDOWN || client == WM_LBUTTONDBLCLK
        user32.sendMessage(canvas, client, if (pressed) MK_LBUTTON else 0L, user32.screenToClient(canvas, screen))
        return 0L
    }

    private fun moveWithPointer(pressed: Long) {
        // Already let go: the canvas has the release, and the loop would wait for the next one.
        if (!user32.isPrimaryButtonDown()) return
        user32.releaseCapture()
        catchUpWith(pressed)
        user32.sendMessage(frame, WM_SYSCOMMAND, SC_MOVE_BY_CAPTION, pressed)
        user32.sendMessage(canvas, WM_LBUTTONUP, 0L, user32.screenToClient(canvas, user32.messagePosition()))
    }

    /**
     * Moves the window by what the pointer has travelled since the press, which is what it took for
     * the press to become a drag: the loop starts counting from the pointer, and the window would
     * trail it by that much. A maximized or snapped window is left alone — the loop gives it its own
     * size back and places it itself, and moving it first would cost it the size to go back to.
     */
    private fun catchUpWith(pressed: Long) {
        val maximized = user32.getWindowLong(frame, GWL_STYLE) and WS_MAXIMIZE != 0L
        if (maximized || user32.isArranged(frame)) return
        val pointer = user32.cursorPosition()
        val origin = user32.screenToClient(frame, 0L) // the window's corner, negated
        user32.moveWindow(
            frame,
            x = packedX(pointer) - packedX(pressed) - packedX(origin),
            y = packedY(pointer) - packedY(pressed) - packedY(origin),
        )
    }

    companion object {
        /** `null` where there is no Windows, or no way to call it: the window then behaves as it did. */
        fun of(window: ComposeWindow): SystemFrame? =
            User32.instance
                ?.takeIf { window.isUndecorated }
                ?.let { SystemFrame(it, window) }
                ?.apply { install() }
    }
}

/** What the title bar inside [AppFrame] reports its maximize button to; `null` off Windows. */
internal val LocalSystemFrame: ProvidableCompositionLocal<SystemFrame?> = staticCompositionLocalOf { null }

/**
 * A window's bounds in physical pixels, the way AWT itself counts them on Windows: a screen's corner
 * is the same in both, and what is inside the screen is scaled from there.
 */
internal fun physicalBoundsOf(
    window: Rectangle,
    screen: Rectangle,
    scaleX: Double,
    scaleY: Double,
): Rectangle {
    // Halves go down, as in AwtWin32GraphicsDevice::ClipRound: a window already in place stays there.
    fun scaled(
        length: Int,
        scale: Double,
    ) = ceil(length * scale - 0.5).toInt()
    return Rectangle(
        screen.x + scaled(window.x - screen.x, scaleX),
        screen.y + scaled(window.y - screen.y, scaleY),
        scaled(window.width, scaleX),
        scaled(window.height, scaleY),
    )
}

/** Whether a point of the window is the maximize button's, and not the resize strip's above it. */
internal fun isMaximizeButton(
    button: Rectangle?,
    resizeStrip: Int,
    x: Int,
    y: Int,
): Boolean = button != null && y >= resizeStrip && button.contains(x, y)

/** The client message a non-client one would have been, for those a button cares about. */
internal fun clientMessageOf(message: Int): Int? =
    when (message) {
        WM_NCMOUSEMOVE -> WM_MOUSEMOVE
        WM_NCLBUTTONDOWN -> WM_LBUTTONDOWN
        WM_NCLBUTTONUP -> WM_LBUTTONUP
        WM_NCLBUTTONDBLCLK -> WM_LBUTTONDBLCLK
        else -> null
    }

internal const val GWL_STYLE: Int = -16
internal const val WS_THICKFRAME: Long = 0x00040000L

internal const val WM_NCHITTEST: Int = 0x0084
internal const val HTTRANSPARENT: Long = -1L
internal const val HTCLIENT: Long = 1L
internal const val HTMAXBUTTON: Long = 9L
private const val HTCAPTION = 2L

private const val WS_MAXIMIZE = 0x01000000L

private const val WM_GETMINMAXINFO = 0x0024
private const val WM_NCCALCSIZE = 0x0083
private const val WM_NCMOUSEMOVE = 0x00A0
private const val WM_NCLBUTTONDOWN = 0x00A1
private const val WM_NCLBUTTONUP = 0x00A2
private const val WM_NCLBUTTONDBLCLK = 0x00A3
private const val WM_NCMOUSELEAVE = 0x02A2
private const val WM_SYSCOMMAND = 0x0112
private const val WM_MOUSEMOVE = 0x0200
private const val WM_LBUTTONDOWN = 0x0201
private const val WM_LBUTTONUP = 0x0202
private const val WM_LBUTTONDBLCLK = 0x0203
private const val MK_LBUTTON = 1L
private val OFF_SCREEN = packPoint(Short.MIN_VALUE.toInt(), Short.MIN_VALUE.toInt())

// SC_MOVE with the hit test that started it in the low bits, which is what a press on a caption sends.
private const val SC_MOVE_BY_CAPTION = 0xF010L or HTCAPTION
