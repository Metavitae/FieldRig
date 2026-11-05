package com.metavitae.fieldrig

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.os.SystemClock
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import kotlin.math.roundToInt

/**
 * The Lurcher look, shared by every Field Rig screen: a far-future visor (cyan glass panels with cut corners,
 * glowing numbers, amber for "you can do this now", red only for danger). Same tokens as the HUD prototype.
 */
object Hud {
    const val VOID = 0xFF04070B.toInt()
    const val GLASS = 0x7A08161E
    const val LINE = 0xFF5CE1E6.toInt()
    const val LINE_DIM = 0x6B5CE1E6
    const val INK = 0xFFE4FBFC.toInt()
    const val DIM = 0xFF86C9CE.toInt()
    const val ACT = 0xFFFFB020.toInt()
    const val ACT_DARK = 0xFF170D00.toInt()
    const val RISK = 0xFFFF4D5E.toInt()
    const val OK = 0xFF5BF0A0.toInt()

    private var label: Typeface? = null
    private var labelBold: Typeface? = null
    private var mono: Typeface? = null
    fun label(c: Context) = label ?: (font(c, R.font.chakra_semibold) ?: Typeface.DEFAULT).also { label = it }
    fun labelBold(c: Context) = labelBold ?: (font(c, R.font.chakra_bold) ?: Typeface.DEFAULT_BOLD).also { labelBold = it }
    fun mono(c: Context) = mono ?: (font(c, R.font.share_tech_mono) ?: Typeface.MONOSPACE).also { mono = it }
    private fun font(c: Context, id: Int) = try { ResourcesCompat.getFont(c, id) } catch (_: Exception) { null }

    fun dp(c: Context, v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.resources.displayMetrics)
    fun dpi(c: Context, v: Int) = dp(c, v.toFloat()).roundToInt()

    /** Glass panel: cut top-left and bottom-right corners, cyan hairline, faint inner glow. */
    class Glass(private val c: Context, private val stroke: Int = LINE_DIM, private val fill: Int = GLASS, private val cut: Float = 9f) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        override fun draw(canvas: Canvas) {
            val b = bounds; val k = dp(c, cut)
            path.reset()
            path.moveTo(b.left + k, b.top.toFloat()); path.lineTo(b.right.toFloat(), b.top.toFloat())
            path.lineTo(b.right.toFloat(), b.bottom - k); path.lineTo(b.right - k, b.bottom.toFloat())
            path.lineTo(b.left.toFloat(), b.bottom.toFloat()); path.lineTo(b.left.toFloat(), b.top + k); path.close()
            p.style = Paint.Style.FILL; p.color = fill; p.shader = null; canvas.drawPath(path, p)
            p.shader = LinearGradient(0f, b.top.toFloat(), 0f, b.top + dp(c, 18f), 0x2E5CE1E6, 0x005CE1E6, Shader.TileMode.CLAMP)
            canvas.drawPath(path, p); p.shader = null
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(c, 1f); p.color = stroke; canvas.drawPath(path, p)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    fun text(c: Context, s: String, size: Float = 15f, color: Int = INK, bold: Boolean = false) = TextView(c).apply {
        text = s; textSize = size; setTextColor(color); typeface = if (bold) labelBold(c) else label(c); includeFontPadding = false
        setLineSpacing(0f, 1.15f)
    }

    /** Small uppercase label with tracking. */
    fun lab(c: Context, s: String, color: Int = DIM) = TextView(c).apply {
        text = s.uppercase(); textSize = 11f; setTextColor(color); typeface = labelBold(c); letterSpacing = 0.18f; includeFontPadding = false
    }

    /** Glowing number. */
    fun num(c: Context, s: String, size: Float = 22f, color: Int = INK) = TextView(c).apply {
        text = s; textSize = size; setTextColor(color); typeface = mono(c); includeFontPadding = false
        setShadowLayer(dp(c, 6f), 0f, 0f, if (color == ACT) 0x99FFB020.toInt() else 0x8C5CE1E6.toInt())
    }

