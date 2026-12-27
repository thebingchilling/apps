package app.quartz.bridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** What each feature answered. Null stands for code left from before an update. */
typealias Answers = Map<Feature, State?>

/** Asks the module's code inside Android how it is doing. Never call it on the main thread. */
object Ping {
    const val ACTION = "app.quartz.bridge.PING"
    const val PERMISSION = "app.quartz.bridge.permission.PING"
    const val VERSION = "version"
    const val ANSWERED = 1

    val TETHERING = setOf(
        "com.android.networkstack.tethering",
        "com.google.android.networkstack.tethering",
    )

    // Tethering shares its process with the network stack, whose name its receivers can carry.
    private val hosts = mapOf("android" to Feature.MOCK_MARK) +
        (TETHERING + "com.android.networkstack" + "com.google.android.networkstack")
            .associateWith { Feature.HOTSPOT }

    fun ask(context: Context): Answers {
        val answers = ConcurrentHashMap<Feature, String>()
        val packages = hosts.filterKeys { isSystem(context, it) }
        val pending = CountDownLatch(packages.size)
        val replies = HandlerThread("QuartzBridgePing").apply { start() }
        try {
            val handler = Handler(replies.looper)
            packages.forEach { (name, feature) ->
                val intent = Intent(ACTION).setPackage(name).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                val result = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        if (resultCode == ANSWERED) {
                            val extras = getResultExtras(true)
                            val current = extras.getInt(VERSION) == BuildConfig.VERSION_CODE
                            answers[feature] = extras.getString(feature.key).takeIf { current }.orEmpty()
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
        return answers.mapValues { (_, name) -> State.entries.find { it.name == name } }
    }

    // Only a phone's own app may answer: any app could take a name the phone doesn't use.
    private fun isSystem(context: Context, name: String) = try {
        val flags = context.packageManager.getApplicationInfo(name, 0).flags
        flags and ApplicationInfo.FLAG_SYSTEM != 0
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private const val TIMEOUT_SECONDS = 4L
}
