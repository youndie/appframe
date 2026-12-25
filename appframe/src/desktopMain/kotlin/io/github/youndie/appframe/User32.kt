package io.github.youndie.appframe

import java.awt.Rectangle
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemoryLayout
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_LONG
import java.lang.foreign.ValueLayout.JAVA_SHORT
import java.lang.invoke.MethodHandle
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import java.util.concurrent.ConcurrentHashMap
import java.util.function.Function

/** A window procedure; `original` is the one it stands in front of. */
internal fun interface WindowProc {
    fun handle(
        message: Int,
        wParam: Long,
        lParam: Long,
        original: () -> Long,
    ): Long
}

/**
 * The few functions of `user32.dll` that [SystemFrame] needs, through the JDK's own foreign
 * function API — no JNA and no library of ours to ship.
 *
 * The API is final from Java 22 and a preview in 21, this library's floor. A preview API is refused
 * by `javac`, not by the JVM: the classes are in 21's `java.base`, Kotlin compiles against them, and
 * nothing in the class file asks for `--enable-preview`. What is used here is the part that did not
 * change between the two; the string functions, for one, did.
 *
 * Calls go through `invokeWithArguments` rather than `invokeExact`: ProGuard, which Compose's
 * release builds run, takes the latter's per-call signatures for missing methods and fails the
 * application's build.
 *
 * Handles are passed as `Long`: a window handle is a number to us, never memory to read.
 */
