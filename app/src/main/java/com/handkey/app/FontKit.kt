package com.handkey.app

import android.content.Context
import android.content.Intent
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.content.FileProvider
import com.android.apksig.ApkSigner
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Date
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.security.auth.x500.X500Principal
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

object Ttf {
    private const val UNIT = 1420f
    private const val SEG = 1.1547f
    private val twins = mapOf('\'' to "’‘ʼ", '"' to "“”„")

    private class Pt(val x: Int, val y: Int, val on: Boolean)
    private class Out(val data: ByteArray, val box: IntArray, val pts: Int, val contours: Int, val adv: Int)

    private fun bytes(f: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).f() }.toByteArray()

    private fun simplify(p: FloatArray, eps: Float): List<Pair<Float, Float>> {
        val n = p.size / 2
        val keep = BooleanArray(n)
        keep[0] = true; keep[n - 1] = true
        fun go(a: Int, b: Int) {
            val ax = p[a * 2]; val ay = p[a * 2 + 1]
            val dx = p[b * 2] - ax; val dy = p[b * 2 + 1] - ay
            val l = hypot(dx, dy)
            var best = eps
            var at = -1
            for (i in a + 1 until b) {
                val x = p[i * 2] - ax; val y = p[i * 2 + 1] - ay
                val d = if (l < 1e-5f) hypot(x, y) else abs(x * dy - y * dx) / l
                if (d > best) { best = d; at = i }
            }
            if (at > 0) { keep[at] = true; go(a, at); go(at, b) }
        }
        go(0, n - 1)
        return (0 until n).filter { keep[it] }.map { p[it * 2] to p[it * 2 + 1] }
    }

    private fun capsule(ax: Float, ay: Float, bx: Float, by: Float, r: Float): List<Pt> {
        val t = atan2(by - ay, bx - ax).toDouble()
        val out = ArrayList<Pt>()
        fun add(x: Float, y: Float, a: Double, k: Float, on: Boolean) {
            out += Pt((x + r * k * cos(a)).roundToInt(), (y + r * k * sin(a)).roundToInt(), on)
        }
        for ((x, y, s) in listOf(Triple(bx, by, t + PI / 2), Triple(ax, ay, t - PI / 2))) {
            add(x, y, s, 1f, true)
            for (i in 0..2) add(x, y, s - PI / 6 - i * PI / 3, SEG, false)
            add(x, y, s - PI, 1f, true)
        }
        return out
    }

    private fun glyph(g: Glyph): Out {
        val shift = (.035f - g.left) * UNIT
        val cs = g.strokes.flatMap { s ->
            val q = simplify(s.p, .003f).map { (x, y) -> x * UNIT + shift to (Ink.BASE - y) * UNIT }
            val r = s.w * UNIT / 2
            if (q.size == 1) listOf(capsule(q[0].first, q[0].second, q[0].first + 1, q[0].second, r))
            else q.zipWithNext { a, b -> capsule(a.first, a.second, b.first, b.second, r) }
        }
        val all = cs.flatten()
        val box = intArrayOf(all.minOf { it.x }, all.minOf { it.y }, all.maxOf { it.x }, all.maxOf { it.y })
        val data = bytes {
            writeShort(cs.size)
            box.forEach { writeShort(it) }
            var e = -1
            for (c in cs) { e += c.size; writeShort(e) }
            writeShort(0)
            all.forEachIndexed { i, p -> writeByte((if (p.on) 1 else 0) or (if (i == 0) 0x40 else 0)) }
            var v = 0
            for (p in all) { writeShort(p.x - v); v = p.x }
            v = 0
            for (p in all) { writeShort(p.y - v); v = p.y }
            while (size() % 4 != 0) writeByte(0)
        }
        return Out(data, box, all.size, cs.size, ((g.width + .07f) * UNIT).roundToInt())
    }

    fun build(letters: Map<String, Glyph>, family: String): ByteArray {
        val empty = ByteArray(0)
        val gl = arrayListOf(Out(empty, IntArray(4), 0, 0, 500), Out(empty, IntArray(4), 0, 0, (.24f * UNIT).toInt()))
        val cmap = java.util.TreeMap<Int, Int>()
        cmap[32] = 1; cmap[160] = 1
        for ((k, g) in letters.toSortedMap()) {
            val c = k[0]
            for (x in Sym.twins(c) + (twins[c] ?: "")) cmap[x.code] = gl.size
            gl += glyph(g)
        }
        val real = gl.filter { it.pts > 0 }
        val bb = if (real.isEmpty()) IntArray(4) else intArrayOf(real.minOf { it.box[0] }, real.minOf { it.box[1] }, real.maxOf { it.box[2] }, real.maxOf { it.box[3] })
        val runs = ArrayList<IntArray>()
        for ((c, i) in cmap) {
            val l = runs.lastOrNull()
            if (l != null && l[1] + 1 == c && l[2] + (c - l[0]) == i) l[1] = c else runs += intArrayOf(c, c, i)
        }
        runs += intArrayOf(0xFFFF, 0xFFFF, 0)
        val names = listOf(1 to family, 2 to "Regular", 3 to "$family 1.0", 4 to family, 5 to "Version 1.0", 6 to family.filter { it.isLetterOrDigit() })
        val now = System.currentTimeMillis() / 1000 + 2082844800L
        val t = java.util.TreeMap<String, ByteArray>()
        t["head"] = bytes {
            writeInt(0x10000); writeInt(0x10000); writeInt(0); writeInt(0x5F0F3CF5); writeShort(0x000B); writeShort(1000)
            writeLong(now); writeLong(now); bb.forEach { writeShort(it) }
            writeShort(0); writeShort(8); writeShort(2); writeShort(1); writeShort(0)
        }
        t["hhea"] = bytes {
            writeInt(0x10000); writeShort(928); writeShort(-244); writeShort(0); writeShort(gl.maxOf { it.adv })
            writeShort(bb[0]); writeShort(real.minOfOrNull { it.adv - it.box[2] } ?: 0); writeShort(bb[2]); writeShort(1); writeShort(0); writeShort(0)
            repeat(4) { writeShort(0) }; writeShort(0); writeShort(gl.size)
        }
        t["maxp"] = bytes {
            writeInt(0x10000); writeShort(gl.size); writeShort(gl.maxOf { it.pts }); writeShort(gl.maxOf { it.contours })
            writeShort(0); writeShort(0); writeShort(2); repeat(8) { writeShort(0) }
        }
        t["OS/2"] = bytes {
            writeShort(4); writeShort(gl.sumOf { it.adv } / gl.size); writeShort(400); writeShort(5); writeShort(0)
            for (v in intArrayOf(650, 600, 0, 75, 650, 600, 0, 350, 50, 300)) writeShort(v)
            writeShort(0); repeat(10) { writeByte(0) }
            writeInt(0x00000203); writeInt(0); writeInt(0); writeInt(0); writeBytes("HAND")
            writeShort(0x40); writeShort(cmap.firstKey()); writeShort(cmap.lastKey())
            writeShort(928); writeShort(-244); writeShort(0); writeShort(1040); writeShort(410)
            writeInt(5); writeInt(0); writeShort(426); writeShort(710); writeShort(0); writeShort(32); writeShort(1)
        }
        t["hmtx"] = bytes { for (g in gl) { writeShort(g.adv); writeShort(g.box[0]) } }
        t["cmap"] = bytes {
            val n = runs.size
            val hi = Integer.highestOneBit(n)
            writeShort(0); writeShort(1); writeShort(3); writeShort(1); writeInt(12)
            writeShort(4); writeShort(16 + n * 8); writeShort(0); writeShort(n * 2)
            writeShort(hi * 2); writeShort(Integer.numberOfTrailingZeros(hi)); writeShort((n - hi) * 2)
            for (r in runs) writeShort(r[1])
            writeShort(0)
            for (r in runs) writeShort(r[0])
            for (r in runs) writeShort(if (r[0] == 0xFFFF) 1 else r[2] - r[0])
            for (r in runs) writeShort(0)
        }
        var off = 0
        t["loca"] = bytes { for (g in gl) { writeInt(off); off += g.data.size }; writeInt(off) }
        t["glyf"] = bytes { gl.forEach { write(it.data) } }
        t["name"] = bytes {
            writeShort(0); writeShort(names.size); writeShort(6 + names.size * 12)
            var o = 0
            for ((id, s) in names) {
                writeShort(3); writeShort(1); writeShort(0x409); writeShort(id); writeShort(s.length * 2); writeShort(o)
                o += s.length * 2
            }
            for ((_, s) in names) writeChars(s)
        }
        t["post"] = bytes { writeInt(0x30000); writeInt(0); writeShort(-100); writeShort(50); repeat(5) { writeInt(0) } }
        fun sum(b: ByteArray): Int {
            var s = 0
            for (i in b.indices) s += (b[i].toInt() and 255) shl (24 - i % 4 * 8)
            return s
        }
        val font = bytes {
            val n = t.size
            val hi = Integer.highestOneBit(n)
            writeInt(0x10000); writeShort(n); writeShort(hi * 16); writeShort(Integer.numberOfTrailingZeros(hi)); writeShort((n - hi) * 16)
            var o = 12 + n * 16
            for ((k, b) in t) { writeBytes(k); writeInt(sum(b)); writeInt(o); writeInt(b.size); o += (b.size + 3) / 4 * 4 }
            for (b in t.values) { write(b); repeat((4 - b.size % 4) % 4) { writeByte(0) } }
        }
        var at = 12 + t.size * 16
        for ((k, b) in t) { if (k == "head") break; at += (b.size + 3) / 4 * 4 }
        val adj = 0xB1B0AFBA.toInt() - sum(font)
        for (i in 0..3) font[at + 8 + i] = (adj ushr (24 - i * 8)).toByte()
        return font
    }
}

