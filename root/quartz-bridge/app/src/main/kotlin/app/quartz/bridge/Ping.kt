package app.quartz.bridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Asks every process the module can run in. Never call it on the main thread. */
object Ping {
    const val ACTION = "app.quartz.bridge.PING"
    const val PERMISSION = "app.quartz.bridge.permission.PING"
    const val ANSWERED = 1
    const val VERSION = "version"

    private val hosts = mapOf(
        "android" to Host.SYSTEM,
        "com.android.phone" to Host.PHONE,
        "com.android.networkstack" to Host.TETHERING,
        "com.android.networkstack.tethering" to Host.TETHERING,
        "com.google.android.networkstack" to Host.TETHERING,
        "com.google.android.networkstack.tethering" to Host.TETHERING,
    )

    fun ask(context: Context): Status {
        val found = ConcurrentHashMap<Check, List<String>>()
        val outdated = AtomicBoolean()
        val packages = hosts.filterKeys { isSystem(context, it) }
        val pending = CountDownLatch(packages.size)
        val replies = HandlerThread("QuartzBridgePing").apply { start() }
        try {
            val handler = Handler(replies.looper)
            packages.forEach { (name, host) ->
                val intent = Intent(ACTION).setPackage(name).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                val result = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        if (resultCode == ANSWERED) {
                            val extras = getResultExtras(true)
                            if (extras.getInt(VERSION) == BuildConfig.VERSION_CODE) {
                                read(extras, host, found)
                            } else {
                                outdated.set(true)
                            }
                        }
                        pending.countDown()
                    }
                }
                context.sendOrderedBroadcast(intent, null, result, handler, 0, null, null)
            }
            pending.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } finally {
            replies.quitSafely()
        }
        return Status(found.toMap(), outdated.get())
    }

    // Only a phone's own app may answer: any app could take a name the phone doesn't use.
    private fun isSystem(context: Context, name: String) = try {
        val flags = context.packageManager.getApplicationInfo(name, 0).flags
        flags and ApplicationInfo.FLAG_SYSTEM != 0
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private fun read(extras: Bundle, host: Host, into: MutableMap<Check, List<String>>) {
        Check.entries.filter { it.host == host }.forEach { check ->
            extras.getStringArray(check.key)?.let { into[check] = it.toList() }
        }
    }

    private const val TIMEOUT_SECONDS = 4L
}