    fun panel(c: Context, vertical: Boolean = true, pad: Int = 12) = LinearLayout(c).apply {
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        background = Glass(c); val p = dpi(c, pad); setPadding(p, dpi(c, pad - 2), p, dpi(c, pad - 2))
    }

    /** Amber action button: what you can do now. */
    fun act(c: Context, s: String, onClick: (View) -> Unit) = Button(c).apply {
        text = s; isAllCaps = false; textSize = 17f; letterSpacing = 0.12f; typeface = labelBold(c); setTextColor(ACT_DARK)
        background = Glass(c, 0xFFFFE3A6.toInt(), ACT, 10f); minHeight = dpi(c, 60); stateListAnimator = null
        setShadowLayer(0f, 0f, 0f, 0); elevation = dp(c, 6f); outlineSpotShadowColorCompat(this)
        setOnClickListener(onClick); Motion2.press(this)
    }

    /** Secondary button: cyan glass. */
    fun ghost(c: Context, s: String, onClick: (View) -> Unit) = Button(c).apply {
        text = s; isAllCaps = false; textSize = 14f; letterSpacing = 0.1f; typeface = labelBold(c); setTextColor(INK)
        background = Glass(c, LINE_DIM, 0x2A5CE1E6, 8f); minHeight = dpi(c, 50); stateListAnimator = null
        setOnClickListener(onClick); Motion2.press(this)
    }

    /** A chip that can be picked; the picked one turns amber. */
    fun chip(c: Context, s: String, on: Boolean, onClick: (View) -> Unit) = Button(c).apply {
        text = s; isAllCaps = false; textSize = 13f; letterSpacing = 0.1f; typeface = labelBold(c); minHeight = dpi(c, 48); minWidth = 0; minimumWidth = 0
        setPadding(dpi(c, 10), 0, dpi(c, 10), 0); stateListAnimator = null; setOnClickListener(onClick); setOn(this, on)
    }
    private fun outlineSpotShadowColorCompat(v: View) { if (android.os.Build.VERSION.SDK_INT >= 28) { v.outlineSpotShadowColor = ACT; v.outlineAmbientShadowColor = ACT } }
    fun setOn(b: Button, on: Boolean) {
        b.setTextColor(if (on) ACT else INK)
        b.background = Glass(b.context, if (on) ACT else LINE_DIM, if (on) 0x29FFB020 else 0x145CE1E6, 7f)
    }

    fun lp(w: Int = -1, h: Int = -2, top: Int = 0, weight: Float = 0f, c: Context? = null) =
        LinearLayout.LayoutParams(w, h, weight).apply { if (c != null) topMargin = dpi(c, top) }

    fun row(c: Context, vararg views: View, gap: Int = 8) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        views.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) leftMargin = dpi(c, gap) }) }
    }

    /** Screen background: deep void with a faint scanline wash. */
    fun ground(c: Context) = object : Drawable() {
        private val p = Paint()
        override fun draw(canvas: Canvas) {
            canvas.drawColor(VOID)
            p.color = 0x095CE1E6; val step = dp(c, 3f)
            var y = 0f; while (y < bounds.height()) { canvas.drawRect(0f, y, bounds.width().toFloat(), y + 1f, p); y += step }
            p.shader = android.graphics.RadialGradient(bounds.width() / 2f, bounds.height() * 0.35f, bounds.height() * 0.8f, 0x1A5CE1E6, 0x00000000, Shader.TileMode.CLAMP)
            canvas.drawRect(bounds, p); p.shader = null
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
    }

    /** Screen header: step code tag + title + a line that pulses when the phone speaks. */
    fun header(c: Context, kicker: String, title: String) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        addView(lab(c, kicker, ACT))
        addView(text(c, title, 26f, INK, true).apply { letterSpacing = 0.04f }, lp(c = c, top = 2))
    }
}

/** Curved-feel compass tape: ticks every 5°, labels every 30°, amber pointer in the middle. */
class CompassTape(c: Context) : View(c) {
    var heading = 0f; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Hud.mono(c); textAlign = Paint.Align.CENTER }
    private val pxPerDeg = Hud.dp(c, 3f)
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val mid = w / 2
        p.style = Paint.Style.FILL
        val from = (heading - mid / pxPerDeg).toInt() - 5; val to = (heading + mid / pxPerDeg).toInt() + 5
        for (d in from..to) {
            if (d % 5 != 0) continue
            val x = mid + (d - heading) * pxPerDeg
            val fade = 1f - (kotlin.math.abs(x - mid) / mid).coerceIn(0f, 1f)
            val big = d % 30 == 0
            p.color = Color.argb((200 * fade).toInt(), 0x5C, 0xE1, 0xE6)
            cv.drawRect(x - 1, 0f, x + 1, if (big) h * 0.32f else h * 0.16f, p)
            if (big) {
                val n = ((d % 360) + 360) % 360
                val s = when (n) { 0 -> "N"; 90 -> "E"; 180 -> "S"; 270 -> "W"; else -> "%03d".format(n) }
                p.textSize = Hud.dp(context, if (s.length == 1) 15f else 12f)
                p.color = Color.argb((255 * fade).toInt(), 0xE4, 0xFB, 0xFC)
                cv.drawText(s, x, h * 0.72f, p)
            }
        }
        p.color = Hud.ACT
        val path = Path(); path.moveTo(mid - Hud.dp(context, 7f), 0f); path.lineTo(mid + Hud.dp(context, 7f), 0f); path.lineTo(mid, Hud.dp(context, 9f)); path.close()
        cv.drawPath(path, p)
    }
}

/** Progress ring (reload, countdown, measuring): amber arc that runs down, number in the middle. */
class Ring(c: Context) : View(c) {
    var progress = 0f; set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    var label = ""; set(v) { field = v; invalidate() }
    var sub = ""; set(v) { field = v; invalidate() }
    var color = Hud.ACT
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(cv: Canvas) {
        val s = minOf(width, height).toFloat(); val sw = Hud.dp(context, 5f)
        val r = RectF(sw, sw, s - sw, s - sw)
        p.style = Paint.Style.STROKE; p.strokeWidth = sw; p.strokeCap = Paint.Cap.ROUND
        p.color = 0xFF2A1D06.toInt(); cv.drawArc(r, 0f, 360f, false, p)
        p.color = color; p.setShadowLayer(Hud.dp(context, 6f), 0f, 0f, color)
        cv.drawArc(r, -90f, 360f * progress, false, p); p.clearShadowLayer()
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER; p.typeface = Hud.mono(context); p.color = color
        p.textSize = s * 0.3f; cv.drawText(label, s / 2, s / 2 + p.textSize * 0.35f, p)
        if (sub.isNotEmpty()) { p.typeface = Hud.labelBold(context); p.textSize = s * 0.1f; p.color = Hud.DIM; cv.drawText(sub.uppercase(), s / 2, s * 0.72f, p) }
    }
}

/** Reload-style step chips: done ✓ amber outline, current solid amber and blinking. */
class Steps(c: Context) : LinearLayout(c) {
    init { orientation = HORIZONTAL; gravity = Gravity.END }
    fun show(names: List<String>, current: Int) {
        removeAllViews()
        names.forEachIndexed { i, n ->
            val done = current < 0 || i < current; val now = i == current
            val t = Hud.lab(context, (if (done) "✓ " else "") + n, if (now) Hud.ACT_DARK else if (done) Hud.ACT else 0xFFC9A35B.toInt())
            t.setPadding(Hud.dpi(context, 8), Hud.dpi(context, 6), Hud.dpi(context, 8), Hud.dpi(context, 6))
            t.background = GradientDrawable().apply { setColor(if (now) Hud.ACT else 0x73140C00); setStroke(Hud.dpi(context, 1), if (done || now) Hud.ACT else 0x66FFB020) }
            if (now) t.animate().alpha(0.55f).setDuration(350).withEndAction { t.animate().alpha(1f).setDuration(350).start() }.start()
            addView(t, LayoutParams(-2, -2).apply { if (i > 0) leftMargin = Hud.dpi(context, 4) })
        }
    }
}

/** Little helper: a FrameLayout with the ground behind and safe padding. */
fun hudPage(c: Context, content: View): FrameLayout = FrameLayout(c).apply {
    background = Hud.ground(c)
    addView(content, FrameLayout.LayoutParams(-1, -1))
    addView(FxLayer(c), FrameLayout.LayoutParams(-1, -1))
    // panels slide in when the screen opens
    ((content as? android.widget.ScrollView)?.getChildAt(0) as? ViewGroup)?.let { Motion2.enter(it) }
}

@Suppress("unused") private fun ViewGroup.MarginLayoutParams.dp(c: Context, v: Int) = Hud.dpi(c, v)

// ======================= motion and cinema (founder, Nov 5: "give it the real looks it needs") =======================

/** Cinematic layer over every screen: drifting scanlines, film grain, vignette. Draws only; never takes touches. */
class FxLayer(c: Context) : View(c) {
    private val p = Paint()
    private val grain: android.graphics.Bitmap = android.graphics.Bitmap.createBitmap(128, 128, android.graphics.Bitmap.Config.ARGB_8888).also { b ->
        val r = java.util.Random(7); for (y in 0 until 128) for (x in 0 until 128) { val v = r.nextInt(255); b.setPixel(x, y, Color.argb(22, v, v, v)) }
    }
    private val grainShader = android.graphics.BitmapShader(grain, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    private val m = Matrix()
    private val reduce = android.provider.Settings.Global.getFloat(c.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    init { isClickable = false; isFocusable = false }
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val t = SystemClock.uptimeMillis()
        // scanlines drifting down
        p.shader = null; p.color = 0x0E5CE1E6; val step = Hud.dp(context, 3f); var y = (t / 40f) % step
        while (y < h) { cv.drawRect(0f, y, w, y + 1f, p); y += step }
        // a slow bright sweep
        val sy = (t % 7000L) / 7000f * (h + 200) - 100
        p.shader = LinearGradient(0f, sy - 60, 0f, sy + 2, 0x005CE1E6, 0x225CE1E6, Shader.TileMode.CLAMP); cv.drawRect(0f, sy - 60, w, sy + 2, p)
        // grain, jittering
        m.setTranslate(((t / 60) % 7) * 17f, ((t / 60) % 5) * 23f); grainShader.setLocalMatrix(m); p.shader = grainShader; cv.drawRect(0f, 0f, w, h, p)
        // vignette
        p.shader = android.graphics.RadialGradient(w / 2, h * 0.45f, maxOf(w, h) * 0.75f, intArrayOf(0x00000000, 0x00000000, 0xA6000000.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w, h, p); p.shader = null
        if (!reduce) postInvalidateDelayed(50)
    }
}

object Motion2 {
    /** Buttons press in a little and spring back. */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    fun press(v: View) = v.setOnTouchListener { x, e ->
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> x.animate().scaleX(0.95f).scaleY(0.95f).setDuration(70).start()
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> x.animate().scaleX(1f).scaleY(1f).setDuration(160).setInterpolator(android.view.animation.OvershootInterpolator(3f)).start()
        }
        false
    }
    /** The one action that matters now breathes: a slow glow pulse. */
    fun pulse(v: View) {
        val a = android.animation.ObjectAnimator.ofPropertyValuesHolder(v,
            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.035f, 1f),
            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.035f, 1f))
        a.duration = 1600; a.repeatCount = android.animation.ValueAnimator.INFINITE; a.interpolator = android.view.animation.AccelerateDecelerateInterpolator(); a.start()
    }
    /** Children of a column slide up and fade in, one after another, when a screen opens. */
    fun enter(group: ViewGroup, startDelay: Long = 60) {
        for (i in 0 until group.childCount) { val ch = group.getChildAt(i)
            ch.alpha = 0f; ch.translationY = Hud.dp(group.context, 18f)
            ch.animate().alpha(1f).translationY(0f).setStartDelay(startDelay + i * 55L).setDuration(340).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start() }
    }
    /** Swap text with a slide: old line leaves upward, new one arrives from below. */
    fun swapText(t: TextView, s: CharSequence) {
        if (t.text == s) return
        t.animate().alpha(0f).translationY(-Hud.dp(t.context, 10f)).setDuration(140).withEndAction {
            t.text = s; t.translationY = Hud.dp(t.context, 14f)
            t.animate().alpha(1f).translationY(0f).setDuration(240).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
        }.start()
    }
}

