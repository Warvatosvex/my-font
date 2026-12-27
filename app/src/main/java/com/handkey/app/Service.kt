package com.handkey.app

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.RectF
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager

@SuppressLint("ViewConstructor")
class OverlayStrip(ctx: Context, private val wm: WindowManager, private val lp: WindowManager.LayoutParams) : View(ctx) {
    private val dp = resources.displayMetrics.density
    private val ink = Ink()
    private var grab = 0f
    private var items = listOf<String>()
    var text = ""
        set(v) { field = v; items = Emo.clusters(v); invalidate() }

    override fun onDraw(cv: Canvas) {
        val r = RectF(0f, 0f, width.toFloat(), height.toFloat())
        ink.fill.color = 0xD9202327.toInt()
        cv.drawRoundRect(r, 16 * dp, 16 * dp, ink.fill)
        ink.fill.color = 0x66FFFFFF
        cv.drawRoundRect(RectF(r.centerX() - 14 * dp, 4 * dp, r.centerX() + 14 * dp, 6.5f * dp), 2 * dp, 2 * dp, ink.fill)
        val box = height * .72f
        val w = items.sumOf { ink.advance(it, box).toDouble() }.toFloat()
        val room = width - 28 * dp
        cv.save()
        cv.clipRect(12 * dp, 0f, width - 12 * dp, height.toFloat())
        ink.color(0xFFFFC46B.toInt())
        ink.line(cv, items, 14 * dp - (w - room).coerceAtLeast(0f), height * .72f, box)
        cv.restore()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> grab = e.rawY - lp.y
            MotionEvent.ACTION_MOVE -> {
                lp.y = (e.rawY - grab).toInt().coerceIn(0, resources.displayMetrics.heightPixels)
                runCatching { wm.updateViewLayout(this, lp) }
            }
            MotionEvent.ACTION_UP -> Store.overlayY = lp.y
        }
        return true
    }
}

