package dev.deskcompat

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.util.Base64
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.concurrent.thread

/** Passes files and clipboard contents between Claude and the phone's other apps. */
class Handover(private val c: Context) {
    private val clips get() = c.getSystemService(ClipboardManager::class.java)
    fun uri(f: File): Uri = FileProvider.getUriForFile(c, "${c.packageName}.files", f)
    fun given(name: String) = File(c.cacheDir, "given").apply { mkdirs() }.let { File(it, name) }

    fun type(f: File): String = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: if (runCatching { f.inputStream().use { i -> val b = ByteArray(4096); val n = i.read(b); (0 until n).none { b[it] == 0.toByte() } } }.getOrDefault(false)) "text/plain" else "application/octet-stream"

    /** `show`: Claude wants to point at the file rather than open it. Android has no such view, so offer what can be done with it. */
    fun open(a: MainActivity, f: File, path: String, show: Boolean) {
        if (f.isDirectory) return Toast.makeText(a, "Saved in $path", Toast.LENGTH_LONG).show()
        val u = uri(f); val t = type(f)
        fun view() = runCatching { a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, t).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        if (!show && view()) return
        AlertDialog.Builder(a).setTitle(f.name).setItems(arrayOf("Open", "Share", "Save to Downloads")) { _, i -> when (i) {
            0 -> if (!view()) Toast.makeText(a, "No app on this phone opens this kind of file", Toast.LENGTH_LONG).show()
            1 -> a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(t).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri(f.name, u) }, f.name))
            else -> a.keep(f, f.name, false) } }.show()
    }

    fun download(f: File, name: String): String { @Suppress("DEPRECATION") val d = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }; var t = File(d, name); var k = 1
        while (t.exists()) t = File(d, name.substringBeforeLast('.') + " (${k++})" + (if ('.' in name) "." + name.substringAfterLast('.') else ""))
        f.copyTo(t); android.media.MediaScannerConnection.scanFile(c, arrayOf(t.path), null, null); return t.name }

    fun bring(l: List<Uri>, into: File): List<File> { into.mkdirs(); return l.mapNotNull { u -> runCatching {
        val name = c.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { q -> if (q.moveToFirst()) q.getString(0) else null }; val own = File(into, java.util.UUID.randomUUID().toString().take(8)).apply { mkdirs() }
        File(own, FileName.clean(name.orEmpty()).ifEmpty { "file" }).also { f -> c.contentResolver.openInputStream(u)!!.use { i -> f.outputStream().use { i.copyTo(it) } } } }.getOrNull() } }

    fun copy(m: JSONObject) {
        val clip = if (m.has("image")) { val f = given("copied-${System.currentTimeMillis()}.png"); f.parentFile!!.listFiles { x -> x.name.startsWith("copied-") }?.forEach { it.delete() }; f.writeBytes(Base64.decode(m.getString("image"), Base64.DEFAULT)); ClipData.newUri(c.contentResolver, "Picture", uri(f)) }
            else if (m.optString("html").isNotEmpty()) ClipData.newHtmlText("", m.optString("text"), m.getString("html")) else ClipData.newPlainText("", m.optString("text"))
        clips.setPrimaryClip(clip)
    }
    fun paste(then: (JSONObject) -> Unit) {
        val o = JSONObject(); val clip = runCatching { clips.primaryClip }.getOrNull(); val i = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return then(o); val u = i.uri
        i.htmlText?.let { o.put("html", it) }
        if (u == null || (0 until clip.description.mimeTypeCount).none { clip.description.getMimeType(it).startsWith("image/") }) { runCatching { i.coerceToText(c) }.getOrNull()?.let { o.put("text", it.toString()) }; return then(o) }
        i.text?.let { o.put("text", it.toString()) }
        thread(name = "paste") { runCatching { c.contentResolver.openInputStream(u)!!.use { it.readBytes() } }.getOrNull()?.let(::png)?.let { o.put("image", it) }; then(o) }
    }
    private fun png(b: ByteArray): String? { val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(b, 0, b.size, size); var n = 1; while (maxOf(size.outWidth, size.outHeight) / n > 4096) n *= 2
        return BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = n })?.let(::encode) }
    fun encode(b: Bitmap): String = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.let { Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP) }
}
