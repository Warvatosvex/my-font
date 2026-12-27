package com.handkey.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Restores vector strokes from a screenshot of the first app version's test field. */
object Trace {
    class Mask(val w: Int, val h: Int, val on: BooleanArray) {
        fun at(x: Int, y: Int) = x in 0 until w && y in 0 until h && on[y * w + x]
    }
    class Sheet(val found: Map<String, Glyph>, val skipped: Int, val error: String?)

    val sheets = Sym.all.toList().chunked(24).map { it.joinToString(" ") }

    private fun amber(c: Int): Boolean {
        val r = c shr 16 and 255; val g = c shr 8 and 255; val b = c and 255
        val a = (r - 0x17) / 232f
        return a > .5f && abs(g - 0x1B - a * 169) < 34 && abs(b - 0x1F - a * 76) < 40
    }

    /** [system] returns the same char drawn by the phone's own font, in a box x box mask with the same baseline. */
    fun read(px: IntArray, w: Int, h: Int, dens: Float, text: String, system: (String, Int) -> Mask?): Sheet {
        val want = text.split(' ')
        val m = Mask(w, h, BooleanArray(px.size) { amber(px[it]) })
        var field = -1
        for (y in 0 until h) {
            var run = 0
            var best = 0
            for (x in 0 until w) { if (m.on[y * w + x]) { run++; if (run > best) best = run } else run = 0 }
            if (best > w * .6f) field = y
        }
        if (field < 0) return Sheet(emptyMap(), 0, "Не вижу активное поле ввода. Коснись его и сделай скриншот снова")
        val box = 46 * dens
        val y0 = field + 1 + 10 * dens
        val comp = parts(m, (y0 - box * .1f).toInt().coerceIn(0, h))
        val lines = ArrayList<List<List<IntArray>>>()
        fun split(th: Float): Int {
            lines.clear()
            var n = 0
            var i = 0
            while (n < want.size) {
                val base = y0 + box * (i * .95f + .75f)
                val row = comp.filter { c -> val my = (c.minOf { it[1] } + c.maxOf { it[1] }) / 2f; my > base - .70f * box && my <= base + .25f * box }
                    .sortedBy { c -> c.minOf { it[0] } }
                if (row.isEmpty()) break
                val groups = ArrayList<MutableList<IntArray>>()
                var right = -1e9f
                for (c in row) {
                    if (c.minOf { it[0] } - right > th * box) groups += ArrayList<IntArray>()
                    groups.last() += c
                    right = maxOf(right, c.maxOf { it[0] }.toFloat())
                }
                lines += groups
                n += groups.size
                i++
            }
            return n
        }
        val got = floatArrayOf(.26f, .24f, .28f, .22f, .30f, .20f, .18f).map { it to split(it) }
        val th = got.firstOrNull { it.second == want.size }?.first
            ?: return Sheet(emptyMap(), 0, "Вижу ${got[0].second} знаков из ${want.size}. Проверь, что вставлен именно этот набор и он виден целиком")
        split(th)
        val found = LinkedHashMap<String, Glyph>()
        var skipped = 0
        var k = 0
        lines.forEachIndexed { i, line ->
            val top = y0 + box * (i * .95f + .75f) - Ink.BASE * box
            for (g in line) {
                val c = want[k++]
                val b = box.roundToInt()
                val left = g.minOf { it[0] }
                val gw = g.maxOf { it[0] } - left + 1
                val mask = Mask(gw + 4, b + 8, BooleanArray((gw + 4) * (b + 8)))
                for (p in g) {
                    val y = (p[1] - top).roundToInt() + 4
                    if (y in 0 until mask.h) mask.on[y * mask.w + p[0] - left + 2] = true
                }
                val sys = system(c, b)
                if (sys != null && same(mask, sys)) { skipped++; continue }
                val x0 = .5f - gw / 2f / box
                found[c] = Glyph(strokes(mask).map { s -> Stroke(s.w / box, FloatArray(s.p.size) { if (it % 2 == 0) (s.p[it] - 1.5f) / box + x0 else (s.p[it] - 3.5f) / box }) })
            }
        }
        return Sheet(found, skipped, null)
    }

    private fun same(a: Mask, b: Mask): Boolean {
        fun left(m: Mask) = (0 until m.w).firstOrNull { x -> (0 until m.h).any { m.at(x, it) } } ?: 0
        val dx = left(b) - left(a)
        var best = 0f
        fun near(m: Mask, x: Int, y: Int) = m.at(x, y) || m.at(x - 1, y) || m.at(x + 1, y) || m.at(x, y - 1) || m.at(x, y + 1)
        for (sx in -1..1) for (sy in -1..1) {
            var na = 0; var nb = 0; var ha = 0; var hb = 0
            for (y in -2 until maxOf(a.h, b.h) + 8) for (x in -2 until maxOf(a.w, b.w) + 2) {
                val bx = x + dx + sx; val by = y - 4 + sy
                if (a.at(x, y)) { na++; if (near(b, bx, by)) ha++ }
                if (b.at(bx, by)) { nb++; if (near(a, x, y)) hb++ }
            }
            if (na > 0 && nb > 0) best = maxOf(best, minOf(ha / na.toFloat(), hb / nb.toFloat()))
        }
        return best > .975f
    }

