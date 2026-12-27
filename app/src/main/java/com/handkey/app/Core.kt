package com.handkey.app

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import kotlin.math.hypot
import kotlin.math.roundToInt

class Stroke(val w: Float, val p: FloatArray) {
    val n get() = p.size / 2
}

fun smoothPath(p: FloatArray, s: Float, out: Path = Path()): Path {
    val n = p.size / 2
    if (n == 0) return out
    out.moveTo(p[0] * s, p[1] * s)
    if (n == 1) out.lineTo(p[0] * s + .1f, p[1] * s)
    for (i in 1 until n - 1) {
        val x = p[i * 2]; val y = p[i * 2 + 1]
        out.quadTo(x * s, y * s, (x + p[i * 2 + 2]) / 2 * s, (y + p[i * 2 + 3]) / 2 * s)
    }
    if (n > 1) out.lineTo(p[n * 2 - 2] * s, p[n * 2 - 1] * s)
    return out
}

class Glyph(val strokes: List<Stroke>) {
    val left: Float
    val width: Float
    private val cache = HashMap<Int, List<Path>>()

    init {
        var a = Float.MAX_VALUE
        var b = -Float.MAX_VALUE
        for (s in strokes) for (i in 0 until s.n) {
            a = minOf(a, s.p[i * 2] - s.w / 2)
            b = maxOf(b, s.p[i * 2] + s.w / 2)
        }
        left = if (a > b) 0f else a
        width = if (a > b) 0f else b - a
    }

    fun draw(c: Canvas, x: Float, y: Float, size: Float, paint: Paint) {
        val k = size.roundToInt().coerceAtLeast(1)
        if (cache.size > 12) cache.clear()
        val paths = cache.getOrPut(k) { strokes.map { smoothPath(it.p, k.toFloat()) } }
        c.save()
        c.translate(x, y)
        strokes.forEachIndexed { i, s ->
            paint.strokeWidth = s.w * k
            c.drawPath(paths[i], paint)
        }
        c.restore()
    }
}

object Vec {
    private const val STEP = .012f

    fun finish(raw: List<Float>): FloatArray {
        val out = ArrayList<Float>()
        out += raw[0]; out += raw[1]
        var px = raw[0]
        var py = raw[1]
        var i = 2
        while (i < raw.size) {
            val d = hypot(raw[i] - px, raw[i + 1] - py)
            if (d >= STEP) {
                px += (raw[i] - px) * STEP / d
                py += (raw[i + 1] - py) * STEP / d
                out += px; out += py
            } else i += 2
        }
        if (out.size > 2 && raw.size > 2) { out += raw[raw.size - 2]; out += raw[raw.size - 1] }
        var p = out.toFloatArray()
        repeat(2) {
            val q = p.copyOf()
            for (k in 2 until p.size - 2) q[k] = (p[k - 2] + 2 * p[k] + p[k + 2]) / 4
            p = q
        }
        return p
    }

    fun erase(src: List<Stroke>, ax: Float, ay: Float, bx: Float, by: Float, r: Float): List<Stroke> {
        val dx = bx - ax
        val dy = by - ay
        val l2 = dx * dx + dy * dy
        var changed = false
        val out = ArrayList<Stroke>()
        for (s in src) {
            val lim = r + s.w / 2
            val run = ArrayList<Float>()
            val parts = ArrayList<FloatArray>()
            var hit = false
            for (i in 0 until s.n) {
                val x = s.p[i * 2]; val y = s.p[i * 2 + 1]
                val t = if (l2 == 0f) 0f else (((x - ax) * dx + (y - ay) * dy) / l2).coerceIn(0f, 1f)
                if (hypot(x - ax - t * dx, y - ay - t * dy) < lim) {
                    hit = true
                    if (run.size > 2) parts += run.toFloatArray()
                    run.clear()
                } else { run += x; run += y }
            }
            if (!hit) out += s else {
                changed = true
                if (run.size > 2) parts += run.toFloatArray()
                parts.mapTo(out) { Stroke(s.w, it) }
            }
        }
        return if (changed) out else src
    }

    fun toJson(m: Map<Char, Glyph>): String {
        val root = JSONObject()
        for ((c, g) in m) root.put(c.toString(), JSONArray().also { arr ->
            for (s in g.strokes) arr.put(JSONObject().put("w", r4(s.w)).put("p", JSONArray().also { a -> s.p.forEach { a.put(r4(it)) } }))
        })
        return root.toString()
    }

