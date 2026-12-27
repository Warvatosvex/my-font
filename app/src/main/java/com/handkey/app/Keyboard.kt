package com.handkey.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.Typeface
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import kotlin.math.abs

enum class K { CHAR, SHIFT, DEL, SYM, LANG, SPACE, ENTER, EDIT, IME, HIDE }

class Key(val k: K, val c: Char = ' ', val u: Float = 1f) { val r = RectF() }

object Layouts {
    val names = listOf("Русский", "Українська", "English")
    val codes = listOf("RU", "UK", "EN")
    val letters = listOf(
        listOf("йцукенгшщзхъ", "фывапролджэё", "ячсмитьбю"),
        listOf("йцукенгшщзхї", "фівапролджєґ", "ячсмитьбю"),
        listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    )
    val symbols = listOf("@#№\$€₴%&*/", "-_+=()«»\"'", ".,!?:;")
    const val DIGITS = "1234567890"

    fun rows(lang: Int, sym: Boolean): List<List<Key>> {
        val l = if (sym) symbols else letters[lang]
        val cols = l[0].length.toFloat()
        fun row(s: String, u: Float = 1f) = s.map { Key(K.CHAR, it, u) }
        val third = if (sym) row(l[2], (cols - 1.6f) / l[2].length) + Key(K.DEL, u = 1.6f)
        else ((cols - l[2].length) / 2).let { listOf(Key(K.SHIFT, u = it)) + row(l[2]) + Key(K.DEL, u = it) }
        val bottom = listOf(
            Key(K.SYM, u = 1.4f), Key(K.LANG, u = 1.2f), Key(K.CHAR, ',', .9f),
            Key(K.SPACE, u = 4f), Key(K.CHAR, '.', .9f), Key(K.ENTER, u = 1.6f)
        )
        return listOf(row(DIGITS), row(l[0]), row(l[1]), third, bottom)
    }
}

@SuppressLint("ViewConstructor")
class KeyboardView(ctx: Context, private val onPress: () -> Unit, private val onKey: (K, Char) -> Unit) : View(ctx) {
    private val dp = resources.displayMetrics.density
    private val ink = Ink()
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val bar = listOf(Key(K.EDIT), Key(K.IME), Key(K.HIDE))
    private var rows = Layouts.rows(0, false)
    private val down = LinkedHashMap<Int, Key>()
    private val downX = HashMap<Int, Float>()
    private var popup: Key? = null
    private val hidePopup = Runnable { popup = null; invalidate() }
    private val repeat = object : Runnable {
        override fun run() { onKey(K.DEL, ' '); postDelayed(this, 45) }
    }

    var lang = 0
        set(v) { field = v; rebuild() }
    var sym = false
        set(v) { field = v; rebuild() }
    var shift = 0
        set(v) { if (field != v) { field = v; invalidate() } }
    var dark = true
        set(v) { field = v; invalidate() }
    var secret = false
    var enterIcon = Icons.ENTER
        set(v) { field = v; invalidate() }

    val bg get() = if (dark) 0xFF17181B.toInt() else 0xFFE4E6EB.toInt()
    private val keyC get() = if (dark) 0xFF36383D.toInt() else 0xFFFFFFFF.toInt()
    private val funC get() = if (dark) 0xFF26282C.toInt() else 0xFFCDD1D9.toInt()
    private val pressC get() = if (dark) 0xFF5A5D65.toInt() else 0xFFB3B9C5.toInt()
    private val fg get() = if (dark) 0xFFF4F5F7.toInt() else 0xFF15171B.toInt()
    private val dim get() = if (dark) 0xFFA4A8B0.toInt() else 0xFF5B616C.toInt()
    private val accent = 0xFF3E82F7.toInt()

    private val land get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val barH get() = (if (land) 34 else 42) * dp
    private val rowH get() = (if (land) 38 else 52) * dp

    private fun rebuild() {
        rows = Layouts.rows(lang, sym)
        down.clear()
        popup = null
        removeCallbacks(repeat)
        place()
        invalidate()
    }