internal class User32 private constructor(
    private val linker: Linker,
    private val library: SymbolLookup,
) {
    private val getWindowLong = bind("GetWindowLongPtrW", JAVA_LONG, JAVA_LONG, JAVA_INT)
    private val setWindowLong = bind("SetWindowLongPtrW", JAVA_LONG, JAVA_LONG, JAVA_INT, JAVA_LONG)
    private val callWindowProc =
        bind("CallWindowProcW", JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_INT, JAVA_LONG, JAVA_LONG)
    private val defWindowProc = bind("DefWindowProcW", JAVA_LONG, JAVA_LONG, JAVA_INT, JAVA_LONG, JAVA_LONG)
    private val sendMessage = bind("SendMessageW", JAVA_LONG, JAVA_LONG, JAVA_INT, JAVA_LONG, JAVA_LONG)
    private val postMessage = bind("PostMessageW", JAVA_INT, JAVA_LONG, JAVA_INT, JAVA_LONG, JAVA_LONG)
    private val getWindow = bind("GetWindow", JAVA_LONG, JAVA_LONG, JAVA_INT)
    private val setWindowPos =
        bind("SetWindowPos", JAVA_INT, JAVA_LONG, JAVA_LONG, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT)
    private val screenToClient = bind("ScreenToClient", JAVA_INT, JAVA_LONG, ADDRESS)
    private val getMessagePos = bind("GetMessagePos", JAVA_INT)
    private val getCursorPos = bind("GetCursorPos", JAVA_INT, ADDRESS)
    private val trackMouseEvent = bind("TrackMouseEvent", JAVA_INT, ADDRESS)
    private val releaseCapture = bind("ReleaseCapture", JAVA_INT)
    private val getAsyncKeyState = bind("GetAsyncKeyState", JAVA_SHORT, JAVA_INT)
    private val monitorFromWindow = bind("MonitorFromWindow", JAVA_LONG, JAVA_LONG, JAVA_INT)
    private val getMonitorInfo = bind("GetMonitorInfoW", JAVA_INT, JAVA_LONG, ADDRESS)
    private val getSystemMetrics = bind("GetSystemMetrics", JAVA_INT, JAVA_INT)

    /** Not in every Windows this runs on: it came with Windows 10 1903. */
    private val isWindowArranged: MethodHandle? =
        library.find("IsWindowArranged").orElse(null)?.let {
            linker.downcallHandle(it, FunctionDescriptor.of(JAVA_INT, JAVA_LONG))
        }

    /**
     * What Windows calls, for every window; never freed, as a window may still be called through it
     * at exit.
     *
     * It goes through `Function.apply` because a method of ours would have to be looked up by its
     * name, and ProGuard drops what only a string refers to.
     */
    private val dispatcher: Long =
        linker
            .upcallStub(
                MethodHandles
                    .publicLookup()
                    .findVirtual(
                        Function::class.java,
                        "apply",
                        MethodType.methodType(Any::class.java, Any::class.java),
                    ).bindTo(
                        Function<Array<Any>, Any> { (window, message, wParam, lParam) ->
                            dispatch(window as Long, message as Int, wParam as Long, lParam as Long)
                        },
                    ).asCollector(Array<Any>::class.java, 4)
                    .asType(
                        MethodType.methodType(
                            Long::class.java,
                            Long::class.java,
                            Int::class.java,
                            Long::class.java,
                            Long::class.java,
                        ),
                    ),
                FunctionDescriptor.of(JAVA_LONG, JAVA_LONG, JAVA_INT, JAVA_LONG, JAVA_LONG),
                Arena.global(),
            ).address()

    private class Subclass(
        val original: Long,
        val proc: WindowProc,
    )

    /** Whether a failure in [dispatch] is in the log: one is news, one per mouse move is not. */
    private var reported = false

    private val subclasses = ConcurrentHashMap<Long, Subclass>()

    private fun bind(
        name: String,
        result: MemoryLayout,
        vararg arguments: MemoryLayout,
    ): MethodHandle = linker.downcallHandle(library.find(name).get(), FunctionDescriptor.of(result, *arguments))

    /**
     * Puts [proc] in front of the window's own procedure, for as long as the window lives.
     *
     * Registered before the window is pointed at it: from the next instruction on, the toolkit's
     * thread may already be calling.
     */
    fun subclass(
        window: Long,
        proc: WindowProc,
    ) {
        subclasses[window] = Subclass(getWindowLong(window, GWLP_WNDPROC), proc)
        setWindowLong(window, GWLP_WNDPROC, dispatcher)
    }

    /**
     * Nothing may be thrown out of here — an exception that reaches native code
     * ends the JVM — so a failing [WindowProc] is one that was not there.
     */
    @Suppress("TooGenericExceptionCaught")
    private fun dispatch(
        window: Long,
        message: Int,
        wParam: Long,
        lParam: Long,
    ): Long {
        val subclass =
            subclasses[window]
                ?: return defWindowProc.invokeWithArguments(window, message, wParam, lParam) as Long
        if (message == WM_NCDESTROY) subclasses.remove(window)

        var answered: Long? = null
        val original = {
            answered ?: callOriginal(subclass, window, message, wParam, lParam).also { answered = it }
        }
        return try {
            subclass.proc.handle(message, wParam, lParam, original)
        } catch (failure: Throwable) {
            if (!reported) log.log(System.Logger.Level.WARNING, "A window message went unhandled", failure)
            reported = true
            original()
        }
    }

    private fun callOriginal(
        subclass: Subclass,
        window: Long,
        message: Int,
        wParam: Long,
        lParam: Long,
    ): Long = callWindowProc.invokeWithArguments(subclass.original, window, message, wParam, lParam) as Long

    fun getWindowLong(
        window: Long,
        index: Int,
    ): Long = getWindowLong.invokeWithArguments(window, index) as Long

    fun setWindowLong(
        window: Long,
        index: Int,
        value: Long,
    ): Long = setWindowLong.invokeWithArguments(window, index, value) as Long

    fun sendMessage(
        window: Long,
        message: Int,
        wParam: Long,
        lParam: Long,
    ): Long = sendMessage.invokeWithArguments(window, message, wParam, lParam) as Long

    fun postMessage(
        window: Long,
        message: Int,
        wParam: Long,
        lParam: Long,
    ): Boolean = postMessage.invokeWithArguments(window, message, wParam, lParam) as Int != 0

    /** The topmost child window, or 0. */
    fun firstChild(window: Long): Long = getWindow.invokeWithArguments(window, GW_CHILD) as Long

    /** Makes Windows ask the window for its frame again, moving nothing. */
    fun refreshFrame(window: Long): Boolean =
        setWindowPos.invokeWithArguments(window, 0L, 0, 0, 0, 0, SWP_FRAME_CHANGED_ONLY) as Int != 0

    fun moveWindow(
        window: Long,
        x: Int,
        y: Int,
    ): Boolean = setWindowPos.invokeWithArguments(window, 0L, x, y, 0, 0, SWP_MOVE_ONLY) as Int != 0

    /** [bounds] are in physical pixels, on the screen. */
    fun placeWindow(
        window: Long,
        bounds: Rectangle,
    ): Boolean =
        setWindowPos.invokeWithArguments(
            window,
            0L,
            bounds.x,
            bounds.y,
            bounds.width,
            bounds.height,
            SWP_PLACE_ONLY,
        ) as Int != 0

    /** Whether the window is snapped: placed by the system, with a size of its own to go back to. */
    fun isArranged(window: Long): Boolean =
        isWindowArranged?.let { arranged -> arranged.invokeWithArguments(window) as Int != 0 } ?: false

    /** [packed] is a screen position as mouse messages carry it; so is the result. */
    fun screenToClient(
        window: Long,
        packed: Long,
    ): Long =
        withPoint { point ->
            point.set(JAVA_INT, 0L, packedX(packed))
            point.set(JAVA_INT, INT_SIZE, packedY(packed))
            screenToClient.invokeWithArguments(window, point) as Int
        }

    private inline fun withPoint(call: (MemorySegment) -> Int): Long =
        Arena.ofConfined().use { arena ->
            val point = arena.allocate(2 * INT_SIZE, INT_SIZE)
            check(call(point) != 0) { "user32 refused a point" }
            packPoint(point.get(JAVA_INT, 0L), point.get(JAVA_INT, INT_SIZE))
        }

    /** Where the pointer is now. */
    fun cursorPosition(): Long = withPoint { point -> getCursorPos.invokeWithArguments(point) as Int }

    /** Where the pointer was at the message being handled. Means something on AWT's thread only. */
    fun messagePosition(): Long = (getMessagePos.invokeWithArguments() as Int).toLong()

    /** Asks for one `WM_NCMOUSELEAVE` when the pointer leaves the window's non-client area. */
    fun trackNonClientLeave(window: Long): Boolean =
        Arena.ofConfined().use { arena ->
            // TRACKMOUSEEVENT: DWORD cbSize, DWORD dwFlags, HWND hwndTrack, DWORD dwHoverTime.
            val request = arena.allocate(TRACK_MOUSE_EVENT_SIZE, Long.SIZE_BYTES.toLong())
            request.set(JAVA_INT, 0L, TRACK_MOUSE_EVENT_SIZE.toInt())
            request.set(JAVA_INT, INT_SIZE, TME_LEAVE or TME_NONCLIENT)
            request.set(JAVA_LONG, 2 * INT_SIZE, window)
            trackMouseEvent.invokeWithArguments(request) as Int != 0
        }

    fun releaseCapture(): Boolean = releaseCapture.invokeWithArguments() as Int != 0

    /**
     * Writes the work area of the window's monitor into the `MINMAXINFO` at [address]: where a
     * maximized window goes, counted from the monitor's corner, and how large it is there.
     */
    fun maximizeToWorkArea(
        window: Long,
        address: Long,
    ) = Arena.ofConfined().use { arena ->
        // MONITORINFO: DWORD cbSize, RECT rcMonitor, RECT rcWork, DWORD dwFlags.
        val monitor = arena.allocate(MONITOR_INFO_SIZE, INT_SIZE)
        monitor.set(JAVA_INT, 0L, MONITOR_INFO_SIZE.toInt())
        val handle = monitorFromWindow.invokeWithArguments(window, MONITOR_DEFAULTTONEAREST) as Long
        check(getMonitorInfo.invokeWithArguments(handle, monitor) as Int != 0) { "no such monitor: $handle" }

        fun field(index: Int) = monitor.get(JAVA_INT, index * INT_SIZE)
        val (left, top) = field(MONITOR_LEFT) to field(MONITOR_LEFT + 1)
        val (workLeft, workTop) = field(WORK_LEFT) to field(WORK_LEFT + 1)
        val (workRight, workBottom) = field(WORK_LEFT + 2) to field(WORK_LEFT + 3)

        // MINMAXINFO: POINT ptReserved, ptMaxSize, ptMaxPosition, ptMinTrackSize, ptMaxTrackSize.
        val answer = MemorySegment.ofAddress(address).reinterpret(MIN_MAX_INFO_SIZE)
        answer.set(JAVA_INT, 2 * INT_SIZE, workRight - workLeft)
        answer.set(JAVA_INT, 3 * INT_SIZE, workBottom - workTop)
        answer.set(JAVA_INT, 4 * INT_SIZE, workLeft - left)
        answer.set(JAVA_INT, 5 * INT_SIZE, workTop - top)
    }

    /** Whether the button that clicks — the right one, for whoever swapped them — is held now. */
    fun isPrimaryButtonDown(): Boolean {
        val swapped = getSystemMetrics.invokeWithArguments(SM_SWAPBUTTON) as Int != 0
        val state = getAsyncKeyState.invokeWithArguments(if (swapped) VK_RBUTTON else VK_LBUTTON) as Short
        return state < 0
    }

    companion object {
        /**
         * `null` anywhere but on Windows, and on a JVM that will not call native code from here: one
         * without a linker for the platform, or told `--illegal-native-access=deny`.
         */
        val instance: User32? by lazy {
            if (HostOs.current != HostOs.Windows) return@lazy null
            try {
                User32(Linker.nativeLinker(), SymbolLookup.libraryLookup("user32", Arena.global()))
            } catch (failure: Exception) {
                unavailable(failure)
            } catch (failure: LinkageError) {
                unavailable(failure)
            }
        }

        private fun unavailable(failure: Throwable): User32? {
            log.log(System.Logger.Level.WARNING, "No native access: windows will not snap", failure)
            return null
        }

        private val log: System.Logger = System.getLogger("io.github.youndie.appframe")

        private const val INT_SIZE = Int.SIZE_BYTES.toLong()
        private const val GWLP_WNDPROC = -4
        private const val WM_NCDESTROY = 0x0082
        private const val GW_CHILD = 5
        private const val SM_SWAPBUTTON = 23
        private const val VK_LBUTTON = 1
        private const val VK_RBUTTON = 2
        private const val TME_LEAVE = 0x02
        private const val TME_NONCLIENT = 0x10
        private const val TRACK_MOUSE_EVENT_SIZE = 24L
        private const val MONITOR_DEFAULTTONEAREST = 2
        private const val MONITOR_INFO_SIZE = 40L
        private const val MONITOR_LEFT = 1
        private const val WORK_LEFT = 5
        private const val MIN_MAX_INFO_SIZE = 40L

        // SWP_NOSIZE, SWP_NOMOVE, SWP_NOZORDER, SWP_NOACTIVATE, SWP_FRAMECHANGED
        private const val SWP_FRAME_CHANGED_ONLY = 0x0037

        // SWP_NOSIZE, SWP_NOZORDER, SWP_NOACTIVATE
        private const val SWP_MOVE_ONLY = 0x0015

        // SWP_NOZORDER, SWP_NOACTIVATE
        private const val SWP_PLACE_ONLY = 0x0014
    }
}

private const val SHORT_BITS = 16
private const val SHORT_MASK = 0xFFFF

/** Two signed 16-bit coordinates in one number, the way every mouse message carries its position. */
internal fun packPoint(
    x: Int,
    y: Int,
): Long = ((y and SHORT_MASK shl SHORT_BITS) or (x and SHORT_MASK)).toLong()

/** Signed: a monitor to the left of the primary one has negative coordinates. */
internal fun packedX(point: Long): Int = point.toShort().toInt()

internal fun packedY(point: Long): Int = (point shr SHORT_BITS).toShort().toInt()