/**
 * Depth-swap hub stack (the Koreko/Staccato "Mistral" treatment the founder asked for): the chosen hub sits in front,
 * the others sink back in depth and fade to exactly 0. Swipe up/down on it or use the tabs; CLEAR sends all away.
 */
class DepthStack(c: Context, private val hubs: List<View>, names: List<String>) : LinearLayout(c) {
    private val stack = FrameLayout(c)
    private val tabs = mutableListOf<Button>()
    private var p = 0f; private var target = 0f; private var dragY = -1f; private var p0 = 0f
    init {
        orientation = HORIZONTAL
        hubs.forEach { h -> stack.addView(h, FrameLayout.LayoutParams(-1, -2)); h.cameraDistance = 8000 * resources.displayMetrics.density }
        addView(stack, LayoutParams(0, -2, 1f))
        val col = LinearLayout(c).apply { orientation = VERTICAL }
        (names + "CLEAR").forEachIndexed { i, n -> val b = Hud.chip(c, n, i == 0) { go(i) }.apply { textSize = 10f; minHeight = Hud.dpi(c, 40); setPadding(Hud.dpi(c, 4), 0, Hud.dpi(c, 4), 0) }
            tabs += b; col.addView(b, LayoutParams(Hud.dpi(c, 56), -2).apply { topMargin = if (i > 0) Hud.dpi(c, 4) else 0 }) }
        addView(col, LayoutParams(-2, -2).apply { leftMargin = Hud.dpi(c, 6) })
        layout()
    }
    fun go(i: Int) { target = i.toFloat().coerceIn(0f, hubs.size.toFloat()); tick() }
    private fun tick() { val d = target - p; p += d * 0.2f; if (kotlin.math.abs(d) < 0.003f) p = target; layout(); if (p != target) postOnAnimation { tick() } }
    private fun layout() {
        hubs.forEachIndexed { i, h ->
            val o = (i - p).coerceIn(-1.6f, 1.6f); val a = kotlin.math.abs(o)
            h.translationY = o * Hud.dp(context, 46f); h.rotationX = -o * 24f; h.scaleX = 1 - a * 0.12f; h.scaleY = 1 - a * 0.12f
            h.alpha = (1 - a).coerceAtLeast(0f); h.translationZ = -a * 10f; h.visibility = if (a >= 1f) View.INVISIBLE else View.VISIBLE
        }
        val on = kotlin.math.round(p).toInt(); tabs.forEachIndexed { i, b -> Hud.setOn(b, i == on) }
    }
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onInterceptTouchEvent(e: android.view.MotionEvent): Boolean {
        if (e.x > stack.width) return false
        when (e.actionMasked) { android.view.MotionEvent.ACTION_DOWN -> { dragY = e.y; p0 = p }; android.view.MotionEvent.ACTION_MOVE -> if (kotlin.math.abs(e.y - dragY) > Hud.dp(context, 8f)) return true }
        return false
    }
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> { dragY = e.y; p0 = p }
            android.view.MotionEvent.ACTION_MOVE -> { p = (p0 + (dragY - e.y) / Hud.dp(context, 110f)).coerceIn(-0.3f, hubs.size + 0.3f); target = p; layout() }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> go(kotlin.math.round(p).toInt())
        }
        return true
    }
}
