package com.handkey.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.ceil

enum class K { CHAR, SHIFT, DEL, SYM, LANG, SPACE, ENTER, EDIT, IME, HIDE, CLIP, CLIPS, CLEAR, EMOJI, ABC, MINE, TAB, TEXT, LEFT, RIGHT }
enum class Panel { KEYS, EMOJI, CLIPS }

class Key(val k: K, val s: String = "", val u: Float = 1f) { val r = RectF() }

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
    const val SIGNS = ",?!-():;"

    fun rows(lang: Int, sym: Boolean): List<List<Key>> {
        val l = if (sym) symbols else letters[lang]
        val cols = l[0].length.toFloat()
        fun row(s: String, u: Float = 1f) = s.map { Key(K.CHAR, it.toString(), u) }
        val third = if (sym) row(l[2], (cols - 1.6f) / l[2].length) + Key(K.DEL, u = 1.6f)
        else ((cols - l[2].length) / 2).let { listOf(Key(K.SHIFT, u = it)) + row(l[2]) + Key(K.DEL, u = it) }
        val bottom = listOf(
            Key(K.SYM, u = 1.4f), Key(K.LANG, u = 1.2f), Key(K.CHAR, ",", .9f),
            Key(K.SPACE, u = 4f), Key(K.CHAR, ".", .9f), Key(K.ENTER, u = 1.6f)
        )
        return listOf(row(DIGITS), row(l[0]), row(l[1]), third, bottom)
    }
}

@SuppressLint("ViewConstructor")
class KeyboardView(ctx: Context, private val onPress: () -> Unit, private val onKey: (K, String) -> Unit) : View(ctx) {
    private val dp = resources.displayMetrics.density
    private val ink = Ink()
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val bar = listOf(Key(K.EDIT), Key(K.CLIP), Key(K.EMOJI), Key(K.IME), Key(K.HIDE))
    private val strip = RectF()
    private var rows = Layouts.rows(0, false)
    private var extra = listOf<Key>()
    private var menu = listOf<Key>()
    private var menuSel = -1
    private val menuR = RectF()
    private val down = LinkedHashMap<Int, Key>()
    private val downX = HashMap<Int, Float>()
    private var popup: Key? = null
    private var spaceMoved = false
    private var repeats = 0

    private var items = listOf<String>()
    private var tab = 0
    private val area = RectF()
    private var scroll = 0f
    private var stripScroll = 0f
    private var stripW = 0f
    private var dragId = -1
    private var dragStrip = false
    private var dragged = false
    private var lastX = 0f
    private var lastY = 0f
    private val scroller = OverScroller(ctx)
    private var tracker: VelocityTracker? = null

    private val hidePopup = Runnable { popup = null; invalidate() }
    private val repeat = object : Runnable {
        override fun run() {
            repeats++
            onKey(K.DEL, "")
            if (repeats > 35) onKey(K.DEL, "")
            postDelayed(this, (90L - repeats * 4).coerceAtLeast(22))
        }
    }
    private val longPress = Runnable {
        val (id, k) = down.entries.lastOrNull()?.toPair() ?: return@Runnable
        if (k.k == K.CLIP) {
            down.remove(id)
            onPress()
            onKey(K.CLIPS, "")
        } else if (k.k == K.CHAR && k.s == ".") {
            onPress()
            openMenu(k)
        }
    }

    var lang = 0
        set(v) { field = v; rebuild() }
    var sym = false
        set(v) { field = v; rebuild() }
    var panel = Panel.KEYS
        set(v) { field = v; if (v == Panel.EMOJI) tab = if (Store.recent.isEmpty()) 1 else 0; loadPanel(); rebuild() }
    var shift = 0
        set(v) { if (field != v) { field = v; invalidate() } }
    var dark = true
        set(v) { field = v; invalidate() }
    var secret = false
    var enterIcon = Icons.ENTER
        set(v) { field = v; invalidate() }
    private var typed = listOf<String>()
    var preview = ""
        set(v) {
            field = v
            typed = Emo.clusters(v)
            stripW = typed.sumOf { ink.advance(it, stripBox).toDouble() }.toFloat()
            stripScroll = maxScrollX()
            invalidate()
        }

