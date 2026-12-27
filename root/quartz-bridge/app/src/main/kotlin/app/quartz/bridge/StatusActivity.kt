package app.quartz.bridge

import android.app.Activity
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView
import kotlin.concurrent.thread

/** Shows why Quartz has no Root options menu, which it can't say itself. */
class StatusActivity : Activity() {
    private lateinit var text: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val padding = (24 * resources.displayMetrics.density).toInt()
        text = TextView(this).apply {
            textSize = 16f
            setPadding(padding, padding, padding, padding)
            setTextIsSelectable(true)
        }
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(text)
        })
    }

    override fun onResume() {
        super.onResume()
        text.text = "Checking..."
        thread {
            val report = describe(Ping.ask(applicationContext))
            runOnUiThread { text.text = report }
        }
    }
}

internal fun describe(status: Status): String {
    if (status.outdated) {
        return "Updated, but not active yet.\n\nAndroid still runs the old version until it restarts."
    }
    if (!status.active) {
        return "Not active.\n\n" +
            "1. Check that Vector 2.1 or newer is running.\n" +
            "2. In Vector, turn on Quartz Bridge and keep its recommended scope.\n" +
            "3. Reopen this page a minute after Android has started.\n\n" +
            "With temporary root, Vector has to load before Android's own services do. " +
            "If it loads later, the module stays off and does nothing."
    }
    return Feature.entries.joinToString("\n\n", prefix = "Active. This version only checks and changes nothing.\n\n") {
        val title = if (it == Feature.HOTSPOT) "VPN over hotspot" else "Mock location"
        val lines = Check.entries.filter { check -> check.feature == it }.joinToString("\n") { check ->
            val missing = status.missing(check)
            "  ${check.key}: " + when {
                missing == null -> "no answer from ${check.host.key}"
                missing.isEmpty() -> "found"
                else -> "missing ${missing.joinToString()}"
            }
        }
        "$title: ${if (status.supports(it)) "supported" else "not supported"}\n$lines"
    }
}