    private fun place() {
        val w = width.toFloat()
        if (w == 0f) return
        val pad = 3 * dp
        val gx = (if (rows[1].size > 10) 2f else 2.6f) * dp
        val gy = (if (land) 2.5f else 3.5f) * dp
        rows.forEachIndexed { i, row ->
            val total = row.sumOf { it.u.toDouble() }.toFloat()
            val cols = if (i in 1..3) maxOf(total, rows[1].size.toFloat()) else total
            val unit = (w - 2 * pad) / cols
            var x = pad + (cols - total) * unit / 2
            val y = barH + i * rowH
            for (k in row) {
                k.r.set(x + gx, y + gy, x + k.u * unit - gx, y + rowH - gy)
                x += k.u * unit
            }
        }
        val b = 52 * dp
        bar[0].r.set(pad, 0f, pad + b, barH)
        bar[1].r.set(w - pad - 2 * b, 0f, w - pad - b, barH)
        bar[2].r.set(w - pad - b, 0f, w - pad, barH)
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(wSpec), (barH + 5 * rowH + 6 * dp).toInt())

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = place()

    fun shown(c: Char) = if (shift > 0 && !sym) c.uppercaseChar() else c

    override fun onDraw(cv: Canvas) {
        cv.drawColor(bg)
        for (k in bar) {
            if (k in down.values) { ink.fill.color = pressC; cv.drawRoundRect(k.r, 12 * dp, 12 * dp, ink.fill) }
            val d = when (k.k) { K.EDIT -> Icons.EDIT; K.IME -> Icons.KEYS; else -> Icons.DOWN }
            ink.icon(cv, d, k.r.centerX(), k.r.centerY(), 21 * dp, dim)
        }
        for (row in rows) for (k in row) drawKey(cv, k)
        popup?.let { drawPopup(cv, it) }
    }

    private fun drawKey(cv: Canvas, k: Key) {
        val pressed = k in down.values
        val rad = 8 * dp
        if (!dark) {
            ink.fill.color = 0xFFBCC1CB.toInt()
            cv.drawRoundRect(RectF(k.r.left, k.r.top + dp, k.r.right, k.r.bottom + dp), rad, rad, ink.fill)
        }
        val light = k.k == K.CHAR || k.k == K.SPACE
        ink.fill.color = when {
            pressed -> pressC
            k.k == K.ENTER -> accent
            light -> keyC
            else -> funC
        }
        cv.drawRoundRect(k.r, rad, rad, ink.fill)
        val cx = k.r.centerX()
        val cy = k.r.centerY()
        when (k.k) {
            K.CHAR -> {
                ink.color(fg)
                ink.text.typeface = Typeface.DEFAULT
                ink.centered(cv, shown(k.c), cx, cy, (if (land) 13 else 16) * dp, k.r.width() - 3 * dp)
            }
            K.SHIFT -> {
                ink.icon(cv, Icons.SHIFT, cx, cy, 22 * dp, if (shift > 0) accent else fg, if (shift > 0) 2.6f else 1.9f)
                if (shift == 2) { ink.fill.color = accent; cv.drawCircle(k.r.right - 6 * dp, k.r.top + 6 * dp, 2.2f * dp, ink.fill) }
            }
            K.DEL -> ink.icon(cv, Icons.DEL, cx, cy, 22 * dp, fg)
            K.ENTER -> ink.icon(cv, enterIcon, cx, cy, 22 * dp, -1)
            K.SYM -> label(cv, if (sym) "АБВ".takeIf { lang < 2 } ?: "ABC" else "!#1", cx, cy, 15f, fg)
            K.LANG -> label(cv, Layouts.codes[lang], cx, cy, 15f, fg)
            K.SPACE -> label(cv, "‹  ${Layouts.names[lang]}  ›", cx, cy, 13f, dim)
            else -> {}
        }
    }

