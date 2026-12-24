package dev.deskcompat

import android.net.LocalSocket
import android.net.LocalSocketAddress
import org.json.JSONObject
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/** Newline-delimited JSON link to the Electron stand-in running in the Linux environment. */
class HostLink(private val path: File, private val onMessage: (JSONObject) -> Unit, private val onClose: () -> Unit) {
    private val out = LinkedBlockingQueue<String>(); private val sock = LocalSocket(); @Volatile private var open = true
    fun connect(alive: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + 90_000
        while (alive() && System.currentTimeMillis() < end) { try { sock.connect(LocalSocketAddress(path.path, LocalSocketAddress.Namespace.FILESYSTEM)); start(); return true } catch (e: java.io.IOException) { Thread.sleep(150) } }
        return false
    }
    private fun start() {
        thread(name = "link-out") { try { val w = sock.outputStream.buffered(1 shl 16); while (open) { w.write(out.take().toByteArray()); w.write(10); if (out.isEmpty()) w.flush() } } catch (_: Exception) { close() } }
        thread(name = "link-in") { try { sock.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { try { onMessage(JSONObject(it)) } catch (e: Exception) { android.util.Log.e("cda", "bad message", e) } } } catch (_: java.io.IOException) { } finally { close() } }
    }
    fun send(m: JSONObject) { if (open) out.put(m.toString()) }
    fun close() { if (!open) return; open = false; out.put("{}"); runCatching { sock.shutdownInput() }; runCatching { sock.close() }; onClose() }
}
fun msg(t: String, vararg kv: Pair<String, Any?>) = JSONObject().put("t", t).apply { kv.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } }
