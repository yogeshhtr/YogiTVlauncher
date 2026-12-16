package com.yogi.tvlauncher

import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

object C {
    const val CARD = 0xFF1E2340.toInt()
    const val CARD2 = 0xFF2C3358.toInt()
    const val GLASS = 0x66000000
    const val TEXT = 0xFFFFF4E6.toInt()
    const val SUB = 0xFFC9C3D9.toInt()
    const val ACCENT = 0xFFFF9F1C.toInt()
    const val RED = 0xFFFF5A5F.toInt()
    const val GREEN = 0xFF7BD88F.toInt()
}

object Store {
    private lateinit var sp: SharedPreferences
    fun init(ctx: Context) {
        if (!::sp.isInitialized) sp = ctx.applicationContext.getSharedPreferences("yogitvlauncher", Context.MODE_PRIVATE)
    }
    fun str(k: String, d: String = ""): String = sp.getString(k, d) ?: d
    fun setStr(k: String, v: String) { sp.edit().putString(k, v).apply() }
    fun bool(k: String, d: Boolean): Boolean = sp.getBoolean(k, d)
    fun setBool(k: String, v: Boolean) { sp.edit().putBoolean(k, v).apply() }
    fun int(k: String, d: Int): Int = sp.getInt(k, d)
    fun setInt(k: String, v: Int) { sp.edit().putInt(k, v).apply() }

    /** an ordered list of package names */
    fun list(k: String): MutableList<String> = str(k).split('\n').filter { it.isNotBlank() }.toMutableList()
    fun setList(k: String, v: List<String>) { setStr(k, v.joinToString("\n")) }
}

/** Used by Bs, Astro and Patro (copied from Yogi Patro): always Nepali digits and names, for Kathmandu. */
object Prefs {
    const val nepaliDigits = true
    const val nepaliText = true
    const val lat = 27.7172
    const val lon = 85.3240
    fun weeklyHoliday(w: Int): Boolean = w == 6 || w == 0
}

private const val NP_DIGITS = "०१२३४५६७८९"

/** "10:05" → "१०:०५" */
fun npDigits(s: String): String {
    val sb = StringBuilder(s.length)
    for (ch in s) sb.append(if (ch in '0'..'9') NP_DIGITS[ch - '0'] else ch)
    return sb.toString()
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dpf(v: Float): Float = v * resources.displayMetrics.density

fun rounded(color: Int, radius: Float, strokeW: Int = 0, strokeColor: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
        if (strokeW > 0) setStroke(strokeW, strokeColor)
    }

fun Context.label(s: CharSequence, size: Float = 15f, color: Int = C.TEXT, bold: Boolean = false): TextView =
    TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

fun TextView.oneLine(): TextView {
    maxLines = 1
    isSingleLine = true
    ellipsize = TextUtils.TruncateAt.END
    return this
}

fun Context.vbox(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
fun Context.hbox(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
}

fun <T : View> T.lin(w: Int = MATCH, h: Int = WRAP, weight: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0): T {
    layoutParams = LinearLayout.LayoutParams(w, h, weight).also { it.setMargins(l, t, r, b) }
    return this
}

/** Grow a little and raise when focused by the remote. */
fun View.growOnFocus(scale: Float = 1.08f, extra: ((Boolean) -> Unit)? = null) {
    val z = context.dpf(8f)
    onFocusChangeListener = View.OnFocusChangeListener { v, f ->
        v.animate().scaleX(if (f) scale else 1f).scaleY(if (f) scale else 1f).translationZ(if (f) z else 0f)
            .setDuration(120).start()
        extra?.invoke(f)
    }
}

/** A remote-friendly button: clear glowing border and a slight zoom when focused. */
fun Context.tvButton(s: String, selected: Boolean = false, size: Float = 16f, onClick: () -> Unit): TextView {
    val r = dpf(14f)
    val fill = if (selected) C.ACCENT else C.CARD2
    val states = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), rounded(if (selected) C.ACCENT else 0xFF3D4675.toInt(), r, dp(3), Color.WHITE))
        addState(intArrayOf(android.R.attr.state_pressed), rounded(C.ACCENT, r))
        addState(intArrayOf(), rounded(fill, r))
    }
    return label(s, size, if (selected) Color.BLACK else C.TEXT, true).apply {
        gravity = Gravity.CENTER
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), states, null)
        setPadding(dp(18), dp(10), dp(18), dp(10))
        isFocusable = true
        isClickable = true
        setOnClickListener { onClick() }
        growOnFocus(1.08f)
    }
}

fun Context.toast(s: String) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show() }