    private fun label(cv: Canvas, s: String, cx: Float, cy: Float, sp: Float, color: Int) {
        ink.text.typeface = medium
        ink.text.textSize = sp * dp
        ink.text.color = color
        cv.drawText(s, cx - ink.text.measureText(s) / 2, cy + sp * dp * .35f, ink.text)
        ink.text.typeface = Typeface.DEFAULT
    }

    private fun drawPopup(cv: Canvas, k: Key) {
        val w = maxOf(k.r.width() + 14 * dp, 50 * dp)
        val h = 62 * dp
        val x = (k.r.centerX() - w / 2).coerceIn(2 * dp, width - w - 2 * dp)
        val y = maxOf(k.r.top - h - 4 * dp, dp)
        val r = RectF(x, y, x + w, y + h)
        ink.fill.color = 0x40000000
        cv.drawRoundRect(RectF(r.left - dp, r.top, r.right + dp, r.bottom + 2 * dp), 15 * dp, 15 * dp, ink.fill)
        ink.fill.color = if (dark) 0xFF4C4F57.toInt() else 0xFFFFFFFF.toInt()
        cv.drawRoundRect(r, 14 * dp, 14 * dp, ink.fill)
        ink.color(fg)
        ink.centered(cv, shown(k.c), r.centerX(), r.centerY(), 27 * dp, w - 8 * dp)
    }

    private fun find(x: Float, y: Float): Key? {
        if (y < barH) return bar.firstOrNull { x >= it.r.left && x < it.r.right }
        val row = rows[((y - barH) / rowH).toInt().coerceIn(0, rows.size - 1)]
        return row.minByOrNull { if (x < it.r.left) it.r.left - x else if (x > it.r.right) x - it.r.right else 0f }
    }

    private fun press(id: Int, x: Float, y: Float) {
        val k = find(x, y) ?: return
        for (other in down.keys.toList()) release(other, downX[other] ?: 0f)
        down[id] = k
        downX[id] = x
        onPress()
        if (k.k == K.DEL) { onKey(K.DEL, ' '); postDelayed(repeat, 380) }
        showPopup(k)
        invalidate()
    }

    private fun showPopup(k: Key) {
        removeCallbacks(hidePopup)
        popup = if (k.k == K.CHAR && !secret) k else null
    }

    private fun release(id: Int, x: Float) {
        val k = down.remove(id) ?: return
        val dx = x - (downX.remove(id) ?: x)
        removeCallbacks(repeat)
        postDelayed(hidePopup, 70)
        invalidate()
        when {
            k.k == K.DEL -> {}
            k.k == K.SPACE && abs(dx) > 50 * dp -> onKey(K.LANG, if (dx > 0) '+' else '-')
            k.k == K.CHAR -> onKey(K.CHAR, shown(k.c))
            else -> onKey(k.k, '+')
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> press(e.getPointerId(i), e.getX(i), e.getY(i))
            MotionEvent.ACTION_MOVE -> for (j in 0 until e.pointerCount) {
                val id = e.getPointerId(j)
                val cur = down[id] ?: continue
                val x = e.getX(j)
                val y = e.getY(j)
                val m = 8 * dp
                if (cur.k != K.CHAR || (x > cur.r.left - m && x < cur.r.right + m && y > cur.r.top - m && y < cur.r.bottom + m)) continue
                val n = find(x, y)
                if (n != null && n.k == K.CHAR && n !== cur) { down[id] = n; showPopup(n); invalidate() }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> release(e.getPointerId(i), e.getX(i))
            MotionEvent.ACTION_CANCEL -> reset()
        }
        return true
    }

    fun reset() {
        down.clear()
        downX.clear()
        popup = null
        removeCallbacks(repeat)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        reset()
        super.onDetachedFromWindow()
    }
}

class HandKeyboardService : InputMethodService() {
    private var kv: KeyboardView? = null
    private var shiftAt = 0L
    private var manual = false
    private var vib: Vibrator? = null
    private val onStore: () -> Unit = { applyTheme() }

    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Store.listeners.add(onStore)
        vib = getSystemService(Vibrator::class.java)
    }

    override fun onDestroy() {
        Store.listeners.remove(onStore)
        super.onDestroy()
    }