class HandKeyboardService : InputMethodService() {
    private var kv: KeyboardView? = null
    private var shiftAt = 0L
    private var manual = false
    private var cursor = 0
    private var shown = false
    private var vib: Vibrator? = null
    private var strip: OverlayStrip? = null
    private lateinit var clip: ClipboardManager
    private lateinit var wm: WindowManager
    private val onStore: () -> Unit = { applyTheme(); refresh() }
    private val onClip = ClipboardManager.OnPrimaryClipChangedListener { copied(true) }
    private val update = Runnable { sync() }

    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        vib = getSystemService(Vibrator::class.java)
        clip = getSystemService(ClipboardManager::class.java)
        wm = applicationContext.getSystemService(WindowManager::class.java)
        clip.addPrimaryClipChangedListener(onClip)
        Store.listeners.add(onStore)
    }

    override fun onDestroy() {
        Store.listeners.remove(onStore)
        clip.removePrimaryClipChangedListener(onClip)
        hideStrip()
        super.onDestroy()
    }

    override fun onEvaluateFullscreenMode() = false

    override fun onCreateInputView(): View = KeyboardView(this, ::buzz, ::key).also {
        kv = it
        it.lang = Store.lang
        applyTheme()
    }

    private fun copied(remember: Boolean): String? = runCatching {
        val t = clip.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        val hidden = clip.primaryClipDescription?.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true
        if (remember && !hidden && !t.isNullOrBlank()) Store.addClip(t.take(5000))
        t
    }.getOrNull()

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
        cursor = info?.initialSelEnd ?: 0
        if (!restarting) {
            v.sym = cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE || cls == InputType.TYPE_CLASS_DATETIME
            v.panel = Panel.KEYS
            v.shift = 0
            manual = false
        }
        v.enterIcon = when (action(info)) {
            EditorInfo.IME_ACTION_SEARCH -> Icons.SEARCH
            EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_NEXT, EditorInfo.IME_ACTION_SEND -> Icons.NEXT
            EditorInfo.IME_ACTION_DONE -> Icons.CHECK
            else -> Icons.ENTER
        }
        shown = true
        applyTheme()
        autoCaps()
        refresh()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        shown = false
        hideStrip()
        kv?.reset()
        super.onFinishInputView(finishingInput)
    }

    override fun onWindowHidden() {
        shown = false
        hideStrip()
        super.onWindowHidden()
    }

    override fun onUpdateSelection(os: Int, oe: Int, ns: Int, ne: Int, cs: Int, ce: Int) {
        super.onUpdateSelection(os, oe, ns, ne, cs, ce)
        cursor = ne
        autoCaps()
        refresh()
    }

    private fun refresh() {
        val v = kv ?: return
        v.removeCallbacks(update)
        v.post(update)
    }

    private fun sync() {
        val v = kv ?: return
        val ic = currentInputConnection
        val before = if (v.secret || !shown) "" else ic?.getTextBeforeCursor(50, 0)?.toString().orEmpty().replace('\n', ' ')
        v.preview = before
        val act = action(currentInputEditorInfo)
        val mode = Store.overlay
        val wanted = shown && !v.secret && Settings.canDrawOverlays(this) &&
            (mode == 2 || (mode == 1 && (act == EditorInfo.IME_ACTION_SEARCH || act == EditorInfo.IME_ACTION_GO)))
        val all = if (wanted) before + ic?.getTextAfterCursor(50, 0)?.toString().orEmpty().replace('\n', ' ') else ""
        if (all.isBlank()) hideStrip() else showStrip(all, v)
    }

    @Suppress("DEPRECATION")
    private fun showStrip(t: String, v: View) {
        strip?.let { it.text = t; return }
        val m = resources.displayMetrics
        val h = (62 * m.density).toInt()
        val lp = WindowManager.LayoutParams(
            (m.widthPixels * .94f).toInt(), h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        val at = IntArray(2)
        v.getLocationOnScreen(at)
        val limit = if (at[1] > h) at[1] - h - (8 * m.density).toInt() else m.heightPixels / 2
        lp.y = Store.overlayY.let { if (it < 0) limit else minOf(it, limit) }
        val s = OverlayStrip(applicationContext, wm, lp)
        s.text = t
        if (runCatching { wm.addView(s, lp) }.isSuccess) strip = s
    }

    private fun hideStrip() {
        strip?.let { runCatching { wm.removeViewImmediate(it) } }
        strip = null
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

    private fun step(dir: Int) {
        val ic = currentInputConnection ?: return
        val t = (if (dir < 0) ic.getTextBeforeCursor(16, 0) else ic.getTextAfterCursor(16, 0))?.toString()
        if (t.isNullOrEmpty()) return
        val c = Emo.clusters(t)
        cursor = (cursor + dir * (if (dir < 0) c.last() else c.first()).length).coerceAtLeast(0)
        ic.setSelection(cursor, cursor)
    }

    private fun key(k: K, s: String) {
        val v = kv ?: return
        val ic = currentInputConnection
        when (k) {
            K.CHAR -> {
                ic?.commitText(s, 1)
                manual = false
                if (v.shift == 1) v.shift = 0
            }
            K.TEXT -> ic?.commitText(s, 1)
            K.SPACE -> ic?.commitText(" ", 1)
            K.DEL -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            K.LEFT -> step(-1)
            K.RIGHT -> step(1)
            K.ENTER -> if (!sendDefaultEditorAction(true)) ic?.commitText("\n", 1)
            K.SHIFT -> {
                val now = SystemClock.uptimeMillis()
                v.shift = if (v.shift == 2) 0 else if (now - shiftAt < 350) 2 else if (v.shift == 1) 0 else 1
                shiftAt = now
                manual = true
            }
            K.SYM -> v.sym = !v.sym
            K.LANG -> {
                v.lang = (v.lang + 1) % 3
                Store.lang = v.lang
            }
            K.CLIP -> if (v.panel == Panel.CLIPS) v.panel = Panel.KEYS else copied(true)?.takeIf { it.isNotEmpty() }?.let { ic?.commitText(it, 1) }
            K.CLIPS -> { copied(true); v.panel = Panel.CLIPS }
            K.CLEAR -> {
                Store.clips = emptyList()
                if (Build.VERSION.SDK_INT >= 28) runCatching { clip.clearPrimaryClip() }
                v.loadPanel()
            }
            K.MINE -> Store.myEmoji = !Store.myEmoji
            K.EDIT -> {
                requestHideSelf(0)
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("edit", true))
            }
            K.IME -> getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
            K.HIDE -> requestHideSelf(0)
            else -> {}
        }
        refresh()
    }
}