    fun fromJson(t: String): Map<Char, Glyph> {
        val root = JSONObject(t)
        val m = HashMap<Char, Glyph>()
        for (k in root.keys()) {
            val a = root.getJSONArray(k)
            m[k[0]] = Glyph(List(a.length()) { i ->
                val o = a.getJSONObject(i)
                val p = o.getJSONArray("p")
                Stroke(o.getDouble("w").toFloat(), FloatArray(p.length()) { p.getDouble(it).toFloat() })
            })
        }
        return m
    }

    private fun r4(v: Float) = (v * 10000).roundToInt() / 10000.0
}

class Group(val title: String, val langs: String, val chars: String)

object Sym {
    private const val CYR = "АВСЕНІКМОРТХасеорхі"
    private const val LAT = "ABCEHIKMOPTXaceopxi"
    val groups = listOf(
        Group("RU · UK · EN", "RU, UK, EN", LAT),
        Group("RU · UK", "RU, UK", "БГДЖЗИЙЛПУФЦЧШЩЬЮЯбвгджзийклмнптуфцчшщьюя"),
        Group("UK", "UK", "ҐЄЇґєї"),
        Group("RU", "RU", "ЁЪЫЭёъыэ"),
        Group("EN", "EN", "DFGJLNQRSUVWYZbdfghjklmnqrstuvwyz"),
        Group("123 !?", "все раскладки", "0123456789.,!?:;-_()\"'«»№%@#\$€₴+=/*&")
    )
    val all = groups.joinToString("") { it.chars }

    fun canon(c: Char): Char {
        val i = CYR.indexOf(c)
        if (i >= 0) return LAT[i]
        return when (c) {
            '’', '‘', 'ʼ', '`' -> '\''
            '“', '”', '„' -> '"'
            else -> c
        }
    }

    fun groupOf(c: Char) = groups.indexOfFirst { canon(c) in it.chars }.coerceAtLeast(0)
}

object Store {
    private val map = HashMap<Char, Glyph>()
    private val io = Executors.newSingleThreadExecutor()
    private var file: File? = null
    private lateinit var prefs: SharedPreferences
    val listeners = CopyOnWriteArraySet<() -> Unit>()

    val count get() = map.size
    operator fun get(c: Char): Glyph? = map[Sym.canon(c)]

    var theme: Int
        get() = prefs.getInt("theme", 0)
        set(v) { prefs.edit().putInt("theme", v).apply(); notifyAllViews() }
    var lang: Int
        get() = prefs.getInt("lang", 0)
        set(v) = prefs.edit().putInt("lang", v).apply()

    fun init(ctx: Context) {
        if (file != null) return
        val app = ctx.applicationContext
        prefs = app.getSharedPreferences("handkey", Context.MODE_PRIVATE)
        val f = File(app.filesDir, "glyphs.json")
        file = f
        try {
            if (f.exists() || File(f.path + ".bak").exists()) map.putAll(Vec.fromJson(String(AtomicFile(f).readFully())))
        } catch (e: Exception) {
            f.renameTo(File(app.filesDir, "glyphs-broken.json"))
        }
    }

    fun put(c: Char, strokes: List<Stroke>) {
        val k = Sym.canon(c)
        if (strokes.isEmpty()) map.remove(k) else map[k] = Glyph(strokes)
        val snap = HashMap(map)
        val f = file
        if (f != null) io.execute {
            val a = AtomicFile(f)
            val o = a.startWrite()
            try {
                o.write(Vec.toJson(snap).toByteArray())
                a.finishWrite(o)
            } catch (e: Exception) { a.failWrite(o) }
        }
        notifyAllViews()
    }

    private fun notifyAllViews() = listeners.forEach { it() }
}

class Ink {
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val text = Paint(Paint.ANTI_ALIAS_FLAG)
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    fun color(c: Int) { stroke.color = c; text.color = c }

    fun advance(c: Char, box: Float): Float {
        if (c == ' ') return box * .24f
        val g = Store[c]
        if (g != null) return (g.width + .07f) * box
        text.textSize = box * FALLBACK
        return text.measureText(c.toString()) + box * .02f
    }

    fun draw(cv: Canvas, c: Char, x: Float, base: Float, box: Float): Float {
        val adv = advance(c, box)
        if (c == ' ') return adv
        val g = Store[c]
        if (g != null) g.draw(cv, x + (.035f - g.left) * box, base - BASE * box, box, stroke)
        else cv.drawText(c.toString(), x + box * .01f, base, text)
        return adv
    }

    fun centered(cv: Canvas, c: Char, cx: Float, cy: Float, cap: Float, maxW: Float) {
        var box = cap / (BASE - TOP)
        val a = advance(c, box)
        if (a > maxW) box *= maxW / a
        draw(cv, c, cx - advance(c, box) / 2, cy + box * (BASE - TOP) / 2, box)
    }

    fun wrap(t: String, box: Float, maxW: Float): List<String> {
        val lines = ArrayList<String>()
        for (para in t.split('\n')) {
            var line = StringBuilder()
            var w = 0f
            for (word in para.split(' ')) {
                val ww = word.sumOf { advance(it, box).toDouble() }.toFloat()
                val sp = if (line.isEmpty()) 0f else advance(' ', box)
                if (line.isNotEmpty() && w + sp + ww > maxW) {
                    lines += line.toString(); line = StringBuilder(); w = 0f
                } else if (sp > 0f) { line.append(' '); w += sp }
                for (ch in word) {
                    val a = advance(ch, box)
                    if (w + a > maxW && line.isNotEmpty()) { lines += line.toString(); line = StringBuilder(); w = 0f }
                    line.append(ch); w += a
                }
            }
            lines += line.toString()
        }
        return lines
    }

    fun icon(cv: Canvas, d: String, cx: Float, cy: Float, size: Float, color: Int, width: Float = 1.9f) {
        val k = size / 24f
        val x0 = cx - size / 2
        val y0 = cy - size / 2
        val t = d.split(' ')
        val p = Path()
        var i = 0
        fun x() = x0 + t[i++].toFloat() * k
        fun y() = y0 + t[i++].toFloat() * k
        while (i < t.size) when (t[i++]) {
            "M" -> p.moveTo(x(), y())
            "L" -> p.lineTo(x(), y())
            "C" -> p.cubicTo(x(), y(), x(), y(), x(), y())
            "Z" -> p.close()
        }
        stroke.color = color
        stroke.strokeWidth = width * k
        cv.drawPath(p, stroke)
    }

    companion object {
        const val TOP = .22f
        const val MID = .42f
        const val BASE = .72f
        const val FALLBACK = .7f
    }
}

object Icons {
    const val EDIT = "M 4 20 L 5 15.5 L 16 4.5 L 19.5 8 L 8.5 19 Z M 13.5 7 L 17 10.5"
    const val KEYS = "M 3 6 L 21 6 L 21 18 L 3 18 Z M 6.5 10 L 7 10 M 10 10 L 10.5 10 M 13.5 10 L 14 10 M 17 10 L 17.5 10 M 8 14.5 L 16 14.5"
    const val UNDO = "M 8 4.5 L 4 8.5 L 8 12.5 M 4 8.5 L 14 8.5 C 21.5 8.5 21.5 19 14 19 L 9 19"
    const val REDO = "M 16 4.5 L 20 8.5 L 16 12.5 M 20 8.5 L 10 8.5 C 2.5 8.5 2.5 19 10 19 L 15 19"
    const val ERASER = "M 9 20 L 3.5 14.5 L 14 4 L 20.5 10.5 L 11 20 Z M 8.5 9.5 L 15 16 M 11 20 L 20 20"
    const val TRASH = "M 4 7 L 20 7 M 9 7 L 9 4 L 15 4 L 15 7 M 6 7 L 7 20 L 17 20 L 18 7 M 10 11 L 10 16 M 14 11 L 14 16"
    const val EYE = "M 2.5 12 C 7 4 17 4 21.5 12 C 17 20 7 20 2.5 12 Z M 12 9 C 16 9 16 15 12 15 C 8 15 8 9 12 9 Z"
    const val CHECK = "M 5 12.5 L 10 17.5 L 19.5 7"
    const val SHIFT = "M 12 4 L 4 12.5 L 8.5 12.5 L 8.5 19 L 15.5 19 L 15.5 12.5 L 20 12.5 Z"
    const val DEL = "M 8.5 5.5 L 21 5.5 L 21 18.5 L 8.5 18.5 L 2.5 12 Z M 12 9.5 L 17 14.5 M 17 9.5 L 12 14.5"
    const val ENTER = "M 20 6 L 20 13 L 5 13 M 9 9 L 5 13 L 9 17"
    const val SEARCH = "M 11 4 C 20 4 20 17.5 11 17.5 C 2 17.5 2 4 11 4 Z M 16 16 L 20.5 20.5"
    const val NEXT = "M 4 12 L 20 12 M 14 6 L 20 12 L 14 18"
    const val DOWN = "M 5 9 L 12 16 L 19 9"
}