object FontKit {
    private const val NAME = "MyHand"

    fun pack(manifest: ByteArray, ttf: ByteArray, out: File) = ZipOutputStream(out.outputStream()).use { z ->
        val xml = """<?xml version="1.0" encoding="utf-8"?>
<font displayname="$NAME">
  <sans>
    <file><filename>$NAME.ttf</filename><droidname>DroidSans.ttf</droidname></file>
    <file><filename>$NAME.ttf</filename><droidname>DroidSans-Bold.ttf</droidname></file>
  </sans>
</font>"""
        for ((n, b) in listOf("AndroidManifest.xml" to manifest, "assets/xml/$NAME.xml" to xml.toByteArray(), "assets/fonts/$NAME.ttf" to ttf)) {
            z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry()
        }
    }

    fun sign(src: File, out: File, key: PrivateKey, cert: X509Certificate) =
        ApkSigner.Builder(listOf(ApkSigner.SignerConfig.Builder("HANDKEY", key, listOf(cert)).build()))
            .setInputApk(src).setOutputApk(out).setMinSdkVersion(26)
            .setV1SigningEnabled(false).setV2SigningEnabled(true).setV3SigningEnabled(false).build().sign()

    fun ttf() = Ttf.build(Store.lettersCopy(), NAME)

    fun buildApk(ctx: Context): File {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!ks.containsAlias("font")) KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").run {
            initialize(
                KeyGenParameterSpec.Builder("font", KeyProperties.PURPOSE_SIGN).setKeySize(2048)
                    .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                    .setCertificateSubject(X500Principal("CN=HandKey Font")).setCertificateSerialNumber(BigInteger.ONE)
                    .setCertificateNotAfter(Date(System.currentTimeMillis() + 30L * 365 * 86400000)).build()
            )
            generateKeyPair()
        }
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        val raw = File(ctx.cacheDir, "font-raw.apk")
        val out = File(dir, "MyHandFont.apk")
        pack(ctx.assets.open("font_manifest.bin").use { it.readBytes() }, ttf(), raw)
        sign(raw, out, ks.getKey("font", null) as PrivateKey, ks.getCertificate("font") as X509Certificate)
        raw.delete()
        return out
    }

    fun install(ctx: Context, apk: File) = ctx.startActivity(
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", apk), "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}
