package com.yogi.tvlauncher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors

/**
 * The TV home screen: clocks (English and Nepali) on top, then rows of big app tiles.
 * Everything works with the remote's arrows, OK and BACK; BACK never leaves the launcher.
 */
class HomeActivity : Activity() {

    companion object {
        const val ROW_INPUT = -1
        const val ROW_RECENT = 0
        const val ROW_FAV = 1
        const val ROW_TV = 2
        const val ROW_OTHER = 3
        const val ROW_ALL = 4
        const val ROW_PICK = 5

        const val MODE_NONE = 0
        const val MODE_ALL = 1
        const val MODE_PICK = 2
        const val MODE_SETTINGS = 3

        val BGS = listOf(
            "Night" to intArrayOf(0xFF0F1226.toInt(), 0xFF2B1846.toInt()),
            "Ocean" to intArrayOf(0xFF06233A.toInt(), 0xFF0B4F6C.toInt()),
            "Forest" to intArrayOf(0xFF0B2117.toInt(), 0xFF1F4D33.toInt()),
            "Sunset" to intArrayOf(0xFF2A0F1F.toInt(), 0xFF7A2E1C.toInt()),
            "Himal" to intArrayOf(0xFF101C2C.toInt(), 0xFF3B5470.toInt()),
            "Black" to intArrayOf(0xFF000000.toInt(), 0xFF141414.toInt()),
        )
        val SIZES = listOf("Small", "Medium", "Large")
        val WIDTHS = intArrayOf(200, 240, 290)
        val IDLE = intArrayOf(0, 2, 5, 10)
    }

    private val pool = Executors.newSingleThreadExecutor()
    private lateinit var root: FrameLayout
    private lateinit var home: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var rows: LinearLayout
    private lateinit var enTime: TextView
    private lateinit var enAmPm: TextView
    private lateinit var enDate: TextView
    private lateinit var npTime: TextView
    private lateinit var npPart: TextView
    private lateinit var npDate: TextView
    private lateinit var net: TextView
    private lateinit var enFree: TextView
    private lateinit var npFest: TextView

    private var overlay: View? = null
    private var overlayMode = MODE_NONE
    private var moving: Tile? = null
    private var dialog: AlertDialog? = null
    private var homeView: View? = null
    private var homeKey: Pair<Int, String?>? = null
    private var firstBuild = true
    private var resumed = false
    private var ticking = false
    private val ui = Handler(Looper.getMainLooper())
    private var idle: LinearLayout? = null
    private var swallow = false
    private var builtRecent: List<String> = emptyList()
    private var festBusy = false
    private var startChecked = false
    private val idleRun = Runnable { showIdle() }
    private var startRun: Runnable? = null