    val bg get() = if (dark) 0xFF17181B.toInt() else 0xFFE4E6EB.toInt()
    private val keyC get() = if (dark) 0xFF36383D.toInt() else 0xFFFFFFFF.toInt()
    private val funC get() = if (dark) 0xFF26282C.toInt() else 0xFFCDD1D9.toInt()
    private val pressC get() = if (dark) 0xFF5A5D65.toInt() else 0xFFB3B9C5.toInt()
    private val fg get() = if (dark) 0xFFF4F5F7.toInt() else 0xFF15171B.toInt()
    private val dim get() = if (dark) 0xFFA4A8B0.toInt() else 0xFF5B616C.toInt()
    private val accent = 0xFF3E82F7.toInt()

    private val land get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val barH get() = (if (land) 36 else 44) * dp
    private val rowH get() = (if (land) 38 else 52) * dp
    private val stripBox get() = barH * .74f
    private val cols get() = if (land) 14 else 8
    private val cell get() = 48 * dp
    private fun maxScrollX() = (stripW + 20 * dp - strip.width()).coerceAtLeast(0f)
    private fun maxScroll(): Float {
        val n = if (panel == Panel.EMOJI) ceil(items.size / cols.toFloat()) else items.size.toFloat()
        return (n * cell + 6 * dp - area.height()).coerceAtLeast(0f)
    }

    fun loadPanel() {
        scroller.forceFinished(true)
        scroll = 0f
        items = when (panel) {
            Panel.KEYS -> emptyList()
            Panel.CLIPS -> Store.clips
            Panel.EMOJI -> if (tab == 0) Store.recent else Emo.cats[tab - 1].filter { ink.text.hasGlyph(it) }
        }
        invalidate()
    }

    private fun rebuild() {
        rows = Layouts.rows(lang, sym)
        reset()
        place()
        invalidate()
    }

    private fun place() {
        val w = width.toFloat()
        if (w == 0f) return
        val pad = 3 * dp
        val gx = (if (rows[1].size > 10) 2f else 2.6f) * dp
        val gy = (if (land) 2.5f else 3.5f) * dp
        fun lay(row: List<Key>, i: Int, cols: Float) {
            val total = row.sumOf { it.u.toDouble() }.toFloat()
            val unit = (w - 2 * pad) / maxOf(cols, total)
            var x = pad + (maxOf(cols, total) - total) * unit / 2
            val y = barH + i * rowH
            for (k in row) {
                k.r.set(x + gx, y + gy, x + k.u * unit - gx, y + rowH - gy)
                x += k.u * unit
            }
        }
        rows.forEachIndexed { i, row -> lay(row, i, if (i in 1..3) rows[1].size.toFloat() else 0f) }
        val b = 38 * dp
        for (i in 0..2) bar[i].r.set(pad + i * b, 2 * dp, pad + (i + 1) * b, barH - 2 * dp)
        for (i in 3..4) bar[i].r.set(w - pad - (5 - i) * b, 2 * dp, w - pad - (4 - i) * b, barH - 2 * dp)
        strip.set(bar[2].r.right + 3 * dp, 5 * dp, bar[3].r.left - 3 * dp, barH - 5 * dp)
        stripScroll = maxScrollX()
        if (panel == Panel.EMOJI) {
            val top = List(7) { Key(K.TAB, it.toString()) }
            val bottom = listOf(Key(K.ABC, u = 1.6f), Key(K.MINE, u = 2.6f), Key(K.SPACE, u = 3.6f), Key(K.DEL, u = 1.6f))
            lay(top, 0, 0f); lay(bottom, 4, 0f)
            extra = top + bottom
        } else if (panel == Panel.CLIPS) {
            val top = listOf(Key(K.TEXT, "", 6f), Key(K.CLEAR, u = 3f))
            val bottom = listOf(Key(K.ABC, u = 1.6f), Key(K.SPACE, u = 6.2f), Key(K.DEL, u = 1.6f))
            lay(top, 0, 0f); lay(bottom, 4, 0f)
            extra = listOf(top[1]) + bottom
        } else extra = emptyList()
        area.set(0f, barH + rowH, w, barH + 4 * rowH)
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(wSpec), (barH + 5 * rowH + 6 * dp).toInt())

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = place()

    private fun shown(k: Key) = if (shift > 0 && !sym && panel == Panel.KEYS) k.s.uppercase() else k.s

