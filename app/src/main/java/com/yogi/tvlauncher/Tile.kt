package com.yogi.tvlauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * One big app tile: the app's TV banner, or its icon and name on a coloured card.
 * When focused it zooms in and gets a glowing border. [app] null = a "special" tile ([title] and [glyph]).
 */
@SuppressLint("ViewConstructor")
class Tile(ctx: Context, val app: App?, val row: Int, w: Int, h: Int, title: String? = null, glyph: String? = null) :
    FrameLayout(ctx) {

    private val radius = ctx.dpf(14f)
    private val banner = ImageView(ctx)
    private val icon = ImageView(ctx)
    private val name: TextView
    private val ring = View(ctx)
    private val star: TextView
    private var bannerMode = false
    private val text = title ?: app?.label ?: ""
    var moving = false
        private set

    init {
        layoutParams = LinearLayout.LayoutParams(w, h).also { it.setMargins(0, 0, ctx.dp(20), 0) }
        background = rounded(C.CARD, radius)
        clipToOutline = true
        elevation = ctx.dpf(2f)
        if (Build.VERSION.SDK_INT >= 28) {
            outlineSpotShadowColor = C.ACCENT
            outlineAmbientShadowColor = C.ACCENT
        }
        isFocusable = true
        isClickable = true
        isLongClickable = true

        banner.scaleType = ImageView.ScaleType.CENTER_CROP
        banner.visibility = View.GONE
        addView(banner, LayoutParams(MATCH, MATCH))

        val isz = (h * 0.46f).toInt()
        if (glyph != null) {
            val g = ctx.label(glyph, 44f, C.ACCENT, true)
            g.gravity = Gravity.CENTER
            addView(g, LayoutParams(MATCH, (h * 0.72f).toInt(), Gravity.TOP))
        } else {
            icon.scaleType = ImageView.ScaleType.FIT_CENTER
            addView(icon, LayoutParams(isz, isz, Gravity.CENTER_HORIZONTAL or Gravity.TOP).also { it.topMargin = (h * 0.13f).toInt() })
        }

        name = ctx.label(text, 15f, C.TEXT, true).oneLine()
        name.gravity = Gravity.CENTER
        name.setPadding(ctx.dp(10), ctx.dp(14), ctx.dp(10), ctx.dp(8))
        name.background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xCC000000.toInt(), 0))
        addView(name, LayoutParams(MATCH, WRAP, Gravity.BOTTOM))

        star = ctx.label("★", 18f, C.ACCENT, true)
        star.setShadowLayer(4f, 0f, 0f, Color.BLACK)
        star.visibility = View.GONE
        addView(star, LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END).also {
            it.topMargin = ctx.dp(6); it.rightMargin = ctx.dp(10)
        })

        ring.background = rounded(0, radius, ctx.dp(4), C.ACCENT)
        ring.visibility = View.GONE
        addView(ring, LayoutParams(MATCH, MATCH))

        growOnFocus(1.1f) { f ->
            ring.visibility = if (f) View.VISIBLE else View.GONE
            if (bannerMode) name.visibility = if (f) View.VISIBLE else View.GONE
            elevation = ctx.dpf(if (f) 12f else 2f)
        }

        if (app != null) {
            val cached = ArtCache.peek(app.pkg)
            if (cached != null) show(cached) else ArtCache.load(ctx, app) { show(it) }
        }
    }

    private fun fresh(d: Drawable): Drawable = d.constantState?.newDrawable()?.mutate() ?: d

    private fun show(a: Art) {
        if (a.banner != null) {
            bannerMode = true
            banner.setImageDrawable(fresh(a.banner))
            banner.visibility = View.VISIBLE
            icon.visibility = View.GONE
            background = rounded(Color.BLACK, radius)
            name.visibility = if (isFocused) View.VISIBLE else View.GONE
        } else {
            bannerMode = false
            a.icon?.let { icon.setImageDrawable(fresh(it)) }
            background = rounded(a.color, radius)
            name.visibility = View.VISIBLE
        }
    }

    fun setStar(on: Boolean) { star.visibility = if (on) View.VISIBLE else View.GONE }

    fun setMoving(m: Boolean) {
        moving = m
        ring.background = rounded(0, radius, context.dp(if (m) 5 else 4), if (m) C.GREEN else C.ACCENT)
        name.text = if (m) "◀   $text   ▶" else text
        if (bannerMode) name.visibility = if (m || isFocused) View.VISIBLE else View.GONE
    }
}
