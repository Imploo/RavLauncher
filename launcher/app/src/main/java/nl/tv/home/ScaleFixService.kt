package nl.tv.home

import android.accessibilityservice.AccessibilityService
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

/**
 * Fixes the Philips firmware bug where a video (HBO, RavTube, ...) sometimes plays unscaled: a 1080p picture,
 * small in the middle of the 4K panel. Android places the video full screen; the TV's video scaler just
 * doesn't scale it.
 *
 * The red key makes Android's screen 2 px smaller for a moment and puts it back (like `adb shell wm size
 * 1920x1078` + `wm size reset`); after that the firmware scales the video again. Zooming in with
 * accessibility magnification does not help: the firmware only recovers when the picture gets smaller.
 *
 * Needs, once: Settings → Accessibility → Beeld herstellen (rode toets), and
 * `adb shell pm grant nl.tv.home android.permission.WRITE_SECURE_SETTINGS` (changing the screen size).
 */
class ScaleFixService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())

    // Every key of the TV, in every app, passes onKeyEvent and Android waits for its answer. Running `wm`
    // starts a whole Java VM (~1 s on this TV); on the service's main thread that would hold up every key
    // pressed meanwhile. So `wm` runs on its own thread and onKeyEvent answers at once.
    private val worker = HandlerThread("scalefix-wm").apply { start() }
    private val bg = Handler(worker.looper)
    @Volatile private var nudging = false

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_PROG_RED) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) nudge()
        return true // the red key is ours, down and up
    }

    /** Called on the main thread; the `wm` calls run on [bg]. */
    private fun nudge() {
        if (nudging) return
        val size = physicalSize() ?: return
        nudging = true
        bg.post {
            if (!setForcedSize(size.x, size.y - NUDGE_PX)) {
                nudging = false
                toast(R.string.scale_fix_no_permission, Toast.LENGTH_LONG)
                return@post
            }
            bg.postDelayed({
                clearForcedSize()
                nudging = false
                toast(R.string.scale_fix_done, Toast.LENGTH_SHORT)
            }, NUDGE_MS)
        }
    }

    private fun toast(text: Int, length: Int) {
        main.post { Toast.makeText(this, text, length).show() }
    }

    /** The display's real size, e.g. 1920x1080 (not the app area). */
    private fun physicalSize(): Point? {
        val display = getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
        val mode = display.mode
        return Point(mode.physicalWidth, mode.physicalHeight)
    }

    // The `wm` command talks to WindowManagerService with this app's WRITE_SECURE_SETTINGS. (Its hidden
    // IWindowManager methods are refused to apps by reflection on Android 11.)
    private fun setForcedSize(width: Int, height: Int): Boolean = wm("size", "${width}x$height")

    private fun clearForcedSize() {
        wm("size", "reset")
    }

    private fun wm(vararg args: String): Boolean =
        try {
            val process = ProcessBuilder(listOf("wm") + args).redirectErrorStream(true).start()
            val out = process.inputStream.bufferedReader().readText().trim()
            val ok = process.waitFor() == 0 && !out.contains("Exception") && !out.contains("rror")
            Log.d(TAG, "wm ${args.joinToString(" ")}: ok=$ok $out")
            ok
        } catch (e: Throwable) {
            Log.w(TAG, "wm ${args.joinToString(" ")} failed: $e")
            false
        }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        bg.removeCallbacksAndMessages(null)
        // a pending reset was just dropped: put the screen back before the thread stops
        bg.post { if (nudging) clearForcedSize() }
        worker.quitSafely()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "ScaleFix"
        const val NUDGE_PX = 2
        const val NUDGE_MS = 1000L
    }
}