    private val tickRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            updateClock()
            if (i.action == ConnectivityManager.CONNECTIVITY_ACTION) updateNet()
        }
    }

    private val pkgRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            ArtCache.forget(i.data?.schemeSpecificPart)
            reload()
        }
    }

    // ------------------------------------------------------------------ life

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Store.init(this)
        root = FrameLayout(this)
        home = vbox().apply { setPadding(dp(34), dp(22), dp(34), 0) } // overscan-safe margins
        home.addView(topBar())
        rows = vbox().apply { clipChildren = false; clipToPadding = false }
        scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            setPadding(0, 0, 0, dp(40))
            addView(rows, FrameLayout.LayoutParams(MATCH, WRAP))
        }
        home.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        root.addView(home, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)
        applyBackground()
        updateClock()
        updateNet()
        if (Apps.list.isNotEmpty()) buildRows()
        reload()
        listen(pkgRx, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        })
    }

    override fun onStart() {
        super.onStart()
        listen(tickRx, IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(ConnectivityManager.CONNECTIVITY_ACTION)
        })
        ticking = true
        updateClock()
        updateNet()
        updateStorage()
        if (Apps.list.isNotEmpty() && Store.list("recent") != builtRecent) buildRows()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        updateClock()
        armIdle()
    }

    override fun onPause() {
        resumed = false
        ui.removeCallbacks(idleRun)
        cancelStart()
        hideIdle()
        super.onPause()
    }

    override fun onStop() {
        if (ticking) try { unregisterReceiver(tickRx) } catch (_: Exception) {}
        ticking = false
        super.onStop()
    }

    override fun onDestroy() {
        try { unregisterReceiver(pkgRx) } catch (_: Exception) {}
        dialog?.dismiss()
        pool.shutdown()
        super.onDestroy()
    }

    /** HOME pressed: if we were already showing, go back to the start of the home screen. */
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (!resumed) return
        hideIdle()
        dialog?.dismiss()
        endMove()
        closeOverlay()
        focusFirst()
    }

    @Deprecated("BACK is handled here so it never leaves the launcher")
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        when {
            moving != null -> endMove()
            overlay != null -> closeOverlay()
            else -> focusFirst()
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun listen(r: BroadcastReceiver, f: IntentFilter) {
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(r, f, Context.RECEIVER_EXPORTED) else registerReceiver(r, f)
    }

    private fun reload() {
        val app = applicationContext
        try {
            pool.execute {
                val list = Apps.load(app)
                Inputs.load(app)
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    firstRunFavourites(list)
                    buildRows()
                    refreshOverlay()
                    startUpApp()
                }
            }
        } catch (_: Exception) {}
    }

    // ------------------------------------------------------------------ start-up app

    /** Once after the TV restarts, open the app chosen with "Open when TV starts". Any key cancels. */
    private fun startUpApp() {
        if (startChecked) return
        startChecked = true
        val up = SystemClock.elapsedRealtime()
        val bootedAt = ((System.currentTimeMillis() - up) / 1000).toInt()
        val boot = if (Build.VERSION.SDK_INT >= 24) Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, bootedAt) else bootedAt
        val seen = Store.int("boot", -1)
        Store.setInt("boot", boot)
        val a = Apps.find(Store.str("startup")) ?: return
        if (seen == boot || up > 5 * 60_000 || !resumed || !intent.hasCategory(Intent.CATEGORY_HOME)) return
        toast("Opening ${a.label}… press any key to stay here")
        val run = Runnable { startRun = null; if (resumed) Apps.launch(this, a) }
        startRun = run
        ui.postDelayed(run, 2500)
    }

    private fun cancelStart() {
        startRun?.let { ui.removeCallbacks(it) }
        startRun = null
    }

    // ------------------------------------------------------------------ idle clock and number keys

    override fun onUserInteraction() {
        super.onUserInteraction()
        cancelStart()
        armIdle()
    }

    private fun armIdle() {
        ui.removeCallbacks(idleRun)
        val min = IDLE[Store.int("idle", 2).coerceIn(0, IDLE.size - 1)]
        if (min > 0 && resumed) ui.postDelayed(idleRun, min * 60_000L)
    }

    /** A dim clock on black that moves every minute, so a TV left on the home screen does not burn in. */
    private fun showIdle() {
        if (!resumed || idle != null) return
        if (dialog?.isShowing == true || moving != null) { armIdle(); return }
        val box = vbox().apply { setBackgroundColor(Color.BLACK); isClickable = true }
        box.addView(label("", 64f, 0xFFB8B2C8.toInt(), true).lin(WRAP, WRAP))
        box.addView(label("", 24f, 0xFF8E889E.toInt()).lin(WRAP, WRAP))
        box.addView(label("", 24f, 0xFFB5751C.toInt()).lin(WRAP, WRAP, t = dp(6)))
        idle = box
        root.addView(box, FrameLayout.LayoutParams(MATCH, MATCH))
        // tiles are raised, so the clock must be raised more to cover them
        box.translationZ = dpf(40f)
        updateIdle()
    }

    private fun updateIdle() {
        val box = idle ?: return
        (box.getChildAt(0) as TextView).text = "${enTime.text} ${enAmPm.text}".trim()
        (box.getChildAt(1) as TextView).text = enDate.text
        (box.getChildAt(2) as TextView).text = npDate.text
        val spots = intArrayOf(Gravity.TOP or Gravity.START, Gravity.CENTER, Gravity.BOTTOM or Gravity.END,
            Gravity.TOP or Gravity.END, Gravity.BOTTOM or Gravity.START)
        box.gravity = spots[((System.currentTimeMillis() / 60_000) % spots.size).toInt()]
        box.setPadding(dp(60), dp(40), dp(60), dp(40))
    }

    private fun hideIdle() {
        idle?.let { root.removeView(it) }
        idle = null
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        // the key that wakes the idle clock does nothing else
        if (idle != null && down) {
            onUserInteraction()
            hideIdle()
            swallow = true
            return true
        }
        if (swallow) {
            if (down && e.repeatCount == 0) swallow = false
            else {
                if (!down) swallow = false
                return true
            }
        }
        // number keys 1-9 open the favourites
        val n = when (e.keyCode) {
            in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> e.keyCode - KeyEvent.KEYCODE_1
            in KeyEvent.KEYCODE_NUMPAD_1..KeyEvent.KEYCODE_NUMPAD_9 -> e.keyCode - KeyEvent.KEYCODE_NUMPAD_1
            else -> -1
        }
        if (n >= 0 && overlay == null && moving == null) {
            if (down && e.repeatCount == 0) {
                onUserInteraction()
                favourites().getOrNull(n)?.let { Apps.launch(this, it) }
            }
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (idle != null) {
            if (e.action == MotionEvent.ACTION_UP) { hideIdle(); armIdle() }
            return true
        }
        return super.dispatchTouchEvent(e)
    }

    private fun favourites(): List<App> = Store.list("fav").mapNotNull { Apps.find(it) }

    /** The very first time, put the first few TV apps in Favourites. */
    private fun firstRunFavourites(list: List<App>) {
        if (Store.bool("fav_init", false) || list.isEmpty()) return
        val start = list.filter { it.tv }.ifEmpty { list }.take(6).map { it.pkg }
        Store.setList("fav", start)
        Store.setBool("fav_init", true)
    }

    // ------------------------------------------------------------------ top bar

    private fun topBar(): View {
        val narrow = resources.configuration.screenWidthDp < 840
        val big = if (narrow) 30f else 40f
        val small = if (narrow) 13f else 15f
        val bar = hbox().apply { clipChildren = false; clipToPadding = false; setPadding(dp(14), 0, 0, dp(4)) }

        fun clock(time: TextView, part: TextView, date: TextView, extra: TextView): LinearLayout {
            val box = vbox().apply {
                background = rounded(C.GLASS, dpf(18f))
                setPadding(dp(20), dp(8), dp(22), dp(10))
            }
            val line = hbox().apply { gravity = Gravity.BOTTOM }
            line.addView(time)
            line.addView(part.lin(WRAP, WRAP, l = dp(6), b = dp(if (narrow) 5 else 8)))
            box.addView(line)
            box.addView(date)
            extra.oneLine().maxWidth = dp(if (narrow) 190 else 250)
            box.addView(extra.lin(WRAP, WRAP))
            return box
        }
        enTime = label("", big, C.TEXT, true)
        enAmPm = label("", small + 2, C.SUB, true)
        enDate = label("", small, C.SUB)
        npTime = label("", big, C.TEXT, true)
        npPart = label("", small + 2, C.ACCENT, true)
        npDate = label("", small + 2, C.SUB)
        enFree = label("", small - 1, C.SUB)
        npFest = label("", small, C.ACCENT)
        bar.addView(clock(enTime, enAmPm, enDate, enFree).lin(WRAP, WRAP, r = dp(14)))
        bar.addView(clock(npTime, npPart, npDate, npFest).lin(WRAP, WRAP))
        bar.addView(View(this).lin(0, 1, 1f))

        net = tvButton("●", size = small) {
            go(Intent(Settings.ACTION_WIFI_SETTINGS), Intent(Settings.ACTION_WIRELESS_SETTINGS), Intent(Settings.ACTION_SETTINGS))
        }
        bar.addView(net.lin(WRAP, WRAP, r = dp(12)))
        bar.addView(tvButton("▦  Apps", size = small) { openAll(false) }.lin(WRAP, WRAP, r = dp(12)))
        bar.addView(tvButton("⚙", size = small + 3) { openSettings() }.lin(WRAP, WRAP))
        return bar
    }

    private fun updateClock() {
        if (!::enTime.isInitialized) return
        val h24 = Store.bool("h24", false)
        val now = Date()
        enTime.text = SimpleDateFormat(if (h24) "HH:mm" else "h:mm", Locale.ENGLISH).format(now)
        enAmPm.text = if (h24) "" else SimpleDateFormat("a", Locale.ENGLISH).format(now)
        enDate.text = SimpleDateFormat("EEEE, d MMMM yyyy", Locale.ENGLISH).format(now)

        // Nepali clock: Nepal time, Devanagari digits, Bikram Sambat date
        val c = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kathmandu"))
        val h = c.get(Calendar.HOUR_OF_DAY)
        val m = c.get(Calendar.MINUTE)
        val hh = if (h24) h else (h % 12).let { if (it == 0) 12 else it }
        npTime.text = npDigits((if (h24) "%02d:%02d" else "%d:%02d").format(Locale.US, hh, m))
        npPart.text = when (h) {
            in 4..11 -> "बिहान"
            in 12..16 -> "दिउँसो"
            in 17..19 -> "साँझ"
            else -> "राति"
        }
        val day = Bs.todayEpoch()
        val bs = Bs.fromEpoch(day)
        npDate.text = if (bs == null) Bs.DAYS_NP[Bs.weekday(day)]
        else npDigits("${bs.y}") + " " + Bs.MONTHS_NP[bs.m - 1] + " " + npDigits("${bs.d}") + ", " + Bs.DAYS_NP[Bs.weekday(day)]
        updateFestival(day)
        updateIdle()
    }

    /** Today's festival, or how many days to the next one. Worked out once a day, off the main thread. */
    private fun updateFestival(day: Long) {
        val saved = Store.str("fest")
        if (saved.startsWith("$day|")) {
            npFest.text = saved.substringAfter('|')
            return
        }
        if (festBusy) return
        festBusy = true
        Thread {
            val text = try {
                val next = Patro.upcoming(day, 1).firstOrNull()
                val f = next?.fests?.let { l -> l.firstOrNull { it.holiday } ?: l.firstOrNull() }
                when {
                    next == null || f == null -> ""
                    next.day == day -> "आज: ${f.np}"
                    next.day == day + 1 -> "भोलि: ${f.np}"
                    else -> "${npDigits("${next.day - day}")} दिनमा: ${f.np}"
                }
            } catch (_: Throwable) { "" }
            Patro.reset() // the year table is not needed any more
            ui.post {
                Store.setStr("fest", "$day|$text")
                festBusy = false
                npFest.text = text
            }
        }.apply { priority = Thread.MIN_PRIORITY }.start()
    }

    private fun updateStorage() {
        val free = try { StatFs(Environment.getDataDirectory().path).availableBytes } catch (_: Exception) { return }
        val gb = free / 1e9
        enFree.text = if (gb < 1) "Storage low: ${free / 1_000_000} MB free" else "%.1f GB free".format(Locale.US, gb)
        enFree.setTextColor(if (gb < 1) C.RED else C.SUB)
    }

    private fun updateNet() {
        if (!::net.isInitialized) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        @Suppress("DEPRECATION")
        val ni = try { cm?.activeNetworkInfo } catch (_: Exception) { null }
        @Suppress("DEPRECATION")
        val on = ni != null && ni.isConnected
        @Suppress("DEPRECATION")
        val name = when {
            !on -> "Offline"
            ni!!.type == ConnectivityManager.TYPE_ETHERNET -> "Ethernet"
            ni.type == ConnectivityManager.TYPE_WIFI -> "Wi-Fi"
            ni.type == ConnectivityManager.TYPE_MOBILE -> "Mobile"
            else -> "Online"
        }
        val s = SpannableString("●  $name")
        s.setSpan(ForegroundColorSpan(if (on) C.GREEN else C.RED), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        net.text = s
    }

    private fun applyBackground() {
        val i = Store.int("bg", 0)
        if (i >= BGS.size) {
            window.setFormat(PixelFormat.TRANSLUCENT)
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            root.background = ColorDrawable(0x55000000)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
            root.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, BGS[i].second)
        }
    }

    // ------------------------------------------------------------------ rows

    private fun tileW(): Int = dp(WIDTHS[Store.int("size", 1).coerceIn(0, 2)])

    private fun buildRows() {
        val cur = currentFocus as? Tile
        val key = if (cur != null && cur.row <= ROW_OTHER) cur.row to cur.app?.pkg else null
        val focusHome = overlay == null && (firstBuild || key != null || currentFocus == null)
        firstBuild = false
        moving = null
        rows.removeAllViews()

        val w = tileW()
        val h = w * 9 / 16
        val hidden = Store.list("hidden").toSet()
        val favs = favourites()
        val favLine = addRow("★  Favourites", ROW_FAV, favs, w, h)
        val add = Tile(this, null, ROW_FAV, w, h, if (favs.isEmpty()) "Add favourites" else "Add / remove", "＋")
        add.setOnClickListener { openAll(true) }
        favLine.addView(add)

        builtRecent = Store.list("recent")
        val recent = builtRecent.filter { it !in hidden }.mapNotNull { Apps.find(it) }.take(8)
        if (recent.isNotEmpty() && Store.bool("show_recent", true)) addRow("Recently used", ROW_RECENT, recent, w, h)

        val tv = Apps.list.filter { it.tv && it.pkg !in hidden }
        val other = Apps.list.filter { !it.tv && it.pkg !in hidden }
        if (tv.isNotEmpty()) addRow("TV apps", ROW_TV, tv, w, h)
        if (other.isNotEmpty() && (tv.isEmpty() || Store.bool("show_other", true)))
            addRow(if (tv.isEmpty()) "Apps" else "Phone apps", ROW_OTHER, other, w, h)
        if (Inputs.list.isNotEmpty()) {
            val line = addRow("TV inputs", ROW_INPUT, emptyList(), w, h)
            for (inp in Inputs.list) {
                val t = Tile(this, null, ROW_INPUT, w, h, inp.label, inp.glyph)
                t.setOnClickListener { go(Intent(Intent.ACTION_VIEW, inp.uri)) }
                line.addView(t)
            }
        }
        if (Apps.list.isEmpty()) rows.addView(label("Loading apps…", 16f, C.SUB).lin(l = dp(6), t = dp(10)))

        if (focusHome) {
            val t = key?.let { findTile(it.first, it.second) }
            if (t == null || !t.requestFocus()) focusFirst()
        }
    }

    private fun addRow(title: String, id: Int, list: List<App>, w: Int, h: Int): LinearLayout {
        rows.addView(label(title, 19f, C.SUB, true).lin(l = dp(16), t = dp(10)))
        val line = hbox().apply { clipChildren = false; clipToPadding = false }
        val hs = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            setPadding(dp(14), dp(14), dp(40), dp(16))
            addView(line)
        }
        rows.addView(hs, LinearLayout.LayoutParams(MATCH, WRAP))
        for (a in list) line.addView(appTile(a, id, w, h, emptySet(), emptySet()))
        return line
    }

    private fun appTile(a: App, row: Int, w: Int, h: Int, favs: Set<String>, hidden: Set<String>): Tile {
        val t = Tile(this, a, row, w, h)
        if (row == ROW_PICK) t.setStar(a.pkg in favs)
        if ((row == ROW_ALL || row == ROW_PICK) && a.pkg in hidden) t.alpha = 0.45f
        t.setOnClickListener { click(t) }
        t.setOnLongClickListener { menu(t); true }
        t.setOnKeyListener { _, code, e -> tileKey(t, code, e) }
        return t
    }

    private fun homeTiles(): List<Tile> {
        val out = ArrayList<Tile>()
        for (i in 0 until rows.childCount) {
            val hs = rows.getChildAt(i) as? HorizontalScrollView ?: continue
            val line = hs.getChildAt(0) as? LinearLayout ?: continue
            for (j in 0 until line.childCount) (line.getChildAt(j) as? Tile)?.let { out.add(it) }
        }
        return out
    }

    private fun findTile(row: Int, pkg: String?): Tile? = homeTiles().firstOrNull { it.row == row && it.app?.pkg == pkg }

    private fun focusFirst() {
        if (overlay != null) return
        scroll.scrollTo(0, 0)
        homeTiles().firstOrNull()?.let { t ->
            t.requestFocus()
            (t.parent?.parent as? HorizontalScrollView)?.scrollTo(0, 0)
        }
    }

    private fun click(t: Tile) {
        val a = t.app ?: return
        when {
            t.moving -> endMove()
            t.row == ROW_PICK -> {
                val favs = Store.list("fav")
                if (a.pkg in favs) favs.remove(a.pkg) else favs.add(a.pkg)
                Store.setList("fav", favs)
                t.setStar(a.pkg in favs)
                buildRows()
            }
            else -> Apps.launch(this, a)
        }
    }

    private fun tileKey(t: Tile, code: Int, e: KeyEvent): Boolean {
        if (t.moving) {
            // while moving: ◀ ▶ move the tile, OK or BACK finish; nothing else leaves the tile
            if (e.action != KeyEvent.ACTION_DOWN) return true
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> shift(t, -1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> shift(t, 1)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> if (e.repeatCount == 0) endMove()
                KeyEvent.KEYCODE_HOME -> return false
            }
            return true
        }
        if (code == KeyEvent.KEYCODE_MENU) {
            if (e.action == KeyEvent.ACTION_UP) menu(t)
            return true
        }
        return false
    }

    // ------------------------------------------------------------------ favourites: move and menu

    private fun startMove(t: Tile) {
        endMove()
        moving = t
        t.setMoving(true)
        t.requestFocus()
        toast("◀ ▶ to move · OK when done")
    }

    private fun endMove() {
        moving?.setMoving(false)
        moving = null
    }

    private fun shift(t: Tile, dir: Int) {
        val line = t.parent as? LinearLayout ?: return
        val shown = (0 until line.childCount).map { line.getChildAt(it) }.filterIsInstance<Tile>().filter { it.app != null }
        val i = line.indexOfChild(t)
        val j = i + dir
        if (j < 0 || j >= shown.size) return
        val other = line.getChildAt(j)
        line.removeViewAt(j)
        line.addView(other, i)
        // save the new order (apps that are not installed now keep their place at the end)
        val order = (0 until line.childCount).mapNotNull { (line.getChildAt(it) as? Tile)?.app?.pkg }
        val missing = Store.list("fav").filter { it !in order }
        Store.setList("fav", order + missing)
        t.post { t.requestRectangleOnScreen(Rect(-dp(30), 0, t.width + dp(30), t.height), false) }
    }

    private fun moveTo(pkg: String, at: Int) {
        val order = favourites().map { it.pkg }.filter { it != pkg }.toMutableList()
        order.add(at.coerceIn(0, order.size), pkg)
        Store.setList("fav", order + Store.list("fav").filter { it !in order })
        refresh()
    }

    private fun menu(t: Tile) {
        val a = t.app ?: return
        if (t.moving) return
        val favs = Store.list("fav")
        val hidden = Store.list("hidden")
        val items = ArrayList<Pair<String, () -> Unit>>()
        if (t.row == ROW_FAV) {
            val at = favourites().indexOfFirst { it.pkg == a.pkg }
            if (t.isInTouchMode) {
                // no arrows on a touch screen
                if (at > 0) items.add(Pair("Move left", { moveTo(a.pkg, at - 1) }))
                if (at < favourites().size - 1) items.add(Pair("Move right", { moveTo(a.pkg, at + 1) }))
            } else items.add(Pair("Move", { startMove(t) }))
            if (at > 0) items.add(Pair("Move to first", { moveTo(a.pkg, 0) }))
        }
        if (t.row == ROW_RECENT) items.add(Pair("Remove from Recently used", {
            Store.setList("recent", Store.list("recent").filter { it != a.pkg }); refresh()
        }))
        if (a.pkg in favs) items.add(Pair("Remove from Favourites", {
            favs.remove(a.pkg); Store.setList("fav", favs); refresh()
        }))
        else items.add(Pair("Add to Favourites", {
            favs.add(a.pkg); Store.setList("fav", favs); refresh(); toast("Added to Favourites")
        }))
        if (a.pkg in hidden) items.add(Pair("Unhide", {
            hidden.remove(a.pkg); Store.setList("hidden", hidden); refresh()
        }))
        else items.add(Pair("Hide", {
            hidden.add(a.pkg); favs.remove(a.pkg)
            Store.setList("hidden", hidden); Store.setList("fav", favs)
            refresh(); toast("Hidden. It is still in Apps (faded).")
        }))
        if (Store.str("startup") == a.pkg) items.add(Pair("Do not open when TV starts", { Store.setStr("startup", "") }))
        else items.add(Pair("Open when TV starts", {
            Store.setStr("startup", a.pkg); toast("${a.label} will open after the TV restarts")
        }))
        items.add(Pair("App info", { go(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.pkg))) }))
        items.add(Pair("Uninstall", { go(Intent(Intent.ACTION_DELETE, Uri.parse("package:" + a.pkg))) }))
        dialog?.dismiss()
        dialog = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(a.label)
            .setItems(items.map { it.first }.toTypedArray()) { _, w -> items[w].second() }
            .show()
    }

    private fun refresh() {
        buildRows()
        refreshOverlay()
    }

    private fun go(vararg intents: Intent) {
        for (i in intents) {
            try {
                startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: Exception) {}
        }
        toast("Not available on this device")
    }

    // ------------------------------------------------------------------ overlays (all apps, settings)

    private fun rememberHome() {
        val f = currentFocus
        homeView = f
        homeKey = (f as? Tile)?.let { it.row to it.app?.pkg }
    }

    private fun showOverlay(mode: Int, build: (LinearLayout) -> View?) {
        if (overlay == null) rememberHome()
        overlay?.let { root.removeView(it) }
        endMove()
        val box = vbox().apply {
            setPadding(dp(34), dp(22), dp(34), 0)
            setBackgroundColor(0xB3000000.toInt())
            clipChildren = false
        }
        val focus = build(box)
        overlay = box
        overlayMode = mode
        root.addView(box, FrameLayout.LayoutParams(MATCH, MATCH))
        home.visibility = View.GONE
        focus?.requestFocus()
    }

    private fun closeOverlay() {
        val o = overlay ?: return
        overlay = null
        overlayMode = MODE_NONE
        root.removeView(o)
        home.visibility = View.VISIBLE
        val v = homeView
        if (v != null && v.isAttachedToWindow && v.requestFocus()) return
        val t = homeKey?.let { findTile(it.first, it.second) }
        if (t == null || !t.requestFocus()) focusFirst()
    }

    private fun refreshOverlay() {
        val keep = (currentFocus as? Tile)?.app?.pkg
        when (overlayMode) {
            MODE_ALL -> openAll(false, keep)
            MODE_PICK -> openAll(true, keep)
        }
    }

    private fun header(box: LinearLayout, title: String, sub: String) {
        val bar = hbox().apply { setPadding(dp(14), 0, 0, dp(6)) }
        val texts = vbox()
        texts.addView(label(title, 28f, C.TEXT, true))
        texts.addView(label(sub, 15f, C.SUB))
        bar.addView(texts.lin(0, WRAP, 1f))
        bar.addView(tvButton("Done") { closeOverlay() }.lin(WRAP, WRAP))
        box.addView(bar)
    }

    private fun openAll(pick: Boolean, focusPkg: String? = null) {
        showOverlay(if (pick) MODE_PICK else MODE_ALL) { box ->
            header(box, if (pick) "Choose favourites" else "All apps",
                if (pick) "OK adds or removes ★  ·  BACK when done" else "OK opens  ·  hold OK for options  ·  faded = hidden")
            val tw = (tileW() * 0.82f).toInt()
            val th = tw * 9 / 16
            val gap = dp(20)
            val avail = resources.displayMetrics.widthPixels - dp(34) * 2 - dp(28)
            val cols = (avail / (tw + gap)).coerceAtLeast(2)
            val favs = Store.list("fav").toSet()
            val hidden = Store.list("hidden").toSet()
            val grid = vbox().apply { clipChildren = false; clipToPadding = false; setPadding(dp(14), dp(6), 0, dp(40)) }
            var line: LinearLayout? = null
            var first: View? = null
            var want: View? = null
            val letters = LinkedHashMap<String, Tile>()
            for ((i, a) in Apps.list.withIndex()) {
                if (i % cols == 0) {
                    val l = hbox().apply { clipChildren = false; clipToPadding = false; setPadding(0, dp(12), 0, dp(12)) }
                    grid.addView(l)
                    line = l
                }
                val t = appTile(a, if (pick) ROW_PICK else ROW_ALL, tw, th, favs, hidden)
                (t.layoutParams as LinearLayout.LayoutParams).rightMargin = gap
                line?.addView(t)
                if (first == null) first = t
                if (a.pkg == focusPkg) want = t
                val c = a.label.first().uppercaseChar()
                val key = if (c.isLetter()) c.toString() else "#"
                if (key !in letters) letters[key] = t
            }
            if (Apps.list.size > 15) {
                // jump to a letter instead of scrolling
                val strip = hbox().apply { clipChildren = false; clipToPadding = false }
                for ((key, t) in letters) strip.addView(tvButton(key, size = 14f) {
                    if (!t.requestFocus()) t.requestRectangleOnScreen(Rect(0, 0, t.width, t.height), false)
                }.lin(WRAP, WRAP, r = dp(8)))
                box.addView(HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    clipChildren = false
                    clipToPadding = false
                    setPadding(dp(14), dp(4), dp(30), dp(6))
                    addView(strip)
                })
            }
            if (Apps.list.isEmpty()) grid.addView(label("Loading apps…", 16f, C.SUB))
            val sc = ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                clipChildren = false
                clipToPadding = false
                addView(grid, FrameLayout.LayoutParams(MATCH, WRAP))
            }
            box.addView(sc, LinearLayout.LayoutParams(MATCH, 0, 1f))
            want ?: first
        }
    }

    private fun openSettings(focusTag: String? = null) {
        showOverlay(MODE_SETTINGS) { box ->
            val ver = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Exception) { "" }
            header(box, "Launcher settings", "Yogi TV Launcher $ver  ·  no ads  ·  works without internet")
            val col = vbox().apply { clipChildren = false; clipToPadding = false; setPadding(dp(14), 0, 0, dp(40)) }
            var first: View? = null
            var want: View? = null

            fun section(title: String) { col.addView(label(title, 17f, C.SUB, true).lin(t = dp(12), b = dp(2))) }

            fun buttons(items: List<String>, sel: Int, tag: String, act: (Int) -> Unit) {
                val line = hbox().apply { clipChildren = false; clipToPadding = false }
                for ((i, s) in items.withIndex()) {
                    val b = tvButton(s, i == sel) { act(i) }
                    b.tag = "$tag$i"
                    line.addView(b.lin(WRAP, WRAP, r = dp(14)))
                    if (first == null) first = b
                    if (b.tag == focusTag) want = b
                }
                val hs = HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    clipChildren = false
                    clipToPadding = false
                    setPadding(dp(8), dp(8), dp(30), dp(8))
                    addView(line)
                }
                col.addView(hs)
            }

            section("Background")
            buttons(BGS.map { it.first } + "Wallpaper", Store.int("bg", 0), "bg") {
                Store.setInt("bg", it); applyBackground(); openSettings("bg$it")
            }
            section("Tile size")
            buttons(SIZES, Store.int("size", 1), "sz") {
                Store.setInt("size", it); buildRows(); openSettings("sz$it")
            }
            section("Clock")
            buttons(listOf("12-hour", "24-hour"), if (Store.bool("h24", false)) 1 else 0, "ck") {
                Store.setBool("h24", it == 1); updateClock(); openSettings("ck$it")
            }
            section("Phone apps row (apps without a TV version)")
            buttons(listOf("Show", "Hide"), if (Store.bool("show_other", true)) 0 else 1, "po") {
                Store.setBool("show_other", it == 0); buildRows(); openSettings("po$it")
            }
            section("Recently used row")
            buttons(listOf("Show", "Hide", "Clear list"), if (Store.bool("show_recent", true)) 0 else 1, "rc") {
                if (it == 2) { Store.setList("recent", emptyList()); toast("Cleared") } else Store.setBool("show_recent", it == 0)
                buildRows(); openSettings("rc$it")
            }
            section("Idle clock (a dim clock when nobody uses the remote)")
            buttons(listOf("Off", "2 min", "5 min", "10 min"), Store.int("idle", 2), "id") {
                Store.setInt("idle", it); armIdle(); openSettings("id$it")
            }
            val start = Apps.find(Store.str("startup"))
            section("Open when TV starts: " + (start?.label ?: "nothing  (hold OK on an app to choose)"))
            if (start != null) buttons(listOf("Turn off"), -1, "st") { Store.setStr("startup", ""); openSettings("id0") }
            section("Shortcuts")
            buttons(listOf("Choose favourites", "Make this the Home app", "TV settings", "Network"), -1, "sc") {
                when (it) {
                    0 -> openAll(true)
                    1 -> go(Intent(Settings.ACTION_HOME_SETTINGS), Intent(Settings.ACTION_SETTINGS))
                    2 -> go(Intent(Settings.ACTION_SETTINGS))
                    else -> go(Intent(Settings.ACTION_WIFI_SETTINGS), Intent(Settings.ACTION_SETTINGS))
                }
            }
            col.addView(label("Number keys 1–9 on the remote open your first nine favourites.  Hidden apps: open Apps, hold OK on a faded app, choose Unhide.", 14f, C.SUB).lin(t = dp(14)))

            val sc = ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                clipChildren = false
                clipToPadding = false
                addView(col, FrameLayout.LayoutParams(MATCH, WRAP))
            }
            box.addView(sc, LinearLayout.LayoutParams(MATCH, 0, 1f))
            want ?: first
        }
    }
}
