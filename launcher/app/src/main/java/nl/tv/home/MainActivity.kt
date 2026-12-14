package nl.tv.home

import android.app.Activity
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.tv.TvContract
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.random.Random

class MainActivity : Activity() {

    companion object {
        private const val TAG = "TvHome"
        const val ALL_APPS = "__all__"
        const val HOME = "__home__"
        /** HDMI 2 on this Philips (hdmi_port=2). */
        const val SWITCH_INPUT = "com.mediatek.tvinput/.hdmi.HDMIInputService/HW6"
        const val IDLE_MS = 4 * 60 * 1000L
        /** The update button stands out a little: the warm accent of the progress bars. */
        const val UPDATE_TINT = 0xFFFFB46B.toInt()

        /** Order of the app tiles; installed apps not listed here follow alphabetically. */
        val PREFERRED = listOf(
            "com.netflix.ninja", "nl.rtl.videoland.v2", "com.amazon.amazonvideo.livingroom", "com.wbd.hbomax",
            "nl.pathe.thuis", "org.smarttube.stable", "com.google.android.youtube.tv", "nl.uitzendinggemist", "nl.nos.app",
        )
        /** Utilities and system screens: only in the "Alle apps" drawer, not as tiles. */
        val NOT_A_TILE = setOf(
            "org.droidtv.channels", "org.droidtv.contentexplorer", "org.droidtv.eum", "org.droidtv.playtv",
            "com.android.vending", "com.vewd.core.browserui", "flar2.homebutton", "com.softmedia.receiver.lite",
            "com.ionitech.airscreen", "nl.tv.probe",
        )
        /** Apps that wait in the background for something (casts, AirPlay, a key): never tidied away. */
        val KEEP_RUNNING = setOf(
            "nl.tv.ravcast", "com.softmedia.receiver.lite", "com.ionitech.airscreen", "flar2.homebutton",
            "com.phorus.playfi.tv",
        )
    }

    private data class App(val pkg: String, val label: String, val banner: Drawable?, val icon: Drawable?)

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var snapshot = TvSnapshot.EMPTY
    private var apps: List<App> = emptyList()
    private var selectedPkg: String? = null
    private val tileViews = LinkedHashMap<String, View>()
    private var lastInput = SystemClock.uptimeMillis()
    private var resumed = false
    /** True between onStop and onResume: an app was in front, so a Home press comes back to where we were. */
    private var wasAway = false

    private lateinit var bokeh: BokehView
    private lateinit var glow: GlowView
    private lateinit var tileColumn: LinearLayout
    private lateinit var tileScroll: GlideScrollView
    private lateinit var panelScroll: GlideScrollView
    private lateinit var panel: LinearLayout
    private lateinit var appTitle: TextView
    private lateinit var clock: TextView
    private lateinit var switchBtn: View
    private lateinit var settingsBtn: View
    /** Shown only when a newer RavLauncher release is on GitHub; OK downloads and installs it. */
    private lateinit var updateBtn: ImageView
    private val updater by lazy { Updater(applicationContext) }
    private lateinit var idleOverlay: FrameLayout
    private lateinit var idleClock: TextView

    private fun dp(v: Number) = (v.toFloat() * resources.displayMetrics.density).toInt()

    // ---------------------------------------------------------------- layout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION

        val root = FrameLayout(this)
        bokeh = BokehView(this)
        root.addView(bokeh, FrameLayout.LayoutParams(-1, -1))
        glow = GlowView(this)
        root.addView(glow, FrameLayout.LayoutParams(-1, -1))
        // the glow follows the focused poster or tile (its zoom and every scroll), drawn behind it
        root.viewTreeObserver.addOnPreDrawListener { glow.follow(currentFocus?.getTag(R.id.glow) as? View); true }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(28), 0, 0, 0)
            clipChildren = false
        }
        root.addView(content, FrameLayout.LayoutParams(-1, -1))

        tileColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp((HEADER_H - TILE_H) / 2), dp(16), dp(36))
            clipChildren = false
            clipToPadding = false
        }
        tileScroll = GlideScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            isSmoothScrollingEnabled = true
            addView(tileColumn)
        }
        content.addView(tileScroll, LinearLayout.LayoutParams(dp(108), -1))

        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(40), 0, dp(56), 0) // exactly 3 posters, no sliver of a 4th
            clipChildren = true
        }
        content.addView(right, LinearLayout.LayoutParams(0, -1, 1f))

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        appTitle = TextView(this).apply {
            textSize = 30f
            setTextColor(Color.WHITE)
            letterSpacing = 0.01f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        header.addView(appTitle, LinearLayout.LayoutParams(0, -2, 1f))
        clock = TextView(this).apply {
            textSize = 19f
            setTextColor(0xB3FFFFFF.toInt())
        }
        header.addView(clock, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(14) })
        switchBtn = roundButton(R.drawable.ic_gamepad) { openSwitch() }
        settingsBtn = roundButton(R.drawable.ic_settings) { openSettings() }
        settingsBtn.setOnLongClickListener { nextFont(); true }
        updateBtn = roundButton(R.drawable.ic_update, UPDATE_TINT) { updater.available?.let { updater.install(it) } }
        updateBtn.visibility = View.GONE
        header.addView(switchBtn, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(10) })
        header.addView(updateBtn, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(10) })
        header.addView(settingsBtn, LinearLayout.LayoutParams(dp(36), dp(36)))
        right.addView(header, LinearLayout.LayoutParams(-1, dp(HEADER_H)))

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // top: room above the first row for its zoom; bottom: enough to scroll any row up to the top
            setPadding(0, dp(16), 0, dp(400))
            clipChildren = false
            clipToPadding = false
        }
        panelScroll = GlideScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            // clip vertically so scrolled rows never slide over the title and clock
            clipChildren = true
            clipToPadding = true
            addView(panel)
        }
        // extend the scroll area into the right padding so a zoomed poster in the last column is not clipped
        right.clipToPadding = false
        right.addView(panelScroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = 0; marginEnd = -dp(ZOOM_ROOM) })

        idleOverlay = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }
        idleClock = TextView(this).apply {
            textSize = 40f
            setTextColor(0xFF5A5A5A.toInt())
        }
        idleOverlay.addView(idleClock, FrameLayout.LayoutParams(-2, -2))
        root.addView(idleOverlay, FrameLayout.LayoutParams(-1, -1))

        setContentView(root)
        applyFont()
        reloadApps()
        tick.run()
    }

    private fun roundButton(icon: Int, tint: Int = Color.WHITE, onClick: () -> Unit): ImageView = ImageView(this).apply {
        setImageResource(icon)
        setColorFilter(tint)
        setPadding(dp(8), dp(8), dp(8), dp(8))
        alpha = 0.75f
        isFocusable = true
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x22FFFFFF) }
        setOnClickListener { onClick() }
        setOnFocusChangeListener { v, has ->
            (v.background as GradientDrawable).setColor(if (has) 0xFFFFFFFF.toInt() else 0x22FFFFFF)
            (v as ImageView).setColorFilter(if (has) 0xFF101020.toInt() else tint)
            v.alpha = if (has) 1f else 0.75f
        }
        setOnKeyListener { v, code, ev ->
            if (ev.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            // left/right cycle through the visible header buttons
            val buttons = listOf(switchBtn, updateBtn, settingsBtn).filter { it.visibility == View.VISIBLE }
            val i = buttons.indexOf(v)
            when (code) {
                KeyEvent.KEYCODE_DPAD_DOWN -> { (firstPanelFocusable() ?: selectedTile())?.requestFocus(); true }
                KeyEvent.KEYCODE_DPAD_LEFT -> { buttons[(i - 1 + buttons.size) % buttons.size].requestFocus(); true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { buttons[(i + 1) % buttons.size].requestFocus(); true }
                KeyEvent.KEYCODE_DPAD_UP -> true
                else -> false
            }
        }
    }

    private fun rounded(v: View, radiusDp: Int) {
        val r = dp(radiusDp).toFloat()
        v.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, r)
        }
        v.clipToOutline = true
    }

    /** Softer, lighter poster: lower contrast, lifted blacks, slightly less saturated. */
    /**
     * Softer, lighter poster ("wash"), t = 0 (none) .. 1 (full): contrast down to 82%, blacks lifted ~18%,
     * saturation 90%. Interpolated so focus can fade it instead of switching it.
     */
    private fun washFilter(t: Float): android.graphics.ColorFilter? {
        if (t <= 0f) return null
        val c = 1f - 0.18f * t
        val lift = 255f * (1f - c) / 2f + 24f * t
        val m = android.graphics.ColorMatrix(floatArrayOf(
            c, 0f, 0f, 0f, lift,
            0f, c, 0f, 0f, lift,
            0f, 0f, c, 0f, lift,
            0f, 0f, 0f, 1f, 0f))
        m.postConcat(android.graphics.ColorMatrix().apply { setSaturation(1f - 0.1f * t) })
        return android.graphics.ColorMatrixColorFilter(m)
    }
    private val SOFT by lazy { washFilter(1f) }

    /** Fades the wash on [img] (and the card's dim) to [target] instead of popping it. */
    private fun animateWash(card: View, img: ImageView, target: Float) {
        (img.getTag(R.id.wash_anim) as? android.animation.ValueAnimator)?.cancel()
        val from = (img.getTag(R.id.wash_t) as? Float) ?: if (target == 0f) 1f else 0f
        val anim = android.animation.ValueAnimator.ofFloat(from, target).apply {
            duration = 200
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                img.setTag(R.id.wash_t, t)
                img.colorFilter = washFilter(t)
                card.alpha = 1f - 0.1f * t
            }
        }
        img.setTag(R.id.wash_anim, anim)
        anim.start()
    }

    /**
     * Glass, the way Apple draws it: a hairline light edge all round, plus a crisp specular line along the
     * top edge that is brightest in the middle and fades out toward the corners.
     */
    private fun glassEdge(): Drawable {
        val edge = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            setStroke(maxOf(1, dp(0.75f)), 0x2EFFFFFF)
            setColor(Color.TRANSPARENT)
        }
        val rim = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(0x00FFFFFF, 0x99FFFFFF.toInt(), 0xF2FFFFFF.toInt(), 0x99FFFFFF.toInt(), 0x00FFFFFF))
        return android.graphics.drawable.LayerDrawable(arrayOf(edge, rim)).apply {
            val inset = dp(8)
            setLayerInset(1, inset, 0, inset, 0)
            setLayerHeight(1, maxOf(2, dp(1)))
            setLayerGravity(1, Gravity.TOP or Gravity.FILL_HORIZONTAL)
        }
    }


    private fun focusFrame(radiusDp: Int) = GradientDrawable().apply {
        cornerRadius = dp(radiusDp).toFloat()
        setStroke(dp(1.5f), Color.WHITE)
        setColor(Color.TRANSPARENT)
    }

    // ---------------------------------------------------------------- lifecycle

    override fun onStart() {
        super.onStart()
        bokeh.running = true
    }

    override fun onStop() {
        wasAway = true
        bokeh.running = false
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        wasAway = false
        lastInput = SystemClock.uptimeMillis()
        reloadApps()
        reloadTvData()
        checkForUpdate()
    }

    /** Throttled by the updater (a few times a day) unless [force]; shows or hides the update button. */
    private fun checkForUpdate(force: Boolean = false) = updater.check(force) { release ->
        val show = release != null
        if (!show && updateBtn.hasFocus()) settingsBtn.requestFocus()
        updateBtn.visibility = if (show) View.VISIBLE else View.GONE
    }

    override fun onPause() {
        resumed = false
        hideIdle()
        super.onPause()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        hideIdle()
        // Home from an app: keep the focus where it was (the app tile, the poster you opened).
        // Home pressed while we are already in front: back to the first tile.
        if (!wasAway) {
            tileViews.values.firstOrNull()?.requestFocus()
            tileScroll.glide.to(0)
        }
        // every Home press checks GitHub right away (also from an app: Home brings us back via onNewIntent)
        checkForUpdate(force = true)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Home never closes. From the panel, Back returns to the app list.
        if (currentFocus?.let { isInside(it, panel) || it == switchBtn || it == settingsBtn || it == updateBtn } == true) {
            selectedTile()?.requestFocus()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        lastInput = SystemClock.uptimeMillis()
        if (idleOverlay.visibility == View.VISIBLE) {
            if (event.action == KeyEvent.ACTION_UP) hideIdle()
            return true
        }
        if (movingRow != null && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) endRowMove()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun maxScrollY(sv: ScrollView): Int = maxOf(0, (sv.getChildAt(0)?.height ?: 0) - sv.height)

    private fun isInside(v: View, parent: ViewGroup): Boolean {
        var p = v.parent
        while (p != null) { if (p === parent) return true; p = p.parent }
        return false
    }

    // ---------------------------------------------------------------- clock + OLED idle

    private val timeFmt = SimpleDateFormat("HH:mm", Locale("nl", "NL"))
    private val dateFmt = SimpleDateFormat("EEE d MMM", Locale("nl", "NL"))
    private var lastIdleMove = 0L

    private val tick = object : Runnable {
        override fun run() {
            val now = Date()
            clock.text = timeFmt.format(now)
            if (resumed && idleOverlay.visibility != View.VISIBLE && SystemClock.uptimeMillis() - lastInput > IDLE_MS) showIdle()
            if (resumed) checkForUpdate()
            if (idleOverlay.visibility == View.VISIBLE) {
                idleClock.text = timeFmt.format(now)
                if (SystemClock.uptimeMillis() - lastIdleMove > 60_000) moveIdleClock()
            }
            main.postDelayed(this, 10_000)
        }
    }

    private fun showIdle() {
        idleOverlay.visibility = View.VISIBLE
        idleClock.text = timeFmt.format(Date())
        moveIdleClock()
        bokeh.running = false
        // Philips' logo saver (tvsystemui ImageStickingService) stays away while a SCREEN_BRIGHT
        // wake lock exists; KEEP_SCREEN_ON makes the window manager hold one.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun hideIdle() {
        if (idleOverlay.visibility != View.VISIBLE) return
        idleOverlay.visibility = View.GONE
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        bokeh.running = true
    }

    private fun moveIdleClock() {
        lastIdleMove = SystemClock.uptimeMillis()
        idleOverlay.post {
            val maxX = (idleOverlay.width - idleClock.width).coerceAtLeast(1)
            val maxY = (idleOverlay.height - idleClock.height).coerceAtLeast(1)
            idleClock.translationX = Random.nextInt(maxX).toFloat()
            idleClock.translationY = Random.nextInt(maxY).toFloat()
        }
    }

    // ---------------------------------------------------------------- data

    private fun reloadTvData() {
        io.execute {
            val snap = TvData.load(this)
            main.post {
                snapshot = snap
                // Only redraw the panel when the user is not inside it (would steal focus).
                if (currentFocus == null || !isInside(currentFocus!!, panel)) selectedPkg?.let { renderPanel(it, gradual = true) }
            }
        }
    }

    /** Labels, banners and icons are loaded on the io thread (decoding them is slow); the tiles change on main. */
    private fun reloadApps() = io.execute {
        val pm = packageManager
        val order = savedOrder()
        val ris = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0)
        val list = ris.distinctBy { it.activityInfo.packageName }
            .filter { it.activityInfo.packageName != packageName }
            .map { ri ->
                val ai = ri.activityInfo
                App(ai.packageName, ri.loadLabel(pm).toString(),
                    ai.loadBanner(pm) ?: ai.applicationInfo.loadBanner(pm), ri.loadIcon(pm))
            }
            .sortedWith(compareBy<App> { order.indexOf(it.pkg).let { i -> if (i < 0) Int.MAX_VALUE else i } }
                .thenBy { PREFERRED.indexOf(it.pkg).let { i -> if (i < 0) Int.MAX_VALUE else i } }
                .thenBy { it.label.lowercase() })
        main.post {
            if (list.map { it.pkg } == apps.map { it.pkg } && tileViews.isNotEmpty()) return@post
            if (movingPkg != null) return@post  // don't rebuild under a tile being moved; the next resume catches up
            apps = list
            buildTiles()
        }
    }

    // ---------------------------------------------------------------- tiles

    private val prefs by lazy { getSharedPreferences("home", MODE_PRIVATE) }
    private fun savedOrder(): List<String> = prefs.getString("order", "")!!.split(',').filter { it.isNotBlank() }
    private fun saveOrder() {
        val order = (0 until tileColumn.childCount).mapNotNull { i ->
            tileViews.entries.firstOrNull { it.value === tileColumn.getChildAt(i) }?.key
        }.filter { it != ALL_APPS && it != HOME }
        prefs.edit().putString("order", order.joinToString(",")).apply()
        val byPkg = apps.associateBy { it.pkg }
        apps = order.mapNotNull { byPkg[it] } + apps.filter { it.pkg !in order }
    }

    /** Package of the tile being moved (long-press on a tile), or null. */
    private var movingPkg: String? = null
    /** The OK that ends a move must not also open the app on its release. */
    private var swallowOkUp = false

    private fun startMove(pkg: String) {
        if (pkg == ALL_APPS || pkg == HOME) return
        movingPkg = pkg
        tileViews[pkg]?.let { it.alpha = 1f; it.foreground = moveFrame() }
        showHint("▲ ▼ verplaatsen  ·  ◀ verwijderen  ·  OK klaar")
    }

    private fun endMove() {
        val pkg = movingPkg ?: return
        movingPkg = null
        saveOrder()
        showTitle(labelOf(pkg))
        tileViews[pkg]?.let { it.foreground = null; it.animate().scaleX(TILE_FOCUS_ZOOM).scaleY(TILE_FOCUS_ZOOM).setDuration(140).start() }
    }

    /** Removes the tile being moved from the list (it stays in "Alle apps") and focuses its neighbour. */
    private fun removeMoving() {
        val pkg = movingPkg ?: return
        val v = tileViews[pkg] ?: return
        val i = tileColumn.indexOfChild(v)
        val next = tileViews.entries.firstOrNull { tileColumn.indexOfChild(it.value) == i + 1 }?.key
            ?: tileViews.entries.firstOrNull { tileColumn.indexOfChild(it.value) == i - 1 }?.key
        movingPkg = null
        saveOrder()
        setListed(pkg, false)
        selectedPkg = next
        buildTiles()
        showTitle(next?.let { labelOf(it) } ?: "")
        renderSelected.run()
    }

    /** Moves the tile being moved one place up or down; "Alle apps" stays last. */
    private fun moveBy(delta: Int) {
        val v = tileViews[movingPkg] ?: return
        val i = tileColumn.indexOfChild(v)
        val j = i + delta
        if (j < 1 || j >= tileColumn.childCount - 1) return  // Home stays first, "Alle apps" last
        val lp = v.layoutParams
        tileColumn.removeViewAt(i)
        tileColumn.addView(v, j, lp)
        for ((p, t) in tileViews) if (p != movingPkg) { t.alpha = 0.6f; t.foreground = null; t.scaleX = 1f; t.scaleY = 1f; t.elevation = 0f }
        v.requestFocus()
        v.post { tileScroll.glide.to((v.top - (tileScroll.height - v.height) / 2).coerceIn(0, maxScrollY(tileScroll))) }
    }

    private fun moveFrame() = GradientDrawable().apply {
        cornerRadius = dp(6).toFloat()
        setStroke(dp(1.5f), 0xFFFFB46B.toInt())
        setColor(0x33FFB46B)
    }

    private fun prefSet(key: String): MutableSet<String> = HashSet(prefs.getStringSet(key, emptySet())!!)

    /** Whether [pkg] has a tile in the app list: utilities only when added, anything not when removed. */
    private fun isListed(pkg: String): Boolean =
        pkg !in prefSet("hidden") && (pkg !in NOT_A_TILE || pkg in prefSet("added"))

    /** Adds [pkg] to the app list, or removes it. Reversible from "Alle apps". */
    private fun setListed(pkg: String, listed: Boolean) {
        val hidden = prefSet("hidden"); val added = prefSet("added")
        if (listed) { hidden -= pkg; if (pkg in NOT_A_TILE) added += pkg } else { hidden += pkg; added -= pkg }
        prefs.edit().putStringSet("hidden", hidden).putStringSet("added", added).apply()
    }

    private fun buildTiles(takeFocus: Boolean = true) {
        val keepFocusOn = selectedPkg
        tileColumn.removeAllViews()
        tileViews.clear()
        val tiles = listOf(App(HOME, "Home", null, null)) + apps.filter { isListed(it.pkg) } + App(ALL_APPS, "Alle apps", null, null)
        for (app in tiles) {
            val tile = makeTile(app)
            tileColumn.addView(tile, LinearLayout.LayoutParams(dp(TILE_W), dp(TILE_H)).apply { bottomMargin = dp(12) })
            tileViews[app.pkg] = tile
        }
        if (!takeFocus) {
            for ((p, v) in tileViews) { v.alpha = if (p == selectedPkg) 1f else 0.6f; if (p == selectedPkg) { v.scaleX = TILE_ZOOM; v.scaleY = TILE_ZOOM } }
            return
        }
        val target = tileViews[keepFocusOn] ?: tileViews.values.firstOrNull()
        target?.post { target.requestFocus() }
    }

    private fun makeTile(app: App): View {
        val tile = FrameLayout(this).apply {
            id = View.generateViewId()
            // dimmed tiles (alpha 0.6) would each get an offscreen layer on every frame, and the bokeh background
            // redraws the screen 20 times a second; fading the tile's parts on their own looks the same
            forceHasOverlappingRendering(false)
            isFocusable = true
            setTag(R.id.glow, this)
            alpha = 0.6f
            background = GradientDrawable().apply { cornerRadius = dp(6).toFloat(); setColor(0xFF1E2033.toInt()) }
            rounded(this, 6)
        }
        if (app.pkg == HOME) {
            // a tile like every app, with the logo: the glow then hugs a real tile
            tile.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_rav)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(0, dp(9), 0, dp(9))
            }, FrameLayout.LayoutParams(-1, -1))
        } else if (app.banner != null) {
            tile.addView(ImageView(this).apply {
                setImageDrawable(app.banner)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }, FrameLayout.LayoutParams(-1, -1))
        } else {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }
            if (app.icon != null) box.addView(ImageView(this).apply { setImageDrawable(app.icon) }, LinearLayout.LayoutParams(dp(20), dp(20)))
            if (app.pkg == ALL_APPS) box.addView(TextView(this).apply {
                text = "⋯"; textSize = 16f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            })
            box.addView(TextView(this).apply {
                text = app.label; textSize = 9f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(4), dp(1), dp(4), 0)
            })
            tile.addView(box, FrameLayout.LayoutParams(-1, -1))
        }
        tile.foreground = null
        tile.setOnFocusChangeListener { v, has ->
            // while a tile is being moved, focus shuffles as views are re-added: ignore it
            if (movingPkg != null) return@setOnFocusChangeListener
            v.foreground = null
            // focus: biggest, with the glow; the selected app stays a little bigger while you browse its panel
            val scale = if (has) TILE_FOCUS_ZOOM else if (app.pkg == selectedPkg) TILE_ZOOM else 1f
            v.animate().scaleX(scale).scaleY(scale).setDuration(160).start()
            if (has) {
                selectTile(app.pkg)
                // keep the focused tile in the middle of the column
                tileScroll.glide.to((v.top - (tileScroll.height - v.height) / 2).coerceIn(0, maxScrollY(tileScroll)))
            }
        }
        tile.setOnClickListener { if (app.pkg == ALL_APPS || app.pkg == HOME) firstPanelFocusable()?.requestFocus() else launchApp(app.pkg) }
        tile.setOnLongClickListener { startMove(app.pkg); true }
        tile.setOnKeyListener { v, code, ev ->
            val isOk = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
            if (swallowOkUp && isOk && ev.action == KeyEvent.ACTION_UP) { swallowOkUp = false; return@setOnKeyListener true }
            if (movingPkg != null) {
                // the release of the long press itself: let the view see it so its pressed state clears (no click)
                if (isOk && ev.action == KeyEvent.ACTION_UP) return@setOnKeyListener false
                // move mode: up/down moves the tile, OK/Back drops it; everything else is swallowed
                if (ev.action == KeyEvent.ACTION_DOWN) when (code) {
                    KeyEvent.KEYCODE_DPAD_UP -> moveBy(-1)
                    KeyEvent.KEYCODE_DPAD_DOWN -> moveBy(1)
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (ev.repeatCount == 0) removeMoving()
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BACK ->
                        if (ev.repeatCount == 0) { endMove(); swallowOkUp = isOk }
                }
                return@setOnKeyListener code != KeyEvent.KEYCODE_HOME
            }
            if (ev.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            val i = tileColumn.indexOfChild(v)
            val n = tileColumn.childCount
            when (code) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> { firstPanelFocusable()?.requestFocus(); true }
                KeyEvent.KEYCODE_DPAD_LEFT -> true
                // no wrap: holding up ends on Home, holding down ends on "Alle apps"
                KeyEvent.KEYCODE_DPAD_DOWN -> { if (i < n - 1) tileColumn.getChildAt(i + 1)?.requestFocus(); true }
                KeyEvent.KEYCODE_DPAD_UP -> { if (i > 0) tileColumn.getChildAt(i - 1)?.requestFocus(); true }
                else -> false
            }
        }
        return tile
    }

    private fun selectedTile(): View? = tileViews[selectedPkg]

    /** True while the panel of a newly focused tile waits for its short pause. */
    private var renderPending = false
    private val renderSelected = Runnable { renderPending = false; selectedPkg?.let { renderPanel(it, gradual = true) } }

    private fun selectTile(pkg: String) {
        if (pkg == selectedPkg) return
        selectedPkg = pkg
        for ((p, v) in tileViews) {
            v.alpha = if (p == pkg) 1f else 0.6f
            if (p != pkg && v.scaleX != 1f) v.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
        }
        showTitle(labelOf(pkg))
        main.removeCallbacks(renderSelected)
        renderPending = true
        main.postDelayed(renderSelected, 180)
    }

    // ---------------------------------------------------------------- panel

    /** Going into the panel: build whatever is still pending first, so its rows are all there. */
    private fun firstPanelFocusable(): View? {
        finishPanel()
        return panelRows.firstOrNull()?.getChildAt(0)
    }

    /**
     * Panel building, one row per step. While you browse the app list the steps run one per frame, so a key
     * press is never stuck behind a whole panel of posters being built; anything else builds it at once.
     */
    private val panelSteps = ArrayDeque<() -> Unit>()
    private val nextPanelStep = object : Runnable {
        override fun run() {
            panelSteps.removeFirstOrNull()?.invoke()
            if (panelSteps.isNotEmpty()) panel.postOnAnimation(this)
        }
    }

    private fun panelStep(block: () -> Unit) { panelSteps.addLast(block) }

    private fun finishPanel() {
        if (renderPending) {
            main.removeCallbacks(renderSelected)
            renderPending = false
            selectedPkg?.let { renderPanel(it) }
        }
        panel.removeCallbacks(nextPanelStep)
        while (panelSteps.isNotEmpty()) panelSteps.removeFirst().invoke()
    }

    /** Focusable rows of the panel, top to bottom. Each row's direct children are its items. */
    private val panelRows = ArrayList<LinearLayout>()

    /** Rebuilds the panel for [pkg]: at once, or [gradual]ly (one row per frame). */
    private fun renderPanel(pkg: String, gradual: Boolean = false) {
        panelSteps.clear()
        panel.removeCallbacks(nextPanelStep)
        if (movingRow != null && movingRow?.first != pkg) movingRow = null
        panel.removeAllViews()
        panelRows.clear()
        panelScroll.glide.jump(0)
        queuePanel(pkg)
        if (gradual) nextPanelStep.run() else finishPanel()
    }

    private fun queuePanel(pkg: String) {
        if (pkg == HOME) {
            addMix()
            return
        }
        if (pkg == ALL_APPS) {
            addDrawer(apps, null)
            return
        }
        val sections = ArrayList<Section>()
        val wn = snapshot.watchNextFor(pkg)
        if (wn.isNotEmpty()) sections += Section(CONTINUE_KEY, "Verder kijken", wn.map { w ->
            Card(w.title + (w.episodeTitle?.let { " · $it" } ?: ""), w.poster,
                if (w.duration > 0 && w.position > 0) w.position.toFloat() / w.duration else -1f) { launchUri(w.intent, pkg) }
        })
        for (ch in snapshot.channelsFor(pkg)) {
            val title = ch.name.ifBlank { "Aanbevolen" }
            sections += Section(ch.name.ifBlank { ch.id.toString() }, title, snapshot.programs[ch.id].orEmpty().take(12).map { p ->
                Card(p.title, p.poster, -1f) { launchUri(p.intent, pkg) }
            })
        }
        // the order you set by moving rows (long-press a poster); new rows follow in the app's own order
        val order = savedRowOrder(pkg)
        val sorted = sections.sortedBy { order.indexOf(it.key).let { i -> if (i < 0) Int.MAX_VALUE else i } }
        panelSectionKeys = sorted.map { it.key }
        when (sorted.size) {
            0 -> addMix()
            1 -> addGrid(sorted[0].title, sorted[0].cards)   // a single section reads better as a grid
            else -> sorted.forEach { addRow(it.title, it.cards, pkg, it.key) }
        }
    }

    /** Round-robin over every channel of the apps in the tile column: all first items, then all second items, ... */
    private fun addMix() {
        val lists = snapshot.channels
            .filter { ch -> isListed(ch.pkg) && apps.any { it.pkg == ch.pkg } }
            .mapNotNull { ch -> snapshot.programs[ch.id]?.takeIf { it.isNotEmpty() } }
        val seen = HashSet<String>()
        val mix = ArrayList<Program>()
        var i = 0
        while (mix.size < MIX_MAX && lists.any { it.size > i }) {
            for (l in lists) if (i < l.size && mix.size < MIX_MAX) {
                val p = l[i]
                if (p.title.isNotBlank() && seen.add(p.title.lowercase())) mix += p
            }
            i++
        }
        if (mix.isEmpty()) { addDrawer(apps.filter { it.pkg != selectedPkg }, "Andere apps"); return }
        addGrid("Uit al je apps", max = MIX_MAX, cards = mix.map { p ->
            Card(p.title, p.poster, -1f, apps.firstOrNull { it.pkg == p.pkg }?.label) { launchUri(p.intent, p.pkg) }
        })
    }

    private fun addGrid(title: String, cards: List<Card>, max: Int = GRID_MAX) {
        cards.take(max).chunked(GRID_COLS).forEachIndexed { i, chunk -> panelStep {
            val row = newRow()
            chunk.forEach { c -> row.addView(makeCard(c), LinearLayout.LayoutParams(dp(CARD_W), -2).apply { marginEnd = dp(GUTTER) }) }
            panel.addView(section(row, if (i == 0) title else null), LinearLayout.LayoutParams(-1, -2))
        } }
    }

    private class Card(val title: String, val poster: String?, val progress: Float, val badge: String? = null, val onClick: () -> Unit) {
        constructor(title: String, poster: String?, progress: Float, onClick: () -> Unit) : this(title, poster, progress, null, onClick)
    }

    private val CARD_W = 196
    private val CARD_H = 110
    private val GUTTER = 40
    /** Vertical gap between poster rows: equal to the horizontal gutter, so a grid is even both ways. */
    private val ROW_GAP = GUTTER
    private val GRID_COLS = 3
    /** At most this many items in a grid section, to keep the screen calm. */
    private val GRID_MAX = 9
    private val CARD_ZOOM = 1.12f // the glow marks the focus too, so a modest zoom is enough
    /** The app you are looking at (its content is in the panel). */
    private val TILE_ZOOM = 1.10f
    /** The app tile with focus: bigger, and with the glow. */
    private val TILE_FOCUS_ZOOM = 1.20f
    /** Items in the Home overview (round-robin over the channels of the tile apps). */
    private val MIX_MAX = 30
    private val TILE_W = 76
    private val TILE_H = 43
    /** Extra room right of the panel for the zoom of the last column. */
    private val ZOOM_ROOM = 6
    /** Height of the header band; title, clock, buttons (and the logo tile) are centred in it. Lots of air, for calm. */
    private val HEADER_H = 132
    private val EDGE = 32 // room for the focus zoom and its glow so nothing gets clipped

    /**
     * Every row has the same height: ROW_GAP/2 above and below the posters. A channel title lives inside the
     * space above its own row (bottom-aligned, close to the posters), so it adds no height and posters land on
     * the same spots whether an app shows rows or a grid.
     */
    private fun sectionHeader(text: String) = styled(TextView(this)).apply {
        this.text = text.uppercase(Locale("nl", "NL"))
        textSize = 8.5f
        letterSpacing = 0.1f
        setTextColor(0x66FFFFFF)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.BOTTOM
        includeFontPadding = false
        // sit just above where a zoomed poster reaches, so the title never moves and is never covered
        setPadding(dp(EDGE + 2), 0, 0, (dp(CARD_H) * (CARD_ZOOM - 1f) / 2f).toInt() + dp(1))
    }

    private fun newRow() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        clipChildren = false
        clipToPadding = false
        setPadding(dp(EDGE), dp(ROW_GAP / 2), dp(40), dp(ROW_GAP / 2))
        panelRows += this
    }

    /** Wraps a row (or its scroller) with an optional title laid over the row's top padding. */
    private fun section(content: View, title: String?): View {
        if (title == null) return content
        return FrameLayout(this).apply {
            clipChildren = false
            addView(content, FrameLayout.LayoutParams(-1, -2))
            addView(sectionHeader(title).apply { tag = "header" }, FrameLayout.LayoutParams(-1, dp(ROW_GAP / 2), Gravity.TOP))
        }
    }

    private fun addRow(title: String, cards: List<Card>, pkg: String? = null, key: String? = null) = panelStep {
        val row = newRow()
        val scroller = SlotScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            addView(row)
        }
        cards.forEach { c ->
            val card = makeCard(c)
            if (pkg != null && key != null) card.setOnLongClickListener { startRowMove(pkg, key); true }
            row.addView(card, LinearLayout.LayoutParams(dp(CARD_W), -2).apply { marginEnd = dp(GUTTER) })
        }
        panel.addView(section(scroller, title), LinearLayout.LayoutParams(-1, -2))
    }

    // ---------------------------------------------------------------- moving channel rows

    private class Section(val key: String, val title: String, val cards: List<Card>)

    private val CONTINUE_KEY = "__continue__"
    /** Keys of the rows in the panel, top to bottom. */
    private var panelSectionKeys: List<String> = emptyList()
    /** The row being moved: app package and row key. */
    private var movingRow: Pair<String, String>? = null

    private fun savedRowOrder(pkg: String): List<String> =
        prefs.getString("rows_$pkg", "")!!.split('\n').filter { it.isNotBlank() }

    private fun saveRowOrder(pkg: String, keys: List<String>) =
        prefs.edit().putString("rows_$pkg", keys.joinToString("\n")).apply()

    private fun startRowMove(pkg: String, key: String) {
        movingRow = pkg to key
        markMovingRow()
        showHint("▲ ▼ kanaal verplaatsen  ·  OK klaar")
    }

    /** Moves the row one place up or down, saves the order and keeps the focus on the moved row. */
    private fun moveRow(delta: Int) {
        val (pkg, key) = movingRow ?: return
        val keys = panelSectionKeys.toMutableList()
        val i = keys.indexOf(key)
        val j = i + delta
        if (i < 0 || j < 0 || j >= keys.size) return
        keys.removeAt(i)
        keys.add(j, key)
        saveRowOrder(pkg, keys)
        // while the rows are rebuilt the focused poster disappears for a moment; keep Android from handing focus
        // to an app tile (that would switch the app)
        tileColumn.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        switchBtn.isFocusable = false
        settingsBtn.isFocusable = false
        updateBtn.isFocusable = false
        renderPanel(pkg)
        panelRows.getOrNull(j)?.getChildAt(0)?.let { it.requestFocus(); scrollPanelToRowOf(it) }
        tileColumn.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        switchBtn.isFocusable = true
        settingsBtn.isFocusable = true
        updateBtn.isFocusable = true
        markMovingRow()
    }

    private fun endRowMove() {
        val (pkg, _) = movingRow ?: return
        movingRow = null
        markMovingRow()
        showTitle(labelOf(pkg))
    }

    /** The moving row's title turns amber, the other rows fade. */
    private fun markMovingRow() {
        val moving = movingRow?.second
        val index = if (moving == null) -1 else panelSectionKeys.indexOf(moving)
        for (i in 0 until panel.childCount) {
            val child = panel.getChildAt(i)
            child.alpha = if (moving == null || i == index) 1f else 0.4f
            (child.findViewWithTag<View>("header") as? TextView)?.setTextColor(
                if (i == index) 0xFFFFB46B.toInt() else 0x66FFFFFF)
        }
    }

    private fun makeCard(c: Card): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = true
            alpha = 0.9f
            forceHasOverlappingRendering(false)
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            clipChildren = false
        }
        val posterBox = FrameLayout(this).apply {
            background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(0xFF1E2033.toInt()) }
            rounded(this, 8)
        }
        card.setTag(R.id.glow, posterBox) // the glow hugs the (zoomed) poster, not the whole card
        val img = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; colorFilter = SOFT }
        posterBox.addView(img, FrameLayout.LayoutParams(-1, -1))
        // glass: a faint sheen over the top half
        posterBox.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x24FFFFFF, 0x00FFFFFF))
        }, FrameLayout.LayoutParams(-1, (dp(CARD_H) * 0.5f).toInt(), Gravity.TOP))
        val shade = View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.TRANSPARENT, 0x8C000000.toInt(), 0xD9000000.toInt(), 0xF2000000.toInt()))
        }
        posterBox.addView(shade, FrameLayout.LayoutParams(-1, (dp(CARD_H) * 0.62f).toInt(), Gravity.BOTTOM))
        val label = styled(TextView(this)).apply {
            text = c.title
            textSize = 12f
            setTextColor(0xD9FFFFFF.toInt())
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(dp(4).toFloat(), 0f, dp(1).toFloat(), 0xFF000000.toInt())
        }
        // stay on a poster for a moment and its full title scrolls by (the same as RavTube)
        val startMarquee = Runnable {
            if (!card.hasFocus()) return@Runnable
            // smooth scrolling text: no hinting (glyph widths snapped per pixel make it wobble), subpixel
            // positioning, and its own layer so it moves as one image
            label.paint.isSubpixelText = true
            if (Build.VERSION.SDK_INT >= 29) label.paint.hinting = android.graphics.Paint.HINTING_OFF
            label.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            label.ellipsize = TextUtils.TruncateAt.MARQUEE
            label.marqueeRepeatLimit = 2 // then it rests: a scrolling title redraws the screen on every frame
            label.isHorizontalFadingEdgeEnabled = true
            label.isSelected = true
        }
        posterBox.addView(label, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            setMargins(dp(12), 0, dp(12), dp(if (c.progress >= 0f) 12 else 10))
        })
        if (c.progress >= 0f) {
            val track = FrameLayout(this).apply { setBackgroundColor(0x66000000) }
            val bar = View(this).apply { setBackgroundColor(0xFFFFB46B.toInt()) }
            track.addView(bar, FrameLayout.LayoutParams((dp(CARD_W) * c.progress.coerceIn(0.02f, 1f)).toInt(), -1))
            posterBox.addView(track, FrameLayout.LayoutParams(-1, dp(3), Gravity.BOTTOM))
        }
        if (c.badge != null) {
            posterBox.addView(styled(TextView(this)).apply {
                text = c.badge
                textSize = 9f
                setTextColor(0xE6FFFFFF.toInt())
                setPadding(dp(5), dp(1), dp(5), dp(1))
                background = GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setColor(0x99000000.toInt()) }
            }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(dp(6), dp(6), 0, 0) })
        }
        card.addView(posterBox, LinearLayout.LayoutParams(dp(CARD_W), dp(CARD_H)))
        Images.load(this, c.poster, img, dp(CARD_W))
        posterBox.foreground = glassEdge()  // stays on when focused: the glass zooms with the poster
        card.setOnFocusChangeListener { _, has ->
            animateWash(card, img, if (has) 0f else 1f)
            posterBox.animate().scaleX(if (has) CARD_ZOOM else 1f).scaleY(if (has) CARD_ZOOM else 1f).setDuration(160).start()
            label.setTextColor(if (has) Color.WHITE else 0xD9FFFFFF.toInt())
            main.removeCallbacks(startMarquee)
            if (has) {
                main.postDelayed(startMarquee, 1000)
            } else {
                label.isSelected = false
                label.ellipsize = TextUtils.TruncateAt.END
                label.setLayerType(View.LAYER_TYPE_NONE, null)
            }
            if (has) {
                scrollPanelToRowOf(card)
                (card.parent?.parent as? SlotScrollView)?.let { sv ->
                    val row = card.parent as ViewGroup
                    val slot = dp(CARD_W + GUTTER)
                    val visible = maxOf(1, (sv.width - dp(EDGE) - dp(ZOOM_ROOM) + dp(GUTTER)) / slot)  // last card needs no gutter
                    val idx = row.indexOfChild(card)
                    // keep the selection in the middle column and slide the row underneath it, so the next
                    // poster is already in view; only at the end of the row does the selection move right
                    val first = (idx - visible / 2).coerceIn(0, maxOf(0, row.childCount - visible))
                    sv.glide.to((first * slot).coerceIn(0, maxOf(0, row.width - sv.width)))
                }
            }
        }
        card.setOnClickListener { c.onClick() }
        card.setOnKeyListener { v, code, ev ->
            val isOk = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
            if (swallowOkUp && isOk && ev.action == KeyEvent.ACTION_UP) { swallowOkUp = false; return@setOnKeyListener true }
            if (movingRow != null) {
                // the release of the long press itself: let the view clear its pressed state (no click)
                if (isOk && ev.action == KeyEvent.ACTION_UP) return@setOnKeyListener false
                if (ev.action == KeyEvent.ACTION_DOWN) when (code) {
                    KeyEvent.KEYCODE_DPAD_UP -> moveRow(-1)
                    KeyEvent.KEYCODE_DPAD_DOWN -> moveRow(1)
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER ->
                        if (ev.repeatCount == 0) { endRowMove(); swallowOkUp = true }
                }
                return@setOnKeyListener code != KeyEvent.KEYCODE_HOME && code != KeyEvent.KEYCODE_BACK
            }
            ev.action == KeyEvent.ACTION_DOWN && panelNav(v, code)
        }
        return card
    }

    /**
     * Explicit D-pad moves inside the panel, so focus never wanders off to another area:
     * left/right wrap within a row (left on the first item goes back to the app list),
     * down wraps from the last row to the first, up from the first row goes to the buttons.
     */
    private fun panelNav(v: View, code: Int): Boolean {
        val row = v.parent as? LinearLayout ?: return false
        val r = panelRows.indexOf(row)
        if (r < 0) return false
        val idx = row.indexOfChild(v)
        val n = row.childCount
        fun focusIn(target: LinearLayout, i: Int) {
            val t = target.getChildAt(i.coerceIn(0, target.childCount - 1)) ?: return
            if (i == 0) (target.parent as? SlotScrollView)?.glide?.to(0)
            t.requestFocus()
        }
        when (code) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> focusIn(row, (idx + 1) % n)
            KeyEvent.KEYCODE_DPAD_LEFT -> if (idx == 0) selectedTile()?.requestFocus() else focusIn(row, idx - 1)
            KeyEvent.KEYCODE_DPAD_DOWN -> focusIn(panelRows[(r + 1) % panelRows.size], idx)
            KeyEvent.KEYCODE_DPAD_UP -> if (r == 0) switchBtn.requestFocus() else focusIn(panelRows[r - 1], idx)
            else -> return false
        }
        return true
    }

    /** Scrolls the panel so the focused item's row block (title included) sits at the top. */
    private fun scrollPanelToRowOf(item: View) {
        var child: View = item
        while (child.parent != null && child.parent !== panel) child = child.parent as? View ?: return
        if (panel.indexOfChild(child) < 0) return
        panelScroll.post { panelScroll.glide.to((child.top - panel.paddingTop).coerceIn(0, maxScrollY(panelScroll))) }
    }

    private fun addDrawer(list: List<App>, title: String?) {
        list.chunked(6).forEachIndexed { i, chunk -> panelStep {
            val row = newRow()
            chunk.forEach { app ->
                row.addView(makeDrawerItem(app), LinearLayout.LayoutParams(dp(TILE_W), dp(TILE_H)).apply { marginEnd = dp(16) })
            }
            panel.addView(section(row, if (i == 0) title else null), LinearLayout.LayoutParams(-1, -2))
        } }
    }

    private fun makeDrawerItem(app: App): View {
        val v = makeTile(app)
        v.alpha = 0.9f
        // A drawer item must not change the selected app when focused, so replace the tile listeners.
        v.setOnFocusChangeListener { view, has ->
            view.foreground = null
            view.animate().scaleX(if (has) TILE_ZOOM else 1f).scaleY(if (has) TILE_ZOOM else 1f).setDuration(160).start()
            view.alpha = if (has) 1f else 0.9f
            if (has) scrollPanelToRowOf(view)
        }
        v.setOnKeyListener { view, code, ev -> ev.action == KeyEvent.ACTION_DOWN && panelNav(view, code) }
        val check = TextView(this).apply {
            text = "✓"
            textSize = 10f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xCC000000.toInt()) }
            visibility = if (isListed(app.pkg)) View.VISIBLE else View.GONE
        }
        (v as FrameLayout).addView(check, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(3), dp(3), 0) })
        v.setOnLongClickListener {
            val listed = !isListed(app.pkg)
            setListed(app.pkg, listed)
            check.visibility = if (listed) View.VISIBLE else View.GONE
            buildTiles(takeFocus = false)
            flash(if (listed) "${app.label} staat in je lijst" else "${app.label} uit je lijst gehaald")
            true
        }
        v.setOnClickListener { launchApp(app.pkg) }
        return v
    }

    private fun labelOf(pkg: String) = when (pkg) { ALL_APPS -> "Alle apps"; HOME -> "Home"; else -> apps.firstOrNull { it.pkg == pkg }?.label ?: "" }

    /** The app name, in the big title style. */
    private fun showTitle(text: CharSequence) {
        appTitle.textSize = 30f
        appTitle.alpha = 1f
        appTitle.text = text
    }

    /** A hint or note in the title's place: small and quiet. */
    private fun showHint(text: CharSequence) {
        appTitle.textSize = 15f
        appTitle.alpha = 0.7f
        appTitle.text = text
    }

    // ---------------------------------------------------------------- fonts
    // Easter egg: hold OK on the settings button to switch to the next font. The choice is saved.

    private fun styled(tv: TextView): TextView { Fonts.apply(this, tv); return tv }

    private fun nextFont() {
        val fonts = Fonts.LIST
        val i = (prefs.getInt(Fonts.PREF, 0) + 1) % fonts.size
        prefs.edit().putInt(Fonts.PREF, i).apply()
        styled(appTitle); styled(clock); styled(idleClock)
        selectedPkg?.let { renderPanel(it) }
        flash("Lettertype ${i + 1}/${fonts.size}: ${fonts[i].name}")
    }

    private fun applyFont() {
        styled(appTitle); styled(clock); styled(idleClock)
    }


    /** Shows a short note in the header, then the title again. */
    private fun flash(note: String) {
        showHint(note)
        main.postDelayed({ if (appTitle.text == note) showTitle(selectedPkg?.let { labelOf(it) } ?: "") }, 2000)
    }

    // ---------------------------------------------------------------- launching

    private fun launchApp(pkg: String) {
        val pm = packageManager
        val intent = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
        if (intent == null) { Log.w(TAG, "no launch intent for $pkg"); return }
        try { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); tidyOthers(pkg) } catch (e: Exception) { Log.w(TAG, "launch $pkg", e) }
    }

    /**
     * Starting an app: the other apps' leftover background processes go (Amazon, Videoland, RavTube kept hundreds of
     * MB after use, and the 2.8 GB TV swapped). Android only ends processes that are truly in the background: an app
     * playing music, or holding a service, keeps running. RavCast stays: it waits for casts from the phone.
     */
    private fun tidyOthers(launched: String) {
        val others = apps.map { it.pkg }.filter { it != launched && it != packageName && it !in KEEP_RUNNING }
        io.execute {
            val am = getSystemService(ActivityManager::class.java) ?: return@execute
            for (p in others) try { am.killBackgroundProcesses(p) } catch (e: Exception) { Log.w(TAG, "tidy $p", e) }
        }
    }

    /** Opens a program's intent_uri; falls back to just opening the app. */
    private fun launchUri(uri: String?, pkg: String) {
        if (uri.isNullOrBlank()) { launchApp(pkg); return }
        try {
            val intent = if (uri.startsWith("intent:") || uri.contains("#Intent;")) {
                Intent.parseUri(uri, Intent.URI_INTENT_SCHEME).apply { selector = null }
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse(uri))
            }
            if (intent.`package` == null && intent.component == null) intent.setPackage(pkg)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            tidyOthers(pkg)
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "no activity for $uri", e); launchApp(pkg)
        } catch (e: Exception) {
            Log.w(TAG, "bad intent $uri", e); launchApp(pkg)
        }
    }

    private fun openSwitch() {
        val uri = TvContract.buildChannelUriForPassthroughInput(SWITCH_INPUT)
        val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            try { startActivity(intent.setPackage("org.droidtv.playtv")) } catch (e2: Exception) { Log.w(TAG, "switch input", e2) }
        }
    }

    private fun openSettings() {
        try {
            startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { Log.w(TAG, "settings", e) }
    }

    @Suppress("unused")
    private fun isInstalled(pkg: String) = try { packageManager.getPackageInfo(pkg, 0); true } catch (e: PackageManager.NameNotFoundException) { false }
}

