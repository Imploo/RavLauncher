package nl.tv.home

import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.dreams.DreamService
import android.widget.FrameLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

/**
 * System screensaver: the launcher's calm idle clock, over any app. Black screen, a dim clock that moves
 * to a new spot every minute, so an OLED never shows a still picture (and the Philips logo saver stays away).
 */
class ClockDream : DreamService() {
    private val main = Handler(Looper.getMainLooper())
    private val fmt = SimpleDateFormat("HH:mm", Locale("nl", "NL"))
    private lateinit var root: FrameLayout
    private lateinit var clock: TextView
    private var lastMove = 0L

    private val tick = object : Runnable {
        override fun run() {
            clock.text = fmt.format(Date())
            if (SystemClock.uptimeMillis() - lastMove > 60_000) move()
            main.postDelayed(this, 10_000)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = false
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        clock = TextView(this).apply {
            textSize = 40f
            setTextColor(0xFF5A5A5A.toInt())
            Fonts.apply(this@ClockDream, this)
        }
        root.addView(clock, FrameLayout.LayoutParams(-2, -2))
        setContentView(root)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        clock.text = fmt.format(Date())
        move()
        main.post(tick)
    }

    override fun onDreamingStopped() {
        main.removeCallbacks(tick)
        super.onDreamingStopped()
    }

    private fun move() {
        lastMove = SystemClock.uptimeMillis()
        root.post {
            clock.translationX = Random.nextInt((root.width - clock.width).coerceAtLeast(1)).toFloat()
            clock.translationY = Random.nextInt((root.height - clock.height).coerceAtLeast(1)).toFloat()
        }
    }
}
