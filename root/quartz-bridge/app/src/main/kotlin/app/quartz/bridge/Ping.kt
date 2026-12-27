package app.quartz.bridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Asks every process the module can run in. Never call it on the main thread. */
object Ping {
    const val ACTION = "app.quartz.bridge.PING"
    const val PERMISSION = "app.quartz.bridge.permission.PING"
    const val ANSWERED = 1

    // Naming the package keeps any other app that listens for the action from answering.
    private val packages = listOf(
        "android",
        "com.android.phone",
        "com.android.networkstack",
        "com.android.networkstack.tethering",
        "com.google.android.networkstack",
        "com.google.android.networkstack.tethering",
    )

    /** What each check that answered is missing. */
    fun ask(context: Context): Map<Check, List<String>> {
        val found = ConcurrentHashMap<Check, List<String>>()
        val pending = CountDownLatch(packages.size)
        val replies = HandlerThread("QuartzBridgePing").apply { start() }
        try {
            val handler = Handler(replies.looper)
            packages.forEach { name ->
                val intent = Intent(ACTION).setPackage(name).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                val result = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        if (resultCode == ANSWERED) read(getResultExtras(true), found)
                        pending.countDown()
                    }
                }
                context.sendOrderedBroadcast(intent, null, result, handler, 0, null, null)
            }
            pending.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } finally {
            replies.quitSafely()
        }
        return found.toMap()
    }

    private fun read(extras: Bundle, into: MutableMap<Check, List<String>>) {
        Check.entries.forEach { check ->
            extras.getStringArray(check.key)?.let { into[check] = it.toList() }
        }
    }

    private const val TIMEOUT_SECONDS = 4L
}
