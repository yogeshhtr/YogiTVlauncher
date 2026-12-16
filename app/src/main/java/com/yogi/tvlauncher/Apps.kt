package com.yogi.tvlauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.util.LruCache
import java.util.concurrent.Executors

/** An app the launcher can open. [tv] = it has a TV (leanback) entry. */
class App(val pkg: String, val cls: String, val label: String, val tv: Boolean)

object Apps {
    @Volatile var list: List<App> = emptyList()
        private set

    /** Slow (talks to the package manager): call off the main thread. */
    fun load(ctx: Context): List<App> {
        val pm = ctx.packageManager
        val map = LinkedHashMap<String, App>()
        fun query(cat: String, tv: Boolean) {
            val found = try {
                pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(cat), 0)
            } catch (_: Exception) { emptyList() }
            for (ri in found) {
                val ai = ri.activityInfo ?: continue
                if (ai.packageName == ctx.packageName || map.containsKey(ai.packageName)) continue
                val label = try { ri.loadLabel(pm).toString().trim() } catch (_: Exception) { "" }
                map[ai.packageName] = App(ai.packageName, ai.name, label.ifEmpty { ai.packageName }, tv)
            }
        }
        query(Intent.CATEGORY_LEANBACK_LAUNCHER, true) // TV entry first, it is the better one on a TV
        query(Intent.CATEGORY_LAUNCHER, false)
        val out = map.values.sortedBy { it.label.lowercase() }
        list = out
        return out
    }

    fun find(pkg: String): App? = list.firstOrNull { it.pkg == pkg }

    fun launch(ctx: Context, a: App) {
        val cat = if (a.tv) Intent.CATEGORY_LEANBACK_LAUNCHER else Intent.CATEGORY_LAUNCHER
        val i = Intent(Intent.ACTION_MAIN).addCategory(cat).setComponent(ComponentName(a.pkg, a.cls))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        Store.setList("recent", (listOf(a.pkg) + Store.list("recent").filter { it != a.pkg }).take(10))
        try {
            ctx.startActivity(i)
        } catch (_: Exception) {
            val alt = ctx.packageManager.getLeanbackLaunchIntentForPackage(a.pkg)
                ?: ctx.packageManager.getLaunchIntentForPackage(a.pkg)
            try { ctx.startActivity(alt!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { ctx.toast("Cannot open ${a.label}") }
        }
    }
}

/** A TV's HDMI or AV socket. */
class Input(val label: String, val glyph: String, val uri: Uri)

object Inputs {
    @Volatile var list: List<Input> = emptyList()
        private set

    /** Empty on boxes, sticks and phones. Call off the main thread. */
    fun load(ctx: Context) {
        list = try {
            val m = ctx.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
            m?.tvInputList.orEmpty().filter { it.isPassthroughInput && it.parentId == null }.map {
                Input(it.loadLabel(ctx)?.toString() ?: "Input", if (it.type == TvInputInfo.TYPE_HDMI) "HDMI" else "AV",
                    TvContract.buildChannelUriForPassthroughInput(it.id))
            }.sortedBy { it.label }
        } catch (_: Throwable) { emptyList() }
    }
}

/** What a tile shows: the app's TV banner, or else its icon on a [color]ed card. */
class Art(val banner: Drawable?, val icon: Drawable?, val color: Int, val kb: Int)

/** Loads banners and icons on two background threads and keeps recent ones in a small memory cache. */
object ArtCache {
    private val pool = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Art>(
        (Runtime.getRuntime().maxMemory() / 1024 / 8).toInt().coerceIn(8 * 1024, 40 * 1024)
    ) {
        override fun sizeOf(key: String, value: Art): Int = value.kb
    }

    fun peek(pkg: String): Art? = cache.get(pkg)

    fun load(ctx: Context, a: App, done: (Art) -> Unit) {
        cache.get(a.pkg)?.let { done(it); return }
        val app = ctx.applicationContext
        pool.execute {
            val art = try { build(app, a) } catch (_: Throwable) { Art(null, null, colorFor(a.pkg), 1) }
            cache.put(a.pkg, art)
            main.post { done(art) }
        }
    }

    fun forget(pkg: String?) { if (pkg == null) cache.evictAll() else cache.remove(pkg) }

    private fun build(ctx: Context, a: App): Art {
        val pm = ctx.packageManager
        val ai: ActivityInfo = pm.getActivityInfo(ComponentName(a.pkg, a.cls), 0)
        val banner: Drawable? = try { ai.loadBanner(pm) ?: ai.applicationInfo.loadBanner(pm) } catch (_: Exception) { null }
        if (banner != null) return Art(banner, null, Color.BLACK, kb(banner))
        // big tiles want a sharp icon: ask for the highest density the app has
        var icon: Drawable? = null
        try {
            val res = pm.getResourcesForApplication(ai.applicationInfo)
            val id = ai.iconResource
            if (id != 0) icon = res.getDrawableForDensity(id, DisplayMetrics.DENSITY_XXXHIGH, null)
        } catch (_: Exception) {}
        if (icon == null) icon = try { ai.loadIcon(pm) } catch (_: Exception) { null }
        val color = icon?.let { tint(it) } ?: colorFor(a.pkg)
        return Art(null, icon, color, (icon?.let { kb(it) } ?: 1))
    }

    private fun kb(d: Drawable): Int {
        val w = d.intrinsicWidth.coerceIn(1, 1024)
        val h = d.intrinsicHeight.coerceIn(1, 1024)
        return (w * h * 4 / 1024).coerceAtLeast(1)
    }

    /** A deep card colour from the icon's average colour. */
    private fun tint(d: Drawable): Int? {
        val n = 12
        val bm = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(bm)
        val copy = d.constantState?.newDrawable()?.mutate() ?: return null
        copy.setBounds(0, 0, n, n)
        copy.draw(c)
        var r = 0L; var g = 0L; var b = 0L; var cnt = 0L
        for (y in 0 until n) for (x in 0 until n) {
            val p = bm.getPixel(x, y)
            if (Color.alpha(p) < 128) continue
            r += Color.red(p); g += Color.green(p); b += Color.blue(p); cnt++
        }
        bm.recycle()
        if (cnt == 0L) return null
        val hsv = FloatArray(3)
        Color.RGBToHSV((r / cnt).toInt(), (g / cnt).toInt(), (b / cnt).toInt(), hsv)
        if (hsv[1] < 0.12f) return null // grey or white icon: use a named colour instead
        hsv[1] = hsv[1].coerceIn(0.45f, 0.8f)
        hsv[2] = 0.42f
        return Color.HSVToColor(hsv)
    }

    private val PALETTE = intArrayOf(0xFF2E4A7D.toInt(), 0xFF6B2E5F.toInt(), 0xFF2F6B4F.toInt(), 0xFF7A4A1E.toInt(),
        0xFF4B3A7D.toInt(), 0xFF1F5F6B.toInt(), 0xFF7D2E3A.toInt(), 0xFF5A5A2A.toInt())

    fun colorFor(pkg: String): Int = PALETTE[(pkg.hashCode() and 0x7fffffff) % PALETTE.size]
}