    override fun onDraw(cv: Canvas) {
        cv.drawColor(bg)
        for (k in bar) {
            val on = (k.k == K.EMOJI && panel == Panel.EMOJI) || (k.k == K.CLIP && panel == Panel.CLIPS)
            if (k in down.values) round(cv, k.r, pressC, 12f)
            val d = when (k.k) { K.EDIT -> Icons.EDIT; K.CLIP -> Icons.CLIP; K.EMOJI -> Icons.SMILE; K.IME -> Icons.KEYS; else -> Icons.DOWN }
            ink.icon(cv, d, k.r.centerX(), k.r.centerY(), 21 * dp, if (on) accent else dim)
        }
        drawStrip(cv)
        if (panel == Panel.KEYS) for (row in rows) for (k in row) drawKey(cv, k)
        else {
            drawItems(cv)
            for (k in extra) drawKey(cv, k)
        }
        popup?.let { drawPopup(cv, it) }
        if (menu.isNotEmpty()) drawMenu(cv)
    }

    private fun round(cv: Canvas, r: RectF, c: Int, rad: Float) {
        ink.fill.color = c
        cv.drawRoundRect(r, rad * dp, rad * dp, ink.fill)
    }

    private fun drawStrip(cv: Canvas) {
        round(cv, strip, funC, 12f)
        cv.save()
        cv.clipRect(strip.left + 4 * dp, strip.top, strip.right - 4 * dp, strip.bottom)
        val base = strip.centerY() + stripBox * .25f
        val x = strip.left + 10 * dp - stripScroll
        ink.color(fg)
        ink.line(cv, typed, x, base, stripBox)
        ink.fill.color = accent
        cv.drawRect(x + stripW + dp, strip.top + 6 * dp, x + stripW + 2.5f * dp, strip.bottom - 6 * dp, ink.fill)
        cv.restore()
    }

    private fun drawItems(cv: Canvas) {
        cv.save()
        cv.clipRect(area.left, area.top, area.right, area.bottom)
        ink.color(fg)
        if (items.isEmpty()) label(cv, if (panel == Panel.CLIPS) "Здесь появятся скопированные тексты" else "Пока пусто", area.centerX(), area.centerY(), 14f, dim)
        val per = if (panel == Panel.EMOJI) cols else 1
        val cw = area.width() / per
        for (i in items.indices) {
            val y = area.top + (i / per) * cell - scroll
            if (y > area.bottom || y + cell < area.top) continue
            if (per > 1) ink.centered(cv, items[i], (i % per + .5f) * cw, y + cell / 2, 19 * dp, cw - 4 * dp)
            else {
                val r = RectF(8 * dp, y + 3 * dp, area.right - 8 * dp, y + cell - 3 * dp)
                round(cv, r, keyC, 10f)
                ink.text.textSize = 14 * dp
                ink.text.color = fg
                val s = items[i].replace('\n', ' ').take(200)
                val n = ink.text.breakText(s, true, r.width() - 28 * dp, null)
                cv.drawText(if (n < s.length) s.take(n - 1) + "…" else s, r.left + 12 * dp, r.centerY() + 5 * dp, ink.text)
            }
        }
        cv.restore()
    }

