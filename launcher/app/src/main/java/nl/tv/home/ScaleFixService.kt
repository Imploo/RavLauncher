package nl.tv.home

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

/**
 * Fixes the Philips firmware bug where a video (HBO, RavTube, ...) sometimes plays unscaled: a 1080p picture,
 * small in the middle of the 4K panel. Android places the video full screen; the TV's video scaler just
 * doesn't scale it. Any change of the video layer's geometry makes the firmware scale it again.
 *
 * The red key on the remote zooms the whole screen in by 2 % for a moment (accessibility magnification) and
 * back. That changes the geometry of every layer, the video of whatever app is playing included.
 *
 * Turn on once: Settings → Accessibility → Beeld herstellen (rode toets).
 */
class ScaleFixService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private var nudging = false

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_PROG_RED) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) nudge()
        return true // the red key is ours, down and up
    }

    private fun nudge() {
        if (nudging) return
        val magnification = magnificationController
        nudging = true
        val zoomed = magnification.setScale(NUDGE_SCALE, false)
        Log.d(TAG, "Nudge: magnified to $NUDGE_SCALE: $zoomed")
        main.postDelayed({
            magnification.reset(false)
            nudging = false
            Toast.makeText(this, R.string.scale_fix_done, Toast.LENGTH_SHORT).show()
        }, NUDGE_MS)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        if (nudging) magnificationController.reset(false)
        super.onDestroy()
    }

    private companion object {
        const val TAG = "ScaleFix"
        const val NUDGE_SCALE = 1.02f
        const val NUDGE_MS = 300L
    }
}