    override fun onEvaluateFullscreenMode() = false

    override fun onCreateInputView(): View = KeyboardView(this, ::buzz, ::key).also {
        kv = it
        it.lang = Store.lang
        applyTheme()
    }

    @Suppress("DEPRECATION")
    private fun applyTheme() {
        val v = kv ?: return
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        v.dark = when (Store.theme) { 1 -> true; 2 -> false; else -> night }
        window?.window?.let {
            it.navigationBarColor = v.bg
            val f = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            val s = it.decorView.systemUiVisibility
            it.decorView.systemUiVisibility = if (v.dark) s and f.inv() else s or f
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val v = kv ?: return
        val type = info?.inputType ?: 0
        val cls = type and InputType.TYPE_MASK_CLASS
        val vr = type and InputType.TYPE_MASK_VARIATION
        v.reset()
        v.secret = (cls == InputType.TYPE_CLASS_TEXT && (vr == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            vr == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD || vr == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)) ||
            (cls == InputType.TYPE_CLASS_NUMBER && vr == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        if (!restarting) {
            v.sym = cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE || cls == InputType.TYPE_CLASS_DATETIME
            v.shift = 0
            manual = false
        }
        v.enterIcon = when (action(info)) {
            EditorInfo.IME_ACTION_SEARCH -> Icons.SEARCH
            EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_NEXT, EditorInfo.IME_ACTION_SEND -> Icons.NEXT
            EditorInfo.IME_ACTION_DONE -> Icons.CHECK
            else -> Icons.ENTER
        }
        applyTheme()
        autoCaps()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        kv?.reset()
        super.onFinishInputView(finishingInput)
    }

    override fun onUpdateSelection(os: Int, oe: Int, ns: Int, ne: Int, cs: Int, ce: Int) {
        super.onUpdateSelection(os, oe, ns, ne, cs, ce)
        autoCaps()
    }

    private fun action(info: EditorInfo?): Int {
        val o = info?.imeOptions ?: return EditorInfo.IME_ACTION_NONE
        return if (o and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) EditorInfo.IME_ACTION_NONE else o and EditorInfo.IME_MASK_ACTION
    }

    private fun autoCaps() {
        val v = kv ?: return
        if (v.shift == 2 || manual) return
        val t = currentInputEditorInfo?.inputType ?: 0
        val caps = if (t == InputType.TYPE_NULL) 0 else currentInputConnection?.getCursorCapsMode(t) ?: 0
        v.shift = if (caps != 0) 1 else 0
    }

    private fun buzz() {
        val v = vib ?: return
        if (!v.hasVibrator()) return
        v.vibrate(
            if (Build.VERSION.SDK_INT >= 29) VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            else VibrationEffect.createOneShot(18, VibrationEffect.DEFAULT_AMPLITUDE)
        )
    }

    private fun key(k: K, c: Char) {
        val v = kv ?: return
        val ic = currentInputConnection
        when (k) {
            K.CHAR -> {
                ic?.commitText(c.toString(), 1)
                manual = false
                if (v.shift == 1) v.shift = 0
            }
            K.SPACE -> ic?.commitText(" ", 1)
            K.DEL -> sendDownUpKeyEvents(android.view.KeyEvent.KEYCODE_DEL)
            K.ENTER -> if (!sendDefaultEditorAction(true)) ic?.commitText("\n", 1)
            K.SHIFT -> {
                val now = SystemClock.uptimeMillis()
                v.shift = if (v.shift == 2) 0 else if (now - shiftAt < 350) 2 else if (v.shift == 1) 0 else 1
                shiftAt = now
                manual = true
            }
            K.SYM -> v.sym = !v.sym
            K.LANG -> {
                v.lang = (v.lang + if (c == '-') 2 else 1) % 3
                Store.lang = v.lang
            }
            K.EDIT -> {
                requestHideSelf(0)
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("edit", true))
            }
            K.IME -> getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
            K.HIDE -> requestHideSelf(0)
        }
    }
}