    private fun drawKey(cv: Canvas, k: Key) {
        val pressed = k in down.values
        if (!dark && k.k != K.TAB) round(cv, RectF(k.r.left, k.r.top + dp, k.r.right, k.r.bottom + dp), 0xFFBCC1CB.toInt(), 8f)
        val light = k.k == K.CHAR || k.k == K.SPACE
        round(cv, k.r, when {
            pressed -> pressC
            k.k == K.ENTER -> accent
            k.k == K.TAB -> if (k.s == tab.toString()) keyC else bg
            light -> keyC
            else -> funC
        }, 8f)
        val cx = k.r.centerX()
        val cy = k.r.centerY()
        when (k.k) {
            K.CHAR -> {
                ink.color(fg)
                ink.centered(cv, shown(k), cx, cy, (if (land) 13 else 16) * dp, k.r.width() - 3 * dp)
            }
            K.SHIFT -> {
                ink.icon(cv, Icons.SHIFT, cx, cy, 22 * dp, if (shift > 0) accent else fg, if (shift > 0) 2.6f else 1.9f)
                if (shift == 2) { ink.fill.color = accent; cv.drawCircle(k.r.right - 6 * dp, k.r.top + 6 * dp, 2.2f * dp, ink.fill) }
            }
            K.DEL -> ink.icon(cv, Icons.DEL, cx, cy, 22 * dp, fg)
            K.ENTER -> ink.icon(cv, enterIcon, cx, cy, 22 * dp, -1)
            K.SYM -> label(cv, if (sym) (if (lang < 2) "АБВ" else "ABC") else "!#1", cx, cy, 15f, fg)
            K.ABC -> label(cv, "ABC", cx, cy, 15f, fg)
            K.MINE -> label(cv, if (Store.myEmoji) "Мои" else "Обычные", cx, cy, 14f, if (Store.myEmoji) accent else fg)
            K.CLEAR -> label(cv, "Очистить", cx, cy, 14f, fg)
            K.TAB -> if (k.s == "0") ink.icon(cv, Icons.CLOCK, cx, cy, 20 * dp, dim)
            else { ink.color(fg); ink.centered(cv, Emo.cats[k.s.toInt() - 1][0], cx, cy, 14 * dp, k.r.width()) }
            K.LANG -> label(cv, Layouts.codes[lang], cx, cy, 15f, fg)
            K.SPACE -> label(cv, if (panel == Panel.KEYS) "‹  ${Layouts.names[lang]}  ›" else "Пробел", cx, cy, 13f, dim)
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

    private fun shadowed(cv: Canvas, r: RectF) {
        round(cv, RectF(r.left - dp, r.top, r.right + dp, r.bottom + 2 * dp), 0x40000000, 15f)
        round(cv, r, if (dark) 0xFF4C4F57.toInt() else 0xFFFFFFFF.toInt(), 14f)
    }

    private fun drawPopup(cv: Canvas, k: Key) {
        val w = maxOf(k.r.width() + 14 * dp, 50 * dp)
        val h = 62 * dp
        val x = (k.r.centerX() - w / 2).coerceIn(2 * dp, width - w - 2 * dp)
        val y = maxOf(k.r.top - h - 4 * dp, dp)
        val r = RectF(x, y, x + w, y + h)
        shadowed(cv, r)
        ink.color(fg)
        ink.centered(cv, shown(k), r.centerX(), r.centerY(), 27 * dp, w - 8 * dp)
    }

    private fun openMenu(k: Key) {
        val c = 38 * dp
        val w = c * Layouts.SIGNS.length + 8 * dp
        val x = (k.r.centerX() - w / 2).coerceIn(2 * dp, maxOf(2 * dp, width - w - 2 * dp))
        menuR.set(x, k.r.top - 60 * dp, x + w, k.r.top - 8 * dp)
        menu = Layouts.SIGNS.mapIndexed { i, ch ->
            Key(K.CHAR, ch.toString()).also { it.r.set(x + 4 * dp + i * c, menuR.top + 4 * dp, x + 4 * dp + (i + 1) * c, menuR.bottom - 4 * dp) }
        }
        menuSel = -1
        popup = null
        invalidate()
    }

    private fun drawMenu(cv: Canvas) {
        shadowed(cv, menuR)
        menu.forEachIndexed { i, k ->
            if (i == menuSel) round(cv, k.r, accent, 10f)
            ink.color(if (i == menuSel) -1 else fg)
            ink.centered(cv, k.s, k.r.centerX(), k.r.centerY(), 19 * dp, k.r.width())
        }
    }

    private fun menuAt(x: Float, y: Float) = if (y > menuR.bottom + 4 * dp || y < menuR.top - 30 * dp) -1 else menu.indexOfFirst { x >= it.r.left && x < it.r.right }

    private fun closeMenu(pick: Int) {
        val s = menu.getOrNull(pick)?.s
        menu = emptyList()
        menuSel = -1
        invalidate()
        if (s != null) onKey(K.CHAR, s)
    }

    private fun find(x: Float, y: Float): Key? {
        if (y < barH) return bar.firstOrNull { x >= it.r.left && x < it.r.right }
        val i = ((y - barH) / rowH).toInt().coerceIn(0, 4)
        val row = if (panel == Panel.KEYS) rows[i] else extra.filter { y >= it.r.top - 6 * dp && y <= it.r.bottom + 12 * dp }
        return row.minByOrNull { if (x < it.r.left) it.r.left - x else if (x > it.r.right) x - it.r.right else 0f }
    }

    private fun press(id: Int, x: Float, y: Float) {
        if (menu.isNotEmpty()) {
            if (down.isNotEmpty()) return
            closeMenu(menuAt(x, y))
            return
        }
        val inStrip = y < barH && x > strip.left && x < strip.right
        if (inStrip || (panel != Panel.KEYS && y > area.top && y < area.bottom)) {
            if (dragId >= 0) return
            scroller.forceFinished(true)
            dragId = id; dragStrip = inStrip; dragged = false; lastX = x; lastY = y
            return
        }
        val k = find(x, y) ?: return
        for (other in down.keys.toList()) release(other)
        down[id] = k
        downX[id] = x
        onPress()
        removeCallbacks(longPress)
        if (k.k == K.DEL) { repeats = 0; onKey(K.DEL, ""); postDelayed(repeat, 380) }
        if (k.k == K.SPACE) spaceMoved = false
        if (k.k == K.CLIP || (k.k == K.CHAR && k.s == ".")) postDelayed(longPress, 380)
        showPopup(k)
        invalidate()
    }

    private fun showPopup(k: Key) {
        removeCallbacks(hidePopup)
        popup = if (k.k == K.CHAR && !secret) k else null
    }

    private fun release(id: Int) {
        val k = down.remove(id) ?: return
        downX.remove(id)
        removeCallbacks(repeat)
        removeCallbacks(longPress)
        postDelayed(hidePopup, 70)
        invalidate()
        if (menu.isNotEmpty()) { if (menuSel >= 0) closeMenu(menuSel); return }
        when (k.k) {
            K.DEL -> {}
            K.SPACE -> if (!spaceMoved) onKey(K.SPACE, "")
            K.CHAR -> onKey(K.CHAR, shown(k))
            K.TAB -> { tab = k.s.toInt(); loadPanel() }
            K.ABC -> panel = Panel.KEYS
            K.EMOJI -> panel = if (panel == Panel.EMOJI) Panel.KEYS else Panel.EMOJI
            else -> onKey(k.k, "")
        }
    }

    private fun move(id: Int, x: Float, y: Float) {
        val cur = down[id] ?: return
        if (menu.isNotEmpty()) {
            val n = menuAt(x, y)
            if (n != menuSel) { menuSel = n; invalidate() }
            return
        }
        if (cur.k == K.SPACE) {
            var d = x - (downX[id] ?: x)
            while (true) {
                val step = (if (spaceMoved) 11 else 22) * dp
                if (abs(d) < step) break
                spaceMoved = true
                onKey(if (d > 0) K.RIGHT else K.LEFT, "")
                val s = if (d > 0) step else -step
                downX[id] = (downX[id] ?: x) + s
                d -= s
            }
            return
        }
        val m = 8 * dp
        if (cur.k != K.CHAR || (x > cur.r.left - m && x < cur.r.right + m && y > cur.r.top - m && y < cur.r.bottom + m)) return
        val n = if (y < barH) null else find(x, y)
        if (n != null && n.k == K.CHAR && n !== cur) { removeCallbacks(longPress); down[id] = n; showPopup(n); invalidate() }
    }

    private fun drag(x: Float, y: Float) {
        if (!dragged && abs(x - lastX) + abs(y - lastY) < 8 * dp) return
        dragged = true
        if (dragStrip) stripScroll = (stripScroll + lastX - x).coerceIn(0f, maxScrollX())
        else scroll = (scroll + lastY - y).coerceIn(0f, maxScroll())
        lastX = x; lastY = y
        invalidate()
    }

    private fun drop(x: Float, y: Float) {
        dragId = -1
        if (dragStrip) return
        if (dragged) {
            tracker?.let {
                it.computeCurrentVelocity(1000)
                scroller.fling(0, scroll.toInt(), 0, -it.yVelocity.toInt(), 0, 0, 0, maxScroll().toInt())
                invalidate()
            }
            return
        }
        val row = ((y - area.top + scroll) / cell).toInt()
        val i = if (panel == Panel.EMOJI) row * cols + (x / (area.width() / cols)).toInt() else row
        items.getOrNull(i)?.let {
            onPress()
            onKey(K.TEXT, it)
            if (panel == Panel.EMOJI) Store.addRecent(it) else panel = Panel.KEYS
        }
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) { scroll = scroller.currY.toFloat().coerceIn(0f, maxScroll()); invalidate() }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex
        if (e.actionMasked == MotionEvent.ACTION_DOWN) tracker = VelocityTracker.obtain()
        tracker?.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> press(e.getPointerId(i), e.getX(i), e.getY(i))
            MotionEvent.ACTION_MOVE -> for (j in 0 until e.pointerCount) {
                val id = e.getPointerId(j)
                if (id == dragId) drag(e.getX(j), e.getY(j)) else move(id, e.getX(j), e.getY(j))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val id = e.getPointerId(i)
                if (id == dragId) drop(e.getX(i), e.getY(i)) else release(id)
            }
            MotionEvent.ACTION_CANCEL -> reset()
        }
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) { tracker?.recycle(); tracker = null }
        return true
    }

    fun reset() {
        down.clear()
        downX.clear()
        popup = null
        menu = emptyList()
        menuSel = -1
        dragId = -1
        removeCallbacks(repeat)
        removeCallbacks(longPress)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        reset()
        super.onDetachedFromWindow()
    }
}