/**
 * Scroll motion that follows a moving target: a critically damped spring. A new target while it is still
 * moving bends the motion toward it and keeps its speed, instead of restarting from zero like smoothScrollTo,
 * so fast repeated presses give one continuous glide with a natural run-out.
 */
class Glide(private val view: View, private val horizontal: Boolean) : android.view.Choreographer.FrameCallback {
    private var pos = 0f
    private var vel = 0f
    private var target = 0f
    private var last = 0L
    private var running = false
    /** Spring stiffness: settles in roughly 300 ms. */
    private val omega = 22f

    private fun current() = (if (horizontal) view.scrollX else view.scrollY).toFloat()
    private fun apply(v: Int) = if (horizontal) view.scrollTo(v, view.scrollY) else view.scrollTo(view.scrollX, v)

    fun to(value: Int) {
        target = value.toFloat()
        if (!running) {
            pos = current(); vel = 0f; last = 0L; running = true
            android.view.Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun jump(value: Int) {
        stop(); apply(value)
    }

    fun stop() {
        if (running) android.view.Choreographer.getInstance().removeFrameCallback(this)
        running = false; vel = 0f
    }

    override fun doFrame(now: Long) {
        if (!running) return
        val dt = if (last == 0L) 1f / 60f else ((now - last) / 1e9f).coerceIn(0.001f, 0.05f)
        last = now
        // a few sub-steps of semi-implicit Euler for a stable critically damped spring
        val steps = 4
        val h = dt / steps
        repeat(steps) {
            val acc = omega * omega * (target - pos) - 2f * omega * vel
            vel += acc * h
            pos += vel * h
        }
        apply(Math.round(pos))
        if (kotlin.math.abs(target - pos) < 0.5f && kotlin.math.abs(vel) < 5f) {
            apply(Math.round(target)); running = false; return
        }
        android.view.Choreographer.getInstance().postFrameCallback(this)
    }
}

/** HorizontalScrollView that never scrolls by itself on focus; the activity glides it in whole card slots. */
class SlotScrollView(ctx: android.content.Context) : HorizontalScrollView(ctx) {
    val glide = Glide(this, horizontal = true)
    override fun computeScrollDeltaToGetChildRectOnScreen(rect: android.graphics.Rect?): Int = 0
}

/** Vertical ScrollView that never scrolls by itself on focus; the activity glides it. */
class GlideScrollView(ctx: android.content.Context) : ScrollView(ctx) {
    val glide = Glide(this, horizontal = false)
    override fun computeScrollDeltaToGetChildRectOnScreen(rect: android.graphics.Rect?): Int = 0
}

/**
 * A very light amber glow behind the focused poster or tile (the same as RavTube). One view for the whole
 * screen: it follows the focused element's position, zoom and scroll on every frame.
 */
class GlowView(ctx: android.content.Context) : View(ctx) {
    private val density = resources.displayMetrics.density
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x8CFFB46B.toInt()
        maskFilter = android.graphics.BlurMaskFilter(8 * density, android.graphics.BlurMaskFilter.Blur.NORMAL)
    }
    private val rect = android.graphics.RectF()
    private val loc = IntArray(2)
    private val own = IntArray(2)
    private val visible = android.graphics.Rect()
    /** Where the glow may show: the same area that clips the target (e.g. the scrolling panel under the header). */
    private val clip = android.graphics.RectF()
    private val clipLoc = IntArray(2)

    fun follow(target: View?) {
        var l = 0f; var t = 0f; var r = 0f; var b = 0f
        var cl = 0f; var ct = 0f; var cr = width.toFloat(); var cb = height.toFloat()
        if (target != null && target.isShown && target.width > 0 && target.getGlobalVisibleRect(visible)) {
            target.getLocationInWindow(loc) // includes the zoom: the scaled top-left
            getLocationInWindow(own)
            val pad = 1 * density
            l = loc[0] - own[0] - pad
            t = loc[1] - own[1] - pad
            r = l + target.width * target.scaleX + 2 * pad
            b = t + target.height * target.scaleY + 2 * pad
            clipAncestor(target)?.let { a ->
                a.getLocationInWindow(clipLoc)
                cl = (clipLoc[0] - own[0]).toFloat()
                ct = (clipLoc[1] - own[1]).toFloat()
                cr = cl + a.width
                cb = ct + a.height
            }
        }
        if (rect.left != l || rect.top != t || rect.right != r || rect.bottom != b ||
            clip.left != cl || clip.top != ct || clip.right != cr || clip.bottom != cb) {
            rect.set(l, t, r, b)
            clip.set(cl, ct, cr, cb)
            invalidate()
        }
    }

    /** The nearest scroll view that clips its content, so the glow is cut off exactly where its poster is. */
    private fun clipAncestor(v: View): View? {
        var p = v.parent
        while (p is View) {
            if (p is android.widget.ScrollView && p.clipChildren) return p
            p = p.parent
        }
        return null
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        if (rect.width() <= 0) return
        canvas.save()
        canvas.clipRect(clip)
        canvas.drawRoundRect(rect, 9 * density, 9 * density, paint)
        canvas.restore()
    }
}
