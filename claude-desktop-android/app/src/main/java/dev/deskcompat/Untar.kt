package dev.deskcompat

import java.io.*
import java.util.zip.GZIPInputStream

/** Unpacks a .tar.gz into a private directory. Android forbids hard links to apps, so those become copies. */
object Untar {
    fun extract(src: InputStream, root: File, link: (target: String, at: File) -> Unit, chmod: (File, Int) -> Unit) {
        val s = DataInputStream(BufferedInputStream(GZIPInputStream(src, 1 shl 16), 1 shl 16)); val h = ByteArray(512)
        var longName: String? = null; var longLink: String? = null; val base = root.canonicalFile; root.mkdirs()
        val links = HashSet<String>() // entries may never be written through a link made by this archive
        fun str(o: Int, n: Int) = String(h, o, n, Charsets.UTF_8).substringBefore('\u0000')
        fun num(o: Int, n: Int) = str(o, n).trim().let { if (it.isEmpty()) 0L else it.toLong(8) }
        fun place(name: String): File {
            val parts = name.split('/').filter { it.isNotEmpty() && it != "." }; require(".." !in parts) { "unsafe path $name" }
            for (i in 1 until parts.size) require(parts.take(i).joinToString("/") !in links) { "path through link $name" }
            return if (parts.isEmpty()) base else File(base, parts.joinToString("/"))
        }
        while (true) {
            try { s.readFully(h) } catch (e: EOFException) { break }
            if (h.all { it == 0.toByte() }) break
            val size = num(124, 12); val type = h[156].toInt().toChar(); val pad = (512 - size % 512) % 512
            fun body(): ByteArray { val b = ByteArray(size.toInt()); s.readFully(b); s.skipFully(pad); return b }
            when (type) {
                'L' -> { longName = String(body()).trimEnd('\u0000'); continue }
                'K' -> { longLink = String(body()).trimEnd('\u0000'); continue }
                'x' -> { val b = body(); var i = 0; while (i < b.size) { var j = i; while (b[j] != ' '.code.toByte()) j++; val n = String(b, i, j - i).toInt(); val kv = String(b, j + 1, n - (j - i) - 2, Charsets.UTF_8); val k = kv.substringBefore('='); val v = kv.substringAfter('='); if (k == "path") longName = v; if (k == "linkpath") longLink = v; i += n }; continue }
                'g' -> { body(); continue }
            }
            val prefix = if (str(257, 5) == "ustar") str(345, 155) else ""
            val name = longName ?: if (prefix.isEmpty()) str(0, 100) else "$prefix/${str(0, 100)}"; val target = longLink ?: str(157, 100); longName = null; longLink = null
            val f = place(name); val mode = num(100, 8).toInt() and 511
            when (type) {
                '5' -> { f.mkdirs(); chmod(f, mode or 448) }
                '2' -> { f.parentFile!!.mkdirs(); f.delete(); link(target, f); links += f.relativeTo(base).path }
                '1' -> { val t = place(target); f.delete(); t.copyTo(f, true); chmod(f, mode or 384) }
                '0', '\u0000' -> { f.parentFile!!.mkdirs(); f.delete(); FileOutputStream(f).use { o -> var left = size; val b = ByteArray(1 shl 16); while (left > 0) { val n = s.read(b, 0, minOf(left, b.size.toLong()).toInt()); if (n < 0) throw EOFException(); o.write(b, 0, n); left -= n } }; s.skipFully(pad); chmod(f, mode or 384) }
                else -> s.skipFully(size + pad) // device nodes: proot binds the real /dev
            }
        }
    }
    private fun InputStream.skipFully(n: Long) { var l = n; while (l > 0) { val k = skip(l); if (k <= 0) { if (read() < 0) throw EOFException(); l-- } else l -= k } }
}
