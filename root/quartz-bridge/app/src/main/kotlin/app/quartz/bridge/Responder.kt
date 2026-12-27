package app.quartz.bridge

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import kotlin.concurrent.thread

/**
 * Answers the module's own app from inside an Android process, so an answer proves the module is
 * running there now. An exception that escaped here would take that process down, so every entry
 * point catches Throwable, and the work stays off the process's own threads.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
class Responder(
    private val host: Host,
    private val loader: ClassLoader,
    private val log: (String, Throwable?) -> Unit,
) {
    fun start() {
        thread(name = "QuartzBridge", isDaemon = true) {
            try {
                val context = awaitContext()
                if (context == null) log("Android didn't finish starting, staying off", null) else register(context)
            } catch (error: Throwable) {
                log("stays off", error)
            }
        }
    }

    private fun awaitContext(): Context? {
        repeat(MAX_WAITS) {
            if (bootCompleted()) processContext()?.let { return it }
            Thread.sleep(WAIT_MILLIS)
        }
        return null
    }

    private fun bootCompleted(): Boolean = Class.forName("android.os.SystemProperties")
        .getMethod("get", String::class.java)
        .invoke(null, "sys.boot_completed") == "1"

    private fun processContext(): Context? {
        val type = Class.forName("android.app.ActivityThread")
        if (host != Host.SYSTEM) return type.getMethod("currentApplication").invoke(null) as Context?
        val current = type.getMethod("currentActivityThread").invoke(null) ?: return null
        return type.getMethod("getSystemContext").invoke(current) as Context?
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun register(context: Context) {
        val missing = Check.entries.filter { it.host == host }.associateWith { check ->
            missingTargets(check, loaderFor(check)).map(Target::toString)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                try {
                    val extras = getResultExtras(true)
                    missing.forEach { (check, names) ->
                        extras.putStringArray(check.key, names.toTypedArray())
                    }
                    resultCode = Ping.ANSWERED
                } catch (error: Throwable) {
                    log("couldn't answer", error)
                }
            }
        }
        val handler = Handler(HandlerThread("QuartzBridgeReply").apply { start() }.looper)
        val filter = IntentFilter(Ping.ACTION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Ping.PERMISSION, handler, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter, Ping.PERMISSION, handler)
        }
        log("ready, missing ${missing.values.flatten()}", null)
    }

    // The Wi-Fi service comes from its own module file, which the system's class loader can't see.
    private fun loaderFor(check: Check): ClassLoader {
        if (check != Check.WIFI) return loader
        val wifi = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java)
            .invoke(null, Context.WIFI_SERVICE)
        return wifi?.javaClass?.classLoader ?: loader
    }

    private companion object {
        const val WAIT_MILLIS = 5_000L
        const val MAX_WAITS = 120
    }
}