    private fun parts(m: Mask, from: Int): List<List<IntArray>> {
        val seen = BooleanArray(m.on.size)
        val out = ArrayList<List<IntArray>>()
        for (y in from until m.h) for (x in 0 until m.w) {
            if (!m.on[y * m.w + x] || seen[y * m.w + x]) continue
            val q = arrayListOf(intArrayOf(x, y))
            seen[y * m.w + x] = true
            var i = 0
            while (i < q.size) {
                val (cx, cy) = q[i++]
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = cx + dx; val ny = cy + dy
                    if (ny >= from && m.at(nx, ny) && !seen[ny * m.w + nx]) { seen[ny * m.w + nx] = true; q += intArrayOf(nx, ny) }
                }
            }
            if (q.size > 5) out += q
        }
        return out
    }

    private fun thin(m: Mask): Mask {
        val a = m.on.copyOf()
        val g = Mask(m.w, m.h, a)
        val nx = intArrayOf(0, 1, 1, 1, 0, -1, -1, -1)
        val ny = intArrayOf(-1, -1, 0, 1, 1, 1, 0, -1)
        var again = true
        while (again) {
            again = false
            for (pass in 0..1) {
                val del = ArrayList<Int>()
                for (y in 0 until m.h) for (x in 0 until m.w) {
                    if (!a[y * m.w + x]) continue
                    val p = BooleanArray(8) { g.at(x + nx[it], y + ny[it]) }
                    val b = p.count { it }
                    if (b !in 2..6 || (0..7).count { !p[it] && p[(it + 1) % 8] } != 1) continue
                    val ok = if (pass == 0) !(p[0] && p[2] && p[4]) && !(p[2] && p[4] && p[6]) else !(p[0] && p[2] && p[6]) && !(p[0] && p[4] && p[6])
                    if (ok) del += y * m.w + x
                }
                del.forEach { a[it] = false }
                if (del.isNotEmpty()) again = true
            }
        }
        return g
    }

    private fun strokes(m: Mask): List<Stroke> = parts(m, 0).flatMap { c ->
        val one = Mask(m.w, m.h, BooleanArray(m.on.size)).also { o -> c.forEach { o.on[it[1] * m.w + it[0]] = true } }
        val sk = thin(one)
        val pts = sk.on.indices.filter { sk.on[it] }
        val round = 2 * sqrt(c.size / PI.toFloat())
        val cx = c.sumOf { it[0] } / c.size.toFloat()
        val cy = c.sumOf { it[1] } / c.size.toFloat()
        val spread = maxOf(c.maxOf { it[0] } - c.minOf { it[0] }, c.maxOf { it[1] } - c.minOf { it[1] }) + 1
        if (spread < round * 1.25f && one.at(cx.toInt(), cy.toInt())) return@flatMap listOf(Stroke(round, floatArrayOf(cx, cy)))
        val width = dist(one, pts)
        walk(sk, pts, width).map { Stroke(width, smooth(it)) }
    }

    private fun dist(m: Mask, pts: List<Int>): Float {
        val d = pts.map { i ->
            val x = i % m.w; val y = i / m.w
            var r = 1
            while (r < 60) {
                var out = false
                for (dy in -r..r) for (dx in -r..r) if (dx * dx + dy * dy <= r * r && !m.at(x + dx, y + dy)) out = true
                if (out) break
                r++
            }
            r - .5f
        }.sorted()
        return d[d.size * 2 / 5] * 2
    }

    private fun walk(sk: Mask, pts: List<Int>, width: Float): List<FloatArray> {
        val w = sk.w
        val used = BooleanArray(sk.on.size)
        fun near(i: Int) = buildList { for (dy in -1..1) for (dx in -1..1) if ((dx != 0 || dy != 0) && sk.at(i % w + dx, i / w + dy)) add(i + dy * w + dx) }
        val out = ArrayList<FloatArray>()
        fun run(start: Int, anchor: Int?) {
            val path = ArrayList<Int>()
            if (anchor != null) path += anchor
            var cur = start
            while (true) {
                used[cur] = true
                path += cur
                val back = path[(path.size - 7).coerceAtLeast(0)]
                val dx = (cur % w - back % w).toFloat(); val dy = (cur / w - back / w).toFloat()
                val opts = near(cur).filter { !used[it] }
                if (opts.isEmpty()) {
                    if (path.size > 8) near(cur).firstOrNull { it != path[path.size - 2] && it !in path.takeLast(5) }?.let { path += it }
                    break
                }
                val next = opts.maxByOrNull { o ->
                    var p = cur
                    var q = o
                    repeat(4) { near(q).firstOrNull { it != p && !used[it] && it !in opts }?.let { n -> p = q; q = n } }
                    val ex = (q % w - cur % w).toFloat(); val ey = (q / w - cur / w).toFloat()
                    (dx * ex + dy * ey) / (hypot(ex, ey) + 1e-3f)
                }!!
                opts.forEach { if (it != next && near(it).all { n -> n == cur || n == next || used[n] || n in opts }) used[it] = true }
                cur = next
            }
            if (anchor == null || path.size > width * .7f) out += FloatArray(path.size * 2) { if (it % 2 == 0) (path[it / 2] % w).toFloat() else (path[it / 2] / w).toFloat() }
        }
        for (i in pts) if (!used[i] && near(i).size == 1) run(i, null)
        if (out.isEmpty()) run(pts[0], null)
        while (true) {
            val s = pts.firstOrNull { i -> !used[i] && near(i).any { used[it] } } ?: pts.firstOrNull { !used[it] } ?: break
            run(s, near(s).firstOrNull { used[it] })
        }
        return out
    }

    private fun smooth(p: FloatArray): FloatArray {
        var a = p
        repeat(6) {
            val q = a.copyOf()
            for (k in 2 until a.size - 2) q[k] = (a[k - 2] + 2 * a[k] + a[k + 2]) / 4
            a = q
        }
        val n = a.size / 2
        val keep = (0 until n).filter { it % 2 == 0 || it == n - 1 }
        return FloatArray(keep.size * 2) { a[keep[it / 2] * 2 + it % 2] }
    }
}
